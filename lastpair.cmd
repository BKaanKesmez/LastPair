@echo off
setlocal
cd /d "%~dp0"
if /i "%~1"=="demo" goto demo
if exist "%USERPROFILE%\.jdks\openjdk-21.0.2\bin\javac.exe" set "JAVA_HOME=%USERPROFILE%\.jdks\openjdk-21.0.2"
if defined JAVA_HOME set "PATH=%JAVA_HOME%\bin;%PATH%"
if /i "%~1"=="panel" goto panel
if /i "%~1"=="run" goto run
if /i "%~1"=="test" goto test
echo Usage: lastpair.cmd [test^|run^|panel^|demo]
exit /b 2

:test
call mvn.cmd -ntp verify
exit /b %errorlevel%

:panel
pushd web || exit /b 1
call npm.cmd ci --ignore-scripts --prefer-offline --no-audit --no-fund && call npm.cmd run build
set "WEB_RESULT=%errorlevel%"
popd
if not "%WEB_RESULT%"=="0" exit /b %WEB_RESULT%

:run
call mvn.cmd -ntp spring-boot:run
exit /b %errorlevel%

:demo
powershell.exe -NoProfile -Command "$ErrorActionPreference='Stop'; $r=Invoke-RestMethod -Method Post -Uri 'http://127.0.0.1:8091/api/simulations?buyers=500'; $r | ConvertTo-Json -Depth 4; if (-not $r.verified) {exit 1}"
exit /b %errorlevel%
