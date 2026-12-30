#!/usr/bin/env python3
"""Export the pinned spektrafilm develop manifest, defaults and spectral data.

This is a build-time exporter only. It reads the pinned reference through its
public runtime/GUI APIs and writes small, runtime-independent assets:

  develop_manifest.json  path-keyed UI parameter specs (labels/ranges/tooltips)
  spectral_core.bin      shared CMFs, illuminants, filters and Hanatos/Mallett data
  spectral.bin           per film+paper spectral profiles and curve models
  defaults.kv            per film+paper reference GUI defaults

The Android runtime never imports Python and never depends on scipy/Qhull/etc.
No LUTs emitted by spektrafilm's LUT-creator are used or shipped.
"""
from __future__ import annotations

import argparse
import dataclasses
import json
import math
import struct
import sys
from pathlib import Path
from typing import Any, Iterable

REF_COMMIT = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc"
CORE_MAGIC = b"FCSPEC1\0"
PROFILE_MAGIC = b"FCPROF1\0"
FORMAT_VERSION = 1


def _require_reference():
    try:
        import spektrafilm  # noqa: F401
    except Exception as e:  # pragma: no cover - environment guard
        raise SystemExit(
            f"Pinned spektrafilm reference is not importable: {e}\n"
            "Set PYTHONPATH=<ref>/src at the pinned commit (see CI)."
        )


def _specs():
    """Return (spec, state_path) pairs in reference GUI display order."""
    from spektrafilm_gui import param_manifest as pm

    roots = {
        "film_render.dir_couplers": "couplers",
        "film_render.halation": "halation",
        "film_render.grain": "grain",
        "print_render.glare": "glare",
        "print_render.density_curves_morph": "chemistry",
        "enlarger": "preflashing",
        "camera.diffusion_filter": "camera_diffusion",
        "enlarger.diffusion_filter": "enlarger_diffusion",
        "camera": "camera",
        "scanner": "scanner",
        "io.input_gamut_compress": "input_gamut_compress",
        "io.output_gamut_compress": "output_gamut_compress",
    }
    sections = {
        "film_render.dir_couplers": ("film", "DIR couplers"),
        "film_render.halation": ("film", "Halation & scatter"),
        "film_render.grain": ("film", "Grain"),
        "print_render.glare": ("scan", "Print glare"),
        "print_render.density_curves_morph": ("print", "Chemistry"),
        "camera.diffusion_filter": ("camera", "Camera diffusion"),
        "enlarger.diffusion_filter": ("print", "Enlarger diffusion"),
        "camera": ("camera", "Camera"),
        "scanner": ("scan", "Scanner"),
        "io.input_gamut_compress": ("spectral", "Input gamut compression"),
        "io.output_gamut_compress": ("scan", "Output gamut compression"),
    }
    out: list[tuple[dict, str]] = []

    def add(ps, *, section: str, group: str, state_path: str, negative_only: bool = False):
        path = ps.path
        enum = [e.value for e in ps.enum] if ps.enum is not None else None
        out.append(({
            "path": path,
            "section": section,
            "group": group,
            "label": ps.label or path.rsplit(".", 1)[-1].replace("_", " "),
            "tooltip": ps.tooltip,
            "tier": ps.tier,
            "min": ps.min,
            "max": ps.max,
            "step": ps.step,
            "decimals": ps.decimals,
            "enum": enum,
            "negativeOnly": negative_only,
        }, state_path))

    for gm in pm.ALL_MANIFESTS:
        if gm is pm.PREFLASHING_MANIFEST:
            section, group = "print", "Preflash"
        else:
            section, group = sections[gm.group_path]
        root = roots[gm.group_path]
        for ps in gm.fields:
            # Camera-owned exposure controls get their own card, mirroring the
            # reference borrowed-field presentation rather than hiding them in
            # the optics panel.
            g = "Exposure" if gm is pm.CAMERA_MANIFEST and ps in pm.CAMERA_EXPOSURE_BORROWED_FIELDS else group
            neg = gm.group_path.startswith("print_render") or gm.group_path.startswith("enlarger")
            add(ps, section=section, group=g,
                state_path=f"{root}.{ps.path.rsplit('.', 1)[-1]}", negative_only=neg)

    for ps in pm.INPUT_PANEL_FIELDS:
        add(ps, section="input", group="Input RGB (fixed for camera RAW)",
            state_path=f"input_image.{ps.path}")
    for ps in pm.CROP_PANEL_FIELDS:
        add(ps, section="output", group="Crop & resize", state_path=f"input_image.{ps.path}")
    for ps in pm.SPECTRAL_PANEL_FIELDS:
        add(ps, section="spectral", group="Spectral upsampling",
            state_path=f"input_image.{ps.path}")
    for ps in pm.SPECIAL_PANEL_FIELDS:
        add(ps, section="advanced", group="Channel order",
            state_path=f"special.{ps.path}", negative_only=ps.path == "print_channel_swap")
    for ps in pm.TUNE_PANEL_FIELDS:
        add(ps, section="film", group="Film density",
            state_path=f"special.{ps.path}")
    for ps in pm.SIMULATION_PROFILE_PANEL_FIELDS:
        add(ps, section="basic", group="Profiles", state_path=f"simulation.{ps.path}",
            negative_only=ps.path == "selection.print_paper")
    for ps in pm.SIMULATION_SPECIAL_BORROWED_FIELDS:
        add(ps, section="print", group="Enlarger source", state_path=f"simulation.{ps.path}", negative_only=True)
    for ps in pm.SIMULATION_EXPOSURE_PANEL_FIELDS:
        add(ps, section="print", group="Print exposure", state_path=f"simulation.{ps.path}", negative_only=True)
    for ps in pm.SIMULATION_ENLARGER_PANEL_FIELDS:
        add(ps, section="print", group="Print filtration", state_path=f"simulation.{ps.path}", negative_only=True)
    # Saving color space/CCTF is export tooling (excluded by the agreed scope),
    # but output_color_space changes the actual render and remains in scope.
    for ps in pm.SIMULATION_OUTPUT_PANEL_FIELDS:
        if ps.path == "io.output_color_space":
            add(ps, section="output", group="Output colour", state_path=f"simulation.{ps.path}")
    for ps in pm.SIMULATION_FOOTER_FIELDS:
        if ps.path == "io.scan_film":
            add(ps, section="output", group="Output mode", state_path=f"simulation.{ps.path}")
        elif ps.path == "workflow.auto_preview":
            add(ps, section="workflow", group="Preview", state_path=f"simulation.{ps.path}")

    paths = [s["path"] for s, _ in out]
    duplicates = sorted({p for p in paths if paths.count(p) > 1})
    if duplicates:
        raise AssertionError(f"duplicate parameter paths: {duplicates}")
    return out


