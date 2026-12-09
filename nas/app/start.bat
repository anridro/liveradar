@echo off
rem Live Monitor - zapusk na Windows. Nuzhen Node.js LTS: https://nodejs.org
cd /d "%~dp0"
title Live Monitor
where node >nul 2>nul
if errorlevel 1 (
  echo Node.js not found. Install Node.js LTS from https://nodejs.org and run again.
  start "" https://nodejs.org
  pause
  exit /b 1
)
if not exist config.env (
  copy config.example.env config.env >nul
  echo config.env created. Fill in TELEGRAM_BOT_TOKEN, save the file and run start.bat again.
  start "" notepad config.env
  pause
  exit /b 0
)
:loop
node server.js
echo Server stopped. Restart in 10 seconds... Close this window to stop.
timeout /t 10 /nobreak >nul
goto loop
