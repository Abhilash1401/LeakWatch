@echo off
setlocal

cd /d "%~dp0"
if errorlevel 1 (
    echo Could not open the LeakWatch folder.
    pause
    exit /b 1
)

where java >nul 2>nul
if errorlevel 1 (
    echo Java 17 or newer was not found. Install a JDK and add java to PATH.
    pause
    exit /b 1
)

if not exist "%~dp0LeakWatch.jar" (
    echo LeakWatch.jar was not found. Make sure this file is in the project folder.
    pause
    exit /b 1
)

java -jar "%~dp0LeakWatch.jar" --mode=GUI
if errorlevel 1 (
    echo LeakWatch did not start successfully. Check the message above.
    pause
    exit /b 1
)

endlocal
