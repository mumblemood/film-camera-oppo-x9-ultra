#!/usr/bin/env python3
"""M0 reference lab (spec §13 Phase 0): run pinned spektrafilm on desktop.

Input: scene-linear ProPhoto float image (.npy HxWx3, float32/64) — e.g. a
LibRaw/darktable linear export of a target-phone DNG after M2 develop — or a
synthetic chart (.npy). DNG direct import via spektrafilm's raw stack is
intentionally NOT used: goldens must be reproducible, so the lab always
starts from an explicit linear array whose provenance you record.

Outputs (per film): <name>__<film>[_<paper>].npy (float, CCTF-encoded sRGB/P3 per --gamut)
and .png if Pillow available. These become golden references (spec §13).

Desktop env: pip-install pinned spektrafilm (bake/bake_tables.py docstring).
Example:
  python3 lab/reference_lab.py --input chart_linear_prophoto.npy --film kodak_portra_400 --print kodak_portra_endura
  python3 lab/reference_lab.py --input chart_linear_prophoto.npy --film fujifilm_provia_100f --positive
"""
from __future__ import annotations

import argparse
import sys
from pathlib import Path


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--input", required=True, help=".npy linear ProPhoto HxWx3")
    ap.add_argument("--film", required=True)
    ap.add_argument("--print", dest="print_id", default="kodak_portra_endura")
    ap.add_argument("--positive", action="store_true")
    ap.add_argument("--gamut", default="sRGB", choices=["sRGB", "Display P3"])
    ap.add_argument("--out-dir", default="goldens")
    ap.add_argument("--film-ev", type=float, default=0.0, help="camera exposure_compensation_ev added post-digest (M0 calibration only, spec §8.4)")
    args = ap.parse_args()

    try:
        import numpy as np
        from spektrafilm.runtime.params_builder import digest_params, init_params
        from spektrafilm.runtime.process import Simulator
    except Exception as e:
        print(f"ERROR: desktop spektrafilm env required ({e}). See bake/bake_tables.py docstring.", file=sys.stderr)
        return 2

    img = np.load(args.input)
    assert img.ndim == 3 and img.shape[2] == 3, f"expected HxWx3, got {img.shape}"
    params = init_params(film_profile=args.film, print_profile=args.print_id)
    params.io.input_color_space = "ProPhoto RGB"
    params.io.input_cctf_decoding = False
    params.io.output_color_space = args.gamut
    params.io.output_cctf_encoding = True
    params.io.scan_film = args.positive
    params = digest_params(params)  # NOT lut_mode: full physical pipeline incl. spatial/grain (goldens are the real thing)
    if args.film_ev:
        # soft-equivalent: exposure compensation is a safe runtime knob upstream
        sim_pipeline_params = params
        sim_pipeline_params.camera.exposure_compensation_ev = float(args.film_ev)
        params = sim_pipeline_params
    sim = Simulator(params)
    out = sim.process(img.astype(np.float64))
    sim.print_timings()

    outdir = Path(args.out_dir); outdir.mkdir(parents=True, exist_ok=True)
    stem = Path(args.input).stem
    suffix = f"{args.film}" if args.positive else f"{args.film}__{args.print_id}"
    npy_path = outdir / f"{stem}__{suffix}__{args.gamut.replace(' ', '')}.npy"
    np.save(npy_path, np.asarray(out, dtype=np.float32))
    print(f"golden: {npy_path}")
    try:
        from PIL import Image
        png_path = npy_path.with_suffix(".png")
        Image.fromarray((np.clip(out, 0, 1) * 255).astype("uint8")).save(png_path)
        print(f"golden: {png_path}")
    except Exception:
        print("(Pillow unavailable — .npy golden only)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
