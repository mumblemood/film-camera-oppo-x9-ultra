#!/usr/bin/env python3
"""Independent binary/default round-trip gate for bake/spektra_export.py."""
from __future__ import annotations

import argparse
import json
import struct
import sys
from pathlib import Path

import numpy as np

from spektra_export import (CORE_MAGIC, FORMAT_VERSION, PROFILE_MAGIC, REF_COMMIT,
                            _basis_matrix, _format_scalar, _hidden_defaults, _read_path, _specs,
                            _default_gui_state)


class Reader:
    def __init__(self, data: bytes):
        self.data = data
        self.o = 0

    def raw(self, n: int) -> bytes:
        if n < 0 or self.o + n > len(self.data):
            raise AssertionError(f"truncated at {self.o} (+{n}, size={len(self.data)})")
        out = self.data[self.o:self.o + n]
        self.o += n
        return out

    def u32(self) -> int:
        return struct.unpack("<I", self.raw(4))[0]

    def string(self) -> str:
        n = struct.unpack("<H", self.raw(2))[0]
        return self.raw(n).decode("utf-8")

    def f32(self, n: int) -> np.ndarray:
        return np.frombuffer(self.raw(n * 4), dtype="<f4").astype(np.float64)

    def f16(self, n: int) -> np.ndarray:
        return np.frombuffer(self.raw(n * 2), dtype="<f2")

    def block(self) -> tuple[str, bytes]:
        name = self.string()
        n = self.u32()
        return name, self.raw(n)

    def done(self) -> None:
        if self.o != len(self.data):
            raise AssertionError(f"trailing bytes: offset={self.o} size={len(self.data)}")


def _assert_array(name: str, got: np.ndarray, want: np.ndarray, atol=0.0, f32: bool = True) -> None:
    got = np.asarray(got)
    want = np.asarray(want)
    # Binary f32 fields must round-trip against the f32 quantization of the
    # reference doubles, not against the unrounded doubles themselves.
    if f32:
        want = want.astype(np.float32).astype(np.float64)
    if got.shape != want.shape:
        raise AssertionError(f"{name}: shape {got.shape} != {want.shape}")
    if atol == 0.0:
        if not np.array_equal(got, want, equal_nan=True):
            raise AssertionError(f"{name}: values differ (max={np.nanmax(np.abs(got - want))})")
    elif not np.allclose(got, want, atol=atol, rtol=0.0, equal_nan=True):
        raise AssertionError(f"{name}: max abs diff {np.nanmax(np.abs(got - want))} > {atol}")


def _parse_profile_payload(data: bytes) -> dict:
    r = Reader(data)
    out = {k: r.string() for k in ("stock", "name", "type", "support", "target", "reference", "viewing")}
    out["wavelengths"] = r.f32(81)
    out["log_sensitivity"] = r.f32(81 * 3).reshape(81, 3)
    out["channel_density"] = r.f32(81 * 3).reshape(81, 3)
    out["base_density"] = r.f32(81)
    out["midscale"] = r.f32(81)
    n = r.u32()
    out["log_exposure"] = r.f32(n)
    out["density_curves"] = r.f32(n * 3).reshape(n, 3)
    nl = r.u32()
    out["layers"] = r.f32(nl)
    nc, ns = r.u32(), r.u32()
    out["centers"] = r.f32(nc * ns).reshape(nc, ns)
    out["amplitudes"] = r.f32(nc * ns).reshape(nc, ns)
    out["sigmas"] = r.f32(nc * ns).reshape(nc, ns)
    for key in ("window", "surface"):
        n = r.u32()
        out[key] = r.f32(n)
    out["hanatos_matrix"] = r.f32(9).reshape(3, 3)
    out["mallett_matrix"] = r.f32(9).reshape(3, 3)
    out["mallett_green"] = float(r.f32(1)[0])
    out["output_matrices"] = []
    for _ in range(r.u32()):
        out["output_matrices"].append((r.string(), r.f32(9).reshape(3, 3),
                                       r.f32(9).reshape(3, 3), r.f32(9).reshape(3, 3)))
    r.done()
    return out


