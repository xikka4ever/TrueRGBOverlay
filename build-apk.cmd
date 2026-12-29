@echo off
setlocal
cd /d "%~dp0"
echo TrueRGB Overlay - build debug APK

if not defined JAVA_HOME (
    if exist "%ProgramFiles%\Android\Android Studio\jbr\bin\java.exe" (
        set "JAVA_HOME=%ProgramFiles%\Android\Android Studio\jbr"
    )
)
if not defined JAVA_HOME (
    where java.exe >nul 2>nul
    if errorlevel 1 goto nojava
) else (
    if not exist "%JAVA_HOME%\bin\java.exe" goto nojava
)

if not defined ANDROID_HOME if defined ANDROID_SDK_ROOT set "ANDROID_HOME=%ANDROID_SDK_ROOT%"
if not defined ANDROID_HOME set "ANDROID_HOME=%LOCALAPPDATA%\Android\Sdk"
if not exist "%ANDROID_HOME%\platforms\android-36\android.jar" goto nosdk

set "GRADLE_DIR=%~dp0.gradle-local"
set "GRADLE_ZIP=%GRADLE_DIR%\gradle-8.13-bin.zip"
set "GRADLE_EXE=%GRADLE_DIR%\gradle-8.13\bin\gradle.bat"
if not exist "%GRADLE_DIR%" mkdir "%GRADLE_DIR%"
if exist "%GRADLE_EXE%" goto build
if not exist "%GRADLE_ZIP%" (
    echo Downloading official Gradle 8.13...
    curl.exe -fL --retry 2 "https://services.gradle.org/distributions/gradle-8.13-bin.zip" -o "%GRADLE_ZIP%"
    if errorlevel 1 goto fail
)
echo Verifying Gradle SHA-256...
powershell.exe -NoProfile -Command "if ((Get-FileHash -LiteralPath $env:GRADLE_ZIP -Algorithm SHA256).Hash -ne '20f1b1176237254a6fc204d8434196fa11a4cfb387567519c61556e8710aed78') { exit 1 }"
if errorlevel 1 (
    echo ERROR: Gradle ZIP checksum mismatch. Delete the invalid file and retry.
    goto fail
)
echo Extracting Gradle...
powershell.exe -NoProfile -Command "Expand-Archive -LiteralPath $env:GRADLE_ZIP -DestinationPath $env:GRADLE_DIR -Force"
if errorlevel 1 goto fail

:build
if not exist "%GRADLE_EXE%" goto fail
call "%GRADLE_EXE%" --no-daemon :app:assembleDebug
if errorlevel 1 goto fail
if not exist "app\build\outputs\apk\debug\app-debug.apk" goto fail
copy /y "app\build\outputs\apk\debug\app-debug.apk" "TrueRGB-Overlay-debug.apk" >nul
if errorlevel 1 goto fail
echo.
echo SUCCESS: TrueRGB-Overlay-debug.apk
pause
exit /b 0

:nojava
echo ERROR: Install Android Studio or set JAVA_HOME to a JDK 17 or newer.
goto fail

:nosdk
echo ERROR: Android SDK Platform 36 is missing.
echo Open Android Studio SDK Manager and install Android API 36 and Build-Tools.
goto fail

:fail
echo.
echo BUILD FAILED. Copy the error displayed above.
pause
exit /b 1
