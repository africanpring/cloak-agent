cmake_minimum_required(VERSION 3.22.1)

project(cloak_llama C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Build only what the app needs. No tests, examples, server or tools.
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)

if(NOT EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp/CMakeLists.txt")
    message(FATAL_ERROR
        "llama.cpp sources are missing. Run the Gradle task fetchLlamaCpp, "
        "or clone tag b7525 into agent/src/main/cpp/llama.cpp.")
endif()

add_subdirectory(llama.cpp EXCLUDE_FROM_ALL)

add_library(cloak_llama SHARED llama_jni.cpp)

find_library(log-lib log)

target_link_libraries(cloak_llama PRIVATE llama ${log-lib})
