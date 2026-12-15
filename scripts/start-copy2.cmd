@echo off
rem A SECOND copy of TixRush, to watch several backend copies work together (no Docker needed):
rem   backend copy 2 on http://localhost:8081  +  its own website on http://localhost:5174
rem
rem Start the normal one first (start-all.cmd) and wait for "Started TixrushApplication", then run this.
rem (Both copies build from the same folder: starting them at the very same moment can trip the build.)
rem
rem Then open http://localhost:5173 (copy 1) and http://localhost:5174 (copy 2) side by side on the same
rem seated event. Hold a seat in one window: it greys out in the other at once, although the other
rem window talks to a different backend copy. That is Redis pub/sub at work. Hover the seat maps
rem "Live" pill to see which copy each window is connected to.
start "TixRush backend copy 2" powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0start-backend.ps1" -Port 8081 -Name copy-2
start "TixRush website copy 2" cmd /c "cd /d "%~dp0..\frontend" && set "BACKEND_URL=http://localhost:8081" && npm.cmd run dev -- --port 5174"
echo.
echo Backend copy 2 and its website are starting in two new windows.
echo Open http://localhost:5174 once the new backend window says "Started TixrushApplication".