def _read_path(root: Any, path: str) -> Any:
    obj = root
    for part in path.split("."):
        obj = getattr(obj, part)
    return obj


def _kind_and_components(value: Any, path: str, enum: list[str] | None) -> tuple[str, list[str]]:
    if enum is not None:
        return "enum", []
    if isinstance(value, bool):
        return "bool", []
    if isinstance(value, int):
        return "int", []
    if isinstance(value, float):
        return "float", []
    if isinstance(value, (tuple, list)):
        n = len(value)
        labels = {
            "scanner.unsharp_mask": ["Sigma px", "Amount"],
            "film_render.grain.micro_structure": ["Blur", "Clump nm"],
            "io.crop_center": ["X", "Y"],
            "io.crop_size": ["Width", "Height"],
            "io.input_gamut_compress.knee": ["Threshold", "Limit", "Power"],
            "io.output_gamut_compress.knee": ["Threshold", "Limit", "Power"],
            "film_render.dir_couplers.gamma_interlayer_r_to_gb": ["R→G", "R→B"],
            "film_render.dir_couplers.gamma_interlayer_g_to_rb": ["G→R", "G→B"],
            "film_render.dir_couplers.gamma_interlayer_b_to_rg": ["B→R", "B→G"],
            "film_render.grain.particle_scale_layers": ["Layer 1", "Layer 2", "Layer 3"],
            "film_channel_swap": ["C out", "M out", "Y out"],
            "print_channel_swap": ["C out", "M out", "Y out"],
        }.get(path)
        if labels is None:
            labels = ["R", "G", "B"] if n == 3 else [f"Component {i + 1}" for i in range(n)]
        return ("intvec" if all(isinstance(v, int) and not isinstance(v, bool) for v in value) else "floatvec"), labels
    return "string", []


def _default_gui_state(film: str, paper: str):
    from spektrafilm_gui.state import build_default_gui_state
    return build_default_gui_state(film_stock=film, print_paper=paper)


