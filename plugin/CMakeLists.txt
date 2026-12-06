cmake_minimum_required(VERSION 3.28)

# Рекомендуемый путь: взять https://github.com/obsproject/obs-plugintemplate,
# положить в его src/ файлы из plugin/src (plugin-main.cpp заменить нашим),
# а в его CMakeLists.txt оставить такие строки:
#
#   find_package(libobs REQUIRED)
#   find_package(FFmpeg REQUIRED COMPONENTS avcodec avutil)   # FindFFmpeg.cmake берётся из obs-studio/cmake/finders
#   target_sources(${CMAKE_PROJECT_NAME} PRIVATE src/plugin-main.cpp)
#   target_link_libraries(${CMAKE_PROJECT_NAME} PRIVATE OBS::libobs FFmpeg::avcodec FFmpeg::avutil ws2_32)
#
# Ниже — минимальный самостоятельный вариант для сборки поверх готовых obs-deps.

project(ioscam VERSION 0.1.0 LANGUAGES C CXX)
set(CMAKE_CXX_STANDARD 17)

find_package(libobs REQUIRED)
find_package(FFmpeg REQUIRED COMPONENTS avcodec avutil)

add_library(ioscam MODULE src/plugin-main.cpp)
target_link_libraries(ioscam PRIVATE OBS::libobs FFmpeg::avcodec FFmpeg::avutil ws2_32)
set_target_properties(ioscam PROPERTIES PREFIX "")
