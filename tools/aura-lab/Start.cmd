@echo off
cd /d "%~dp0"
python -B optimizer.py
if errorlevel 1 pause
