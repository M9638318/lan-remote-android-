@echo off
setlocal
cd /d "%~dp0"
where cmake >nul 2>nul || (echo [ERROR] CMake not found. Install Visual Studio C++ Build Tools with the Desktop development with C++ workload.& exit /b 1)
cmake -S . -B build -A x64
if errorlevel 1 exit /b 1
cmake --build build --config Release
if errorlevel 1 exit /b 1
if not exist "build\Release\LanTouchInjector.dll" (echo [ERROR] Native DLL was not produced.& exit /b 1)
echo Native DLL: %CD%\build\Release\LanTouchInjector.dll
pause
