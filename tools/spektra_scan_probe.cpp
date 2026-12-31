// Scan-stage probe: rebuild the Runtime and run the native scanning chain
// (scanner LUT -> XYZ -> B/W -> XYZ->RGB -> gamut compress) on a cmy_print
// plane, writing the linear output for comparison against ref/parity planes.
#include "spektra.h"
#include "spatial.h"
#include <cstdio>
#include <cstdint>
#include <fstream>
#include <string>

using namespace fc;
using namespace fc::spektra;

static bool readImg(const char* path, Image3& img) {
  std::ifstream f(path, std::ios::binary);
  if (!f) return false;
  int32_t wh[2];
  f.read((char*)wh, sizeof(wh));
  img = Image3(wh[0], wh[1]);
  f.read((char*)img.px.data(), (std::streamsize)(img.px.size() * sizeof(float)));
  return f.good();
}
static void writeImg(const char* path, const Image3& img) {
  std::ofstream f(path, std::ios::binary);
  int32_t wh[2] = {img.w, img.h};
  f.write((const char*)wh, sizeof(wh));
  f.write((const char*)img.px.data(), (std::streamsize)(img.px.size() * sizeof(float)));
}

int main(int argc, char** argv) {
  if (argc < 6) { std::fprintf(stderr, "usage: scan_probe <core_dir> <pack_dir> <overrides|-> <cmy_in.f32> <out.f32>\n"); return 2; }
  const std::string coreDir = argv[1], packDir = argv[2], ovPath = argv[3], inPath = argv[4], outPath = argv[5];
  std::string err;
  SpectralCore core;
  if (!loadCore(coreDir + "/spectral_core.bin", core, err)) { std::fprintf(stderr, "core: %s\n", err.c_str()); return 1; }
  SpectralProfile film, paper;
  if (!loadProfiles(packDir + "/spectral.bin", film, paper, err)) { std::fprintf(stderr, "profiles: %s\n", err.c_str()); return 1; }
  std::string overridesText;
  if (ovPath != "-") {
    std::ifstream of(ovPath, std::ios::binary);
    if (of) overridesText.assign((std::istreambuf_iterator<char>(of)), std::istreambuf_iterator<char>());
  }
  ParamSet P;
  if (!loadParamSet(packDir + "/defaults.kv", overridesText, P, err)) { std::fprintf(stderr, "params: %s\n", err.c_str()); return 1; }
  Runtime rt;
  if (!rt.init(core, film, paper, P, err)) { std::fprintf(stderr, "init: %s\n", err.c_str()); return 1; }
  Image3 in;
  if (!readImg(inPath.c_str(), in)) { std::fprintf(stderr, "read fail\n"); return 1; }
  Image3 out(in.w, in.h);
  const spektra::Vec3 illumXyz = rt.scanIlluminantXyz();
  for (int y = 0; y < in.h; ++y)
    for (int x = 0; x < in.w; ++x) {
      const size_t i = ((size_t)y * in.w + x) * 3;
      const auto lxyz = rt.scanLogXyzFromCmy({in.px[i], in.px[i + 1], in.px[i + 2]});
      spektra::Vec3 xyz = {std::pow(10.0f, lxyz[0]), std::pow(10.0f, lxyz[1]), std::pow(10.0f, lxyz[2])};
      xyz = rt.applyScannerBwXyz(xyz);
      spektra::Vec3 rgb = rt.outputRgbFromScanXyz(xyz);
      rgb = rt.outputGamutCompress(rgb);
      out.px[i] = rgb[0]; out.px[i + 1] = rgb[1]; out.px[i + 2] = rgb[2];
    }
  writeImg(outPath.c_str(), out);
  std::fprintf(stderr, "scan probe done illumXyz %.6f %.6f %.6f\n", illumXyz[0], illumXyz[1], illumXyz[2]);
  return 0;
}
