@echo off
setlocal
where gradle >nul 2>nul
if errorlevel 1 (
  echo Gradle 9.9.3 was not found. Install Gradle and add it to PATH.
  exit /b 1
)
gradle --no-daemon clean build
if errorlevel 1 exit /b 1
echo.
echo Build complete. The remapped mod JAR is in build\libs\
endlocal
