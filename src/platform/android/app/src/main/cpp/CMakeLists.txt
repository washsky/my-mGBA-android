cmake_minimum_required(VERSION 3.22)
project(mgba-android LANGUAGES C CXX)

set(MGBA_ROOT ${CMAKE_CURRENT_SOURCE_DIR}/../../../../../../..)
set(SDL2_SRC "" CACHE PATH "Path to the SDL2 source tree")

set(LIBMGBA_ONLY ON)
add_subdirectory(${MGBA_ROOT} mgba)

if(NOT SDL2_SRC)
	message(FATAL_ERROR "Pass -DSDL2_SRC=/path/to/SDL2 (see build-apk.sh)")
endif()
set(SDL_SHARED ON CACHE BOOL "" FORCE)
set(SDL_STATIC OFF CACHE BOOL "" FORCE)
set(SDL_TEST OFF CACHE BOOL "" FORCE)
add_subdirectory(${SDL2_SRC} sdl2)

# A small, read-only Android Lua host. Pin the source for reproducible APK builds.
include(FetchContent)
set(CMAKE_TLS_VERIFY ON)
FetchContent_Declare(androidlua
    URL https://www.lua.org/ftp/lua-5.4.9.tar.gz
    URL_HASH SHA256=2335b6c582a52654f94612bf10d2f4672805d05329aa6568b1d8cd9e5c6fb8e6)
FetchContent_MakeAvailable(androidlua)
file(GLOB ANDROID_LUA_SRC CONFIGURE_DEPENDS "${androidlua_SOURCE_DIR}/src/*.c")
list(FILTER ANDROID_LUA_SRC EXCLUDE REGEX "/(lua|luac)[.]c$")
add_library(android-lua STATIC ${ANDROID_LUA_SRC})
target_include_directories(android-lua PUBLIC "${androidlua_SOURCE_DIR}/src")
set_target_properties(android-lua PROPERTIES POSITION_INDEPENDENT_CODE ON)
target_link_libraries(android-lua PRIVATE m)

add_library(main SHARED
	${MGBA_ROOT}/src/platform/android/android-main.c
	${MGBA_ROOT}/src/platform/android/android-save.c
	${MGBA_ROOT}/src/platform/android/android-cheats.c
	${MGBA_ROOT}/src/platform/android/android-dev.c
	${MGBA_ROOT}/src/platform/android/android-net.c
	${MGBA_ROOT}/src/platform/android/android-ui.c
	${MGBA_ROOT}/src/platform/sdl/sdl-audio.c
	${MGBA_ROOT}/src/platform/sdl/sdl-events.c
	${MGBA_ROOT}/src/platform/sdl/sw-sdl2.c)

# The SDL frontend sources must be compiled with the same feature/function
# detection defines as the core (ENABLE_DIRECTORIES, HAVE_LOCALE_T, ...).
get_target_property(MGBA_DEFS mgba COMPILE_DEFINITIONS)
if(MGBA_DEFS)
	target_compile_definitions(main PRIVATE ${MGBA_DEFS})
endif()

# mCoreThreadInternal embeds pthread Mutex/Condition types. The Android
# frontend dereferences impl->sync, so it must use the same threading ABI as
# the mgba library (which is built with USE_PTHREADS on Android).
target_compile_definitions(main PRIVATE USE_PTHREADS)
target_compile_options(main PRIVATE -pthread)

target_include_directories(main PRIVATE
	${MGBA_ROOT}/include
	${MGBA_ROOT}/src
	${MGBA_ROOT}/src/platform/sdl
	${MGBA_ROOT}/src/platform/android
	${CMAKE_CURRENT_BINARY_DIR}/mgba/include)

target_link_libraries(main PRIVATE
	SDL2::SDL2
	android-lua
	mgba
	log
	android
	EGL
	GLESv1_CM
	GLESv2
	OpenSLES
	dl)

target_link_libraries(main PRIVATE z)
