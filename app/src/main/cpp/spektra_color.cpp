#include "spektra.h"

#include <algorithm>
#include <cmath>
#include <stdexcept>

namespace fc::spektra {
namespace {

constexpr float kPi = 3.14159265358979323846f;

constexpr Mat3 kCat16 = {0.401288f, 0.650173f, -0.051461f,
                         -0.250268f, 1.204414f, 0.045854f,
                         -0.002079f, 0.048952f, 0.918707f};
constexpr Mat3 kJzXyzToLms = {0.41478972f, 0.579999f, 0.0146480f,
                              -0.2015100f, 1.120649f, 0.0531008f,
                              -0.0166008f, 0.264800f, 0.6684799f};
constexpr Mat3 kJzLmsPToIab = {0.5f, 0.5f, 0.0f,
                               3.524000f, -4.066708f, 0.542708f,
                               0.199076f, 1.096799f, -1.295875f};

Mat3 inverse3(const Mat3& m) {
  float a[3][6];
  for (int r = 0; r < 3; ++r) {
    for (int c = 0; c < 3; ++c) a[r][c] = m[r * 3 + c];
    for (int c = 0; c < 3; ++c) a[r][3 + c] = r == c ? 1.0f : 0.0f;
  }
  for (int col = 0; col < 3; ++col) {
    int pivot = col;
    for (int r = col + 1; r < 3; ++r)
      if (std::fabs(a[r][col]) > std::fabs(a[pivot][col])) pivot = r;
    if (std::fabs(a[pivot][col]) < 1e-20f) throw std::runtime_error("singular 3x3 matrix");
    if (pivot != col) for (int c = 0; c < 6; ++c) std::swap(a[pivot][c], a[col][c]);
    const float d = a[col][col];
    for (int c = 0; c < 6; ++c) a[col][c] /= d;
    for (int r = 0; r < 3; ++r) if (r != col) {
      const float f = a[r][col];
      for (int c = 0; c < 6; ++c) a[r][c] -= f * a[col][c];
    }
  }
  Mat3 out{};
  for (int r = 0; r < 3; ++r) for (int c = 0; c < 3; ++c) out[r * 3 + c] = a[r][3 + c];
  return out;
}

const Mat3 kCat16Inverse = inverse3(kCat16);
const Mat3 kJzLmsToXyz = inverse3(kJzXyzToLms);
const Mat3 kJzIabToLmsP = inverse3(kJzLmsPToIab);

float signedPow(float v, float p) {
  return v == 0.0f ? 0.0f : std::copysign(std::pow(std::fabs(v), p), v);
}
float pqInverse(float c) {
  constexpr float m1 = 2610.0f / 16384.0f;
  constexpr float m2 = 1.7f * 2523.0f / 32.0f;
  constexpr float c1 = 3424.0f / 4096.0f;
  constexpr float c2 = 2413.0f / 4096.0f * 32.0f;
  constexpr float c3 = 2392.0f / 4096.0f * 32.0f;
  const float y = signedPow(c / 10000.0f, m1);
  return signedPow((c1 + c2 * y) / (c3 * y + 1.0f), m2);
}
float pqForward(float n) {
  constexpr float m1 = 2610.0f / 16384.0f;
  constexpr float m2 = 1.7f * 2523.0f / 32.0f;
  constexpr float c1 = 3424.0f / 4096.0f;
  constexpr float c2 = 2413.0f / 4096.0f * 32.0f;
  constexpr float c3 = 2392.0f / 4096.0f * 32.0f;
  const float v = signedPow(n, 1.0f / m2);
  const float num = std::max(0.0f, v - c1);
  return 10000.0f * signedPow(num / (c2 - c3 * v), 1.0f / m1);
}
Vec3 xyzToJzazbz(const Vec3& xyz) {
  const float xp = 1.15f * xyz[0] - 0.15f * xyz[2];
  const float yp = 0.66f * xyz[1] + 0.34f * xyz[0];
  const Vec3 lms = matVec(kJzXyzToLms, {xp, yp, xyz[2]});
  const Vec3 encoded = {pqInverse(lms[0]), pqInverse(lms[1]), pqInverse(lms[2])};
  const Vec3 iab = matVec(kJzLmsPToIab, encoded);
  constexpr float d = -0.56f;
  constexpr float d0 = 1.6295499532821566e-11f;
  const float jz = (1.0f + d) * iab[0] / (1.0f + d * iab[0]) - d0;
  return {jz, iab[1], iab[2]};
}
Vec3 jzazbzToXyz(const Vec3& jab) {
  constexpr float d = -0.56f;
  constexpr float d0 = 1.6295499532821566e-11f;
  const float iz = (jab[0] + d0) / (1.0f + d - d * (jab[0] + d0));
  const Vec3 encoded = matVec(kJzIabToLmsP, {iz, jab[1], jab[2]});
  const Vec3 lms = {pqForward(encoded[0]), pqForward(encoded[1]), pqForward(encoded[2])};
  const Vec3 p = matVec(kJzLmsToXyz, lms);
  const float x = (p[0] + 0.15f * p[2]) / 1.15f;
  const float y = (p[1] - 0.34f * x) / 0.66f;
  return {x, y, p[2]};
}
float compressLightness(float lightness, float threshold, float limit, float power, float white) {
  return reinhardKnee(lightness / white, threshold, limit, power) * white;
}
float oklabLr(float l) {
  constexpr float k1 = 0.206f, k2 = 0.03f, k3 = (1.0f + k1) / (1.0f + k2);
  const float t = k3 * l - k1;
  return 0.5f * (t + std::sqrt(t * t + 4.0f * k2 * k3 * l));
}
float opponentInverseA(float n, float p5, float p3, float sinCos) {
  return n / (p5 + (2.0f + p3) * (220.0f / 1403.0f) - ((27.0f / 1403.0f) - p3 * (6300.0f / 1403.0f)) * sinCos);
}
float opponentInverseB(float n, float p4, float p3, float cosSin) {
  return n / (p4 + (2.0f + p3) * (220.0f / 1403.0f) * cosSin - (27.0f / 1403.0f) + p3 * (6300.0f / 1403.0f));
}

}  // namespace

class Cam16Ucs {
 public:
  explicit Cam16Ucs(const Vec3& white) : white_(white), invCat_(inverse3(kCat16)) {
    rgbW_ = matVec(kCat16, white_);
    const float la = 64.0f;
    const float yb = 20.0f;
    const float yw = white_[1];
    d_ = std::max(0.0f, std::min(1.0f, 1.0f - (1.0f / 3.6f) * std::exp((-la - 42.0f) / 92.0f)));
    n_ = yb / yw;
    const float k = 1.0f / (5.0f * la + 1.0f);
    const float k4 = k * k * k * k;
    fl_ = 0.2f * k4 * (5.0f * la) + 0.1f * (1.0f - k4) * (1.0f - k4) * std::pow(5.0f * la, 1.0f / 3.0f);
    nbb_ = ncb_ = 0.725f * std::pow(1.0f / n_, 0.2f);
    z_ = 1.48f + std::sqrt(n_);
    for (int c = 0; c < 3; ++c) dRgb_[c] = d_ * yw / rgbW_[c] + 1.0f - d_;
    const Vec3 rgbAw = compress({dRgb_[0] * rgbW_[0], dRgb_[1] * rgbW_[1], dRgb_[2] * rgbW_[2]});
    aw_ = (2.0f * rgbAw[0] + rgbAw[1] + rgbAw[2] / 20.0f - 0.305f) * nbb_;
    whiteJp_ = forward(white_)[0];
  }

