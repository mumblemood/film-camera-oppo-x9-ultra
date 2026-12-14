#pragma once
// Baked pack manifest (pack.bin) — layout MUST match bake/bake_tables.py:write_pack_bin.
// Header (LE): magic[8]="FCPAK1\0\0", u32 version=1, u32 resA, u32 resBC,
//              u32 pathPositive, u32 nFilmPts, u32 nPaperPts, u32 nLayersPts.
// Then 78 f32:
//  0 logMin, 1 logMax,
//  2..4 cmyDmin, 5..7 cmyDmax, 8..10 paperDmin, 11..13 paperDmax,
//  14..22 dirMatrix[9] (row-major, donor x receiver),
//  23 dirActive, 24 diffusionSizeUm, 25 diffusionTailUm, 26 diffusionTailWeight,
//  27 halActive, 28 boostEv, 29 boostRange, 30 protectEv,
//  31 scatterAmount, 32 scatterScale, 33..35 scatterCoreUm, 36..38 scatterTailUm, 39..41 scatterTailWeight,
//  42 halationAmount, 43 halationScale, 44..46 halationStrength, 47..49 halationSigmaUm,
//  50 nBounces, 51 bounceDecay, 52 renormalize,
//  53 grainActive, 54 grainSublayersActive, 55 particleAreaUm2,
//  56..58 particleScale, 59..61 particleScaleLayers, 62..64 densityMin, 65..67 uniformity,
//  68 blur, 69 blurDyeCloudsUm, 70 micro0, 71 micro1(nm),
//  72 bwEnabled, 73 bwM, 74 bwQ,
//  75 unsharpSigma, 76 unsharpAmount, 77 densityGamma.
#include <cstdint>
#include <string>
#include <vector>

namespace fc {

struct Pack {
  uint32_t resA = 0, resBC = 0;
  bool positive = false;
  uint32_t nFilmPts = 0, nPaperPts = 0, nLayersPts = 0;
  float f[78]{};
  // Tables (float, host order): lutA [resA^3 x3 linear raw], lutB/lutC/lutCP [resBC^3 x3]
  std::vector<float> lutA, lutB, lutC;              // lutC reused for CP when positive
  std::vector<float> filmCurves;                    // n x 4 (logE, d0,d1,d2) final, NaN-filtered
  std::vector<float> filmCurves0;                   // n x 4 DIR-precorrected
  std::vector<float> filmLayers;                    // n x 3 x 3
  std::vector<float> paperCurves;                   // n x 4 (Path N; empty for P)
  float filmingFactor = 1.0f;                       // pack.bin f[78] if present (Path P B/W filming correction)
  std::vector<float> printFactors;                  // pack.bin f[79..95]: auto print exposure per EV -4..4 step .5; may be empty
  std::string hash;
  int nFilm() const { return (int)(filmCurves.size() / 4); }
  int nPaper() const { return (int)(paperCurves.size() / 4); }
};

// dir indices
inline float dirActive(const Pack& p) { return p.f[23]; }
inline float halActive(const Pack& p) { return p.f[27]; }

// Load pack dir (pack.bin + tables). Returns false on any missing/corrupt file.
bool loadPack(const std::string& dir, Pack& out);

}  // namespace fc