def build_manifest() -> dict:
    from spektrafilm.model.stocks import FilmStocks, PrintPapers
    from spektrafilm.profiles.io import load_profile

    pairs = _specs()
    default_state = _default_gui_state("kodak_gold_200", "kodak_portra_endura")
    specs = []
    for spec, state_path in pairs:
        spec = dict(spec)
        value = _read_path(default_state, state_path)
        kind, components = _kind_and_components(value, spec["path"], spec["enum"])
        spec["kind"] = kind
        spec["components"] = components
        spec["statePath"] = state_path
        specs.append(spec)

    films = []
    for stock in FilmStocks:
        profile = load_profile(stock.value)
        films.append({
            "profileId": stock.value,
            "name": profile.info.name or stock.value,
            "type": profile.info.type,
            "targetPaper": profile.info.target_print,
            "referenceIlluminant": profile.info.reference_illuminant,
            "viewingIlluminant": profile.info.viewing_illuminant,
        })
    papers = []
    for stock in PrintPapers:
        profile = load_profile(stock.value)
        papers.append({
            "profileId": stock.value,
            "name": profile.info.name or stock.value,
            "referenceIlluminant": profile.info.reference_illuminant,
            "viewingIlluminant": profile.info.viewing_illuminant,
        })
    return {
        "format": "FC-SPEKTRA-DEVELOP-MANIFEST",
        "version": 1,
        "referenceCommit": REF_COMMIT,
        "scope": "Full develop/render parity; LUT Creator and desktop-only display/export tools excluded",
        "films": films,
        "papers": papers,
        "parameters": specs,
    }


def _format_scalar(value: Any) -> str:
    if isinstance(value, bool):
        return "1" if value else "0"
    if isinstance(value, int):
        return str(value)
    if isinstance(value, float):
        if not math.isfinite(value):
            raise ValueError(f"non-finite default {value}")
        return repr(value)
    if isinstance(value, (tuple, list)):
        return ",".join(_format_scalar(v) for v in value)
    return str(value)


def _hidden_defaults(state) -> list[tuple[str, Any]]:
    """Runtime fields the reference GUI state carries but does not display.

    These are not UI controls; they are the pinned schema/mapper constants the
    develop pipeline actually runs with (band-pass filters, DIR tail, neutral
    filter database values after digest, grain sublayer count, forced LUT
    settings from params_mapper, output lightness compression, debug flags).
    """
    from spektrafilm.runtime.params_schema import GlareParams

    film_glare = GlareParams()
    rows: list[tuple[str, Any]] = [
        (path, _read_path(state, state_path))
        for path, state_path in (
            ("camera.filter_uv", "camera.filter_uv"),
            ("camera.filter_ir", "camera.filter_ir"),
            ("enlarger.normalize_print_exposure", "preflashing.normalize_print_exposure"),
            ("enlarger.lens_blur", "preflashing.lens_blur"),
            ("enlarger.c_filter_neutral", "preflashing.c_filter_neutral"),
            ("enlarger.m_filter_neutral", "preflashing.m_filter_neutral"),
            ("enlarger.y_filter_neutral", "preflashing.y_filter_neutral"),
            ("film_render.dir_couplers.diffusion_tail_um", "couplers.diffusion_tail_um"),
            ("film_render.dir_couplers.diffusion_tail_weight", "couplers.diffusion_tail_weight"),
            ("film_render.grain.n_sub_layers", "grain.n_sub_layers"),
            ("settings.preview_mode", "input_image.settings.preview_mode"),
            ("settings.neutral_print_filters_from_database",
             "input_image.settings.neutral_print_filters_from_database"),
        )
    ]
    rows += [
        ("film_render.glare.active", film_glare.active),
        ("film_render.glare.percent", film_glare.percent),
        ("film_render.glare.roughness", film_glare.roughness),
        ("film_render.glare.blur", film_glare.blur),
        # params_mapper._apply_settings forces these effective runtime values.
        ("settings.use_enlarger_lut", True),
        ("settings.use_scanner_lut", True),
        ("settings.lut_resolution", 17),
        ("settings.use_fast_stats", True),
        ("io.output_cctf_encoding", True),
        ("io.output_gamut_compress.lightness_compression", (0.7, 1.0, 2.2)),
        ("debug.deactivate_spatial_effects", False),
        ("debug.deactivate_stochastic_effects", False),
        ("debug.print_timings", False),
        ("debug.lut_mode", False),
    ]
    return rows


