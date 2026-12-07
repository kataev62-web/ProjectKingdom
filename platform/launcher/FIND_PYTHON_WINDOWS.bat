@echo off
rem Shared Python discovery for Kingdom's Windows launch scripts.
rem Sets KINGDOM_PY_CMD in the calling cmd.exe session.
set "KINGDOM_PY_CMD="
if exist "%~dp0runtime\python.exe" (
    "%~dp0runtime\python.exe" -c "import sys; sys.exit(0 if (3,11) <= sys.version_info[:2] <= (3,13) else 1)" >nul 2>&1
    if not errorlevel 1 (
        set "KINGDOM_PY_CMD="%~dp0runtime\python.exe""
        exit /b 0
    )
)
where py >nul 2>&1
if not errorlevel 1 (
    for %%V in (3.13 3.12 3.11) do (
        py -%%V -c "import sys" >nul 2>&1
        if not errorlevel 1 (
            set "KINGDOM_PY_CMD=py -%%V"
            exit /b 0
        )
    )
)
where python >nul 2>&1
if not errorlevel 1 (
    python -c "import sys; sys.exit(0 if (3,11) <= sys.version_info[:2] <= (3,13) else 1)" >nul 2>&1
    if not errorlevel 1 (
        set "KINGDOM_PY_CMD=python"
        exit /b 0
    )
)
where python3 >nul 2>&1
if not errorlevel 1 (
    python3 -c "import sys; sys.exit(0 if (3,11) <= sys.version_info[:2] <= (3,13) else 1)" >nul 2>&1
    if not errorlevel 1 (
        set "KINGDOM_PY_CMD=python3"
        exit /b 0
    )
)
exit /b 1
