@echo off
setlocal
pushd "%~dp0" || exit /b 1

if exist "%USERPROFILE%\.jdks\ms-21.0.9\bin\java.exe" set "JAVA_HOME=%USERPROFILE%\.jdks\ms-21.0.9"
set "GRADLE_USER_HOME=%CD%\build\dg-verification\gradle"
if not defined GRADLE_RO_DEP_CACHE if exist "%USERPROFILE%\.gradle\caches\modules-2\" set "GRADLE_RO_DEP_CACHE=%USERPROFILE%\.gradle\caches"
set "TMP=%CD%\build\dg-verification\tmp"
set "TEMP=%TMP%"
if not exist "%TMP%\" mkdir "%TMP%"
set JAVA_TOOL_OPTIONS=%JAVA_TOOL_OPTIONS% "-Djava.io.tmpdir=%TMP%"

echo Starting the DGmodules test world...
call "%~dp0gradlew.bat" --no-configuration-cache -I "%~dp0tests\quick-client\init.gradle" runClient %*
set "DG_RESULT=%ERRORLEVEL%"
if not "%DG_RESULT%"=="0" (
    echo.
    echo Launch failed. Check the output above or build\quick-client\game\logs\latest.log.
    pause
)
popd
exit /b %DG_RESULT%
