@echo off
chcp 65001 >nul 2>&1
cd /d "%~dp0"
set "PATH=%~dp0runtime;%~dp0runtime\Scripts;%PATH%"
"%~dp0runtime\python.exe" "%~dp0app\main.py" %*
echo.
pause
