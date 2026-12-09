@echo off
setlocal
cd /d "%~dp0"
if not exist ".venv\Scripts\python.exe" (
    echo [INFO] Virtuelle Umgebung fehlt - starte install.bat ...
    call "%~dp0install.bat"
    if errorlevel 1 (
        pause
        exit /b 1
    )
)
".venv\Scripts\python.exe" "%~dp0main.py" %*
if errorlevel 1 (
    echo.
    echo [FEHLER] Crusher Bass Control wurde mit einem Fehler beendet.
    pause
)