def validate_profile(path: Path, film: str, paper: str) -> None:
    import colour
    from spektrafilm.profiles.io import load_profile
    from spektrafilm.model.illuminants import standard_illuminant
    from spektrafilm.utils.spectral_upsampling import MALLETT2019_BASIS, _illuminant_to_xy
    from spektrafilm_gui.options import RGBColorSpaces

    r = Reader(path.read_bytes())
    if r.raw(8) != PROFILE_MAGIC or r.u32() != FORMAT_VERSION:
        raise AssertionError("bad profile magic/version")
    blocks = {}
    while r.o < len(r.data):
        name, payload = r.block()
        if name in blocks:
            raise AssertionError(f"duplicate profile block {name}")
        blocks[name] = _parse_profile_payload(payload)
    if set(blocks) != {"film", "paper"}:
        raise AssertionError(f"profile blocks {sorted(blocks)}")
    for block_name, stock in (("film", film), ("paper", paper)):
        p = load_profile(stock)
        d = p.data
        got = blocks[block_name]
        if got["stock"] != stock:
            raise AssertionError(f"{block_name}: stock {got['stock']} != {stock}")
        for key, actual in (
            ("wavelengths", d.wavelengths), ("log_sensitivity", d.log_sensitivity),
            ("channel_density", d.channel_density), ("base_density", d.base_density),
            ("midscale", d.midscale_neutral_density), ("log_exposure", d.log_exposure),
            ("density_curves", d.density_curves), ("layers", d.density_curves_layers.reshape(-1)),
            ("centers", d.density_curves_model.centers),
            ("amplitudes", d.density_curves_model.amplitudes),
            ("sigmas", d.density_curves_model.sigmas),
            ("window", d.hanatos2025_adaptation_window_params),
            ("surface", d.hanatos2025_adaptation_surface_params),
        ):
            if key in ("window", "surface"):
                actual = np.asarray(actual).reshape(-1)
            _assert_array(f"{stock}.{key}", got[key], np.nan_to_num(np.asarray(actual, dtype=np.float64), nan=0.0) if key == "midscale" else actual)
        for key, actual in (("type", p.info.type), ("support", p.info.support),
                            ("target", p.info.target_print or ""),
                            ("reference", p.info.reference_illuminant),
                            ("viewing", p.info.viewing_illuminant)):
            if got[key] != actual:
                raise AssertionError(f"{stock}.{key}: {got[key]} != {actual}")
        reference_xy = _illuminant_to_xy(p.info.reference_illuminant)
        hanatos_matrix = _basis_matrix(lambda rgb: colour.RGB_to_XYZ(
            rgb, colourspace="ProPhoto RGB", apply_cctf_decoding=False,
            illuminant=reference_xy, chromatic_adaptation_transform="CAT16"))
        _assert_array(f"{stock}.hanatos_matrix", got["hanatos_matrix"], hanatos_matrix, atol=1e-12)
        illuminant = np.asarray(standard_illuminant(p.info.reference_illuminant), dtype=np.float64)
        sensitivity = np.nan_to_num(10.0 ** np.asarray(d.log_sensitivity, dtype=np.float64))
        lrgb_matrix = _basis_matrix(lambda rgb: colour.RGB_to_RGB(
            rgb, "ProPhoto RGB", "sRGB", apply_cctf_decoding=False,
            apply_cctf_encoding=False))
        basis_illum = np.asarray(MALLETT2019_BASIS[:], dtype=np.float64) * illuminant[:, None]
        mallett_matrix = np.einsum("lk,lm->mk", basis_illum, sensitivity) @ lrgb_matrix
        _assert_array(f"{stock}.mallett_matrix", got["mallett_matrix"], mallett_matrix, atol=1e-12)
        raw_midgray = np.einsum("k,km->m", illuminant * 0.184, sensitivity)
        if abs(got["mallett_green"] - float(np.float32(raw_midgray[1]))) > 1e-12:
            raise AssertionError(f"{stock}.mallett_green mismatch")
        viewing_xy = _illuminant_to_xy(p.info.viewing_illuminant)
        if len(got["output_matrices"]) != len(RGBColorSpaces):
            raise AssertionError(f"{stock}.output_matrices count mismatch")
        for cs, (space, scan, xyz_to_rgb, rgb_to_xyz) in zip(RGBColorSpaces, got["output_matrices"]):
            if space != cs.value:
                raise AssertionError(f"{stock}.output matrix order mismatch")
            white = np.asarray(colour.RGB_COLOURSPACES[space].whitepoint, dtype=np.float64)
            _assert_array(f"{stock}.{space}.scan", scan, _basis_matrix(lambda xyz: colour.XYZ_to_RGB(
                xyz, colourspace=space, illuminant=viewing_xy, apply_cctf_encoding=False)), atol=1e-12)
            _assert_array(f"{stock}.{space}.xyz_to_rgb", xyz_to_rgb, _basis_matrix(lambda xyz: colour.XYZ_to_RGB(
                xyz, colourspace=space, illuminant=white, apply_cctf_encoding=False)), atol=1e-12)
            _assert_array(f"{stock}.{space}.rgb_to_xyz", rgb_to_xyz, _basis_matrix(lambda rgb: colour.RGB_to_XYZ(
                rgb, colourspace=space, illuminant=white, apply_cctf_decoding=False)), atol=1e-12)
    print(f"profile gate PASS: {film} + {paper} (profile data exact; recomputed colour-science matrices within 1e-12)")


