@echo off
rem Builds the mod and puts the finished jar in the "dist" folder. Needs Java 25 (https://adoptium.net).
cd /d "%~dp0"
where java >nul 2>nul || (echo Java is not installed. Install Java 25 first: https://adoptium.net & pause & exit /b 1)
call gradlew.bat build || (echo. & echo The build failed - see the messages above. & pause & exit /b 1)
if not exist dist mkdir dist
copy /Y build\libs\handset-*.jar dist\ >nul
del /Q dist\*-sources.jar 2>nul
echo.
echo Done. Your mod is in the "dist" folder.
echo Put it in your Minecraft mods folder together with Fabric API for 26.2.
pause
