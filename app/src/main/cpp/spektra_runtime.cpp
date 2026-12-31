#include "spektra.h"

#include <algorithm>
#include <cmath>
#include <limits>
#include <numeric>
#include <stdexcept>

namespace fc::spektra {
namespace {

float clamp01(float v) { return std::max(0.0f, std::min(1.0f, v)); }
float nan0(float v) { return std::isfinite(v) ? v : 0.0f; }
// density_to_light (utils/conversions.py): transmitted = 10**(-density) with
// NaN explicitly masked to 0. Profiles legitimately carry NaN-masked
// wavelengths in channel_density/base_density, so every consumer of a
// spectral density vector must go through this.
float transmittance(float density) {
  return std::isfinite(density) ? std::pow(10.0f, -density) : 0.0f;
}
std::vector<float> linearSensitivity(const SpectralProfile& p) {
  std::vector<float> out(p.logSensitivity.size());
  for (size_t i = 0; i < out.size(); ++i) {
    const float v = p.logSensitivity[i];
    out[i] = std::isfinite(v) ? std::pow(10.0f, v) : 0.0f;
  }
  return out;
}
std::array<int, 3> permutation(const ParamSet& p, const std::string& key) {
  const auto v = p.vector(key);
  if (v.size() != 3) throw std::invalid_argument(key + " must contain three indices");
  std::array<int, 3> out{};
  std::array<bool, 3> seen{};
  for (int i = 0; i < 3; ++i) {
    const int index = static_cast<int>(std::lround(v[i]));
    if (index < 0 || index > 2 || std::fabs(v[i] - index) > 1e-6 || seen[index])
      throw std::invalid_argument(key + " must be a permutation of 0,1,2");
    out[i] = index;
    seen[index] = true;
  }
  return out;
}
std::vector<float> spectralDensity(const SpectralProfile& profile,
                                   const std::array<int, 3>& swap,
                                   const Vec3& cmy) {
  std::vector<float> out = profile.baseDensity;
  for (int wl = 0; wl < kWavelengthCount; ++wl)
    for (int c = 0; c < 3; ++c)
      out[wl] += cmy[c] * profile.channelDensity[static_cast<size_t>(wl) * 3 + swap[c]];
  return out;
}
std::vector<float> bandpassSensitivity(const SpectralCore& core, const SpectralProfile& film,
                                       const ParamSet& params, const std::vector<float>& sensitivity) {
  const Vec3 uv = params.has("camera.filter_uv") ? params.vec3("camera.filter_uv") : Vec3{0.0f, 410.0f, 8.0f};
  const Vec3 ir = params.has("camera.filter_ir") ? params.vec3("camera.filter_ir") : Vec3{0.0f, 675.0f, 15.0f};
  const float ampUv = clamp01(uv[0]), ampIr = clamp01(ir[0]);
  if (ampUv <= 0.0f && ampIr <= 0.0f) return sensitivity;
  auto sigmoid = [](float x, float center, float width) {
    if (width == 0.0f) return x >= center ? 1.0f : 0.0f;
    return 0.5f * (1.0f + std::erf((x - center) / width));
  };
  std::vector<float> band(kWavelengthCount);
  for (int wl = 0; wl < kWavelengthCount; ++wl) {
    const float wavelength = film.wavelengths[wl];
    const float fUv = 1.0f - ampUv + ampUv * sigmoid(wavelength, uv[1], uv[2]);
    const float fIr = 1.0f - ampIr + ampIr * sigmoid(wavelength, ir[1], -ir[2]);
    band[wl] = fUv * fIr;
  }
  const auto& illuminant = core.illuminant(film.referenceIlluminant);
  std::vector<float> out = sensitivity;
  for (int c = 0; c < 3; ++c) {
    double base = 0.0, filtered = 0.0;
    for (int wl = 0; wl < kWavelengthCount; ++wl) {
      const float s = sensitivity[static_cast<size_t>(wl) * 3 + c];
      base += s * illuminant[wl];
      filtered += s * illuminant[wl] * band[wl];
    }
    const float norm = base != 0.0 ? static_cast<float>(filtered / base) : 1.0f;
    for (int wl = 0; wl < kWavelengthCount; ++wl)
      out[static_cast<size_t>(wl) * 3 + c] = sensitivity[static_cast<size_t>(wl) * 3 + c] * band[wl] / norm;
  }
  return out;
}
Mat3 mulMat(const Mat3& a, const Mat3& b) {
  Mat3 out{};
  for (int i = 0; i < 3; ++i)
    for (int j = 0; j < 3; ++j) {
      float s = 0.0f;
      for (int k = 0; k < 3; ++k) s += a[i * 3 + k] * b[k * 3 + j];
      out[i * 3 + j] = s;
    }
  return out;
}
std::vector<float> filteredLight(const SpectralCore& core, const SpectralProfile& film,
                                 const SpectralProfile& paper, const ParamSet& params,
                                 bool preflash) {
  const std::string illumName = params.str("enlarger.illuminant");
  const bool useDatabase = !params.has("settings.neutral_print_filters_from_database") ||
                           params.boolean("settings.neutral_print_filters_from_database");
  const Vec3 neutral = useDatabase
      ? core.neutralCmy(paper.stock, illumName, film.stock)
      : Vec3{static_cast<float>(params.number("enlarger.c_filter_neutral")),
             static_cast<float>(params.number("enlarger.m_filter_neutral")),
             static_cast<float>(params.number("enlarger.y_filter_neutral"))};
  const float mShift = params.number(preflash ? "enlarger.preflash_m_filter_shift" : "enlarger.m_filter_shift");
  const float yShift = params.number(preflash ? "enlarger.preflash_y_filter_shift" : "enlarger.y_filter_shift");
  const Vec3 cc = {neutral[0], neutral[1] + static_cast<float>(mShift), neutral[2] + static_cast<float>(yShift)};
  const auto& source = core.illuminant(illumName);
  std::vector<float> out(kWavelengthCount);
  for (int wl = 0; wl < kWavelengthCount; ++wl) {
    float total = 1.0f;
    for (int c = 0; c < 3; ++c) {
      const float transmission = std::pow(10.0f, -cc[c] / 100.0f);
      const float filter = core.dichroic[static_cast<size_t>(wl) * 3 + c];
      total *= 1.0f - (1.0f - filter) * (1.0f - transmission);
    }
    out[wl] = source[wl] * total;
  }
  return out;
}
std::vector<float> gaussianBlurSpectra(const SpectralCore& core, float sigma) {
  const int nWl = kWavelengthCount;
  const int n = core.spectraSize;
  std::vector<float> out(core.spectra.size());
  const int radius = static_cast<int>(4.0f * sigma + 0.5f);
  std::vector<float> kernel(2 * radius + 1);
  float sum = 0.0f;
  for (int k = -radius; k <= radius; ++k) {
    const float v = std::exp(-0.5f * (k / sigma) * (k / sigma));
    kernel[k + radius] = v;
    sum += v;
  }
  for (float& v : kernel) v /= sum;
  auto reflect = [nWl](int i) {
    // scipy.ndimage default 'reflect': half-sample symmetric, edge repeated.
    while (i < 0 || i >= nWl) {
      if (i < 0) i = -i - 1;
      if (i >= nWl) i = 2 * nWl - 1 - i;
    }
    return i;
  };
  const size_t cells = static_cast<size_t>(n) * n;
  for (size_t cell = 0; cell < cells; ++cell) {
    const float* src = core.spectra.data() + cell * nWl;
    float* dst = out.data() + cell * nWl;
    for (int wl = 0; wl < nWl; ++wl) {
      double v = 0.0;
      for (int k = -radius; k <= radius; ++k) v += kernel[k + radius] * src[reflect(wl + k)];
      dst[wl] = static_cast<float>(v);
    }
  }
  return out;
}
Vec3 polySurface(const std::vector<float>& params, int channel, const Vec3& tc,
                 const Vec3& center) {
  const size_t o = static_cast<size_t>(channel) * 15;
  const float x = tc[0] - center[0], y = tc[1] - center[1];
  const float x2 = x * x, y2 = y * y, xy = x * y;
  const float x3 = x2 * x, y3 = y2 * y;
  const float raw = params[o + 1] * x + params[o + 2] * y + params[o + 3] * x2 + params[o + 4] * y2 + params[o + 5] * xy +
      params[o + 6] * x3 + params[o + 7] * y3 + params[o + 8] * x2 * y + params[o + 9] * x * y2 +
      params[o + 10] * x2 * x2 + params[o + 11] * y2 * y2 + params[o + 12] * x3 * y +
      params[o + 13] * x2 * y2 + params[o + 14] * x * y3;
  return {raw / std::sqrt(1.0f + (raw / 2.0f) * (raw / 2.0f)), 0.0f, 0.0f};
}
float normalCdf(float z) { return 0.5f * (1.0f + std::erf(z / std::sqrt(2.0f))); }
float layerCdf(float z, const std::string& type, float gumbelMix) {
  constexpr float location = -0.36651292058166435f;  // -log(log(2))
  constexpr float width = 1.2268656775516063f;      // 0.5*log(2)*sqrt(2*pi)
  const float signedZ = type == "positive" ? -z : z;
  const float normal = normalCdf(signedZ);
  if (gumbelMix <= 0.0f) return normal;
  const float gumbel = std::exp(-std::exp(-(signedZ / width + location)));
  return (1.0f - gumbelMix) * normal + gumbelMix * gumbel;
}
float evalDensityChannel(float x, const std::vector<float>& centers,
                         const std::vector<float>& amps, const std::vector<float>& sigmas,
                         const std::string& type, float gumbelMix) {
  double total = 0.0;
  for (size_t i = 0; i < centers.size(); ++i) {
    const float z = (x - centers[i]) / sigmas[i];
    total += amps[i] * layerCdf(z, type, gumbelMix);
  }
  return static_cast<float>(total);
}
float exhaustionOffset(const std::vector<float>& centers, const std::vector<float>& amps,
                       const std::vector<float>& sigmas, const std::string& type, float mix) {
  if (mix <= 0.0f) return 0.0f;
  const float target = evalDensityChannel(0.0f, centers, amps, sigmas, type, 0.0f);
  auto residual = [&](float offset) {
    std::vector<float> shifted(centers.size());
    for (size_t i = 0; i < centers.size(); ++i) shifted[i] = centers[i] + offset;
    return evalDensityChannel(0.0f, shifted, amps, sigmas, type, mix) - target;
  };
  float r0 = residual(0.0f);
  if (std::fabs(r0) <= 1e-12f) return 0.0f;
  float lo = -0.25f, hi = 0.25f;
  float rLo = residual(lo), rHi = residual(hi);
  for (int i = 0; i < 12 && rLo * rHi > 0.0f; ++i) {
    lo *= 2.0f; hi *= 2.0f;
    rLo = residual(lo); rHi = residual(hi);
  }
  if (rLo == 0.0f) return lo;
  if (rHi == 0.0f) return hi;
  if (rLo * rHi > 0.0f) return 0.0f;
  // bisection to the reference tolerance (Brent's result agrees well below 1e-10).
  for (int i = 0; i < 80; ++i) {
    const float mid = 0.5f * (lo + hi), rm = residual(mid);
    if (std::fabs(rm) < 1e-12f || std::fabs(hi - lo) < 1e-12f) return mid;
    if (rLo * rm <= 0.0f) { hi = mid; rHi = rm; }
    else { lo = mid; rLo = rm; }
  }
  return 0.5f * (lo + hi);
}

}  // namespace

float reinhardKnee(float value, float threshold, float limit, float power) {
  if (value <= threshold) return value;
  const float scale = limit - threshold;
  const float x = (value - threshold) / scale;
  return threshold + scale * (x / std::pow(1.0f + std::pow(x, power), 1.0f / power));
}

Vec3 xyToXyzUnitY(float x, float y) {
  const float safeY = std::max(y, 1e-12f);
  return {x / safeY, 1.0f, (1.0f - x - y) / safeY};
}

Vec3 xyzToOklab(const Vec3& xyz) {
  const float l = 0.8189330101f * xyz[0] + 0.3618667424f * xyz[1] - 0.1288597137f * xyz[2];
  const float m = 0.0329845436f * xyz[0] + 0.9293118715f * xyz[1] + 0.0361456387f * xyz[2];
  const float s = 0.0482003018f * xyz[0] + 0.2643662691f * xyz[1] + 0.6338517070f * xyz[2];
  const float lc = std::cbrt(l), mc = std::cbrt(m), sc = std::cbrt(s);
  return {0.2104542553f * lc + 0.7936177850f * mc - 0.0040720468f * sc,
          1.9779984951f * lc - 2.4285922050f * mc + 0.4505937099f * sc,
          0.0259040371f * lc + 0.7827717662f * mc - 0.8086757660f * sc};
}

Vec3 oklabToXyz(const Vec3& lab) {
  const float l = lab[0] + 0.3963377774f * lab[1] + 0.2158037573f * lab[2];
  const float m = lab[0] - 0.1055613458f * lab[1] - 0.0638541728f * lab[2];
  const float s = lab[0] - 0.0894841775f * lab[1] - 1.2914855480f * lab[2];
  const float l3 = l * l * l, m3 = m * m * m, s3 = s * s * s;
  return {1.2270138511f * l3 - 0.5577999807f * m3 + 0.2812561490f * s3,
          -0.0405801784f * l3 + 1.1122568696f * m3 - 0.0716766787f * s3,
          -0.0763812845f * l3 - 0.4214819784f * m3 + 1.5861632204f * s3};
}

Vec3 tri2quad(float tx, float ty) {
  const float x = (1.0f - tx) * (1.0f - tx);
  const float y = ty / std::max(1.0f - tx, 1e-10f);
  return {clamp01(x), clamp01(y), 0.0f};
}
Vec3 quad2tri(float x, float y) {
  const float root = std::sqrt(x);
  return {1.0f - root, y * root, 0.0f};
}

Vec3 illuminantXy(const SpectralCore& core, const std::string& name) {
  const auto& light = core.illuminant(name);
  Vec3 xyz{};
  for (int wl = 0; wl < kWavelengthCount; ++wl)
    for (int c = 0; c < 3; ++c) xyz[c] += light[wl] * core.cmfs[static_cast<size_t>(wl) * 3 + c];
  const float sum = xyz[0] + xyz[1] + xyz[2];
  return {xyz[0] / sum, xyz[1] / sum, 0.0f};
}

Vec3 compressInputXy(const SpectralCore& core, const Vec3& xy,
                     const Vec3& whiteXy, const ParamSet& params) {
  if (!params.boolean("io.input_gamut_compress.active")) return xy;
  const Vec3 knee = params.vec3("io.input_gamut_compress.knee");
  const std::string algorithm = params.str("io.input_gamut_compress.algorithm");
  if (algorithm == "xy") {
    const float dx = xy[0] - whiteXy[0], dy = xy[1] - whiteXy[1];
    const float dist = std::hypot(dx, dy);
    if (dist < 1e-9f) return xy;
    const float safeDist = std::max(dist, 1e-12f);
    const float dirX = dx / safeDist, dirY = dy / safeDist;
    float boundary = std::numeric_limits<float>::infinity();
    const int n = static_cast<int>(core.locus.size() / 2);
    for (int i = 0; i + 1 < n; ++i) {
      const float ax = core.locus[i * 2], ay = core.locus[i * 2 + 1];
      const float bx = core.locus[(i + 1) * 2], by = core.locus[(i + 1) * 2 + 1];
      const float ex = bx - ax, ey = by - ay;
      const float denom = dirX * ey - dirY * ex;
      if (std::fabs(denom) <= 1e-12f) continue;
      const float ox = whiteXy[0] - ax, oy = whiteXy[1] - ay;
      const float t = (-ox * ey + oy * ex) / denom;
      const float s = (-ox * dirY + oy * dirX) / denom;
      if (t > 1e-9f && s >= 0.0f && s <= 1.0f) boundary = std::min(boundary, t);
    }
    const float compressed = reinhardKnee(dist / std::max(boundary, 1e-12f), knee[0], knee[1], knee[2]);
    return {whiteXy[0] + dirX * compressed * boundary,
            whiteXy[1] + dirY * compressed * boundary, 0.0f};
  }
  if (algorithm == "oklch") {
    const Vec3 xyz = xyToXyzUnitY(xy[0], xy[1]);
    const Vec3 lab = xyzToOklab(xyz);
    const float a = lab[1], b = lab[2];
    const float c = std::hypot(a, b), h = std::atan2(b, a);
    const float cmax = std::max(core.inputOklch.lookup(lab[0], h), 1e-9f);
    const float compressed = reinhardKnee(c / cmax, knee[0], knee[1], knee[2]) * cmax;
    const Vec3 rebuilt = oklabToXyz({lab[0], compressed * std::cos(h), compressed * std::sin(h)});
    const float sum = rebuilt[0] + rebuilt[1] + rebuilt[2];
    return {rebuilt[0] / std::max(sum, 1e-12f), rebuilt[1] / std::max(sum, 1e-12f), 0.0f};
  }
  throw std::invalid_argument("unknown input gamut algorithm " + algorithm);
}

void Runtime::buildFilmRawLut() {
  const int n = core->spectraSize;
  if (n < 2) throw std::runtime_error("empty Hanatos spectra");
  filmRawLut.size = n;
  filmRawLut.values.assign(static_cast<size_t>(n) * n * 3, 0.0f);
  const auto sensitivity = bandpassSensitivity(*core, film, params, linearSensitivity(film));
  {
    // Runtime Mallett matrix for the (possibly band-pass filtered) sensitivity:
    // raw = (basis*illuminant)^T S_eff @ (ProPhoto->sRGB linear), green-normalized.
    const auto& illuminant = core->illuminant(film.referenceIlluminant);
    Mat3 basis{};
    for (int outC = 0; outC < 3; ++outC)
      for (int k = 0; k < 3; ++k) {
        double s = 0.0;
        for (int wl = 0; wl < kWavelengthCount; ++wl)
          s += core->mallettBasis[static_cast<size_t>(wl) * 3 + k] * illuminant[wl] *
               sensitivity[static_cast<size_t>(wl) * 3 + outC];
        basis[outC * 3 + k] = static_cast<float>(s);
      }
    mallettRuntime = mulMat(basis, core->prophotoToSrgb);
    double green = 0.0;
    for (int wl = 0; wl < kWavelengthCount; ++wl)
      green += illuminant[wl] * 0.184 * sensitivity[static_cast<size_t>(wl) * 3 + 1];
    mallettRuntimeGreen = green != 0.0 ? static_cast<float>(green) : 1.0f;
  }
  const bool blur = params.number("settings.spectral_gaussian_blur") > 0.0;
  const std::vector<float> blurred = blur ? gaussianBlurSpectra(*core, static_cast<float>(params.number("settings.spectral_gaussian_blur"))) : std::vector<float>{};
  const float* spectra = blur ? blurred.data() : core->spectra.data();
  std::vector<float> effective = sensitivity;
  if (params.boolean("settings.apply_hanatos2025_adaptation_window")) {
    if (film.windowParams.size() != 4) throw std::runtime_error(film.stock + ": expected erf4 adaptation window");
    const auto& illuminant = core->illuminant(film.referenceIlluminant);
    const float cUv = film.windowParams[0], sigmaUv = film.windowParams[1];
    const float cIr = film.windowParams[2], sigmaIr = film.windowParams[3];
    for (int c = 0; c < 3; ++c) {
      double base = 0.0, filtered = 0.0;
      for (int wl = 0; wl < kWavelengthCount; ++wl) {
        const float wavelength = film.wavelengths[wl];
        const float uv = 0.5f * (1.0f + std::erf((wavelength - cUv) / (sigmaUv * std::sqrt(2.0f))));
        const float ir = 0.5f * (1.0f - std::erf((wavelength - cIr) / (sigmaIr * std::sqrt(2.0f))));
        const float window = uv * ir;
        const float s = sensitivity[static_cast<size_t>(wl) * 3 + c];
        base += s * illuminant[wl];
        filtered += s * illuminant[wl] * window;
        effective[static_cast<size_t>(wl) * 3 + c] = s * window;
      }
      const float norm = static_cast<float>(filtered / base);
      for (int wl = 0; wl < kWavelengthCount; ++wl) effective[static_cast<size_t>(wl) * 3 + c] /= norm;
    }
  }
  for (int x = 0; x < n; ++x) for (int y = 0; y < n; ++y) {
    const float* spectrum = spectra + (static_cast<size_t>(x) * n + y) * kWavelengthCount;
    for (int c = 0; c < 3; ++c) {
      double raw = 0.0;
      for (int wl = 0; wl < kWavelengthCount; ++wl) raw += spectrum[wl] * effective[static_cast<size_t>(wl) * 3 + c];
      filmRawLut.values[(static_cast<size_t>(x) * n + y) * 3 + c] = static_cast<float>(raw);
    }
  }
  if (params.boolean("settings.apply_hanatos2025_adaptation_surface")) {
    if (film.surfaceParams.size() != 45) throw std::runtime_error(film.stock + ": expected 3x15 poly4 surface");
    const Vec3 center = tri2quad(illuminantXy(*core, film.referenceIlluminant)[0],
                                 illuminantXy(*core, film.referenceIlluminant)[1]);
    for (int x = 0; x < n; ++x) for (int y = 0; y < n; ++y) {
      const Vec3 tc = {static_cast<float>(x) / (n - 1), static_cast<float>(y) / (n - 1), 0.0f};
      for (int c = 0; c < 3; ++c) {
        const float correction = polySurface(film.surfaceParams, c, tc, center)[0];
        filmRawLut.values[(static_cast<size_t>(x) * n + y) * 3 + c] *= std::exp2(correction);
      }
    }
  }
  if (params.boolean("io.input_gamut_compress.active")) {
    const Lut2D original = filmRawLut;
    const Vec3 white = illuminantXy(*core, film.referenceIlluminant);
    for (int x = 0; x < n; ++x) for (int y = 0; y < n; ++y) {
      const Vec3 tc = {static_cast<float>(x) / (n - 1), static_cast<float>(y) / (n - 1), 0.0f};
      const Vec3 xy = quad2tri(tc[0], tc[1]);
      const Vec3 compressed = compressInputXy(*core, xy, white, params);
      const Vec3 remapped = tri2quad(compressed[0], compressed[1]);
      const Vec3 value = original.evalBilinear(remapped[0], remapped[1]);
      for (int c = 0; c < 3; ++c) filmRawLut.values[(static_cast<size_t>(x) * n + y) * 3 + c] = value[c];
    }
  }
}

Vec3 Runtime::filmRawFromProPhoto(const Vec3& rgb) const {
  if (params.str("settings.rgb_to_raw_method") == "mallett2019") {
    Vec3 raw = matVec(mallettRuntime, rgb);
    for (float& v : raw) v = nan0(v / mallettRuntimeGreen);
    return raw;
  }
  const Vec3 xyz = matVec(film.hanatosRgbToXyz, rgb);
  const float b = nan0(xyz[0] + xyz[1] + xyz[2]);
  const float safe = std::max(b, 1e-10f);
  const Vec3 tc = tri2quad(xyz[0] / safe, xyz[1] / safe);
  Vec3 raw = filmRawLut.evalCubic(tc[0], tc[1]);
  for (float& v : raw) v *= b;
  return raw;
}

Vec3 Runtime::filmDensitySimple(const Vec3& logRaw) const {
  return film.densityAt(logRaw, static_cast<float>(params.number("film_render.density_curve_gamma")), &normalizedFilmCurves);
}

Vec3 Runtime::filmDensitySimpleRaw(const Vec3& logRaw) const {
  // Reference _simple_rgb_to_density_spectral uses the raw profile curves
  // (not the min-subtracted develop curves) for print balancing.
  return film.densityAt(logRaw, static_cast<float>(params.number("film_render.density_curve_gamma")), nullptr);
}

std::vector<float> Runtime::densitySpectralMidgray(float ev) const {
  const float grey = 0.184f * std::exp2(ev);
  const Vec3 raw = filmRawFromProPhoto({grey, grey, grey});
  Vec3 logRaw;
  for (int c = 0; c < 3; ++c) logRaw[c] = std::log10(std::max(raw[c], 0.0f) + 1e-10f);
  const Vec3 density = filmDensitySimpleRaw(logRaw);
  return spectralDensity(film, permutation(params, "film_channel_swap"), density);
}

std::vector<float> Runtime::enlargerFilteredIlluminant() const {
  return filteredLight(*core, film, paper, params, false);
}
std::vector<float> Runtime::preflashFilteredIlluminant() const {
  return filteredLight(*core, film, paper, params, true);
}

float Runtime::printExposureFactor() const {
  const auto sensitivity = linearSensitivity(paper);
  const auto light = enlargerFilteredIlluminant();
  const bool compensate = params.boolean("enlarger.print_exposure_compensation");
  const float ev = static_cast<float>(params.number("camera.exposure_compensation_ev"));
  auto rawMid = [&](const std::vector<float>& density) {
    Vec3 raw{};
    for (int c = 0; c < 3; ++c)
      for (int wl = 0; wl < kWavelengthCount; ++wl)
        raw[c] += light[wl] * transmittance(density[wl]) * sensitivity[static_cast<size_t>(wl) * 3 + c];
    float geo = 0.0f;
    for (float v : raw) geo += std::log(std::max(v, 1e-10f));
    return 1.0f / std::exp(geo / 3.0f);
  };
  const float factor = rawMid(densitySpectralMidgray(0.0f));
  if (!compensate) return factor;  // normalize_print_exposure=true in the reference GUI
  return rawMid(densitySpectralMidgray(ev));
}

Vec3 Runtime::rawPreflash() const {
  const float amount = static_cast<float>(params.number("enlarger.preflash_exposure"));
  if (amount <= 0.0f) return {};
  const auto sensitivity = linearSensitivity(paper);
  const auto light = preflashFilteredIlluminant();
  Vec3 out{};
  for (int c = 0; c < 3; ++c) {
    for (int wl = 0; wl < kWavelengthCount; ++wl)
      out[c] += light[wl] * transmittance(film.baseDensity[wl]) * sensitivity[static_cast<size_t>(wl) * 3 + c];
    out[c] *= amount;
  }
  return out;
}

void Runtime::buildEnlargerLut() {
  const auto sensitivity = linearSensitivity(paper);
  const auto light = enlargerFilteredIlluminant();
  const Vec3 preflash = rawPreflash();
  const float factor = printExposureFactor();
  const auto swap = permutation(params, "film_channel_swap");
  const Vec3 dmin = {-params.vec3("film_render.grain.density_min")[0], -params.vec3("film_render.grain.density_min")[1], -params.vec3("film_render.grain.density_min")[2]};
  const Vec3 dmax = film.densityCurveMax();
  auto direct = [&](const Vec3& cmy) {
    const auto density = spectralDensity(film, swap, cmy);
    Vec3 logRaw;
    for (int c = 0; c < 3; ++c) {
      double raw = 0.0;
      for (int wl = 0; wl < kWavelengthCount; ++wl)
        raw += light[wl] * transmittance(density[wl]) * sensitivity[static_cast<size_t>(wl) * 3 + c];
      raw = raw * factor + preflash[c];
      logRaw[c] = std::log10(std::max(static_cast<float>(raw), 0.0f) + 1e-10f);
    }
    return logRaw;
  };
  logRawPrintBlack = direct(dmin);
  logRawPrintWhite = direct(dmax);
  const int n = lutResolution;
  enlargerLut.size = n;
  enlargerLut.xmin = dmin;
  enlargerLut.xmax = dmax;
  enlargerLut.values.resize(static_cast<size_t>(n) * n * n * 3);
  for (int i = 0; i < n; ++i) for (int j = 0; j < n; ++j) for (int k = 0; k < n; ++k) {
    const Vec3 cmy = {dmin[0] + (dmax[0] - dmin[0]) * i / (n - 1),
                      dmin[1] + (dmax[1] - dmin[1]) * j / (n - 1),
                      dmin[2] + (dmax[2] - dmin[2]) * k / (n - 1)};
    const Vec3 value = direct(cmy);
    const size_t o = (static_cast<size_t>(i) * n * n + static_cast<size_t>(j) * n + k) * 3;
    for (int c = 0; c < 3; ++c) enlargerLut.values[o + c] = value[c];
  }
  enlargerLut.prepare();
}

Vec3 Runtime::printLogRawFromFilmCmy(const Vec3& cmy) const {
  return enlargerLut.eval(cmy[0], cmy[1], cmy[2]);
}

void Runtime::buildScannerLut() {
  const bool scanFilm = params.boolean("io.scan_film");
  const SpectralProfile& source = scanFilm ? film : paper;
  const auto swap = permutation(params, scanFilm ? "film_channel_swap" : "print_channel_swap");
  const auto& light = core->illuminant(source.viewingIlluminant);
  double normalization = 0.0;
  for (int wl = 0; wl < kWavelengthCount; ++wl) normalization += light[wl] * core->cmfs[static_cast<size_t>(wl) * 3 + 1];
  for (int c = 0; c < 3; ++c) {
    double s = 0.0;
    for (int wl = 0; wl < kWavelengthCount; ++wl) s += light[wl] * core->cmfs[static_cast<size_t>(wl) * 3 + c];
    scanIlluminantXyzCache[c] = static_cast<float>(s / normalization);
  }
  const Vec3 dmin = scanFilm ? Vec3{-params.vec3("film_render.grain.density_min")[0], -params.vec3("film_render.grain.density_min")[1], -params.vec3("film_render.grain.density_min")[2]}
                             : source.densityCurveMin();
  const Vec3 dmax = source.densityCurveMax();
  const int n = lutResolution;
  scannerLut.size = n;
  scannerLut.xmin = dmin;
  scannerLut.xmax = dmax;
  scannerLut.values.resize(static_cast<size_t>(n) * n * n * 3);
  for (int i = 0; i < n; ++i) for (int j = 0; j < n; ++j) for (int k = 0; k < n; ++k) {
    const Vec3 cmy = {dmin[0] + (dmax[0] - dmin[0]) * i / (n - 1),
                      dmin[1] + (dmax[1] - dmin[1]) * j / (n - 1),
                      dmin[2] + (dmax[2] - dmin[2]) * k / (n - 1)};
    const auto density = spectralDensity(source, swap, cmy);
    Vec3 value{};
    for (int c = 0; c < 3; ++c) {
      double xyz = 0.0;
      for (int wl = 0; wl < kWavelengthCount; ++wl)
        xyz += light[wl] * transmittance(density[wl]) * core->cmfs[static_cast<size_t>(wl) * 3 + c];
      value[c] = std::log10(std::max(static_cast<float>(xyz / normalization), 0.0f) + 1e-10f);
    }
    const size_t o = (static_cast<size_t>(i) * n * n + static_cast<size_t>(j) * n + k) * 3;
    for (int c = 0; c < 3; ++c) scannerLut.values[o + c] = value[c];
  }
  scannerLut.prepare();
}

Vec3 Runtime::scanLogXyzFromCmy(const Vec3& cmy) const {
  return scannerLut.eval(cmy[0], cmy[1], cmy[2]);
}

namespace {
float srgbDecodeLevel(float v) {
  const float c = std::max(v, 0.0f);
  return c <= 0.04045f ? c / 12.92f : std::pow((c + 0.055f) / 1.055f, 2.4f);
}
float interpGeneric(float x, const std::vector<float>& xs, const std::vector<float>& ys) {
  const int n = static_cast<int>(xs.size());
  if (n == 0 || ys.size() != static_cast<size_t>(n)) return 0.0f;
  if (n == 1) return ys[0];
  for (int i = 0; i + 1 < n; ++i) {
    const float x0 = xs[i], x1 = xs[i + 1];
    if ((x >= std::min(x0, x1) && x <= std::max(x0, x1))) {
      const float t = x1 != x0 ? (x - x0) / (x1 - x0) : 0.0f;
      return ys[i] + t * (ys[i + 1] - ys[i]);
    }
  }
  const float xf = xs.front(), xl = xs.back();
  const bool frontSide = xf <= xl ? x <= xf : x >= xf;
  return frontSide ? ys.front() : ys.back();
}
void curveAverage(const SpectralProfile& p, std::vector<float>& avg, std::vector<float>& logE) {
  avg.clear(); logE.clear();
  const int n = p.curvePoints();
  for (int i = 0; i < n; ++i) {
    double s = 0.0;
    int cnt = 0;
    for (int c = 0; c < 3; ++c) {
      const float v = p.densityCurves[static_cast<size_t>(i) * 3 + c];
      if (std::isfinite(v)) { s += v; ++cnt; }
    }
    if (cnt > 0 && std::isfinite(p.logExposure[i])) {
      avg.push_back(static_cast<float>(s / cnt));
      logE.push_back(p.logExposure[i]);
    }
  }
}
float baseDensityMean(const SpectralProfile& p) {
  double s = 0.0;
  int cnt = 0;
  for (float v : p.baseDensity) if (std::isfinite(v)) { s += v; ++cnt; }
  return cnt ? static_cast<float>(s / cnt) : 0.0f;
}
}  // namespace

void Runtime::computeBwReferences() {
  filmingBwFactorValue = 1.0f;
  printingBwFactorValue = 1.0f;
  bwActive = false;
  bwM = 1.0f; bwQ = 0.0f; bwMidgrayCorrected = 0.184f;
  const bool blackCorr = params.boolean("scanner.black_correction");
  const bool whiteCorr = params.boolean("scanner.white_correction");
  if (!blackCorr && !whiteCorr) return;
  const bool scanFilm = params.boolean("io.scan_film");
  bool haveRefs = false;
  if (scanFilm && film.type == "positive") {
    const Vec3 black = scanLogXyzFromCmy(film.densityCurveMax());
    const Vec3 white = scanLogXyzFromCmy({0.0f, 0.0f, 0.0f});
    bwYBlack = std::pow(10.0f, black[1]);
    bwYWhite = std::pow(10.0f, white[1]);
    haveRefs = true;
  } else if (!scanFilm && paper.type == "negative") {
    const Vec3 cmyBlack = paper.densityAt(logRawPrintBlack, 1.0f, nullptr);
    const Vec3 cmyWhite = paper.densityAt(logRawPrintWhite, 1.0f, nullptr);
    bwYBlack = std::pow(10.0f, scanLogXyzFromCmy(cmyBlack)[1]);
    bwYWhite = std::pow(10.0f, scanLogXyzFromCmy(cmyWhite)[1]);
    haveRefs = true;
  }
  if (!haveRefs) return;
  float whiteLevel = srgbDecodeLevel(static_cast<float>(params.number("scanner.white_level")));
  float blackLevel = srgbDecodeLevel(static_cast<float>(params.number("scanner.black_level")));
  if (blackCorr && !whiteCorr) whiteLevel = bwYWhite;
  if (whiteCorr && !blackCorr) blackLevel = bwYBlack;
  bwM = (whiteLevel - blackLevel) / (bwYWhite - bwYBlack + 1e-10f);
  bwQ = blackLevel - bwM * bwYBlack;
  bwActive = bwM != 0.0f;
  if (bwActive) bwMidgrayCorrected = (0.184f - bwQ) / bwM;
  const float densityMidgray = -std::log10(0.184f);
  if (bwMidgrayCorrected > 0.0f && bwActive) {
    const float densityCorrected = -std::log10(bwMidgrayCorrected);
    if (film.type == "positive" && scanFilm) {
      std::vector<float> avg, logE;
      curveAverage(film, avg, logE);
      std::vector<float> negAvg(avg.size());
      for (size_t i = 0; i < avg.size(); ++i) negAvg[i] = -avg[i];
      const float baseMean = baseDensityMean(film);
      const float logCorr = -interpGeneric(-(densityCorrected - baseMean), negAvg, logE);
      const float logMid = -interpGeneric(-(densityMidgray - baseMean), negAvg, logE);
      const float exposureCorrection = std::pow(10.0f, logCorr - logMid);
      if (exposureCorrection > 0.0f && std::isfinite(exposureCorrection)) filmingBwFactorValue = 1.0f / exposureCorrection;
    }
    if (!scanFilm && paper.type == "negative") {
      std::vector<float> avg, logE;
      curveAverage(paper, avg, logE);
      const float baseMean = baseDensityMean(paper);
      const float logCorr = interpGeneric(densityCorrected - baseMean, avg, logE);
      const float logMid = interpGeneric(densityMidgray - baseMean, avg, logE);
      const float factor = std::pow(10.0f, logCorr - logMid);
      if (std::isfinite(factor)) printingBwFactorValue = factor;
    }
  }
}

Vec3 Runtime::applyScannerBwXyz(const Vec3& xyz) const {
  if (!bwActive) return xyz;
  const float y = xyz[1];
  const float corrected = std::max(0.0f, std::min(1.0f, bwM * y + bwQ));
  const float scale = corrected / (y + 1e-10f);
  return {xyz[0] * scale, xyz[1] * scale, xyz[2] * scale};
}

void Runtime::buildPrintCurves() {
  const int n = static_cast<int>(paper.logExposureF.size());
  morphedPrintCurves.resize(static_cast<size_t>(n) * 3);
  const bool active = params.boolean("print_render.density_curves_morph.active");
  const float globalGamma = static_cast<float>(params.number("print_render.density_curves_morph.gamma_factor"));
  const float fastGamma = static_cast<float>(params.number("print_render.density_curves_morph.gamma_factor_fast"));
  const float slowGamma = static_cast<float>(params.number("print_render.density_curves_morph.gamma_factor_slow"));
  const float exhaustion = static_cast<float>(params.number("print_render.density_curves_morph.developer_exhaustion"));
  if (active && (globalGamma <= 0.0f || fastGamma <= 0.0f || slowGamma <= 0.0f || exhaustion < 0.0f || exhaustion > 1.0f))
    throw std::invalid_argument("invalid print morph gamma/developer exhaustion");
  for (int c = 0; c < 3; ++c) {
    std::vector<float> centers(paper.modelLayers), amps(paper.modelLayers), sigmas(paper.modelLayers);
    for (int s = 0; s < paper.modelLayers; ++s) {
      const size_t o = static_cast<size_t>(c) * paper.modelLayers + s;
      centers[s] = paper.centers[o]; amps[s] = paper.amplitudes[o]; sigmas[s] = paper.sigmas[o];
    }
    float gumbelMix = 0.0f;
    if (active) {
      std::array<int, 3> order = {0, 1, 2};
      std::sort(order.begin(), order.end(), [&](int a, int b) { return centers[a] < centers[b]; });
      const float channelGamma = static_cast<float>(params.number(c == 0 ? "print_render.density_curves_morph.gamma_factor_red" :
                                                               c == 1 ? "print_render.density_curves_morph.gamma_factor_green" :
                                                                        "print_render.density_curves_morph.gamma_factor_blue"));
      const float gf = globalGamma * channelGamma * fastGamma;
      const float gs = globalGamma * channelGamma * slowGamma;
      if (gf <= 0.0f || gs <= 0.0f) throw std::invalid_argument("non-positive effective print gamma");
      for (int band = 0; band < 3; ++band) {
        const int index = order[band];
        const float g = band == 0 ? gf : gs;
        sigmas[index] = std::max(sigmas[index] / g, 0.05f);
        centers[index] /= g;
      }
      gumbelMix = exhaustion;
      const float offset = exhaustionOffset(centers, amps, sigmas, paper.type, gumbelMix);
      for (float& center : centers) center += offset;
    }
    for (int i = 0; i < n; ++i)
      morphedPrintCurves[static_cast<size_t>(i) * 3 + c] = evalDensityChannel(paper.logExposureF[i], centers, amps, sigmas, paper.type, gumbelMix);
  }
}

Vec3 Runtime::printCmyFromLogRaw(const Vec3& logRaw) const {
  return paper.densityAt(logRaw, 1.0f, &morphedPrintCurves);
}

const OutputMatrices& Runtime::outputMatrices(const std::string& space) const {
  const auto& list = params.boolean("io.scan_film") ? film.outputMatrices : paper.outputMatrices;
  for (const auto& m : list) if (m.space == space) return m;
  throw std::out_of_range("unsupported output color space " + space);
}

Vec3 Runtime::outputRgbFromScanXyz(const Vec3& xyz) const {
  return matVec(outputMatrices(params.str("io.output_color_space")).scanXyzToRgb, xyz);
}

Vec3 Runtime::outputCctfEncode(const Vec3& rgb) const {
  const std::string space = params.str("io.output_color_space");
  Vec3 out = rgb;
  for (float& v : out) {
    const float a = std::fabs(v);
    float e;
    if (space == "sRGB" || space == "Display P3") {
      e = a <= 0.0031308f ? 12.92f * a : 1.055f * std::pow(a, 1.0f / 2.4f) - 0.055f;
    } else if (space == "DCI-P3") {
      e = std::pow(a, 1.0f / 2.6f);
    } else if (space == "Adobe RGB (1998)") {
      e = std::pow(a, 1.0f / 2.19921875f);
    } else if (space == "ITU-R BT.2020") {
      e = a < 0.018053968510807f ? 4.5f * a : 1.09929682680944f * std::pow(a, 0.45f) - 0.09929682680944f;
    } else if (space == "ProPhoto RGB") {
      e = a < 0.03125f ? 16.0f * a : std::pow(a, 1.0f / 1.8f);
    } else if (space == "ACES2065-1") {
      e = a;
    } else {
      throw std::invalid_argument("unsupported output color space " + space);
    }
    v = std::signbit(v) ? -e : e;
  }
  return out;
}

bool Runtime::init(const SpectralCore& c, SpectralProfile f, SpectralProfile p,
                   const ParamSet& ps, std::string& error) {
  try {
    core = &c;
    film = std::move(f);
    paper = std::move(p);
    params = ps;
    if (film.stock.empty() || paper.stock.empty()) throw std::invalid_argument("empty film/paper profile");
    if (film.logSensitivity.size() != kWavelengthCount * 3 || paper.logSensitivity.size() != kWavelengthCount * 3)
      throw std::invalid_argument("bad spectral profile dimensions");
    if (params.str("enlarger.illuminant") != "TH-KG3") throw std::invalid_argument("reference GUI print illuminant is TH-KG3");
    if (params.str("io.input_color_space") != "ProPhoto RGB" || params.boolean("io.input_cctf_decoding"))
      throw std::invalid_argument("camera RAW input is fixed to linear ProPhoto RGB");
    if (params.has("settings.use_enlarger_lut") && !params.boolean("settings.use_enlarger_lut"))
      throw std::invalid_argument("settings.use_enlarger_lut=false is not used by the reference GUI runtime");
    if (params.has("settings.use_scanner_lut") && !params.boolean("settings.use_scanner_lut"))
      throw std::invalid_argument("settings.use_scanner_lut=false is not used by the reference GUI runtime");
    if (params.has("settings.lut_resolution")) {
      lutResolution = params.integer("settings.lut_resolution");
      if (lutResolution < 2 || lutResolution > 65) throw std::invalid_argument("settings.lut_resolution out of range");
    }
    if (params.has("film_render.grain.n_sub_layers") && params.integer("film_render.grain.n_sub_layers") != 1)
      throw std::invalid_argument("film_render.grain.n_sub_layers != 1 is not exposed by the reference GUI");
    // Reference digest_params preview/lut/debug mutations (params_builder.py),
    // applied to this runtime's private copy exactly as the GUI pipeline does.
    {
      auto set = [&](const char* key, const char* value) { params.values[key] = value; };
      const bool preview = params.has("settings.preview_mode") && params.boolean("settings.preview_mode");
      const bool lutMode = params.has("debug.lut_mode") && params.boolean("debug.lut_mode");
      bool deactivateSpatial = params.has("debug.deactivate_spatial_effects") &&
                               params.boolean("debug.deactivate_spatial_effects");
      bool deactivateStochastic = params.has("debug.deactivate_stochastic_effects") &&
                                  params.boolean("debug.deactivate_stochastic_effects");
      if (preview) {
        set("enlarger.lens_blur", "0");
        set("film_render.dir_couplers.diffusion_size_um", "0");
        set("film_render.grain.active", "0");
        set("film_render.grain.particle_area_um2", "0");
        set("film_render.grain.blur", "0");
        set("print_render.glare.blur", "0");
        set("camera.lens_blur_um", "0");
        set("scanner.lens_blur", "0");
        set("scanner.unsharp_mask", "0,0");
      }
      if (lutMode) {
        deactivateSpatial = true;
        deactivateStochastic = true;
        set("camera.auto_exposure", "0");
        set("camera.exposure_compensation_ev", "0");
        set("enlarger.print_exposure_compensation", "0");
        set("enlarger.print_exposure", "1");
        set("film_render.halation.boost_ev", "0");
        set("scanner.white_correction", "0");
        set("scanner.black_correction", "0");
        set("scanner.unsharp_mask", "0,0");
      }
      if (deactivateSpatial) {
        set("film_render.halation.active", "0");
        set("film_render.halation.scatter_core_um", "0,0,0");
        set("film_render.halation.scatter_tail_um", "0,0,0");
        set("film_render.halation.halation_first_sigma_um", "0,0,0");
        set("film_render.dir_couplers.diffusion_size_um", "0");
        set("film_render.grain.blur", "0");
        set("film_render.grain.blur_dye_clouds_um", "0");
        set("print_render.glare.blur", "0");
        set("camera.lens_blur_um", "0");
        set("enlarger.lens_blur", "0");
        set("camera.diffusion_filter.active", "0");
        set("enlarger.diffusion_filter.active", "0");
        set("scanner.lens_blur", "0");
        set("scanner.unsharp_mask", "0,0");
      }
      if (deactivateStochastic) {
        set("film_render.grain.active", "0");
        set("print_render.glare.active", "0");
      }
    }
    const std::string method = params.str("settings.rgb_to_raw_method");
    if (method != "hanatos2025" && method != "mallett2019") throw std::invalid_argument("unknown rgb_to_raw method " + method);
    const std::string outSpace = params.str("io.output_color_space");
    (void)outputMatrices(outSpace);
    prepareOutputGamut();
    for (const auto& key : {"film_channel_swap", "print_channel_swap"}) (void)permutation(params, key);
    for (const auto& key : {"camera.diffusion_filter.filter_family", "enlarger.diffusion_filter.filter_family"}) {
      const std::string family = params.str(key);
      if (family != "glimmerglass" && family != "black_pro_mist" && family != "pro_mist" && family != "cinebloom")
        throw std::invalid_argument("unknown diffusion family " + family);
    }
    normalizedFilmCurves = film.densityCurvesF;
    const Vec3 min = film.densityCurveMin();
    for (size_t i = 0; i < normalizedFilmCurves.size(); ++i) normalizedFilmCurves[i] -= min[i % 3];
    buildFilmRawLut();
    buildEnlargerLut();
    buildScannerLut();
    buildPrintCurves();
    computeBwReferences();
    return true;
  } catch (const std::exception& e) {
    error = e.what();
    return false;
  }
}

}  // namespace fc::spektra
