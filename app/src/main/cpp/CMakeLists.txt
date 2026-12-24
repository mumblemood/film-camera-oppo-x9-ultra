cmake_minimum_required(VERSION 3.22.1)
project(filmcamera_engine)

# v1 backend: C++/NEON-capable threaded CPU (spec §12). v2: Vulkan compute.
add_library(filmcamera_engine SHARED
    film_engine_jni.cpp
    engine.cpp
    pack.cpp
    dng.cpp
    color.cpp
    spatial.cpp
    grain.cpp
    preview.cpp
    preview_jni.cpp)

find_library(log-lib log)
target_link_libraries(filmcamera_engine ${log-lib} z)
# NOTE: no -ffast-math. It enables -ffinite-math-only, which lets the compiler
# fold std::isfinite() checks away — pack.cpp's NaN-row filter depends on them.
target_compile_options(filmcamera_engine PRIVATE -O3 -fno-math-errno -fno-trapping-math)
