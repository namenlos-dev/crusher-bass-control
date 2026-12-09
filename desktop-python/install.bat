@echo off
setlocal EnableExtensions EnableDelayedExpansion

cd /d "%~dp0"

echo ============================================================
echo   Crusher Bass Control - Windows Installer
echo ============================================================

set "PYTHON_CMD="

:: 1. Check for existing Python 3.10+ via py launcher or python in PATH
where py >nul 2>&1
if %errorlevel%==0 (
    py -3 -c "import sys; raise SystemExit(0 if sys.version_info >= (3, 10) else 1)" >nul 2>&1
    if !errorlevel!==0 (
        set "PYTHON_CMD=py -3"
    )
)

if not defined PYTHON_CMD (
    where python >nul 2>&1
    if %errorlevel%==0 (
        python -c "import sys; raise SystemExit(0 if sys.version_info >= (3, 10) else 1)" >nul 2>&1
        if !errorlevel!==0 (
            set "PYTHON_CMD=python"
        )
    )
)

:: 2. Install Python 3.12 automatically if not found
if not defined PYTHON_CMD (
    echo [INFO] Python 3.10+ wurde nicht gefunden. Installiere Python 3.12 automatisch...
    where winget >nul 2>&1
    if !errorlevel!==0 (
        winget install -e --id Python.Python.3.12 --scope user --accept-package-agreements --accept-source-agreements
    ) else (
        echo [INFO] winget nicht verfuegbar - lade offiziellen Python-Installer herunter...
        powershell -NoProfile -ExecutionPolicy Bypass -Command ^
            "$url = 'https://www.python.org/ftp/python/3.12.8/python-3.12.8-amd64.exe'; " ^
            "$out = Join-Path $env:TEMP 'python-3.12.8-amd64.exe'; " ^
            "Invoke-WebRequest -Uri $url -OutFile $out; " ^
            "Start-Process -FilePath $out -ArgumentList '/quiet InstallAllUsers=0 PrependPath=1 Include_pip=1' -Wait"
    )

    :: Refresh PATH from registry & check common install locations
    for /f "tokens=2*" %%A in ('reg query "HKCU\Environment" /v Path 2^>nul') do set "USER_PATH=%%B"
    if defined USER_PATH set "PATH=!USER_PATH!;!PATH!"

    if exist "%LocalAppData%\Programs\Python\Python312\python.exe" (
        set "PYTHON_CMD=%LocalAppData%\Programs\Python\Python312\python.exe"
    ) else (
        where py >nul 2>&1
        if !errorlevel!==0 (
            set "PYTHON_CMD=py -3"
        ) else (
            where python >nul 2>&1
            if !errorlevel!==0 set "PYTHON_CMD=python"
        )
    )
)

if not defined PYTHON_CMD (
    echo [FEHLER] Python konnte nicht automatisch gefunden oder installiert werden.
    echo Bitte installiere Python 3.12 von https://www.python.org/downloads/ und starte install.bat erneut.
    pause
    exit /b 1
)

echo [OK] Verwende Python: %PYTHON_CMD%

:: 3. Run unified installer (venv, pip upgrade, requirements.txt, all OS launchers)
%PYTHON_CMD% "%~dp0install.py"
if errorlevel 1 (
    echo.
    echo [FEHLER] Installation fehlgeschlagen.
    pause
    exit /b 1
)

echo.
pause
endlocal
