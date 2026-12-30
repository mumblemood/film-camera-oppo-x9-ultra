#pragma once

// Native Spektrafilm develop-parity runtime.
//
// Binary layouts are written and independently round-trip validated by
// bake/spektra_export.py + bake/validate_spektra.py. No LUT-creator output is
// used. The runtime rebuilds the reference GUI's own 17^3 enlarger/scanner
// LUTs when a spectral/print setting changes.

#include <array>
#include <cstdint>
#include <map>
#include <memory>
#include <string>
#include <vector>

namespace fc::spektra {

class Cam16Ucs;

constexpr int kWavelengthCount = 81;
constexpr int kDefaultLutResolution = 17;

using Vec3 = std::array<float, 3>;
using Mat3 = std::array<float, 9>;  // row-major M[output][input]

inline Vec3 matVec(const Mat3& m, const Vec3& v) {
  return {m[0] * v[0] + m[1] * v[1] + m[2] * v[2],
          m[3] * v[0] + m[4] * v[1] + m[5] * v[2],
          m[6] * v[0] + m[7] * v[1] + m[8] * v[2]};
}

struct ParamSet {
  std::map<std::string, std::string> values;

  bool loadDefaults(const std::string& path, std::string& error);
  bool applyOverrides(const std::string& text, std::string& error);
  const std::string& get(const std::string& path) const;
  bool has(const std::string& path) const { return values.find(path) != values.end(); }
  std::string str(const std::string& path) const { return get(path); }
  double number(const std::string& path) const;
  int integer(const std::string& path) const;
  bool boolean(const std::string& path) const;
  std::vector<float> vector(const std::string& path) const;
  Vec3 vec3(const std::string& path) const;
};

struct CMaxTable {
  std::string outputSpace;
  std::string perceptualSpace;
  int nL = 0, nH = 0;
  std::vector<float> L, H, values;
  float lookup(float lightness, float hue) const;
};

struct SpectralCore {
  std::vector<float> wavelengths;  // 81
  std::vector<float> cmfs;         // 81 x 3, wavelength-major
  std::vector<float> mallettBasis; // 81 x 3
  std::vector<float> dichroic;     // 81 x 3
  std::map<std::string, std::vector<float>> illuminants;
  int spectraSize = 0;
  std::vector<float> spectra;      // N x N x 81, x/y/wavelength-major
  std::vector<float> locus;        // count x 2
  CMaxTable inputOklch;
  std::vector<CMaxTable> outputTables;
  Mat3 prophotoToSrgb{};

  struct NeutralFilter {
    std::string paper, illuminant, film;
    Vec3 cmy{};
  };
  std::vector<NeutralFilter> neutralFilters;

  const std::vector<float>& illuminant(const std::string& name) const;
  const CMaxTable& outputCMax(const std::string& outputSpace,
                              const std::string& perceptualSpace) const;
  Vec3 neutralCmy(const std::string& paper, const std::string& illuminant,
                  const std::string& film) const;
};

struct OutputMatrices {
  std::string space;
  Mat3 scanXyzToRgb{};
  Mat3 gamutXyzToRgb{};
  Mat3 gamutRgbToXyz{};
};

struct SpectralProfile {
  std::string stock, name, type, support, targetPaper;
  std::string referenceIlluminant, viewingIlluminant;
  std::vector<float> wavelengths;       // 81
  std::vector<float> logSensitivity;    // 81 x 3
  std::vector<float> channelDensity;    // 81 x 3
  std::vector<float> baseDensity;       // 81
  std::vector<float> midscaleNeutral;   // 81
  std::vector<float> logExposure;       // N
  std::vector<float> densityCurves;     // N x 3
  std::vector<float> densityLayers;     // profile tensor, flattened
  // NaN-filtered curve rows (x, y0, y1, y2) — matches the bake's
  // filterCurveRows so interpolation never crosses NaN padding.
  std::vector<float> logExposureF, densityCurvesF;
  int modelChannels = 0, modelLayers = 0;
  std::vector<float> centers, amplitudes, sigmas;  // C x S
  std::vector<float> windowParams, surfaceParams;
  Mat3 hanatosRgbToXyz{};
  Mat3 mallettMatrix{};
  float mallettGreenNormalization = 1.0f;
  std::vector<OutputMatrices> outputMatrices;

