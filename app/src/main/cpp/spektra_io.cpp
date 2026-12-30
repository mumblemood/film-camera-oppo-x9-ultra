#include "spektra.h"

#include <algorithm>
#include <cerrno>
#include <cmath>
#include <cstring>
#include <fstream>
#include <limits>
#include <stdexcept>

namespace fc::spektra {
namespace {

struct Reader {
  const std::vector<uint8_t>& data;
  size_t o = 0;
  std::string error;

  bool raw(size_t n, const uint8_t*& p) {
    if (o + n > data.size()) {
      error = "truncated at " + std::to_string(o) + " (need " + std::to_string(n) + ")";
      return false;
    }
    p = data.data() + o;
    o += n;
    return true;
  }
  bool u32(uint32_t& v) {
    const uint8_t* p;
    if (!raw(4, p)) return false;
    std::memcpy(&v, p, 4);
    return true;
  }
  bool str(std::string& s) {
    const uint8_t* p;
    if (!raw(2, p)) return false;
    uint16_t n;
    std::memcpy(&n, p, 2);
    if (!raw(n, p)) return false;
    s.assign(reinterpret_cast<const char*>(p), n);
    return true;
  }
  bool f32(size_t n, std::vector<float>& out) {
    const uint8_t* p;
    if (!raw(n * 4, p)) return false;
    out.resize(n);
    if (n) std::memcpy(out.data(), p, n * 4);
    return true;
  }
  float half(uint16_t h) {
    const uint32_t sign = (uint32_t)(h & 0x8000) << 16;
    const uint32_t exp = (h >> 10) & 0x1f;
    const uint32_t frac = h & 0x3ff;
    uint32_t bits;
    if (exp == 0) {
      const float f = std::ldexp(static_cast<float>(frac), -24);
      return sign ? -f : f;
    } else if (exp == 31) {
      bits = sign | 0x7f800000u | frac << 13;
    } else {
      bits = sign | (exp + 127 - 15) << 23 | frac << 13;
    }
    float f;
    std::memcpy(&f, &bits, 4);
    return f;
  }
  bool f16(size_t n, std::vector<float>& out) {
    const uint8_t* p;
    if (!raw(n * 2, p)) return false;
    out.resize(n);
    for (size_t i = 0; i < n; ++i) {
      uint16_t h;
      std::memcpy(&h, p + i * 2, 2);
      out[i] = half(h);
    }
    return true;
  }
  bool done() const { return o == data.size(); }
};

bool readFile(const std::string& path, std::vector<uint8_t>& out, std::string& error) {
  std::ifstream f(path, std::ios::binary);
  if (!f) { error = "cannot open " + path; return false; }
  f.seekg(0, std::ios::end);
  const auto n = f.tellg();
  if (n < 0) { error = "cannot size " + path; return false; }
  f.seekg(0);
  out.resize(static_cast<size_t>(n));
  if (n && !f.read(reinterpret_cast<char*>(out.data()), n)) {
    error = "cannot read " + path;
    return false;
  }
  return true;
}

bool magic(Reader& r, const char expected[8], std::string& error) {
  const uint8_t* p;
  if (!r.raw(8, p)) { error = r.error; return false; }
  if (std::memcmp(p, expected, 8) != 0) {
    error = "bad binary magic";
    return false;
  }
  return true;
}

bool version(Reader& r, std::string& error) {
  uint32_t v;
  if (!r.u32(v)) { error = r.error; return false; }
  if (v != 1) { error = "unsupported binary version " + std::to_string(v); return false; }
  return true;
}

std::vector<double> numbers(const std::string& text, bool& ok) {
  std::vector<double> out;
  ok = true;
  size_t start = 0;
  while (start <= text.size()) {
    size_t end = text.find(',', start);
    if (end == std::string::npos) end = text.size();
    const std::string token = text.substr(start, end - start);
    if (token.empty()) { ok = false; return {}; }
    char* tail = nullptr;
    errno = 0;
    const double v = std::strtod(token.c_str(), &tail);
    if (tail != token.c_str() + token.size() || errno == ERANGE || !std::isfinite(v)) {
      ok = false;
      return {};
    }
    out.push_back(v);
    if (end == text.size()) break;
    start = end + 1;
  }
  return out;
}

bool parseLines(const std::string& text, std::map<std::string, std::string>& dst,
                bool overrides, std::string& error) {
  size_t start = 0;
  int lineNo = 0;
  while (start <= text.size()) {
    size_t end = text.find('\n', start);
    if (end == std::string::npos) end = text.size();
    ++lineNo;
    std::string line = text.substr(start, end - start);
    if (!line.empty() && line.back() == '\r') line.pop_back();
    start = end == text.size() ? text.size() + 1 : end + 1;
    if (line.empty() || line[0] == '#') {
      if (start > text.size()) break;
      continue;
    }
    const auto eq = line.find('=');
    if (eq == std::string::npos || eq == 0) {
      error = "malformed parameter line " + std::to_string(lineNo);
      return false;
    }
    const std::string key = line.substr(0, eq);
    const std::string value = line.substr(eq + 1);
    if (dst.find(key) != dst.end()) {
      error = (overrides ? "duplicate override: " : "duplicate default: ") + key;
      return false;
    }
    dst.emplace(key, value);
    if (start > text.size()) break;
  }
  return true;
}

int clampIndex(int i, int n) { return std::max(0, std::min(n - 1, i)); }
int safeIndex(int idx, int n) {
  if (idx < 0) return -idx;
  if (idx >= n) return 2 * (n - 1) - idx;
  return idx;
}
float mitchellWeight(float t) {
  constexpr float B = 1.0f / 3.0f, C = 1.0f / 3.0f;
  const float x = std::fabs(t);
  if (x < 1.0f) {
    return (1.0f / 6.0f) * ((12 - 9 * B - 6 * C) * x * x * x +
           (-18 + 12 * B + 6 * C) * x * x + (6 - 2 * B));
  }
  if (x < 2.0f) {
    return (1.0f / 6.0f) * ((-B - 6 * C) * x * x * x +
           (6 * B + 30 * C) * x * x + (-12 * B - 48 * C) * x + (8 * B + 24 * C));
  }
  return 0.0f;
}
void coordinate(float coord, int n, int& base, float& frac) {
  const float upper = static_cast<float>(n - 1);
  coord = std::max(0.0f, std::min(upper, coord));
  if (coord >= upper) { base = n - 2; frac = 1.0f; return; }
  base = static_cast<int>(std::floor(coord));
  frac = coord - base;
}
void fillMonotoneSlopes(const float* values, int n, float* slopes) {
  if (n == 1) { slopes[0] = 0.0f; return; }
  std::vector<float> deltas(n - 1);
  for (int i = 0; i < n - 1; ++i) deltas[i] = values[i + 1] - values[i];
  if (n == 2) { slopes[0] = slopes[1] = deltas[0]; return; }
  float left = 0.5f * (3.0f * deltas[0] - deltas[1]);
  if (left * deltas[0] <= 0.0f) left = 0.0f;
  else if (deltas[0] * deltas[1] < 0.0f && std::fabs(left) > std::fabs(3.0f * deltas[0])) left = 3.0f * deltas[0];
  slopes[0] = left;
  for (int i = 1; i < n - 1; ++i) {
    const float prev = deltas[i - 1], next = deltas[i];
    if (prev == 0.0f || next == 0.0f || prev * next <= 0.0f) slopes[i] = 0.0f;
    else slopes[i] = 2.0f * prev * next / (prev + next);
  }
  float right = 0.5f * (3.0f * deltas[n - 2] - deltas[n - 3]);
  if (right * deltas[n - 2] <= 0.0f) right = 0.0f;
  else if (deltas[n - 2] * deltas[n - 3] < 0.0f && std::fabs(right) > std::fabs(3.0f * deltas[n - 2])) right = 3.0f * deltas[n - 2];
  slopes[n - 1] = right;
}
float hermite(float y0, float y1, float m0, float m1, float t) {
  const float t2 = t * t, t3 = t2 * t;
  return (2 * t3 - 3 * t2 + 1) * y0 + (t3 - 2 * t2 + t) * m0 +
         (-2 * t3 + 3 * t2) * y1 + (t3 - t2) * m1;
}
float linearMix(float a, float b, float t) { return a + t * (b - a); }
float clampCoord(float v, int n) { return std::max(0.0f, std::min(static_cast<float>(n - 1), v)); }

}  // namespace

bool ParamSet::loadDefaults(const std::string& path, std::string& error) {
  std::ifstream f(path, std::ios::binary);
  if (!f) { error = "cannot open defaults " + path; return false; }
  const std::string text((std::istreambuf_iterator<char>(f)), std::istreambuf_iterator<char>());
  values.clear();
  return parseLines(text, values, false, error);
}

bool ParamSet::applyOverrides(const std::string& text, std::string& error) {
  std::map<std::string, std::string> overrides;
  if (!parseLines(text, overrides, true, error)) return false;
  for (const auto& [key, value] : overrides) {
    auto it = values.find(key);
    if (it == values.end()) { error = "unknown Spektrafilm parameter: " + key; return false; }
    bool defaultNumeric = false, overrideNumeric = false;
    const auto expected = numbers(it->second, defaultNumeric);
    const auto actual = numbers(value, overrideNumeric);
    if (defaultNumeric != overrideNumeric || (defaultNumeric && expected.size() != actual.size())) {
      error = "parameter type/arity mismatch: " + key;
      return false;
    }
  }
  for (const auto& [key, value] : overrides) values[key] = value;
  return true;
}

const std::string& ParamSet::get(const std::string& path) const {
  auto it = values.find(path);
  if (it == values.end()) throw std::out_of_range("missing Spektrafilm default: " + path);
  return it->second;
}

double ParamSet::number(const std::string& path) const {
  bool ok = false;
  const auto v = numbers(get(path), ok);
  if (!ok || v.size() != 1) throw std::invalid_argument("not a scalar number: " + path);
  return v[0];
}
int ParamSet::integer(const std::string& path) const {
  const double v = number(path);
  if (std::fabs(v - std::round(v)) > 1e-6) throw std::invalid_argument("not an integer: " + path);
  return static_cast<int>(std::lround(v));
}
bool ParamSet::boolean(const std::string& path) const {
  const auto& v = get(path);
  if (v == "1" || v == "true") return true;
  if (v == "0" || v == "false") return false;
  throw std::invalid_argument("not a boolean: " + path);
}
std::vector<float> ParamSet::vector(const std::string& path) const {
  bool ok = false;
  const auto v = numbers(get(path), ok);
  if (!ok) throw std::invalid_argument("not a numeric vector: " + path);
  std::vector<float> out;
  out.reserve(v.size());
  for (double x : v) out.push_back(static_cast<float>(x));
  return out;
}
Vec3 ParamSet::vec3(const std::string& path) const {
  const auto v = vector(path);
  if (v.size() != 3) throw std::invalid_argument("expected three components: " + path);
  return {v[0], v[1], v[2]};
}

bool loadParamSet(const std::string& defaultsPath, const std::string& overrides,
                  ParamSet& out, std::string& error) {
  ParamSet parsed;
  if (!parsed.loadDefaults(defaultsPath, error)) return false;
  if (!parsed.applyOverrides(overrides, error)) return false;
  out = std::move(parsed);
  return true;
}

float CMaxTable::lookup(float lightness, float hue) const {
  if (nL < 2 || nH < 1 || values.size() != static_cast<size_t>(nL) * nH) return 0.0f;
  lightness = std::max(L.front(), std::min(L.back(), lightness));
  const float hStep = H[1] - H[0];
  const float hIdx = (hue - H[0]) / hStep;
  const float hFloor = std::floor(hIdx);
  int hLo = static_cast<int>(hFloor) % nH;
  if (hLo < 0) hLo += nH;
  const int hHi = (hLo + 1) % nH;
  const float hFrac = hIdx - hFloor;
  const float lIdx = (lightness - L[0]) / (L.back() - L[0]) * (nL - 1);
  const int lLo = clampIndex(static_cast<int>(std::floor(lIdx)), nL - 1);
  const int lHi = lLo + 1;
  const float lFrac = lIdx - lLo;
  const auto at = [&](int l, int h) { return values[static_cast<size_t>(l) * nH + h]; };
  const float v00 = at(lLo, hLo), v01 = at(lLo, hHi);
  const float v10 = at(lHi, hLo), v11 = at(lHi, hHi);
  return v00 * (1 - lFrac) * (1 - hFrac) + v01 * (1 - lFrac) * hFrac +
         v10 * lFrac * (1 - hFrac) + v11 * lFrac * hFrac;
}

const std::vector<float>& SpectralCore::illuminant(const std::string& name) const {
  auto it = illuminants.find(name);
  if (it == illuminants.end()) throw std::out_of_range("unknown illuminant " + name);
  return it->second;
}

const CMaxTable& SpectralCore::outputCMax(const std::string& outputSpace,
                                          const std::string& perceptualSpace) const {
  for (const auto& t : outputTables)
    if (t.outputSpace == outputSpace && t.perceptualSpace == perceptualSpace) return t;
  throw std::out_of_range("missing Cmax table " + outputSpace + "/" + perceptualSpace);
}

Vec3 SpectralCore::neutralCmy(const std::string& paper, const std::string& illum,
                              const std::string& film) const {
  for (const auto& f : neutralFilters)
    if (f.paper == paper && f.illuminant == illum && f.film == film) return f.cmy;
  return {0.0f, 65.0f, 55.0f};
}

bool loadCore(const std::string& path, SpectralCore& out, std::string& error) {
  std::vector<uint8_t> data;
  if (!readFile(path, data, error)) return false;
  Reader r{data};
  if (!magic(r, "FCSPEC1\0", error) || !version(r, error)) return false;
  uint32_t n;
  if (!r.u32(n)) { error = r.error; return false; }
  if (n != kWavelengthCount) { error = "bad wavelength count"; return false; }
  SpectralCore c;
  if (!r.f32(n, c.wavelengths) || !r.f32(n * 3, c.cmfs) ||
      !r.f32(n * 3, c.mallettBasis) || !r.f32(n * 3, c.dichroic)) { error = r.error; return false; }
  uint32_t ni;
  if (!r.u32(ni)) { error = r.error; return false; }
  for (uint32_t i = 0; i < ni; ++i) {
    std::string name;
    std::vector<float> values;
    if (!r.str(name) || !r.f32(n, values)) { error = r.error; return false; }
    if (!c.illuminants.emplace(name, std::move(values)).second) { error = "duplicate illuminant " + name; return false; }
  }
  uint32_t size;
  if (!r.u32(size) || size < 2 || size > 512) { error = "bad Hanatos LUT size"; return false; }
  c.spectraSize = static_cast<int>(size);
  if (!r.f16(static_cast<size_t>(size) * size * n, c.spectra)) { error = r.error; return false; }
  uint32_t nl;
  if (!r.u32(nl) || nl < 3 || nl > 1000 || !r.f32(static_cast<size_t>(nl) * 2, c.locus)) { error = r.error; return false; }
  auto readTable = [&](CMaxTable& t, bool named) {
    uint32_t nL, nH;
    if (named && (!r.str(t.outputSpace) || !r.str(t.perceptualSpace))) return false;
    if (!r.u32(nL) || !r.u32(nH) || nL < 2 || nH < 2 || nL > 4096 || nH > 4096) return false;
    t.nL = static_cast<int>(nL); t.nH = static_cast<int>(nH);
    return r.f32(nL, t.L) && r.f32(nH, t.H) && r.f32(static_cast<size_t>(nL) * nH, t.values);
  };
  if (!readTable(c.inputOklch, false)) { error = r.error; return false; }
  uint32_t nt;
  if (!r.u32(nt) || nt > 128) { error = r.error; return false; }
  c.outputTables.resize(nt);
  for (auto& t : c.outputTables) if (!readTable(t, true)) { error = r.error; return false; }
  {
    std::vector<float> m;
    if (!r.f32(9, m)) { error = r.error; return false; }
    std::copy(m.begin(), m.end(), c.prophotoToSrgb.begin());
  }
  uint32_t nf;
  if (!r.u32(nf) || nf > 100000) { error = r.error; return false; }
  c.neutralFilters.resize(nf);
  for (auto& f : c.neutralFilters) {
    std::vector<float> cmy;
    if (!r.str(f.paper) || !r.str(f.illuminant) || !r.str(f.film) || !r.f32(3, cmy)) { error = r.error; return false; }
    std::copy(cmy.begin(), cmy.end(), f.cmy.begin());
  }
  if (!r.done()) { error = "trailing bytes in spectral core"; return false; }
  out = std::move(c);
  return true;
}

namespace {
bool loadProfilePayload(const uint8_t* data, size_t size, SpectralProfile& p, std::string& error) {
  std::vector<uint8_t> copy(data, data + size);
  Reader r{copy};
  if (!r.str(p.stock) || !r.str(p.name) || !r.str(p.type) || !r.str(p.support) ||
      !r.str(p.targetPaper) || !r.str(p.referenceIlluminant) || !r.str(p.viewingIlluminant) ||
      !r.f32(kWavelengthCount, p.wavelengths) ||
      !r.f32(kWavelengthCount * 3, p.logSensitivity) ||
      !r.f32(kWavelengthCount * 3, p.channelDensity) ||
      !r.f32(kWavelengthCount, p.baseDensity) ||
      !r.f32(kWavelengthCount, p.midscaleNeutral)) { error = r.error; return false; }
  uint32_t n;
  if (!r.u32(n) || n < 2 || n > 65536) { error = r.error; return false; }
  if (!r.f32(n, p.logExposure) || !r.f32(static_cast<size_t>(n) * 3, p.densityCurves)) { error = r.error; return false; }
  uint32_t nl;
  if (!r.u32(nl) || nl > 100000000 || !r.f32(nl, p.densityLayers)) { error = r.error; return false; }
  uint32_t nc, ns;
  if (!r.u32(nc) || !r.u32(ns) || nc != 3 || ns < 1 || ns > 32) { error = "bad density model dimensions"; return false; }
  p.modelChannels = static_cast<int>(nc); p.modelLayers = static_cast<int>(ns);
  if (!r.f32(static_cast<size_t>(nc) * ns, p.centers) ||
      !r.f32(static_cast<size_t>(nc) * ns, p.amplitudes) ||
      !r.f32(static_cast<size_t>(nc) * ns, p.sigmas)) { error = r.error; return false; }
  for (auto* values : {&p.windowParams, &p.surfaceParams}) {
    uint32_t count;
    if (!r.u32(count) || count > 10000 || !r.f32(count, *values)) { error = r.error; return false; }
  }
  // NaN-filtered curve rows: the bake applies the same filter before writing
  // film_curves/paper_curves; profile arrays may pad rows with NaN.
  const int rows = static_cast<int>(p.logExposure.size());
  for (int i = 0; i < rows; ++i) {
    const float x = p.logExposure[i];
    const float y0 = p.densityCurves[static_cast<size_t>(i) * 3];
    const float y1 = p.densityCurves[static_cast<size_t>(i) * 3 + 1];
    const float y2 = p.densityCurves[static_cast<size_t>(i) * 3 + 2];
    if (std::isfinite(x) && std::isfinite(y0) && std::isfinite(y1) && std::isfinite(y2)) {
      p.logExposureF.push_back(x);
      p.densityCurvesF.insert(p.densityCurvesF.end(), {y0, y1, y2});
    }
  }
  if (p.logExposureF.size() < 2) { error = "profile " + p.stock + ": no finite density-curve rows"; return false; }
  std::vector<float> m;
  if (!r.f32(9, m)) { error = r.error; return false; }
  std::copy(m.begin(), m.end(), p.hanatosRgbToXyz.begin());
  if (!r.f32(9, m)) { error = r.error; return false; }
  std::copy(m.begin(), m.end(), p.mallettMatrix.begin());
  if (!r.f32(1, m)) { error = r.error; return false; }
  p.mallettGreenNormalization = m[0];
  uint32_t no;
  if (!r.u32(no) || no > 32) { error = r.error; return false; }
  p.outputMatrices.resize(no);
  for (auto& o : p.outputMatrices) {
    if (!r.str(o.space) || !r.f32(9, m)) { error = r.error; return false; }
    std::copy(m.begin(), m.end(), o.scanXyzToRgb.begin());
    if (!r.f32(9, m)) { error = r.error; return false; }
    std::copy(m.begin(), m.end(), o.gamutXyzToRgb.begin());
    if (!r.f32(9, m)) { error = r.error; return false; }
    std::copy(m.begin(), m.end(), o.gamutRgbToXyz.begin());
  }
  if (!r.done()) { error = "trailing bytes in profile " + p.stock; return false; }
  return true;
}
}  // namespace

bool loadProfiles(const std::string& path, SpectralProfile& film,
                  SpectralProfile& paper, std::string& error) {
  std::vector<uint8_t> data;
  if (!readFile(path, data, error)) return false;
  Reader r{data};
  if (!magic(r, "FCPROF1\0", error) || !version(r, error)) return false;
  bool haveFilm = false, havePaper = false;
  while (r.o < data.size()) {
    std::string name;
    uint32_t n;
    if (!r.str(name) || !r.u32(n)) { error = r.error; return false; }
    const uint8_t* payload;
    if (!r.raw(n, payload)) { error = r.error; return false; }
    if (name == "film") {
      if (haveFilm || !loadProfilePayload(payload, n, film, error)) return false;
      haveFilm = true;
    } else if (name == "paper") {
      if (havePaper || !loadProfilePayload(payload, n, paper, error)) return false;
      havePaper = true;
    } else {
      error = "unknown profile block " + name;
      return false;
    }
  }
  if (!haveFilm || !havePaper) { error = "missing film or paper profile"; return false; }
  return true;
}

Vec3 SpectralProfile::densityCurveMax() const {
  Vec3 out = {-std::numeric_limits<float>::infinity(), -std::numeric_limits<float>::infinity(), -std::numeric_limits<float>::infinity()};
  for (size_t i = 0; i < densityCurves.size(); ++i) {
    const float v = densityCurves[i];
    if (std::isfinite(v)) out[i % 3] = std::max(out[i % 3], v);
  }
  return out;
}
Vec3 SpectralProfile::densityCurveMin() const {
  Vec3 out = {std::numeric_limits<float>::infinity(), std::numeric_limits<float>::infinity(), std::numeric_limits<float>::infinity()};
  for (size_t i = 0; i < densityCurves.size(); ++i) {
    const float v = densityCurves[i];
    if (std::isfinite(v)) out[i % 3] = std::min(out[i % 3], v);
  }
  return out;
}

Vec3 SpectralProfile::densityAt(const Vec3& logRaw, float gammaFactor,
                                const std::vector<float>* curvesOverride) const {
  // Use the NaN-filtered rows (raw profile arrays may pad with NaN); a
  // curvesOverride (e.g. DIR-precorrected / print-morph curves) is assumed
  // already finite and row-aligned with logExposure.
  const bool useOverride = curvesOverride != nullptr && curvesOverride->size() == logExposureF.size() * 3;
  const std::vector<float>& xs = logExposureF;
  const std::vector<float>& ys = useOverride ? *curvesOverride : densityCurvesF;
  const int n = static_cast<int>(xs.size());
  Vec3 out{};
  if (n < 2) return out;
  for (int c = 0; c < 3; ++c) {
    const float x = logRaw[c];
    const float gx = gammaFactor > 0.0f ? gammaFactor : 1.0f;
    int hi = 1;
    while (hi < n && xs[hi] / gx < x) ++hi;
    hi = std::min(hi, n - 1);
    const int lo = std::max(0, hi - 1);
    const float x0 = xs[lo] / gx, x1 = xs[hi] / gx;
    const float t = x1 > x0 ? std::max(0.0f, std::min(1.0f, (x - x0) / (x1 - x0))) : 0.0f;
    out[c] = linearMix(ys[static_cast<size_t>(lo) * 3 + c], ys[static_cast<size_t>(hi) * 3 + c], t);
  }
  return out;
}

Vec3 Lut2D::evalBilinear(float tx, float ty) const {
  if (size < 2 || values.size() != static_cast<size_t>(size) * size * 3) return {};
  const float x = clampCoord(tx * (size - 1), size), y = clampCoord(ty * (size - 1), size);
  const int x0 = static_cast<int>(std::floor(x)), y0 = static_cast<int>(std::floor(y));
  const int x1 = std::min(x0 + 1, size - 1), y1 = std::min(y0 + 1, size - 1);
  const float fx = x - x0, fy = y - y0;
  Vec3 out{};
  for (int i = 0; i < 2; ++i) {
    const int xi = i == 0 ? x0 : x1;
    const float wx = i == 0 ? 1.0f - fx : fx;
    for (int j = 0; j < 2; ++j) {
      const int yj = j == 0 ? y0 : y1;
      const float w = wx * (j == 0 ? 1.0f - fy : fy);
      const size_t k = (static_cast<size_t>(xi) * size + yj) * 3;
      for (int c = 0; c < 3; ++c) out[c] += w * values[k + c];
    }
  }
  return out;
}

Vec3 Lut2D::evalCubic(float tx, float ty) const {
  if (size < 2) return evalBilinear(tx, ty);
  if (values.size() != static_cast<size_t>(size) * size * 3) return {};
  int bx, by;
  float fx, fy;
  coordinate(tx * (size - 1), size, bx, fx);
  coordinate(ty * (size - 1), size, by, fy);
  float wx[4] = {mitchellWeight(fx + 1), mitchellWeight(fx), mitchellWeight(fx - 1), mitchellWeight(fx - 2)};
  float wy[4] = {mitchellWeight(fy + 1), mitchellWeight(fy), mitchellWeight(fy - 1), mitchellWeight(fy - 2)};
  Vec3 out{};
  float sum = 0.0f;
  for (int i = 0; i < 4; ++i) {
    const int xi = safeIndex(bx - 1 + i, size);
    for (int j = 0; j < 4; ++j) {
      const int yj = safeIndex(by - 1 + j, size);
      const float w = wx[i] * wy[j];
      sum += w;
      const size_t k = (static_cast<size_t>(xi) * size + yj) * 3;
      for (int c = 0; c < 3; ++c) out[c] += w * values[k + c];
    }
  }
  if (sum != 0.0f) for (float& v : out) v /= sum;
  return out;
}

void Lut3D::prepare() {
  if (prepared.ready || size < 2) return;
  const size_t cube = static_cast<size_t>(size) * size * size * 3;
  if (values.size() != cube) return;
  prepared.slopeX.resize(cube); prepared.slopeY.resize(cube); prepared.slopeZ.resize(cube);
  prepared.cellMin.resize(static_cast<size_t>(size - 1) * (size - 1) * (size - 1) * 3);
  prepared.cellMax.resize(prepared.cellMin.size());
  std::vector<float> line(size), slopes(size);
  auto at = [&](int i, int j, int k, int c) -> float& {
    return values[(static_cast<size_t>(i) * size * size + static_cast<size_t>(j) * size + k) * 3 + c];
  };
  for (int j = 0; j < size; ++j) for (int k = 0; k < size; ++k) for (int c = 0; c < 3; ++c) {
    for (int i = 0; i < size; ++i) line[i] = at(i, j, k, c);
    fillMonotoneSlopes(line.data(), size, slopes.data());
    for (int i = 0; i < size; ++i) prepared.slopeX[(static_cast<size_t>(i) * size * size + static_cast<size_t>(j) * size + k) * 3 + c] = slopes[i];
  }
  for (int i = 0; i < size; ++i) for (int k = 0; k < size; ++k) for (int c = 0; c < 3; ++c) {
    for (int j = 0; j < size; ++j) line[j] = at(i, j, k, c);
    fillMonotoneSlopes(line.data(), size, slopes.data());
    for (int j = 0; j < size; ++j) prepared.slopeY[(static_cast<size_t>(i) * size * size + static_cast<size_t>(j) * size + k) * 3 + c] = slopes[j];
  }
  for (int i = 0; i < size; ++i) for (int j = 0; j < size; ++j) for (int c = 0; c < 3; ++c) {
    for (int k = 0; k < size; ++k) line[k] = at(i, j, k, c);
    fillMonotoneSlopes(line.data(), size, slopes.data());
    for (int k = 0; k < size; ++k) prepared.slopeZ[(static_cast<size_t>(i) * size * size + static_cast<size_t>(j) * size + k) * 3 + c] = slopes[k];
  }
  for (int i = 0; i < size - 1; ++i) for (int j = 0; j < size - 1; ++j) for (int k = 0; k < size - 1; ++k) for (int c = 0; c < 3; ++c) {
    float mn = at(i, j, k, c), mx = mn;
    for (int di = 0; di < 2; ++di) for (int dj = 0; dj < 2; ++dj) for (int dk = 0; dk < 2; ++dk) {
      const float v = at(i + di, j + dj, k + dk, c);
      mn = std::min(mn, v); mx = std::max(mx, v);
    }
    const size_t idx = (static_cast<size_t>(i) * (size - 1) * (size - 1) + static_cast<size_t>(j) * (size - 1) + k) * 3 + c;
    prepared.cellMin[idx] = mn; prepared.cellMax[idx] = mx;
  }
  prepared.ready = true;
}

Vec3 Lut3D::evalNormalized(float x, float y, float z) const {
  if (!prepared.ready || size < 2) return {};
  int i, j, k;
  float tr, tg, tb;
  coordinate(x * (size - 1), size, i, tr);
  coordinate(y * (size - 1), size, j, tg);
  coordinate(z * (size - 1), size, k, tb);
  auto at = [&](const std::vector<float>& a, int ii, int jj, int kk, int c) -> float {
    return a[(static_cast<size_t>(ii) * size * size + static_cast<size_t>(jj) * size + kk) * 3 + c];
  };
  Vec3 out{};
  for (int c = 0; c < 3; ++c) {
    const float v000 = hermite(at(values, i, j, k, c), at(values, i + 1, j, k, c), at(prepared.slopeX, i, j, k, c), at(prepared.slopeX, i + 1, j, k, c), tr);
    const float v010 = hermite(at(values, i, j + 1, k, c), at(values, i + 1, j + 1, k, c), at(prepared.slopeX, i, j + 1, k, c), at(prepared.slopeX, i + 1, j + 1, k, c), tr);
    const float v001 = hermite(at(values, i, j, k + 1, c), at(values, i + 1, j, k + 1, c), at(prepared.slopeX, i, j, k + 1, c), at(prepared.slopeX, i + 1, j, k + 1, c), tr);
    const float v011 = hermite(at(values, i, j + 1, k + 1, c), at(values, i + 1, j + 1, k + 1, c), at(prepared.slopeX, i, j + 1, k + 1, c), at(prepared.slopeX, i + 1, j + 1, k + 1, c), tr);
    const float sy00 = linearMix(at(prepared.slopeY, i, j, k, c), at(prepared.slopeY, i + 1, j, k, c), tr);
    const float sy10 = linearMix(at(prepared.slopeY, i, j + 1, k, c), at(prepared.slopeY, i + 1, j + 1, k, c), tr);
    const float sy01 = linearMix(at(prepared.slopeY, i, j, k + 1, c), at(prepared.slopeY, i + 1, j, k + 1, c), tr);
    const float sy11 = linearMix(at(prepared.slopeY, i, j + 1, k + 1, c), at(prepared.slopeY, i + 1, j + 1, k + 1, c), tr);
    const float vz0 = hermite(v000, v010, sy00, sy10, tg);
    const float vz1 = hermite(v001, v011, sy01, sy11, tg);
    const float sz0 = linearMix(linearMix(at(prepared.slopeZ, i, j, k, c), at(prepared.slopeZ, i + 1, j, k, c), tr),
                                linearMix(at(prepared.slopeZ, i, j + 1, k, c), at(prepared.slopeZ, i + 1, j + 1, k, c), tr), tg);
    const float sz1 = linearMix(linearMix(at(prepared.slopeZ, i, j, k + 1, c), at(prepared.slopeZ, i + 1, j, k + 1, c), tr),
                                linearMix(at(prepared.slopeZ, i, j + 1, k + 1, c), at(prepared.slopeZ, i + 1, j + 1, k + 1, c), tr), tg);
    float v = hermite(vz0, vz1, sz0, sz1, tb);
    const size_t ci = (static_cast<size_t>(i) * (size - 1) * (size - 1) + static_cast<size_t>(j) * (size - 1) + k) * 3 + c;
    out[c] = std::max(prepared.cellMin[ci], std::min(prepared.cellMax[ci], v));
  }
  return out;
}

Vec3 Lut3D::eval(float x, float y, float z) const {
  const float nx = (x - xmin[0]) / (xmax[0] - xmin[0]);
  const float ny = (y - xmin[1]) / (xmax[1] - xmin[1]);
  const float nz = (z - xmin[2]) / (xmax[2] - xmin[2]);
  return evalNormalized(nx, ny, nz);
}

}  // namespace fc::spektra
