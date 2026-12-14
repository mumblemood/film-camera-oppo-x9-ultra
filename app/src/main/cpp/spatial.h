#pragma once
// Spatial filters: exact ports of spektrafilm utils/fast_gaussian_filter.py
// (FIR reflect for sigma<3, Young-vanVliet IIR for sigma>=3) and the
// 3-Gaussian exponential mixture (fast_exponential_filter fits).
// Images are interleaved RGB float32, row-major, size w*h*3.
#include <cstdint>
#include <functional>
#include <vector>

namespace fc {

struct Image3 {
  int w = 0, h = 0;
  std::vector<float> px;  // w*h*3
  Image3() = default;
  Image3(int w_, int h_) : w(w_), h(h_), px((size_t)w_ * h_ * 3, 0.f) {}
  float& at(int x, int y, int c) { return px[((size_t)y * w + x) * 3 + c]; }
  float at(int x, int y, int c) const { return px[((size_t)y * w + x) * 3 + c]; }
  bool empty() const { return w <= 0 || h <= 0; }
};

// Run fn(rowBegin,rowEnd) over output rows in parallel (threads capped at 8).
void parallelRows(int h, void (*fn)(int, int, void*), void* ctx);

// Same row partitioning over a std::function (executed synchronously before return).
void parallelBlocks(int h, const std::function<void(int, int)>& fn);

// Separable Gaussian, per-channel sigma[3] (px). Dispatch matches reference:
// sigma<3 -> FIR (truncate=3.0, reflect edges); sigma>=3 -> YVV IIR (replicate edges).
// sigma<=0 channel -> copy. Writes into out (must be same size; may alias? NO — distinct buffers required).
void gaussianFilter(const Image3& in, Image3& out, const float sigma[3]);

// Exponential PSF via reference 3-Gaussian mixture fits (amplitudes sum to 1).
void exponentialFilter(const Image3& in, Image3& out, const float decay[3]);

// Unsharp mask: out = in + amount*(in - gaussian(in,sigma)), scalar sigma (all channels).
void unsharpMask(const Image3& in, Image3& out, float sigma, float amount);

}  // namespace fc