def write_defaults(path: Path, film: str, paper: str) -> None:
    state = _default_gui_state(film, paper)
    rows = [f"# spektrafilm {REF_COMMIT} | film={film} | paper={paper}"]
    for spec, state_path in _specs():
        value = _read_path(state, state_path)
        rows.append(f"{spec['path']}={_format_scalar(value)}")
    for key, value in _hidden_defaults(state):
        rows.append(f"{key}={_format_scalar(value)}")
    path.write_text("\n".join(rows) + "\n", encoding="utf-8", newline="\n")


class _Writer:
    def __init__(self):
        self.data = bytearray()

    def raw(self, data: bytes) -> None:
        self.data += data

    def u32(self, value: int) -> None:
        self.raw(struct.pack("<I", int(value)))

    def f32(self, values: Iterable[float]) -> None:
        vals = list(values)
        self.raw(struct.pack(f"<{len(vals)}f", *[float(v) for v in vals]))

    def f16(self, values: Iterable[float]) -> None:
        import numpy as np
        self.raw(np.asarray(list(values), dtype="<f2").tobytes())

    def string(self, value: str) -> None:
        data = value.encode("utf-8")
        if len(data) > 65535:
            raise ValueError("string too long")
        self.raw(struct.pack("<H", len(data)))
        self.raw(data)

    def block(self, name: str, payload: bytes) -> None:
        self.string(name)
        self.u32(len(payload))
        self.raw(payload)


def _basis_matrix(fn) -> Any:
    """Return M[out][in] for a colour function evaluated on basis vectors."""
    import numpy as np
    return np.asarray(fn(np.eye(3)), dtype=np.float64).T


def _profile_payload(stock: str) -> bytes:
    import numpy as np
    import colour
    from spektrafilm.profiles.io import load_profile
    from spektrafilm.model.illuminants import standard_illuminant
    from spektrafilm.utils.spectral_upsampling import MALLETT2019_BASIS, _illuminant_to_xy
    from spektrafilm_gui.options import RGBColorSpaces

    p = load_profile(stock)
    d = p.data
    w = _Writer()
    w.string(p.info.stock or stock)
    w.string(p.info.name or stock)
    w.string(p.info.type)
    w.string(p.info.support)
    w.string(p.info.target_print or "")
    w.string(p.info.reference_illuminant)
    w.string(p.info.viewing_illuminant)
    wl = np.asarray(d.wavelengths, dtype=np.float64)
    sens = np.asarray(d.log_sensitivity, dtype=np.float64)
    chan = np.asarray(d.channel_density, dtype=np.float64)
    base = np.asarray(d.base_density, dtype=np.float64)
    if not (wl.size == sens.shape[0] == chan.shape[0] == base.size == 81):
        raise AssertionError(f"{stock}: unexpected spectral shape {wl.shape}/{sens.shape}/{chan.shape}/{base.shape}")
    if sens.shape[1] != 3 or chan.shape[1] != 3:
        raise AssertionError(f"{stock}: expected three channels")
    w.f32(wl)
    w.f32(sens.reshape(-1))
    w.f32(chan.reshape(-1))
    w.f32(base)
    w.f32(np.nan_to_num(np.asarray(d.midscale_neutral_density, dtype=np.float64), nan=0.0))
    loge = np.asarray(d.log_exposure, dtype=np.float64)
    curves = np.asarray(d.density_curves, dtype=np.float64)
    layers = np.asarray(d.density_curves_layers, dtype=np.float64)
    w.u32(loge.size)
    w.f32(loge)
    w.f32(curves.reshape(-1))
    w.u32(layers.size)
    w.f32(layers.reshape(-1))
    model = d.density_curves_model
    centers = np.asarray(model.centers, dtype=np.float64)
    amps = np.asarray(model.amplitudes, dtype=np.float64)
    sigmas = np.asarray(model.sigmas, dtype=np.float64)
    if centers.shape != amps.shape or centers.shape != sigmas.shape:
        raise AssertionError(f"{stock}: inconsistent density model shapes")
    w.u32(centers.shape[0]); w.u32(centers.shape[1])
    w.f32(centers.reshape(-1)); w.f32(amps.reshape(-1)); w.f32(sigmas.reshape(-1))
    for values in (d.hanatos2025_adaptation_window_params,
                   d.hanatos2025_adaptation_surface_params):
        arr = np.asarray(values, dtype=np.float64)
        w.u32(arr.size)
        w.f32(arr.reshape(-1))

    # Exact colour-science matrices used by the native runtime. Each matrix is
    # stored row-major as M[output][input], generated by evaluating the pinned
    # colour package on basis vectors (no hand-copied adaptation matrices).
    reference_xy = _illuminant_to_xy(p.info.reference_illuminant)
    hanatos_matrix = _basis_matrix(lambda rgb: colour.RGB_to_XYZ(
        rgb, colourspace="ProPhoto RGB", apply_cctf_decoding=False,
        illuminant=reference_xy, chromatic_adaptation_transform="CAT16"))
    w.f32(hanatos_matrix.reshape(-1))
    illuminant = np.asarray(standard_illuminant(p.info.reference_illuminant), dtype=np.float64)
    sensitivity = np.nan_to_num(10.0 ** sens)
    lrgb_matrix = _basis_matrix(lambda rgb: colour.RGB_to_RGB(
        rgb, "ProPhoto RGB", "sRGB", apply_cctf_decoding=False,
        apply_cctf_encoding=False))
    basis_illum = np.asarray(MALLETT2019_BASIS[:], dtype=np.float64) * illuminant[:, None]
    mallett_matrix = np.einsum("lk,lm->mk", basis_illum, sensitivity) @ lrgb_matrix
    w.f32(mallett_matrix.reshape(-1))
    raw_midgray = np.einsum("k,km->m", illuminant * 0.184, sensitivity)
    w.f32([raw_midgray[1]])
    w.u32(len(RGBColorSpaces))
    viewing_xy = _illuminant_to_xy(p.info.viewing_illuminant)
    for cs in RGBColorSpaces:
        space = cs.value
        white = np.asarray(colour.RGB_COLOURSPACES[space].whitepoint, dtype=np.float64)
        scan_matrix = _basis_matrix(lambda xyz: colour.XYZ_to_RGB(
            xyz, colourspace=space, illuminant=viewing_xy, apply_cctf_encoding=False))
        gamut_xyz_to_rgb = _basis_matrix(lambda xyz: colour.XYZ_to_RGB(
            xyz, colourspace=space, illuminant=white, apply_cctf_encoding=False))
        gamut_rgb_to_xyz = _basis_matrix(lambda rgb: colour.RGB_to_XYZ(
            rgb, colourspace=space, illuminant=white, apply_cctf_decoding=False))
        w.string(space)
        w.f32(scan_matrix.reshape(-1))
        w.f32(gamut_xyz_to_rgb.reshape(-1))
        w.f32(gamut_rgb_to_xyz.reshape(-1))
    return bytes(w.data)


