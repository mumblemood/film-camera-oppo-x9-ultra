// Parity probe: rebuild the enlarger LUT and print its values at the exact
// grid points the reference Python dump uses, for point-by-point comparison.
#include "spektra.h"
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <string>

using namespace fc::spektra;

int main(int argc, char** argv) {
  if (argc < 3) {
    std::fprintf(stderr, "usage: lut_probe <core_dir> <pack_dir> [overrides_file] <out.txt>\n");
    return 2;
  }
  const std::string coreDir = argv[1];
  const std::string packDir = argv[2];
  std::string overrides;
  std::string outPath = argv[3];
  if (argc >= 5) { overrides = argv[3]; outPath = argv[4]; }
  std::string err;
  SpectralCore core;
  if (!loadCore(coreDir + "/spectral_core.bin", core, err)) { std::fprintf(stderr, "core: %s\n", err.c_str()); return 1; }
  SpectralProfile film, paper;
  if (!loadProfiles(packDir + "/spectral.bin", film, paper, err)) { std::fprintf(stderr, "profiles: %s\n", err.c_str()); return 1; }
  ParamSet P;
  std::string overridesText;
  if (!overrides.empty()) {
    std::ifstream of(overrides, std::ios::binary);
    if (!of) { std::fprintf(stderr, "cannot open overrides %s\n", overrides.c_str()); return 1; }
    overridesText.assign((std::istreambuf_iterator<char>(of)), std::istreambuf_iterator<char>());
  }
  if (!loadParamSet(packDir + "/defaults.kv", overridesText, P, err)) { std::fprintf(stderr, "params: %s\n", err.c_str()); return 1; }
  Runtime rt;
  if (!rt.init(core, film, paper, P, err)) { std::fprintf(stderr, "init: %s\n", err.c_str()); return 1; }

  const Vec3 dmin = {-P.vec3("film_render.grain.density_min")[0],
                     -P.vec3("film_render.grain.density_min")[1],
                     -P.vec3("film_render.grain.density_min")[2]};
  const Vec3 dmax = film.densityCurveMax();
  const int n = rt.lutResolution;
  std::ofstream out(outPath);
  for (int i = 0; i < n; ++i)
    for (int j = 0; j < n; j += 4)
      for (int k = 0; k < n; k += 4) {
        const Vec3 cmy = {dmin[0] + (dmax[0] - dmin[0]) * i / (n - 1),
                          dmin[1] + (dmax[1] - dmin[1]) * j / (n - 1),
                          dmin[2] + (dmax[2] - dmin[2]) * k / (n - 1)};
        const Vec3 v = rt.printLogRawFromFilmCmy(cmy);
        out << cmy[0] << ' ' << cmy[1] << ' ' << cmy[2] << ' ' << v[0] << ' ' << v[1] << ' ' << v[2] << '\n';
      }
  out.close();
  // Arbitrary test points the engine actually sees (mean post-grain CMY etc.).
  const Vec3 tests[3] = {{0.71249f, 0.61087f, 0.60114f}, {0.72505f, 0.61100f, 0.60748f}, {0.72f, 0.61f, 0.60f}};
  for (const auto& cmy : tests) {
    const Vec3 v = rt.printLogRawFromFilmCmy(cmy);
    std::fprintf(stderr, "test cmy %g %g %g -> %g %g %g\n", cmy[0], cmy[1], cmy[2], v[0], v[1], v[2]);
  }
  const float factor = rt.printExposureFactor();
  std::fprintf(stderr, "probe done: n=%d dmin=%g %g %g dmax=%g %g %g factor=%.6g bw=%g print_exposure=%g ev=%g\n",
               n, dmin[0], dmin[1], dmin[2], dmax[0], dmax[1], dmax[2], factor, rt.printingBwFactor(),
               P.number("enlarger.print_exposure"), P.number("camera.exposure_compensation_ev"));
  return 0;
}
