@echo off
rem PotatoCraft 1.1.2 launcher for Windows
cd /d "%~dp0"
if exist "potatocraft-1.1.2.jar" (
    java -Xms128m -Xmx768m -jar potatocraft-1.1.2.jar %*
) else (
    java -Xms128m -Xmx768m -jar target\potatocraft-1.1.2.jar %*
)
if errorlevel 1 pause