  int curvePoints() const { return static_cast<int>(logExposure.size()); }
  Vec3 densityCurveMax() const;
  Vec3 densityCurveMin() const;
  Vec3 densityAt(const Vec3& logRaw, float gammaFactor,
                 const std::vector<float>* curvesOverride = nullptr) const;
};

bool loadCore(const std::string& path, SpectralCore& out, std::string& error);
bool loadProfiles(const std::string& path, SpectralProfile& film,
                  SpectralProfile& paper, std::string& error);
bool loadParamSet(const std::string& defaultsPath, const std::string& overrides,
                  ParamSet& out, std::string& error);

struct Lut2D {
  int size = 0;
  std::vector<float> values;  // N x N x 3
  Vec3 evalCubic(float tx, float ty) const;
  Vec3 evalBilinear(float tx, float ty) const;
};

struct Lut3D {
  int size = 0;
  Vec3 xmin{}, xmax{};
  std::vector<float> values;  // N x N x N x 3

  struct Prepared {
    std::vector<float> slopeX, slopeY, slopeZ;
    std::vector<float> cellMin, cellMax;  // (N-1)^3 x 3
    bool ready = false;
  } prepared;

  void prepare();
  Vec3 evalNormalized(float x, float y, float z) const;
  Vec3 eval(float x, float y, float z) const;
};

struct Runtime {
  const SpectralCore* core = nullptr;
  SpectralProfile film, paper;
  ParamSet params;

  Lut2D filmRawLut;
  Mat3 mallettRuntime{};
  float mallettRuntimeGreen = 1.0f;
  Lut3D enlargerLut;
  Lut3D scannerLut;
  int lutResolution = kDefaultLutResolution;
  Vec3 logRawPrintBlack{}, logRawPrintWhite{};
  Vec3 scanIlluminantXyzCache{};
  // Reference ColorReferenceService state (scanner B/W correction).
  bool bwActive = false;
  float bwM = 1.0f, bwQ = 0.0f, bwYBlack = 0.0f, bwYWhite = 1.0f, bwMidgrayCorrected = 0.184f;
  float filmingBwFactorValue = 1.0f, printingBwFactorValue = 1.0f;
  std::vector<float> normalizedFilmCurves;  // N x 3, min-subtracted
  std::vector<float> morphedPrintCurves;  // N x 3, model-evaluated

  bool init(const SpectralCore& core, SpectralProfile film,
            SpectralProfile paper, const ParamSet& params,
            std::string& error);
  void buildFilmRawLut();
  void buildEnlargerLut();
  void buildScannerLut();
  void buildPrintCurves();

  Vec3 filmRawFromProPhoto(const Vec3& rgb) const;
  Vec3 filmDensitySimple(const Vec3& logRaw) const;
  Vec3 filmDensitySimpleRaw(const Vec3& logRaw) const;
  void computeBwReferences();
  float filmingBwFactor() const { return filmingBwFactorValue; }
  float printingBwFactor() const { return printingBwFactorValue; }
  Vec3 applyScannerBwXyz(const Vec3& xyz) const;
  Vec3 scanIlluminantXyz() const { return scanIlluminantXyzCache; }
  Vec3 printLogRawFromFilmCmy(const Vec3& cmy) const;
  Vec3 printCmyFromLogRaw(const Vec3& logRaw) const;
  Vec3 scanLogXyzFromCmy(const Vec3& cmy) const;

  // Per-setting helpers shared with the engine and tests.
  std::vector<float> enlargerFilteredIlluminant() const;
  std::vector<float> preflashFilteredIlluminant() const;
  float printExposureFactor() const;
  Vec3 rawPreflash() const;
  std::vector<float> densitySpectralMidgray(float exposureCompensationEv) const;

  const OutputMatrices& outputMatrices(const std::string& space) const;
  void prepareOutputGamut();
  Vec3 outputRgbFromScanXyz(const Vec3& xyz) const;
  Vec3 outputGamutCompress(const Vec3& rgb) const;
  Vec3 outputCctfEncode(const Vec3& rgb) const;
  std::shared_ptr<Cam16Ucs> cam16;
  float jzWhite = 0.0f;
};

// Shared scalar/color operations (public for numerical tests).
float reinhardKnee(float value, float threshold, float limit, float power);
Vec3 xyToXyzUnitY(float x, float y);
Vec3 xyzToOklab(const Vec3& xyz);
Vec3 oklabToXyz(const Vec3& lab);
Vec3 tri2quad(float tx, float ty);
Vec3 quad2tri(float x, float y);
Vec3 illuminantXy(const SpectralCore& core, const std::string& name);
Vec3 compressInputXy(const SpectralCore& core, const Vec3& xy,
                     const Vec3& whiteXy, const ParamSet& params);

}  // namespace fc::spektra
