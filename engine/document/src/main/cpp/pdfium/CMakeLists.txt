cmake_minimum_required(VERSION 3.22.1)

project("dailytool_pdfium" VERSION 1.0.0 LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(PDFIUM_INCLUDE_DIR "${CMAKE_CURRENT_SOURCE_DIR}/include")
set(PDFIUM_LIB_PATH "${CMAKE_CURRENT_SOURCE_DIR}/../../jniLibs/arm64-v8a/libpdfium.so")

if(NOT EXISTS "${PDFIUM_LIB_PATH}")
    message(FATAL_ERROR "libpdfium.so not found at ${PDFIUM_LIB_PATH}")
endif()

add_library(pdfium SHARED IMPORTED)
set_target_properties(pdfium PROPERTIES
    IMPORTED_LOCATION "${PDFIUM_LIB_PATH}"
)

add_library(dailytool_pdfium SHARED
    pdfium_jni.cpp
)

target_include_directories(dailytool_pdfium PRIVATE
    "${PDFIUM_INCLUDE_DIR}"
)

target_compile_options(dailytool_pdfium PRIVATE
    -O3
    -DNDEBUG
    -ffunction-sections
    -fdata-sections
    -fvisibility=hidden
    -fvisibility-inlines-hidden
    -Wall
    -Wextra
)

target_link_options(dailytool_pdfium PRIVATE
    -Wl,-z,max-page-size=16384
    -Wl,-z,common-page-size=16384
    -Wl,--gc-sections
    -Wl,--exclude-libs,ALL
    -Wl,--as-needed
)

target_link_libraries(dailytool_pdfium
    pdfium
)
