@echo off
setlocal
set GRADLE_VERSION=8.7
set GRADLE_HOME_DIR=%USERPROFILE%\.gradle\manual\gradle-%GRADLE_VERSION%
set GRADLE_BIN=%GRADLE_HOME_DIR%\bin\gradle.bat
if not exist "%GRADLE_BIN%" (
  set ZIP_FILE=%TEMP%\gradle-%GRADLE_VERSION%-bin.zip
  powershell -NoProfile -ExecutionPolicy Bypass -Command "Invoke-WebRequest -Uri 'https://services.gradle.org/distributions/gradle-%GRADLE_VERSION%-bin.zip' -OutFile '%TEMP%\gradle-%GRADLE_VERSION%-bin.zip'; Expand-Archive -Path '%TEMP%\gradle-%GRADLE_VERSION%-bin.zip' -DestinationPath '%USERPROFILE%\.gradle\manual' -Force"
  if errorlevel 1 exit /b 1
  del "%ZIP_FILE%" >nul 2>nul
)
call "%GRADLE_BIN%" -p "%~dp0" %*
exit /b %ERRORLEVEL%
