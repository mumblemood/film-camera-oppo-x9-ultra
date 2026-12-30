#include "grain.h"
#include "pack.h"
#include "spektra.h"
#include <cstdio>
#include <cmath>
using namespace fc;
int main() {
  spektra::SpectralProfile film, paper; std::string err;
  if (!spektra::loadProfiles("C:/Users/material3/AppData/Local/Temp/opencode/spektra_parity/pack_gold/spectral.bin", film, paper, err)) {
    std::printf("prof fail %s\n", err.c_str()); return 1;
  }
  std::printf("layers size %zu (n=%d)\n", film.densityLayers.size(), (int)(film.densityLayers.size()/9));
  int nanLayers = 0;
  for (float v : film.densityLayers) if (!std::isfinite(v)) ++nanLayers;
  std::printf("NaN layer values: %d\n", nanLayers);
  // maxLayers per [sl][c] as grain.cpp computes
  int nPts = (int)(film.densityLayers.size() / 9);
  float maxLayers[3][3] = {};
  for (int c = 0; c < 3; ++c)
    for (int sl = 0; sl < 3; ++sl) {
      float mx = -1e30f;
      for (int i = 0; i < nPts; ++i) mx = std::max(mx, film.densityLayers[((size_t)i * 3 + sl) * 3 + c]);
      maxLayers[sl][c] = mx;
    }
  for (int sl = 0; sl < 3; ++sl)
    std::printf("maxLayers[sl%d] %.4f %.4f %.4f\n", sl, maxLayers[sl][0], maxLayers[sl][1], maxLayers[sl][2]);
  // finite curve rows
  std::printf("logExposureF %zu densityCurvesF %zu\n", film.logExposureF.size(), film.densityCurvesF.size());
  Pack gp{};
  gp.positive = false;
  gp.nLayersPts = (uint32_t)nPts;
  float* F = gp.f;
  F[53] = 1; F[54] = 1; F[55] = 0.2f;
  F[56]=1.6f; F[57]=1.6f; F[58]=3.2f;
  F[59]=2.0f; F[60]=1.0f; F[61]=0.5f;
  F[62]=F[63]=F[64]=0.03f;
  F[65]=0.97f; F[66]=0.99f; F[67]=0.97f;
  F[68]=0.65f; F[69]=1.0f; F[70]=0.2f; F[71]=30.0f;
  const int n = (int)film.logExposureF.size();
  std::vector<float> normCurves4((size_t)n * 4);
  float mn[3];
  for (int c = 0; c < 3; ++c) mn[c] = 1e30f;
  for (size_t i = 0; i + 2 < film.densityCurvesF.size(); i += 3)
    for (int c = 0; c < 3; ++c) mn[c] = std::fmin(mn[c], film.densityCurvesF[i + c]);
  for (int i = 0; i < n; ++i) {
    normCurves4[(size_t)i * 4] = film.logExposureF[i];
    for (int c = 0; c < 3; ++c) normCurves4[(size_t)i * 4 + 1 + c] = film.densityCurvesF[(size_t)i * 3 + c] - mn[c];
  }
  Image3 img(64, 64);
  for (size_t i = 0; i < img.px.size(); i += 3) { img.px[i]=0.6f; img.px[i+1]=0.6f; img.px[i+2]=0.6f; }
  applyGrain(img, 8.75f, gp, normCurves4, film.densityLayers, false, 1.0f, 1.0f);
  double s[3] = {0,0,0};
  for (size_t i = 0; i + 2 < img.px.size(); i += 3) for (int c = 0; c < 3; ++c) s[c] += img.px[i + c];
  std::printf("grain out mean %.5f %.5f %.5f\n", s[0]/(64*64), s[1]/(64*64), s[2]/(64*64));
  return 0;
}
