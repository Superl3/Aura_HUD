@echo off
setlocal
cd /d "%~dp0"
chcp 65001 >nul
set PYTHONUTF8=1
python -B lab.py survey
if not errorlevel 1 start "" explorer.exe "%CD%\results"
pause
