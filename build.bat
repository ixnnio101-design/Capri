@echo off
setlocal
java -version 2>&1 | findstr /C:"version \"25" >nul
if errorlevel 1 (
  echo This project uses Fabric Loom 1.19.7, which requires JDK 25 to run Gradle.
  echo Install JDK 25 and set JAVA_HOME / PATH before building.
  exit /b 1
)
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
