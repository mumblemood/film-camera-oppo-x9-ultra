#include "spektra.h"
#include <cstdio>
using namespace fc::spektra;
int main() {
  SpectralCore core; SpectralProfile film, paper; ParamSet P; std::string err;
  const char* dir = "C:/Users/material3/AppData/Local/Temp/opencode/spektra_parity/pack_gold";
  const char* shared = "C:/Users/material3/AppData/Local/Temp/opencode/spektra_parity/gold";
  if (!loadCore(std::string(shared) + "/spectral_core.bin", core, err)) { std::printf("core fail: %s\n", err.c_str()); return 1; }
  if (!loadProfiles(std::string(dir) + "/spectral.bin", film, paper, err)) { std::printf("prof fail: %s\n", err.c_str()); return 1; }
  if (!loadParamSet(std::string(dir) + "/defaults.kv", "", P, err)) { std::printf("params fail: %s\n", err.c_str()); return 1; }
  Runtime rt;
  if (!rt.init(core, film, paper, P, err)) { std::printf("init fail: %s\n", err.c_str()); return 1; }
  Vec3 raw = rt.filmRawFromProPhoto({0.18f, 0.18f, 0.18f});
  Vec3 logRaw = {std::log10(std::max(raw[0], 0.f) + 1e-10f), std::log10(std::max(raw[1], 0.f) + 1e-10f), std::log10(std::max(raw[2], 0.f) + 1e-10f)};
  Vec3 dens = rt.filmDensitySimple(logRaw);
  Vec3 lr = rt.printLogRawFromFilmCmy(dens);
  Vec3 pcmy = rt.printCmyFromLogRaw(lr);
  Vec3 lxyz = rt.scanLogXyzFromCmy(pcmy);
  Vec3 xyz = {std::pow(10.f, lxyz[0]), std::pow(10.f, lxyz[1]), std::pow(10.f, lxyz[2])};
  xyz = rt.applyScannerBwXyz(xyz);
  Vec3 rgb = rt.outputRgbFromScanXyz(xyz);
  std::printf("raw      %.6f %.6f %.6f\n", raw[0], raw[1], raw[2]);
  std::printf("logRaw   %.6f %.6f %.6f\n", logRaw[0], logRaw[1], logRaw[2]);
  std::printf("dens     %.6f %.6f %.6f\n", dens[0], dens[1], dens[2]);
  std::printf("logEP    %.6f %.6f %.6f\n", lr[0], lr[1], lr[2]);
  std::printf("printCmy %.6f %.6f %.6f\n", pcmy[0], pcmy[1], pcmy[2]);
  std::printf("logXYZ   %.6f %.6f %.6f\n", lxyz[0], lxyz[1], lxyz[2]);
  std::printf("outRGB   %.6f %.6f %.6f\n", rgb[0], rgb[1], rgb[2]);
  std::printf("factor=%.6f printingBW=%.6f filmingBW=%.6f\n", rt.printExposureFactor(), rt.printingBwFactor(), rt.filmingBwFactor());
  return 0;
}
