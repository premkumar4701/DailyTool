cmake_minimum_required(VERSION 3.22.1)

project("dailytool_inpaint" VERSION 1.0.0 LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

if(NOT DEFINED OPENCV_INSTALL_DIR)
    message(FATAL_ERROR "OPENCV_INSTALL_DIR must point to the static arm64-v8a OpenCV install prefix.")
endif()

set(OpenCV_DIR "${OPENCV_INSTALL_DIR}/sdk/native/jni")
find_package(OpenCV 4 REQUIRED COMPONENTS core imgproc photo)

add_library(dailytool_inpaint SHARED
    inpaint_jni.cpp
)

target_include_directories(dailytool_inpaint PRIVATE
    ${OpenCV_INCLUDE_DIRS}
)

target_compile_options(dailytool_inpaint PRIVATE
    -O3
    -DNDEBUG
    -ffunction-sections
    -fdata-sections
    -fvisibility=hidden
    -fvisibility-inlines-hidden
)

target_link_options(dailytool_inpaint PRIVATE
    -Wl,-z,max-page-size=16384
    -Wl,-z,common-page-size=16384
    -Wl,--gc-sections
    -Wl,--exclude-libs,ALL
    -Wl,--as-needed
)

target_link_libraries(dailytool_inpaint
    ${OpenCV_LIBS}
)