def validate_core(path: Path) -> None:
    from spektrafilm.config import SPECTRAL_SHAPE, STANDARD_OBSERVER_CMFS
    from spektrafilm.model.color_filters import custom_dichroic_filters
    from spektrafilm.model.illuminants import standard_illuminant
    from spektrafilm.utils.io import read_neutral_print_filters
    from spektrafilm.utils.spectral_upsampling import HANATOS2025_SPECTRA_LUT, MALLETT2019_BASIS
    from spektrafilm.utils.gamut_compression import (_get_oklch_c_max_table, _get_output_c_max_table,
                                                    spectral_locus_xy)
    from spektrafilm_gui.options import RGBColorSpaces

    r = Reader(path.read_bytes())
    if r.raw(8) != CORE_MAGIC or r.u32() != FORMAT_VERSION or r.u32() != 81:
        raise AssertionError("bad core magic/version/wavelength count")
    _assert_array("core.wavelengths", r.f32(81), SPECTRAL_SHAPE.wavelengths)
    _assert_array("core.cmfs", r.f32(81 * 3).reshape(81, 3), np.asarray(STANDARD_OBSERVER_CMFS)[:, 1:4])
    _assert_array("core.mallett", r.f32(81 * 3).reshape(81, 3), np.asarray(MALLETT2019_BASIS[:]))
    _assert_array("core.dichroic", r.f32(81 * 3).reshape(81, 3), custom_dichroic_filters.filters)
    ni = r.u32()
    illuminants = {}
    for _ in range(ni):
        name = r.string()
        illuminants[name] = r.f32(81)
    for name, values in illuminants.items():
        _assert_array(f"core.illuminant.{name}", values,
                      np.nan_to_num(np.asarray(standard_illuminant(name)), nan=0.0))
    size = r.u32()
    spectra = r.f16(size * size * 81).reshape(size, size, 81)
    want16 = np.asarray(HANATOS2025_SPECTRA_LUT).astype("<f2")
    _assert_array("core.hanatos_f16", spectra, want16, f32=False)
    locus = spectral_locus_xy()
    nl = r.u32()
    _assert_array("core.locus", r.f32(nl * 2).reshape(nl, 2), locus)
    lg, hg, table = _get_oklch_c_max_table(locus)
    nlg, nhg = r.u32(), r.u32()
    _assert_array("core.input_cmax.L", r.f32(nlg), lg)
    _assert_array("core.input_cmax.h", r.f32(nhg), hg)
    _assert_array("core.input_cmax.table", r.f32(nlg * nhg).reshape(nlg, nhg), table)
    nt = r.u32()
    expected_tables = [(cs.value, ps) for cs in RGBColorSpaces for ps in ("oklch", "oklrab", "jzazbz", "cam16ucs")]
    if nt != len(expected_tables):
        raise AssertionError(f"output Cmax table count {nt} != {len(expected_tables)}")
    for output_space, perceptual_space in expected_tables:
        got_space, got_perceptual = r.string(), r.string()
        if (got_space, got_perceptual) != (output_space, perceptual_space):
            raise AssertionError(f"output Cmax order mismatch {(got_space, got_perceptual)}")
        lg, hg, table = _get_output_c_max_table(perceptual_space, output_space)
        nlg, nhg = r.u32(), r.u32()
        _assert_array(f"core.output_cmax.{output_space}.{perceptual_space}.L", r.f32(nlg), lg)
        _assert_array(f"core.output_cmax.{output_space}.{perceptual_space}.h", r.f32(nhg), hg)
        _assert_array(f"core.output_cmax.{output_space}.{perceptual_space}.table",
                      r.f32(nlg * nhg).reshape(nlg, nhg), table)
    import colour as _colour
    prophoto_to_srgb = _basis_matrix(lambda rgb: _colour.RGB_to_RGB(
        rgb, "ProPhoto RGB", "sRGB", apply_cctf_decoding=False,
        apply_cctf_encoding=False))
    _assert_array("core.prophoto_to_srgb", r.f32(9).reshape(3, 3), prophoto_to_srgb)
    nf = r.u32()
    rows = set()
    for _ in range(nf):
        paper, illum, film = r.string(), r.string(), r.string()
        cmy = tuple(r.f32(3))
        rows.add((paper, illum, film, *cmy))
    want_rows = set()
    for paper, by_illum in read_neutral_print_filters().items():
        for illum, by_film in by_illum.items():
            for film, cmy in by_film.items():
                want_rows.add((paper, illum, film, *tuple(float(np.float32(v)) for v in cmy)))
    if rows != want_rows:
        raise AssertionError(f"neutral filter database mismatch got={len(rows)} want={len(want_rows)}")
    r.done()
    print(f"core gate PASS: {ni} illuminants, Hanatos {size}^2x81 f16 exact, "
          f"{nt} output Cmax tables, {nf} neutral-filter rows")


