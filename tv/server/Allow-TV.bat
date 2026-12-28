@echo off
setlocal
set "SELF=%~f0"
set "JAVA=%~dp0runtime\bin\java.exe"
if not exist "%JAVA%" (
  echo Put this file in the WeTube-TV folder, next to WeTube.bat, then open it again.
  pause
  exit /b 1
)
net session >nul 2>&1
if errorlevel 1 (
  powershell -NoProfile -Command "Start-Process -FilePath $env:SELF -Verb RunAs"
  exit /b
)
rem A "Cancel" on the firewall question leaves a blocking rule for this java.exe, which wins over any allow rule.
netsh advfirewall firewall delete rule name=all dir=in program="%JAVA%" >nul
netsh advfirewall firewall delete rule name="WeTube TV" >nul
netsh advfirewall firewall add rule name="WeTube TV" dir=in action=allow protocol=TCP localport=80,8787 remoteip=localsubnet program="%JAVA%" profile=any
if errorlevel 1 (echo Could not change the firewall.) else (echo Done. Open the address on the TV again.)
pause
