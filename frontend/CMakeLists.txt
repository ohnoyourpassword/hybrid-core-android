cmake_minimum_required(VERSION 3.21)
project(HybridCoreGUI VERSION 0.2.0 LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

set(CMAKE_AUTOMOC ON)
set(CMAKE_AUTOUIC ON)
set(CMAKE_AUTORCC ON)

find_package(Qt6 6.4 REQUIRED COMPONENTS Widgets Network)

add_executable(hybrid-core-gui
    src/main.cpp
    src/api_client.cpp
    src/api_client.h
    src/server_model.cpp
    src/server_model.h
    src/main_window.cpp
    src/main_window.h
)

target_link_libraries(hybrid-core-gui PRIVATE Qt6::Widgets Qt6::Network)

target_compile_definitions(hybrid-core-gui PRIVATE QT_NO_CAST_FROM_ASCII QT_NO_CAST_TO_ASCII)

if(MSVC)
    target_compile_options(hybrid-core-gui PRIVATE /W4 /permissive-)
else()
    target_compile_options(hybrid-core-gui PRIVATE -Wall -Wextra -Wpedantic)
endif()

install(TARGETS hybrid-core-gui RUNTIME DESTINATION bin)
