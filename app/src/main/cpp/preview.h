#pragma once
// Film picker preview LUT (fork addition, kept out of engine.cpp so upstream merges stay clean).
//
// Bakes a small display-space 3D LUT per film: sRGB-encoded viewfinder colour in ->
// sRGB-encoded film rendering out. Built by running every LUT node through the
// POINTWISE part of the same chain as developFilm() (LUT-A, filming factor, DIR
// without spatial diffusion, curves_0, LUT-B + auto print factor + paper curves +
// LUT-C, or LUT-C' for positives, B/W scalar). Spatial effects (halation, grain,
// DIR diffusion, unsharp, highlight boost) are image-dependent and are skipped, so
// the preview is an approximation of colour and tone only.
#include <cstdint>
#include <string>
#include <vector>

namespace fc {

// out: size^3 * 3 bytes, index ((r * size + g) * size + b) * 3.
// filmEv: scene exposure lift applied before the film (develop baseline).
// sceneEv: key for the baked auto print-exposure table (Path N).
// Returns 0 ok, -1 pack missing/corrupt, -2 bad args.
int bakePreviewLut(const std::string& packDir, int size, float filmEv, float sceneEv,
                   std::vector<uint8_t>& out);

// Same output layout for a Digital-mode pack (sim.bin + sim_lut.f16): fixed anchor
// exposure + the pack's log-domain LUT. DR curve, glow and grain are skipped.
int bakeSimPreviewLut(const std::string& packDir, int size, float filmEv, std::vector<uint8_t>& out);

}  // namespace fc