def validate_manifest_and_defaults(manifest_path: Path, defaults_path: Path, film: str, paper: str) -> None:
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    params = manifest["parameters"]
    paths = [p["path"] for p in params]
    if len(paths) != len(set(paths)):
        raise AssertionError("duplicate manifest paths")
    if len(manifest["films"]) != 20 or len(manifest["papers"]) != 8 or len(params) != 111:
        raise AssertionError("stale manifest inventory")
    if manifest["referenceCommit"] != REF_COMMIT:
        raise AssertionError("wrong reference commit")
    defaults = {}
    for line in defaults_path.read_text(encoding="utf-8").splitlines():
        if not line or line.startswith("#"):
            continue
        key, value = line.split("=", 1)
        if key in defaults:
            raise AssertionError(f"duplicate default {key}")
        defaults[key] = value
    state = _default_gui_state(film, paper)
    expected = {}
    for spec, state_path in _specs():
        expected[spec["path"]] = _format_scalar(_read_path(state, state_path))
    ui_paths = set(expected)
    for key, value in _hidden_defaults(state):
        if key in expected:
            raise AssertionError(f"hidden default duplicates UI parameter {key}")
        expected[key] = _format_scalar(value)
    if defaults != expected:
        missing = sorted(set(expected) - set(defaults))
        extra = sorted(set(defaults) - set(expected))
        wrong = [k for k in expected if k in defaults and defaults[k] != expected[k]]
        raise AssertionError(f"defaults mismatch missing={missing} extra={extra} wrong={wrong[:8]}")
    if set(paths) != ui_paths:
        raise AssertionError("manifest and UI defaults cover different parameter paths")
    print(f"manifest/defaults gate PASS: {len(params)} controls, {len(manifest['films'])} films, {len(manifest['papers'])} papers")


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--shared", type=Path, required=True, help="dir with spectral_core.bin + develop_manifest.json")
    ap.add_argument("--pack", type=Path, required=True, help="dir with spectral.bin + defaults.kv")
    ap.add_argument("--film", required=True)
    ap.add_argument("--print", dest="paper", required=True)
    args = ap.parse_args()
    validate_core(args.shared / "spectral_core.bin")
    validate_manifest_and_defaults(args.shared / "develop_manifest.json", args.pack / "defaults.kv", args.film, args.paper)
    validate_profile(args.pack / "spectral.bin", args.film, args.paper)
    print("SPEKTRA EXPORT GATE PASS")
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except Exception as e:
        print(f"SPEKTRA EXPORT GATE FAIL: {e}", file=sys.stderr)
        raise
