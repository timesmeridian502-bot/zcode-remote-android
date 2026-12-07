@echo off
setlocal enabledelayedexpansion
rem ============================================================
rem  ZCode Remote - build script (no Gradle)
rem
rem  Required environment:
rem    ANDROID_SDK_ROOT  e.g. C:\Android\sdk
rem    JAVA_HOME         JDK 17
rem
rem  Optional:
rem    ZCODE_KEYSTORE    path to signing keystore
rem    ZCODE_KS_PASS     keystore + key password
rem    ZCODE_KS_ALIAS    key alias (default: zcode)
rem ============================================================

if "%ANDROID_SDK_ROOT%"=="" (
  echo [ERR] ANDROID_SDK_ROOT is not set.
  exit /b 1
)
if "%JAVA_HOME%"=="" (
  echo [ERR] JAVA_HOME is not set.
  exit /b 1
)

set "BT=%ANDROID_SDK_ROOT%\build-tools\34.0.0"
set "PLATFORM=%ANDROID_SDK_ROOT%\platforms\android-34\android.jar"
set "PROJ=%~dp0"
set "OUT=%PROJ%build"

if not exist "%JAVA_HOME%\bin\javac.exe" (
  echo [ERR] javac not found under JAVA_HOME: %JAVA_HOME%
  exit /b 1
)
if not exist "%PLATFORM%" (
  echo [ERR] android.jar not found: %PLATFORM%
  echo       Install "platforms;android-34" and "build-tools;34.0.0".
  exit /b 1
)

set "PATH=%JAVA_HOME%\bin;%PATH%"

if "%ZCODE_KS_ALIAS%"=="" set "ZCODE_KS_ALIAS=zcode"

if exist "%OUT%" rmdir /s /q "%OUT%"
mkdir "%OUT%" || exit /b 1
mkdir "%OUT%\gen"
mkdir "%OUT%\classes"
mkdir "%OUT%\dex"

echo [1/7] aapt2 compile
"%BT%\aapt2.exe" compile --dir "%PROJ%res" -o "%OUT%\res.zip" || exit /b 1

echo [2/7] aapt2 link
"%BT%\aapt2.exe" link -o "%OUT%\base.apk" -I "%PLATFORM%" ^
  --manifest "%PROJ%AndroidManifest.xml" -R "%OUT%\res.zip" -A "%PROJ%assets" ^
  --java "%OUT%\gen" --auto-add-overlay ^
  --min-sdk-version 26 --target-sdk-version 34 ^
  --version-code 3 --version-name 1.2 || exit /b 1

echo [3/7] javac
javac -encoding UTF-8 --release 11 -nowarn -classpath "%PLATFORM%" -d "%OUT%\classes" ^
  "%OUT%\gen\com\zcode\remote\shell\R.java" ^
  "%PROJ%src\com\zcode\remote\shell\MainActivity.java" ^
  "%PROJ%src\com\zcode\remote\shell\RemoteLink.java" || exit /b 1

echo [4/7] d8
jar cf "%OUT%\classes.jar" -C "%OUT%\classes" . || exit /b 1
call "%BT%\d8.bat" --lib "%PLATFORM%" --min-api 26 --release --output "%OUT%\dex" ^
  "%OUT%\classes.jar" || exit /b 1

echo [5/7] package dex into apk
jar uf "%OUT%\base.apk" -C "%OUT%\dex" classes.dex || exit /b 1

echo [6/7] zipalign
"%BT%\zipalign.exe" -f -p 4 "%OUT%\base.apk" "%OUT%\aligned.apk" || exit /b 1

if "%ZCODE_KEYSTORE%"=="" set "ZCODE_KEYSTORE=%PROJ%keystore\release.keystore"
if not exist "%ZCODE_KEYSTORE%" (
  echo.
  echo [ERR] signing keystore not found: %ZCODE_KEYSTORE%
  echo.
  echo   Create one first ^(do NOT commit it^):
  echo     keytool -genkeypair -keystore keystore\release.keystore -alias zcode ^
    -keyalg RSA -keysize 2048 -validity 10950
  echo.
  echo   Then set ZCODE_KEYSTORE / ZCODE_KS_PASS / ZCODE_KS_ALIAS.
  exit /b 1
)
if "%ZCODE_KS_PASS%"=="" (
  echo [ERR] ZCODE_KS_PASS is not set.
  exit /b 1
)

echo [7/7] sign
call "%BT%\apksigner.bat" sign --ks "%ZCODE_KEYSTORE%" --ks-key-alias "%ZCODE_KS_ALIAS%" ^
  --ks-pass pass:%ZCODE_KS_PASS% --key-pass pass:%ZCODE_KS_PASS% ^
  --out "%OUT%\ZCode-remote.apk" "%OUT%\aligned.apk" || exit /b 1

call "%BT%\apksigner.bat" verify --print-certs "%OUT%\ZCode-remote.apk"

echo.
echo ============================================================
echo  BUILD OK
echo  APK: %OUT%\ZCode-remote.apk
echo ============================================================
endlocal
