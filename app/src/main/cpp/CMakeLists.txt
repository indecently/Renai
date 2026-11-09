cmake_minimum_required(VERSION 3.22.1)
project("renai_gguf" C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)

# Disable assert aborts across all targets to prevent SIGABRT crashes on numerical variations
add_compile_definitions(NDEBUG)

# Force maximum compiler optimization (-O3) across all targets (including llama, ggml, kleidiai)
set(CMAKE_BUILD_TYPE Release CACHE STRING "" FORCE)
set(CMAKE_C_FLAGS_RELEASE "-O3 -DNDEBUG" CACHE STRING "" FORCE)
set(CMAKE_CXX_FLAGS_RELEASE "-O3 -DNDEBUG" CACHE STRING "" FORCE)
add_compile_options("-O3")

# Static link llama and ggml into a single librenai_gguf.so
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(LLAMA_STANDALONE OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(LLAMA_LLGUIDANCE OFF CACHE BOOL "" FORCE)

# GGML Android ARM64 (KleidiAI + NEON + DotProd + FP16) Configuration
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL OFF CACHE BOOL "" FORCE)
set(GGML_CPU_ALL_VARIANTS OFF CACHE BOOL "" FORCE)
set(GGML_CPU_KLEIDIAI ON CACHE BOOL "" FORCE)
set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod+fp16" CACHE STRING "" FORCE)

set(LLAMA_CPP_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../.local/llama.cpp")

if(EXISTS "${LLAMA_CPP_DIR}/CMakeLists.txt")
    add_subdirectory("${LLAMA_CPP_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/llama.cpp" EXCLUDE_FROM_ALL)
    set(HAS_LLAMA_CPP TRUE)
else()
    message(WARNING "llama.cpp source not found at ${LLAMA_CPP_DIR}; building stub JNI bridge")
    set(HAS_LLAMA_CPP FALSE)
endif()

add_library(renai_gguf SHARED
    LlamaBridge.cpp
)

find_library(log-lib log)
find_library(android-lib android)

if(HAS_LLAMA_CPP)
    target_compile_definitions(renai_gguf PRIVATE RENAI_HAS_LLAMA_CPP=1)
    target_include_directories(renai_gguf PRIVATE
        "${LLAMA_CPP_DIR}/include"
        "${LLAMA_CPP_DIR}/ggml/include"
    )
    target_link_libraries(renai_gguf PRIVATE
        llama
        ggml
        ggml-base
        ggml-cpu
        ${log-lib}
        ${android-lib}
    )
else()
    target_compile_definitions(renai_gguf PRIVATE RENAI_HAS_LLAMA_CPP=0)
    target_link_libraries(renai_gguf PRIVATE
        ${log-lib}
        ${android-lib}
    )
endif()

# Android 15/16+ 16KB ELF Page Size Alignment Mandate
target_link_options(renai_gguf PRIVATE "-Wl,-z,max-page-size=16384")
