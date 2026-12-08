# محرك «القراءة الدقيقة»: llama.cpp (مع mtmd للصور) مثبّت على إيداع محدد، يُنزَّل وقت البناء ويُتحقق من بصمته.
cmake_minimum_required(VERSION 3.22.1)
project(qari C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_CXX_STANDARD 17)

include(FetchContent)

set(LLAMA_COMMIT 0a59041a37667478c8dd35f5b37ed264455372ef)
FetchContent_Declare(llama
    URL https://github.com/ggml-org/llama.cpp/archive/${LLAMA_COMMIT}.tar.gz
    URL_HASH SHA256=3bf15cc13e3aca95c80210bed96ca28aa3b52b5947d98343e639949b7b80591e
)

# مكتبات فقط: لا أدوات ولا أمثلة ولا خادم
set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_MTMD ON CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(MTMD_VIDEO OFF CACHE BOOL "" FORCE)
# كل أجيال معالجات ARM: يُختار الأسرع للجهاز وقت التشغيل (كما في مثال أندرويد الرسمي)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL ON CACHE BOOL "" FORCE)
set(GGML_CPU_ALL_VARIANTS ON CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_SYSTEM_ARCH "ARM" CACHE STRING "" FORCE)
set(GGML_CPU_KLEIDIAI ON CACHE BOOL "" FORCE)
set(GGML_OPENMP ON CACHE BOOL "" FORCE)

FetchContent_MakeAvailable(llama)

add_library(qari SHARED qari_jni.cpp)
target_link_libraries(qari mtmd llama ggml android log)
