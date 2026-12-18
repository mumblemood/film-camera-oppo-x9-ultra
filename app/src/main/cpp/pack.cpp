#include "pack.h"

#include <cmath>
#include <cstring>
#include <fstream>

namespace fc {
namespace {

float halfToFloat(uint16_t h) {
  uint32_t sign = (h >> 15) & 1u;
  uint32_t exp = (h >> 10) & 0x1fu;
  uint32_t frac = h & 0x3ffu;
  float v;
  if (exp == 0) {
    v = std::ldexp((float)frac / 1024.f, -14);  // subnormal
  } else if (exp == 31) {
    v = frac ? NAN : INFINITY;
  } else {
    v = std::ldexp(1.f + (float)frac / 1024.f, (int)exp - 15);
  }
  return sign ? -v : v;
}

bool readFile(const std::string& path, std::vector<uint8_t>& out) {
  std::ifstream in(path, std::ios::binary);
  if (!in) return false;
  out.assign(std::istreambuf_iterator<char>(in), std::istreambuf_iterator<char>());
  return true;
}

bool loadF16(const std::string& path, uint32_t res, std::vector<float>& out) {
  if (res < 2 || res > 256) return false;
  std::vector<uint8_t> b;
  if (!readFile(path, b)) return false;
  size_t need = (size_t)res * res * res * 3 * 2;
  // Exact size: a larger file means the header res disagrees with the baked res,
  // which would silently scramble every LUT lookup.
  if (b.size() != need) return false;
  out.resize((size_t)res * res * res * 3);
  for (size_t i = 0; i < out.size(); ++i) {
    uint16_t h = (uint16_t)(b[i * 2] | (b[i * 2 + 1] << 8));
    out[i] = halfToFloat(h);
  }
  return true;
}

bool loadF32(const std::string& path, std::vector<float>& out) {
  std::vector<uint8_t> b;
  if (!readFile(path, b) || b.empty() || b.size() % 4 != 0) return false;
  out.resize(b.size() / 4);
  std::memcpy(out.data(), b.data(), b.size());
  return true;
}

// Keep rows whose x and 3 curve values are all finite (profile arrays may pad with NaN).
void filterCurveRows(std::vector<float>& rows /*n x4*/) {
  std::vector<float> kept;
  for (size_t i = 0; i + 3 < rows.size(); i += 4) {
    if (std::isfinite(rows[i]) && std::isfinite(rows[i + 1]) && std::isfinite(rows[i + 2]) && std::isfinite(rows[i + 3])) {
      kept.insert(kept.end(), rows.begin() + i, rows.begin() + i + 4);
    }
  }
  rows.swap(kept);
}

}  // namespace

bool loadPack(const std::string& dir, Pack& p) {
  std::vector<uint8_t> bin;
  if (!readFile(dir + "/pack.bin", bin) || bin.size() < 36) return false;
  if (std::memcmp(bin.data(), "FCPAK1\x00\x00", 8) != 0) return false;
  auto u32 = [&](size_t o) { uint32_t v; std::memcpy(&v, bin.data() + o, 4); return v; };
  if (u32(8) != 1) return false;
  p.resA = u32(12); p.resBC = u32(16); p.positive = u32(20) != 0;
  p.nFilmPts = u32(24); p.nPaperPts = u32(28); p.nLayersPts = u32(32);
  size_t nf = (bin.size() - 36) / 4;
  if (nf < 78) return false;
  std::memcpy(p.f, bin.data() + 36, 78 * 4);
  if (nf > 78) {
    float extra[96 - 78];
    size_t take = std::min(nf - 78, sizeof(extra) / sizeof(extra[0]));
    std::memcpy(extra, bin.data() + 36 + 78 * 4, take * 4);
    p.filmingFactor = extra[0];
    if (nf >= 96) p.printFactors.assign(extra + 1, extra + 18);
  }
  // hash (for logging/XMP by caller)
  {
    std::vector<uint8_t> hb;
    if (readFile(dir + "/pack.sha256", hb)) p.hash.assign(hb.begin(), hb.end());
    while (!p.hash.empty() && (p.hash.back() == '\n' || p.hash.back() == '\r' || p.hash.back() == ' ')) p.hash.pop_back();
  }
  if (!loadF16(dir + "/lut_a.f16", p.resA, p.lutA)) return false;
  if (!loadF32(dir + "/film_curves.f32", p.filmCurves)) return false;
  if (!loadF32(dir + "/film_curves0.f32", p.filmCurves0)) return false;
  if (!loadF32(dir + "/film_layers.f32", p.filmLayers)) return false;
  filterCurveRows(p.filmCurves);
  filterCurveRows(p.filmCurves0);
  // Row-count cross-checks: the header is authoritative for layers, curves must be usable.
  if (p.nLayersPts == 0 || p.filmLayers.size() != (size_t)p.nLayersPts * 9) return false;
  if (p.filmCurves.size() < 8 || p.filmCurves0.size() < 8) return false;
  float gamma = p.f[77];
  if (!std::isfinite(gamma) || gamma == 0.f) gamma = 1.f;
  if (gamma != 1.f) {
    for (auto& c : p.filmCurves) { /* divide xs below */ break; }
    for (size_t i = 0; i < p.filmCurves.size(); i += 4) p.filmCurves[i] /= gamma;
    for (size_t i = 0; i < p.filmCurves0.size(); i += 4) p.filmCurves0[i] /= gamma;
  }
  if (p.positive) {
    if (!loadF16(dir + "/lut_cp.f16", p.resBC, p.lutC)) return false;
  } else {
    if (!loadF16(dir + "/lut_b.f16", p.resBC, p.lutB)) return false;
    if (!loadF16(dir + "/lut_c.f16", p.resBC, p.lutC)) return false;
    if (!loadF32(dir + "/paper_curves.f32", p.paperCurves)) return false;
    filterCurveRows(p.paperCurves);
    if (p.paperCurves.size() < 8) return false;
  }
  return true;
}

}  // namespace fc