def write_profile(path: Path, film: str, paper: str) -> None:
    w = _Writer()
    w.raw(PROFILE_MAGIC)
    w.u32(FORMAT_VERSION)
    w.block("film", _profile_payload(film))
    w.block("paper", _profile_payload(paper))
    path.write_bytes(w.data)


def write_core(path: Path) -> None:
    import numpy as np
    from spektrafilm.config import SPECTRAL_SHAPE, STANDARD_OBSERVER_CMFS
    from spektrafilm.model.color_filters import custom_dichroic_filters
    from spektrafilm.model.illuminants import standard_illuminant
    from spektrafilm.model.stocks import FilmStocks, PrintPapers
    from spektrafilm.profiles.io import load_profile
    from spektrafilm.utils.io import read_neutral_print_filters
    from spektrafilm.utils.spectral_upsampling import HANATOS2025_SPECTRA_LUT, MALLETT2019_BASIS
    from spektrafilm.utils.gamut_compression import (_get_oklch_c_max_table, _get_output_c_max_table,
                                                    spectral_locus_xy)
    from spektrafilm_gui.options import RGBColorSpaces

    illuminants = {"TH-KG3", "TH-KG3-L", "D50", "D55", "D65", "A", "T"}
    for stock in list(FilmStocks) + list(PrintPapers):
        p = load_profile(stock.value)
        illuminants.add(p.info.reference_illuminant)
        illuminants.add(p.info.viewing_illuminant)

    w = _Writer()
    w.raw(CORE_MAGIC)
    w.u32(FORMAT_VERSION)
    w.u32(len(SPECTRAL_SHAPE.wavelengths))
    w.f32(SPECTRAL_SHAPE.wavelengths)
    w.f32(np.asarray(STANDARD_OBSERVER_CMFS, dtype=np.float64)[:, 1:4].reshape(-1))
    w.f32(np.asarray(MALLETT2019_BASIS[:], dtype=np.float64).reshape(-1))
    w.f32(np.asarray(custom_dichroic_filters.filters, dtype=np.float64).reshape(-1))
    w.u32(len(illuminants))
    for name in sorted(illuminants):
        values = np.nan_to_num(np.asarray(standard_illuminant(name), dtype=np.float64), nan=0.0)
        w.string(name)
        w.f32(values)

    spectra = np.asarray(HANATOS2025_SPECTRA_LUT)
    if spectra.ndim != 3 or spectra.shape[0] != spectra.shape[1] or spectra.shape[2] != 81:
        raise AssertionError(f"unexpected Hanatos shape {spectra.shape}")
    w.u32(spectra.shape[0])
    # Source data is float16 precision loaded as float64 by the reference;
    # storing f16 preserves every source value and keeps the shared asset small.
    w.f16(spectra.reshape(-1))

    # Visible-locus polygon + the reference's own perceptual Cmax tables.
    # Shipping these small tables avoids re-deriving subtly different gamut
    # boundaries in Kotlin/C++ and keeps all six output algorithms honest.
    locus = np.asarray(spectral_locus_xy(), dtype=np.float64)
    w.u32(locus.shape[0])
    w.f32(locus.reshape(-1))
    lg, hg, table = _get_oklch_c_max_table(locus)
    w.u32(len(lg)); w.u32(len(hg))
    w.f32(lg); w.f32(hg); w.f32(np.asarray(table).reshape(-1))
    output_spaces = [e.value for e in RGBColorSpaces]
    perceptual_spaces = ["oklch", "oklrab", "jzazbz", "cam16ucs"]
    w.u32(len(output_spaces) * len(perceptual_spaces))
    for output_space in output_spaces:
        for perceptual_space in perceptual_spaces:
            lg, hg, table = _get_output_c_max_table(perceptual_space, output_space)
            w.string(output_space); w.string(perceptual_space)
            w.u32(len(lg)); w.u32(len(hg))
            w.f32(lg); w.f32(hg); w.f32(np.asarray(table).reshape(-1))

    # ProPhoto -> sRGB linear matrix (Mallett lRGB step). Stored once here so
    # the native runtime can rebuild the Mallett matrix when the camera
    # UV/IR band-pass filters change the film sensitivity.
    import colour
    prophoto_to_srgb = _basis_matrix(lambda rgb: colour.RGB_to_RGB(
        rgb, "ProPhoto RGB", "sRGB", apply_cctf_decoding=False,
        apply_cctf_encoding=False))
    w.f32(np.asarray(prophoto_to_srgb, dtype=np.float64).reshape(-1))

    filters = read_neutral_print_filters()
    rows = []
    for paper, by_illum in filters.items():
        for illum, by_film in by_illum.items():
            for film, cmy in by_film.items():
                rows.append((paper, illum, film, tuple(float(v) for v in cmy)))
    w.u32(len(rows))
    for paper, illum, film, cmy in sorted(rows):
        w.string(paper); w.string(illum); w.string(film); w.f32(cmy)
    path.write_bytes(w.data)


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("action", choices=("core", "manifest", "profile", "defaults", "pack", "all-pack"))
    ap.add_argument("--out", required=True)
    ap.add_argument("--film", default="kodak_gold_200")
    ap.add_argument("--print", dest="paper", default="kodak_portra_endura")
    args = ap.parse_args()
    _require_reference()
    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)
    if args.action in ("manifest", "all-pack"):
        target = out / "develop_manifest.json" if out.suffix != ".json" else out
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(json.dumps(build_manifest(), indent=2, ensure_ascii=False) + "\n", encoding="utf-8", newline="\n")
        print(f"wrote {target}")
    if args.action in ("core", "all-pack"):
        target = out / "spectral_core.bin"
        write_core(target)
        print(f"wrote {target} ({target.stat().st_size} bytes)")
    if args.action in ("profile", "pack", "all-pack"):
        write_profile(out / "spectral.bin", args.film, args.paper)
        print(f"wrote {out / 'spectral.bin'}")
    if args.action in ("defaults", "pack", "all-pack"):
        write_defaults(out / "defaults.kv", args.film, args.paper)
        print(f"wrote {out / 'defaults.kv'}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
