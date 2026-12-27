cmake_minimum_required(VERSION 3.22.1)
project(sdrp_android_rpc LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(CMAKE_CXX_VISIBILITY_PRESET hidden)

if(NOT DEFINED SDK_ROOT)
    message(FATAL_ERROR "SDK_ROOT must point to the extracted Discord Social SDK AAR")
endif()

set(DISCORD_INCLUDE "${SDK_ROOT}/prefab/modules/discord_partner_sdk/include")
set(DISCORD_LIBRARY "${SDK_ROOT}/prefab/modules/discord_partner_sdk/libs/android.arm64-v8a/libdiscord_partner_sdk.so")
if(NOT EXISTS "${DISCORD_INCLUDE}/discordpp.h" OR NOT EXISTS "${DISCORD_LIBRARY}")
    message(FATAL_ERROR "Discord Social SDK ARM64 Prefab files are missing")
endif()

add_library(discord_partner_sdk SHARED IMPORTED GLOBAL)
set_target_properties(discord_partner_sdk PROPERTIES
    IMPORTED_LOCATION "${DISCORD_LIBRARY}"
    INTERFACE_INCLUDE_DIRECTORIES "${DISCORD_INCLUDE}"
)

add_library(sdrp_android_rpc SHARED sdrp_android_rpc.cpp)
target_include_directories(sdrp_android_rpc PRIVATE "${DISCORD_INCLUDE}")
target_link_libraries(sdrp_android_rpc PRIVATE discord_partner_sdk log android)