  Vec3 forward(const Vec3& xyz) const {
    const Vec3 rgb = matVec(kCat16, xyz);
    const Vec3 a = compress({dRgb_[0] * rgb[0], dRgb_[1] * rgb[1], dRgb_[2] * rgb[2]});
    const float oa = a[0] - 12.0f * a[1] / 11.0f + a[2] / 11.0f;
    const float ob = (a[0] + a[1] - 2.0f * a[2]) / 9.0f;
    float h = std::atan2(ob, oa) * 180.0f / static_cast<float>(kPi);
    if (h < 0.0f) h += 360.0f;
    const float et = 0.25f * (std::cos(2.0f + h * static_cast<float>(kPi) / 180.0f) + 3.8f);
    const float achromatic = (2.0f * a[0] + a[1] + a[2] / 20.0f - 0.305f) * nbb_;
    const float j = 100.0f * std::pow(achromatic / aw_, 0.69f * z_);
    const float t = (50000.0f / 13.0f) * ncb_ * (et * std::hypot(oa, ob) /
                    (a[0] + a[1] + 21.0f * a[2] / 20.0f));
    const float c = std::pow(t, 0.9f) * std::sqrt(j / 100.0f) * std::pow(1.64f - std::pow(0.29f, n_), 0.73f);
    const float m = c * std::pow(fl_, 0.25f);
    constexpr float c1 = 0.007f, c2 = 0.0228f;
    const float jp = (1.0f + 100.0f * c1) * j / (1.0f + c1 * j);
    const float mp = std::log1p(c2 * m) / c2;
    const float hr = h * static_cast<float>(kPi) / 180.0f;
    return {jp, mp * std::cos(hr), mp * std::sin(hr)};
  }

