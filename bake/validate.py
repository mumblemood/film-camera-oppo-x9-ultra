#!/usr/bin/env python3
"""M3 validation gate (spec §8.2/§13): baked tables vs pinned reference, pointwise.

Conditions: spatial/stochastic OFF both sides (reference lut_mode), B/W
corrections OFF both sides (scalars applied separately at runtime, ADR-001),
±4 EV exposure sweep applied LINEARLY to input (equivalent to film_ev since
lut_mode fixes reference exposure_compensation_ev=0).
Pass criterion: mean ΔE00 ≤ 1.0, p95 ≤ 2.5 over 10^5 random in-gamut colours.
Failure ⇒ enlarge cubes / Plan B (per-pixel spectral GPU). Tables are
UNTRUSTED until this passes.

Chain under test (mirrors Android runtime order, ADR-001):
  LUT-A (log axes, tetrahedral) -> linear raw -> log10 -> 1D film D-logH ->
  [Path N: LUT-B -> 1D paper curves -> LUT-C] [Path P: LUT-C'] -> linear RGB out (no CCTF either side)
ΔE00 needs colour-science; installs with the reference on desktop.
"""
from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path


def tetra_sample(table, coords):
    """table: (R,R,R,3) float; coords: (N,3) normalized [0,1] per axis. Tetrahedral interp."""
    import numpy as np
    r = table.shape[0]
    p = np.clip(coords, 0.0, 1.0) * (r - 1)
    i0 = np.floor(p).astype(int)
    i0 = np.clip(i0, 0, r - 2)
    f = p - i0
    x, y, z = i0[:, 0], i0[:, 1], i0[:, 2]
    fx, fy, fz = f[:, 0], f[:, 1], f[:, 2]

    def T(dx, dy, dz):
        return table[x + dx, y + dy, z + dz]

    c000 = T(0, 0, 0); c111 = T(1, 1, 1)
    # Standard 6-tetra decomposition: sort fractions descending (a>=b>=c along
    # axes i,j,k). Point = c000 + (fi-fj)*(corner_i-c000) + (fj-fk)*(corner_ij-c000)
    # + fk*(c111-c000), where corner_i/corner_ij are the tet's first/second vertices.
    fr = np.stack([fx, fy, fz], axis=1)                    # (N,3)
    perm = np.argsort(-fr, axis=1)                          # descending axis order per point
    corners1 = {0: (1,0,0), 1: (0,1,0), 2: (0,0,1)}
    out = np.empty((len(p), 3), dtype=np.float64)
    for a in range(3):
        for b in range(3):
            if b == a:
                continue
            c = 3 - a - b
            sel = (perm[:, 0] == a) & (perm[:, 1] == b)
            if not sel.any():
                continue
            fa, fb, fc = fr[sel, a], fr[sel, b], fr[sel, c]
            oi, oj = corners1[a], corners1[b]
            cij = tuple(oi[t] + oj[t] for t in range(3))
            ca = table[x[sel] + oi[0], y[sel] + oi[1], z[sel] + oi[2]]
            cb = table[x[sel] + cij[0], y[sel] + cij[1], z[sel] + cij[2]]
            out[sel] = (c000[sel] + (fa - fb)[:, None] * (ca - c000[sel])
                        + (fb - fc)[:, None] * (cb - c000[sel]) + fc[:, None] * (c111[sel] - c000[sel]))
    return out


