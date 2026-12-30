// Film picker preview LUT — see preview.h. Scalar mirror of the pointwise stages in
// engine.cpp (same order, same pack fields). Keep in step with engine.cpp when the
// chain changes upstream.
#include "preview.h"

#include "color.h"
#include "pack.h"

#include <algorithm>
#include <array>
#include <cmath>

namespace fc {
namespace {

constexpr float kMidGrey = 0.184f;  // same mid grey as the Spektrafilm runtime

// Tetrahedral sampling, identical decomposition to engine.cpp / bake/validate.py.
void tetra(const float* table, int res, float x, float y, float z, float out3[3]) {
  float px = std::clamp(x, 0.f, 1.f) * (res - 1), py = std::clamp(y, 0.f, 1.f) * (res - 1), pz = std::clamp(z, 0.f, 1.f) * (res - 1);
  int x0 = std::clamp((int)std::floor(px), 0, res - 2);
  int y0 = std::clamp((int)std::floor(py), 0, res - 2);
  int z0 = std::clamp((int)std::floor(pz), 0, res - 2);
  float fr[3] = {px - x0, py - y0, pz - z0};
  int perm[3] = {0, 1, 2};
  for (int i = 0; i < 3; ++i)
    for (int j = i + 1; j < 3; ++j)
      if (fr[perm[j]] > fr[perm[i]]) std::swap(perm[i], perm[j]);
  int a = perm[0], b = perm[1];
  float fa = fr[perm[0]], fb = fr[perm[1]], fc_ = fr[perm[2]];
  int base[3] = {x0, y0, z0};
  int ca[3] = {0, 0, 0}; ca[a] = 1;
  int cb[3] = {0, 0, 0}; cb[a] = 1; cb[b] = 1;
  for (int ch = 0; ch < 3; ++ch) {
    auto at = [&](int i, int j, int k) { return table[(((size_t)i * res + j) * res + k) * 3 + ch]; };
    float c000 = at(base[0], base[1], base[2]);
    float c111 = at(base[0] + 1, base[1] + 1, base[2] + 1);
    float cA = at(base[0] + ca[0], base[1] + ca[1], base[2] + ca[2]);
    float cB = at(base[0] + cb[0], base[1] + cb[1], base[2] + cb[2]);
    out3[ch] = c000 + (fa - fb) * (cA - c000) + (fb - fc_) * (cB - c000) + fc_ * (c111 - c000);
  }
}

void lut(float v[3], const std::vector<float>& table, int res, const float lo[3], const float hi[3]) {
  float co[3];
  for (int c = 0; c < 3; ++c) co[c] = (v[c] - lo[c]) / (hi[c] - lo[c]);
  tetra(table.data(), res, co[0], co[1], co[2], v);
}

// Per-channel piecewise-linear curve (n x 4 rows: x, y0, y1, y2), clamped at the ends.
void curves(float v[3], const std::vector<float>& cu) {
  int n = (int)(cu.size() / 4);
  if (n <= 0) return;
  for (int c = 0; c < 3; ++c) {
    float xv = v[c];
    if (xv <= cu[0]) { v[c] = cu[1 + c]; continue; }
    if (xv >= cu[(size_t)(n - 1) * 4]) { v[c] = cu[(size_t)(n - 1) * 4 + 1 + c]; continue; }
    int lo = 0, hi = n - 1;
    while (hi - lo > 1) { int mid = (lo + hi) / 2; if (cu[(size_t)mid * 4] <= xv) lo = mid; else hi = mid; }
    float x0 = cu[(size_t)lo * 4], x1 = cu[(size_t)hi * 4];
    float t = x1 > x0 ? (xv - x0) / (x1 - x0) : 0.f;
    float y0 = cu[(size_t)lo * 4 + 1 + c], y1 = cu[(size_t)hi * 4 + 1 + c];
    v[c] = y0 + t * (y1 - y0);
  }
}

float printFactor(const Pack& p, float ev) {
  if (p.printFactors.size() != 17) return 1.f;
  float t = std::clamp((ev + 4.f) * 2.f, 0.f, 16.f);
  int i = (int)std::floor(t);
  if (i >= 16) return p.printFactors[16];
  float frac = t - i;
  return p.printFactors[i] * (1 - frac) + p.printFactors[i + 1] * frac;
}

float srgbDecode(float e) { return e <= 0.04045f ? e / 12.92f : std::pow((e + 0.055f) / 1.055f, 2.4f); }

uint8_t srgbEncodeByte(float lin) {
  float c = std::clamp(lin, 0.f, 1.f);
  float e = (c <= 0.0031308f) ? 12.92f * c : 1.055f * std::pow(c, 1.f / 2.4f) - 0.055f;
  return (uint8_t)std::clamp((int)std::lround(e * 255.f), 0, 255);
}

}  // namespace

int bakePreviewLut(const std::string& packDir, int size, float filmEv, float sceneEv,
                   std::vector<uint8_t>& out) {
  if (size < 2 || size > 65) return -2;
  Pack pack;
  if (!loadPack(packDir, pack)) return -1;

  const Mat3 pp2srgb = proPhotoToSrgb();
  const Mat3 srgb2pp = inverse(pp2srgb);
  const Mat3 pp2xyz = proPhotoToXyz();
  const float exposure = std::pow(2.f, filmEv);
  const float logLo[3] = {pack.f[0], pack.f[0], pack.f[0]};
  const float logHi[3] = {pack.f[1], pack.f[1], pack.f[1]};
  const float cmyLo[3] = {pack.f[2], pack.f[3], pack.f[4]};
  const float cmyHi[3] = {pack.f[5], pack.f[6], pack.f[7]};
  const float papLo[3] = {pack.f[8], pack.f[9], pack.f[10]};
  const float papHi[3] = {pack.f[11], pack.f[12], pack.f[13]};
  const bool dir = pack.f[23] > 0.5f;
  float dmaxF[3] = {-1e30f, -1e30f, -1e30f};
  for (int i = 0; i < pack.nFilm(); ++i)
    for (int c = 0; c < 3; ++c) dmaxF[c] = std::max(dmaxF[c], pack.filmCurves[(size_t)i * 4 + 1 + c]);

  // Scene linear ProPhoto -> film rendering, linear ProPhoto (in place).
  auto render = [&](float v[3], float printMul) {
    for (int c = 0; c < 3; ++c) v[c] = std::log10(std::max(v[c] * exposure, 1e-10f));
    lut(v, pack.lutA, (int)pack.resA, logLo, logHi);              // -> linear layer raw
    for (int c = 0; c < 3; ++c) v[c] = std::log10(std::max(v[c] * pack.filmingFactor, 0.f) + 1e-10f);
    if (dir) {                                                      // DIR, no diffusion
      float d[3] = {v[0], v[1], v[2]};
      curves(d, pack.filmCurves);
      float sil[3];
      for (int c = 0; c < 3; ++c) sil[c] = pack.positive ? (dmaxF[c] - d[c]) : d[c];
      for (int m = 0; m < 3; ++m) {
        float corr = 0.f;
        for (int k = 0; k < 3; ++k) corr += sil[k] * pack.f[14 + k * 3 + m];
        v[m] -= corr;
      }
    }
    curves(v, pack.filmCurves0);                                    // -> cmy film density
    if (!pack.positive) {
      lut(v, pack.lutB, (int)pack.resBC, cmyLo, cmyHi);            // -> log_e_print
      for (int c = 0; c < 3; ++c) v[c] = std::log10(std::max(std::pow(10.f, v[c]) * printMul, 0.f) + 1e-10f);
      curves(v, pack.paperCurves);
      lut(v, pack.lutC, (int)pack.resBC, papLo, papHi);            // -> linear ProPhoto
    } else {
      lut(v, pack.lutC, (int)pack.resBC, cmyLo, cmyHi);            // LUT-C' -> linear ProPhoto
    }
    if (pack.f[72] > 0.5f) {                                        // B/W scalar
      float Y = pp2xyz[1][0] * v[0] + pp2xyz[1][1] * v[1] + pp2xyz[1][2] * v[2];
      float scaled = pack.f[73] * Y + pack.f[74];
      float Yc = scaled <= 1.f ? std::max(scaled, 0.f) : 1.f + (scaled - 1.f) / (1.f + (scaled - 1.f));
      float k = Y > 0.f ? Yc / (Y + 1e-10f) : 0.f;
      for (int c = 0; c < 3; ++c) v[c] *= k;
    }
  };

  // Print exposure: the develop's Spektrafilm runtime prints a mid grey scene as mid
  // grey whatever the stock, which the legacy factor in the pack does not. Solve for
  // that (more print light = darker), so thumbnails match the developed brightness.
  float printMul = printFactor(pack, sceneEv);
  if (!pack.positive) {
    float lo = std::log2(printMul) - 3.f, hi = std::log2(printMul) + 3.f;
    for (int it = 0; it < 24; ++it) {
      const float mid = 0.5f * (lo + hi);
      float g[3] = {kMidGrey / exposure, kMidGrey / exposure, kMidGrey / exposure};
      render(g, std::pow(2.f, mid));
      const float Y = pp2xyz[1][0] * g[0] + pp2xyz[1][1] * g[1] + pp2xyz[1][2] * g[2];
      if (Y > kMidGrey) lo = mid; else hi = mid;
    }
    printMul = std::pow(2.f, 0.5f * (lo + hi));
  }

  out.assign((size_t)size * size * size * 3, 0);
  const float step = 1.f / (float)(size - 1);
  for (int ri = 0; ri < size; ++ri)
    for (int gi = 0; gi < size; ++gi)
      for (int bi = 0; bi < size; ++bi) {
        // Viewfinder sRGB (display-referred, metered exposure) -> linear ProPhoto.
        std::array<float, 3> s{srgbDecode(ri * step), srgbDecode(gi * step), srgbDecode(bi * step)};
        auto pp = matVec(srgb2pp, s);
        float v[3] = {pp[0], pp[1], pp[2]};
        render(v, printMul);
        auto o = matVec(pp2srgb, {v[0], v[1], v[2]});
        size_t idx = (((size_t)ri * size + gi) * size + bi) * 3;
        for (int c = 0; c < 3; ++c) out[idx + c] = srgbEncodeByte(o[c]);
      }
  return 0;
}

int bakeSimPreviewLut(const std::string& packDir, int size, float filmEv, std::vector<uint8_t>& out) {
  if (size < 2 || size > 65) return -2;
  SimPack sim;
  if (!loadSimPack(packDir, sim)) return -1;
  const float range = sim.logMax - sim.logMin;
  if (sim.lutRes < 2 || !(range > 0.f) || !(sim.refLum > 0.f)) return -1;

  const Mat3 pp2srgb = proPhotoToSrgb();
  const Mat3 srgb2pp = inverse(pp2srgb);
  const float exposure = std::pow(2.f, filmEv + sim.anchorEv);
  out.assign((size_t)size * size * size * 3, 0);
  const float step = 1.f / (float)(size - 1);
  size_t idx = 0;
  for (int ri = 0; ri < size; ++ri)
    for (int gi = 0; gi < size; ++gi)
      for (int bi = 0; bi < size; ++bi, idx += 3) {
        std::array<float, 3> s{srgbDecode(ri * step), srgbDecode(gi * step), srgbDecode(bi * step)};
        auto pp = matVec(srgb2pp, s);
        float u[3], v[3];
        for (int c = 0; c < 3; ++c) {
          u[c] = (std::log2(std::max(pp[c] * exposure / sim.refLum, 1e-10f)) - sim.logMin) / range;
          if (sim.coreType != 1 && u[c] > 0.9f) u[c] = 0.9f + 0.1f * (1.f - std::exp(-(u[c] - 0.9f) / 0.1f));
        }
        tetra(sim.lut.data(), (int)sim.lutRes, u[0], u[1], u[2], v);
        auto o = matVec(pp2srgb, {v[0], v[1], v[2]});
        for (int c = 0; c < 3; ++c) out[idx + c] = srgbEncodeByte(o[c]);
      }
  return 0;
}

}  // namespace fc
