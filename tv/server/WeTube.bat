@echo off
title WeTube TV
cd /d "%~dp0"
if not exist "runtime\bin\java.exe" (
  echo Please extract the whole ZIP file first, then open WeTube.bat again.
  pause
  exit /b 1
)
chcp 65001 >nul
echo WeTube is running. Keep this window open while you watch.
echo.
"runtime\bin\java.exe" -Dstdout.encoding=UTF-8 -Dfile.encoding=UTF-8 -cp "lib\*" com.wetube.tv.MainKt
echo.
echo WeTube has stopped.
pause
