#pragma once
#include <functional>
#include <string>

namespace fc {

struct EngineParams {
  float filmEv = 0.f;
  float appliedAeBiasEv = -0.7f;
  float kDevice = 1.0f;
  float printExposureCompensationEv = 0.f;
  bool autoPrintExposure = true;
  int gamut = 0;  // 0=sRGB, 1=Display P3
  int rotationDegrees = -1;  // CW display rotation 0/90/180/270, -1 = use DNG tag
  float sceneEv = 0.f;  // capture wheel EV (reference camera.exposure_compensation_ev);
                        // keys auto print-exposure compensation. Baseline/rescue EV excluded.
  float halationScale = 1.f;  // runtime multiplier on baked halation amounts (1 = pack values)
  float grainScale = 1.f;     // runtime grain amount (0 = off, 1 = pack values, >1 = stronger/coarser)
  float bloomScale = 0.f;     // highlight bloom added back after halation (0 = off, default)
  float caScale = 0.f;        // lateral chromatic aberration strength (0 = off, default)
};

// Returns 0 ok; -1 pack missing/corrupt; -2 bad args; -4 DNG develop failed; -5 IO failed.
// Writes encoded RGB file: header "FCIMG1" + u32le w,h + w*h*3 uint8 (CCTF-encoded, dithered).
// progressCb(0..1) fires at real stage completions only (§11.5).
int developFilm(const std::string& dngPath, const std::string& outPath,
                const std::string& packDir, const EngineParams& params,
                const std::function<void(float)>& progressCb);

}  // namespace fc
