// Isolated filter probe: apply the parity filters to a float32 image and
// write results for comparison against the reference Python filters.
#include "spatial.h"
#include <cstdio>
#include <cstdint>
#include <fstream>
#include <vector>

using namespace fc;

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
  if (argc < 3) { std::fprintf(stderr, "usage: filter_probe <in.f32> <outprefix>\n"); return 2; }
  Image3 img;
  if (!readImg(argv[1], img)) { std::fprintf(stderr, "read fail\n"); return 1; }
  Image3 out(img.w, img.h);
  // 1: gaussian core (scatter core sigmas in px for 8.75um pixel)
  { const float s[3] = {0.2514286f, 0.2285714f, 0.1828571f}; gaussianFilter(img, out, s); writeImg((std::string(argv[2]) + "g_core.f32").c_str(), out); }
  // 2: exponential tail mixture
  { const float d[3] = {1.0628571f, 1.1085714f, 1.04f}; exponentialFilter(img, out, d); writeImg((std::string(argv[2]) + "e_tail.f32").c_str(), out); }
  // 3..5: halation bounces sigma 65um/8.75px * sqrt(k)
  for (int k = 1; k <= 3; ++k) {
    const float base = 65.0f / 8.75f;
    const float s[3] = {base * std::sqrt((float)k), base * std::sqrt((float)k), base * std::sqrt((float)k)};
    gaussianFilter(img, out, s);
    char buf[512]; std::snprintf(buf, sizeof(buf), "%sh%d.f32", argv[2], k);
    writeImg(buf, out);
  }
  std::fprintf(stderr, "probe done\n");
  return 0;
}