  Vec3 inverse(const Vec3& jab) const {
    constexpr float c1 = 0.007f, c2 = 0.0228f;
    const float j = -jab[0] / (c1 * jab[0] - 1.0f - 100.0f * c1);
    const float mp = std::hypot(jab[1], jab[2]);
    float h = std::atan2(jab[2], jab[1]) * 180.0f / static_cast<float>(kPi);
    if (h < 0.0f) h += 360.0f;
    const float m = std::expm1(mp * c2) / c2;
    const float c = m / std::pow(fl_, 0.25f);
    const float t = std::pow(c / (std::sqrt(std::max(j, 1e-12f) / 100.0f) * std::pow(1.64f - std::pow(0.29f, n_), 0.73f)), 1.0f / 0.9f);
    const float et = 0.25f * (std::cos(2.0f + h * static_cast<float>(kPi) / 180.0f) + 3.8f);
    const float achromatic = aw_ * std::pow(j / 100.0f, 1.0f / (0.69f * z_));
    const float p1 = (50000.0f / 13.0f) * ncb_ * et / t;
    const float p2 = achromatic / nbb_ + 0.305f;
    constexpr float p3 = 21.0f / 20.0f;
    const float n = p2 * (2.0f + p3) * (460.0f / 1403.0f);
    const float hr = h * static_cast<float>(kPi) / 180.0f;
    const float sh = std::sin(hr), ch = std::cos(hr);
    float a = 0.0f, b = 0.0f;
    if (t != 0.0f) {
      if (std::fabs(sh) >= std::fabs(ch)) {
        b = opponentInverseB(n, p1 / sh, p3, ch / sh);
        a = b * ch / sh;
      } else {
        a = opponentInverseA(n, p1 / ch, p3, sh / ch);
        b = a * sh / ch;
      }
    }
    const Vec3 rgbA = {(460.0f * p2 + 451.0f * a + 288.0f * b) / 1403.0f,
                       (460.0f * p2 - 891.0f * a - 261.0f * b) / 1403.0f,
                       (460.0f * p2 - 220.0f * a - 6300.0f * b) / 1403.0f};
    const Vec3 rgbC = {decompress(rgbA[0]), decompress(rgbA[1]), decompress(rgbA[2])};
    return matVec(invCat_, {rgbC[0] / dRgb_[0], rgbC[1] / dRgb_[1], rgbC[2] / dRgb_[2]});
  }

  float whiteJp() const { return whiteJp_; }

 private:
  Vec3 compress(const Vec3& rgb) const {
    Vec3 out;
    for (int c = 0; c < 3; ++c) {
      const float x = std::pow(fl_ * std::fabs(rgb[c]) / 100.0f, 0.42f);
      out[c] = 400.0f * std::copysign(x, rgb[c]) / (27.13f + x) + 0.1f;
    }
    return out;
  }
  float decompress(float v) const {
    const float x = std::pow(27.13f * std::fabs(v - 0.1f) / (400.0f - std::fabs(v - 0.1f)), 1.0f / 0.42f);
    return std::copysign(100.0f * x / fl_, v - 0.1f);
  }

