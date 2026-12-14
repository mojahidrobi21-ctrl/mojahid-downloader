@echo off
chcp 65001 >nul
title Mojahid Downloader - PC
cd /d "%~dp0"

echo ============================================
echo   Mojahid Downloader (PC) - Developer: Mujahid
echo ============================================
echo.

rem --- Python ache kina dekho ---
set "PY="
where py >nul 2>nul && set "PY=py -3"
if not defined PY where python >nul 2>nul && set "PY=python"
if not defined PY (
    echo [Somossa] Computer-e Python nai.
    echo Ekbar Python install korte hobe, tarpor ar lagbe na.
    echo.
    echo 1. Ekhon browser-e python.org khulbe
    echo 2. Boro "Download Python" button-e click kore install korun
    echo 3. Install-er somoy niche "Add Python to PATH" tick dite vulben na
    echo 4. Tarpor abar ei file-e double-click korun
    echo.
    start https://www.python.org/downloads/
    pause
    exit /b 1
)

rem --- yt-dlp python package ache kina (engine exe na thakle backup) ---
%PY% -c "import yt_dlp" >nul 2>nul
if errorlevel 1 (
    if not exist "tools\yt-dlp.exe" (
        echo Prothombar-er jonno download engine ana hocche, internet lagbe...
        %PY% -m pip install --quiet --upgrade yt-dlp
    )
)

echo App khulche... prothombar engine namte ektu somoy lagte pare.
where pyw >nul 2>nul && (start "" pyw -3 "app\mojahid_downloader.py" & exit /b 0)
where pythonw >nul 2>nul && (start "" pythonw "app\mojahid_downloader.py" & exit /b 0)
start "" %PY% "app\mojahid_downloader.py"
exit /b 0
