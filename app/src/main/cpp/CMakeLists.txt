# 本地推理(qwen_jni)构建脚本。
# llama.cpp 源码不进仓库,默认取仓库同级目录,由 app/build.gradle 通过 -DLLAMA_SRC 传入;
# 可用 ./gradlew -PllamaDir=/path/to/llama.cpp 指定其他位置。
cmake_minimum_required(VERSION 3.14)
project(qwen_native LANGUAGES CXX C)

if(NOT DEFINED LLAMA_SRC)
    message(FATAL_ERROR "缺少 LLAMA_SRC(-DLLAMA_SRC=<llama.cpp 源码目录>)")
endif()

# 只要 libllama 静态库,示例/服务/测试全部关掉
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS    OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER   OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS    OFF CACHE BOOL "" FORCE)

add_subdirectory(${LLAMA_SRC} ${CMAKE_CURRENT_BINARY_DIR}/llama)

add_library(qwen_jni SHARED qwen_jni.cpp)
target_link_libraries(qwen_jni PRIVATE llama log)
