#include "engine.h"
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <sstream>

// Offline regression harness. This is not the app entry point; parameters are
// explicit so native/Kotlin fallback differences cannot contaminate A/B tests.
// usage: film_harness dng pack out grain grainSize halation scannerBlur
//        autoPrint printGamma viewGlare engineMode [bloom] [rotationCw] [gamut] [resolutionScale]
int main(int argc, char** argv) {
  if (argc < 12) {
    std::printf("usage: film_harness dng pack out grain grainSize halation scannerBlur autoPrint printGamma viewGlare engineMode [bloom] [rotationCw] [gamut] [resolutionScale]\n");
    return 2;
  }
  fc::EngineParams p;
  p.engineMode = std::atoi(argv[11]);
  p.filmEv = 0.f;
  p.appliedAeBiasEv = -0.3f;
  p.grainScale = std::atof(argv[4]);
  p.grainSize = std::atof(argv[5]);
  p.halationScale = std::atof(argv[6]);
  p.scannerBlurUm = std::atof(argv[7]);
  p.autoPrintExposure = std::atoi(argv[8]) != 0;
  p.printGamma = std::atof(argv[9]);
  p.viewGlare = std::atof(argv[10]);
  p.bwCorrection = true;
  p.bloomScale = argc > 12 ? std::atof(argv[12]) : 0.f;
  p.rotationDegrees = argc > 13 ? std::atoi(argv[13]) : -1;
  p.gamut = argc > 14 ? std::atoi(argv[14]) : 0;
  p.resolutionScale = argc > 15 ? std::atof(argv[15]) : 1.0f;
  if (const char* core = std::getenv("FC_CORE_DIR")) p.spektraCoreDir = core;
  if (const char* ov = std::getenv("FC_OVERRIDES")) {
    std::ifstream f(ov, std::ios::binary);
    if (f) {
      std::stringstream ss; ss << f.rdbuf();
      p.spektraOverrides = ss.str();
    }
  }
  p.useSpektraParity = std::getenv("FC_PARITY") != nullptr;
  const int rc = fc::developFilm(argv[1], argv[3], argv[2], p, nullptr);
  std::printf("rc=%d\n", rc);
  return rc != 0;
}