def interp1d(x, xs, ys):
    import numpy as np
    return np.stack([np.interp(x[:, c], xs, ys[:, c]) for c in range(3)], axis=1)


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--pack", required=True, help="baked pack dir from bake_tables.py")
    ap.add_argument("--film", required=True)
    ap.add_argument("--print", dest="print_id", default="kodak_portra_endura")
    ap.add_argument("--positive", action="store_true")
    ap.add_argument("--gamut", default="sRGB", choices=["sRGB", "Display P3"])
    ap.add_argument("--n", type=int, default=100_000)
    ap.add_argument("--seed", type=int, default=1234)
    args = ap.parse_args()

    try:
        import colour  # noqa: F401
    except Exception as e:
        print(f"ERROR: colour-science required for ΔE00 ({e})", file=sys.stderr); return 2
    import numpy as np
    pack = Path(args.pack)
    wires = json.loads((pack / "wires.json").read_text())
    res_a, res_bc = wires["lut_a"]["res"], wires["lut_b"]["res"] if not args.positive else wires["lut_cp"]["res"]

    def load(name, res):
        return np.fromfile(pack / name, dtype="<f2").reshape(res, res, res, 3).astype(np.float64)

    lut_a = load("lut_a.f16", res_a)
    scalars = json.loads((pack / "scalars.json").read_text())
    gamma = float(scalars.get("density_curve_gamma", 1.0))
    dir_matrix = np.array(scalars["dir_couplers"]["matrix"], dtype=np.float64)
    is_positive = bool(args.positive)
    def load_curves(name):
        c = np.fromfile(pack / name, dtype="<f4").reshape(-1, 4)
        ok = ~np.isnan(c[:, 1:4]).any(axis=1)
        return c[ok, 0] / gamma, c[ok, 1:4]
    xs_f, ys_f = load_curves("film_curves.f32")      # final normalized curves (DIR silver source)
    xs_0, ys_0 = load_curves("film_curves0.f32")     # DIR-precorrected curves (runtime output)
    dmax_final = np.max(ys_f, axis=0)
    if not args.positive:
        lut_b, lut_c = load("lut_b.f16", res_bc), load("lut_c.f16", res_bc)
        pc = np.fromfile(pack / "paper_curves.f32", dtype="<f4").reshape(-1, 4)
        xs_p, ys_p = pc[:, 0], pc[:, 1:4]
        wb = wires["lut_b"]; wc3 = wires["lut_c"]
        dmin_f = np.array(wires["cmy_film"]["d_min"]); dmax_f = np.array(wires["cmy_film"]["d_max"])
    else:
        lut_cp = load("lut_cp.f16", res_bc)
        dmin_f = np.array(wires["cmy_film"]["d_min"]); dmax_f = np.array(wires["cmy_film"]["d_max"])

    # Reference end-to-end (lut_mode, linear out) for the same inputs.
    sys.path.insert(0, str(Path(__file__).parent))
    from bake_tables import make_pipeline  # noqa: E402  (same dir)
    pipeline, _ = make_pipeline(args.film, args.print_id, args.positive)

    rng = np.random.default_rng(args.seed)
    # Spec §8.2 wording: "±4 EV, 10^5 random in-gamut colours" — base colours in the
    # linear RGB cube [0,1], exposure-swept by 2^EV, EV uniform in [-4,4] (max 16 < grid cap 10^1.3≈20).
    base = rng.uniform(0.0, 1.0, size=(args.n, 3))
    evs = rng.uniform(-4, 4, size=(args.n, 1))
    inp = np.maximum(base, 1e-6) * (2.0 ** evs)

    ref = pipeline.process(inp.reshape(-1, 1, 3).astype(np.float64), inject="rgb_in", collect="rgb_out").reshape(-1, 3)

    # Table chain.
    log_in = np.log10(np.maximum(inp, 1e-10))
    lo, hi = wires["lut_a"]["log_min"], wires["lut_a"]["log_max"]
    lin_raw = tetra_sample(lut_a, (log_in - lo) / (hi - lo))
    log_e = np.log10(np.maximum(lin_raw, 1e-10))
    # Pointwise DIR (spatial off, as in lut_mode): silver from FINAL curves,
    # correction = M^T silver (donor->receiver), output via curves_0. Mirrors
    # apply_density_correction_dir_couplers with diffusion_size=0.
    d_final = interp1d(log_e, xs_f, ys_f)
    silver = (dmax_final - d_final) if is_positive else d_final
    log_0 = log_e - silver @ dir_matrix
    cmy_film = interp1d(log_0, xs_0, ys_0)
    if args.positive:
        coords = (cmy_film - dmin_f) / (dmax_f - dmin_f)
        mine = tetra_sample(lut_cp, coords)
    else:
        coords_b = (cmy_film - dmin_f) / (dmax_f - dmin_f)
        log_ep = tetra_sample(lut_b, coords_b)
        cmy_p = interp1d(log_ep, xs_p, ys_p)
        dmin_p = np.array(wc3["d_min"]); dmax_p = np.array(wc3["d_max"])
        mine = tetra_sample(lut_c, (cmy_p - dmin_p) / (dmax_p - dmin_p))

    # ΔE00 in Lab (D50) via colour-science; both linear RGB in same gamut.
    import colour
    # colour-science 0.4.7 API: no RGB_to_Lab; illuminant args take xy arrays
    # (reference scanning.py passes illuminant_xy the same way). D50 xy:
    d50_xy = np.array([0.3457, 0.3585])
    # Both sides are linear ProPhoto (working gamut, bake v2). ΔE00 in Lab(D50) is gamut-invariant here.
    xyz_ref = colour.RGB_to_XYZ(np.clip(ref, 0, None), colourspace="ProPhoto RGB", illuminant=d50_xy, apply_cctf_encoding=False)
    xyz_mine = colour.RGB_to_XYZ(np.clip(mine, 0, None), colourspace="ProPhoto RGB", illuminant=d50_xy, apply_cctf_encoding=False)
    lab_ref = colour.XYZ_to_Lab(xyz_ref, illuminant=d50_xy)
    lab_mine = colour.XYZ_to_Lab(xyz_mine, illuminant=d50_xy)
    de = colour.delta_E(lab_ref, lab_mine, method="CIE 2000")
    mean, p95 = float(np.mean(de)), float(np.percentile(de, 95))
    ok_gate = mean <= 1.0 and p95 <= 2.5
    print(f"{args.film} {'P' if args.positive else 'N'} {args.gamut}: mean ΔE00={mean:.3f} p95={p95:.3f} max={de.max():.3f}  "
          f"gate={'PASS' if ok_gate else 'FAIL (enlarge cubes or Plan B, spec §8.2)'}")
    return 0 if ok_gate else 1


if __name__ == "__main__":
    raise SystemExit(main())
