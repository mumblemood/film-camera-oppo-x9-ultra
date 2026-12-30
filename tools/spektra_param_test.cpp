#include "spektra.h"
#include <cstdio>
int main() {
  fc::spektra::ParamSet P;
  std::string err;
  if (!fc::spektra::loadParamSet("C:/Users/material3/AppData/Local/Temp/opencode/spektra_parity/pack_gold/defaults.kv",
                                 "settings.spectral_gaussian_blur=2.0\ncamera.exposure_compensation_ev=0.5\n", P, err)) {
    std::printf("LOAD FAIL: %s\n", err.c_str());
    return 1;
  }
  std::printf("blur=%g ev=%g grainBlur=%g\n",
              P.number("settings.spectral_gaussian_blur"),
              P.number("camera.exposure_compensation_ev"),
              P.number("film_render.grain.blur"));
  return 0;
}
