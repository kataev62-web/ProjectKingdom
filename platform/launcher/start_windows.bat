@echo off
setlocal EnableExtensions
cd /d "%~dp0"
chcp 65001 >nul 2>&1
set "KINGDOM_LOG=%TEMP%\ProjectKingdom_launcher_install.log"
echo [Project Kingdom] Windows launcher - startup check
call "%~dp0FIND_PYTHON_WINDOWS.bat"
if errorlevel 1 goto no_python
%KINGDOM_PY_CMD% -c "import sys;print('Python:',sys.version.split()[0]);print('Interpreter:',sys.executable)"
if errorlevel 1 goto no_python
rem Never reinstall dependencies on every launch if already present.
%KINGDOM_PY_CMD% -c "import PIL, minecraft_launcher_lib" >nul 2>&1
if not errorlevel 1 goto launch

echo [Project Kingdom] Required Python libraries are missing.
echo [Project Kingdom] Checking pip...
%KINGDOM_PY_CMD% -m pip --version >nul 2>&1
if errorlevel 1 (
    %KINGDOM_PY_CMD% -m ensurepip --upgrade >"%KINGDOM_LOG%" 2>&1
    if errorlevel 1 goto no_pip
)
echo [Project Kingdom] Installing required libraries (one time only)...
echo Installing requirements-core.txt >"%KINGDOM_LOG%"
%KINGDOM_PY_CMD% -m pip install --disable-pip-version-check --prefer-binary -r requirements-core.txt >>"%KINGDOM_LOG%" 2>&1
if errorlevel 1 goto pip_error
%KINGDOM_PY_CMD% -c "import PIL,minecraft_launcher_lib" >nul 2>&1
if errorlevel 1 goto pip_error

:launch
echo [Project Kingdom] Starting launcher...
%KINGDOM_PY_CMD% launcher.py
if errorlevel 1 (
    echo.
    echo [ERROR] Launcher exited with an error. Copy the message above when asking for help.
    pause
    exit /b 1
)
exit /b 0

:no_python
echo.
echo [ERROR] Working Python 3.10-3.13 not found on this PC.
echo The word 'Python' by itself can mean the Microsoft Store shortcut was launched.
echo Install 64-bit Python 3.11 or 3.12 from https://www.python.org/downloads/windows/
echo During setup check "Add python.exe to PATH".
echo If needed disable Windows App Execution Aliases for python.exe and python3.exe.
echo Then close this window and run start_windows.bat again.
echo Read INSTALL_HELP_RU.txt in this folder.
pause
exit /b 2

:no_pip
echo.
echo [ERROR] Python is installed but pip is not available.
echo Installation log: "%KINGDOM_LOG%"
type "%KINGDOM_LOG%"
echo You can repair Python using the official Windows installer with pip enabled.
pause
exit /b 3

:pip_error
echo.
echo [ERROR] Dependency installation failed. Actual pip error follows:
type "%KINGDOM_LOG%"
echo.
echo Log file: "%KINGDOM_LOG%"
echo If errors mention DNS, timeout or ProxyError, check Internet, VPN or firewall.
echo If errors mention no matching distribution, check Python version and 64-bit installation.
pause
exit /b 4