  Vec3 white_{}, rgbW_{}, dRgb_{};
  Mat3 invCat_{};
  float d_ = 0.0f, n_ = 0.0f, fl_ = 1.0f, nbb_ = 1.0f, ncb_ = 1.0f, z_ = 1.0f, aw_ = 1.0f;
  float whiteJp_ = 0.0f;
};

void Runtime::prepareOutputGamut() {
  const std::string space = params.str("io.output_color_space");
  const auto& matrices = outputMatrices(space);
  const Vec3 white = matVec(matrices.gamutRgbToXyz, {1.0f, 1.0f, 1.0f});
  cam16 = std::make_shared<Cam16Ucs>(white);
  jzWhite = xyzToJzazbz({white[0] * 100.0f, white[1] * 100.0f, white[2] * 100.0f})[0];
}

Vec3 Runtime::outputGamutCompress(const Vec3& rgb) const {
  const std::string algorithm = params.str("io.output_gamut_compress.algorithm");
  if (algorithm == "off") return rgb;
  const Vec3 knee = params.vec3("io.output_gamut_compress.knee");
  if (algorithm == "aces_rgc") {
    const float ach = std::max({rgb[0], rgb[1], rgb[2]});
    if (ach <= 1e-12f) return rgb;
    Vec3 out;
    for (int c = 0; c < 3; ++c) {
      const float d = (ach - rgb[c]) / ach;
      out[c] = ach * (1.0f - reinhardKnee(d, knee[0], knee[1], knee[2]));
    }
    return out;
  }
  const std::string space = params.str("io.output_color_space");
  const auto& matrices = outputMatrices(space);
  const Vec3 xyz = matVec(matrices.gamutRgbToXyz, rgb);
  // Reference schema default: lightness_compression=(0.7, 1.0, 2.2).
  const Vec3 lc = params.has("io.output_gamut_compress.lightness_compression")
      ? params.vec3("io.output_gamut_compress.lightness_compression")
      : Vec3{0.7f, 1.0f, 2.2f};
  const float lt = lc[0], ll = lc[1], lp = lc[2];
  if (algorithm == "oklch" || algorithm == "oklrab") {
    const Vec3 lab = xyzToOklab(xyz);
    const float lightness = compressLightness(lab[0], lt, ll, lp, 1.0f);
    const float a = lab[1], b = lab[2];
    const float chroma = std::hypot(a, b), hue = std::atan2(b, a);
    const float lookupL = algorithm == "oklrab" ? oklabLr(lightness) : lightness;
    const auto& table = core->outputCMax(space, algorithm);
    const float cmax = std::max(table.lookup(lookupL, hue), 1e-9f);
    const float compressed = reinhardKnee(chroma / cmax, knee[0], knee[1], knee[2]) * cmax;
    const Vec3 rebuilt = oklabToXyz({lightness, compressed * std::cos(hue), compressed * std::sin(hue)});
    return matVec(matrices.gamutXyzToRgb, rebuilt);
  }
  if (algorithm == "jzazbz") {
    const Vec3 jab = xyzToJzazbz({xyz[0] * 100.0f, xyz[1] * 100.0f, xyz[2] * 100.0f});
    const float lightness = compressLightness(jab[0], lt, ll, lp, jzWhite);
    const float a = jab[1], b = jab[2];
    const float chroma = std::hypot(a, b), hue = std::atan2(b, a);
    const auto& table = core->outputCMax(space, algorithm);
    const float cmax = std::max(table.lookup(lightness, hue), 1e-9f);
    const float compressed = reinhardKnee(chroma / cmax, knee[0], knee[1], knee[2]) * cmax;
    const Vec3 rebuilt = jzazbzToXyz({lightness, compressed * std::cos(hue), compressed * std::sin(hue)});
    return matVec(matrices.gamutXyzToRgb, {rebuilt[0] / 100.0f, rebuilt[1] / 100.0f, rebuilt[2] / 100.0f});
  }
  if (algorithm == "cam16ucs") {
    const Vec3 jab = cam16->forward(xyz);
    const float lightness = compressLightness(jab[0], lt, ll, lp, cam16->whiteJp());
    const float a = jab[1], b = jab[2];
    const float chroma = std::hypot(a, b), hue = std::atan2(b, a);
    const auto& table = core->outputCMax(space, algorithm);
    const float cmax = std::max(table.lookup(lightness, hue), 1e-9f);
    const float compressed = reinhardKnee(chroma / cmax, knee[0], knee[1], knee[2]) * cmax;
    const Vec3 rebuilt = cam16->inverse({lightness, compressed * std::cos(hue), compressed * std::sin(hue)});
    return matVec(matrices.gamutXyzToRgb, rebuilt);
  }
  throw std::invalid_argument("unknown output gamut algorithm " + algorithm);
}

}  // namespace fc::spektra
