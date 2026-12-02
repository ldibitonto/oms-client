@echo off
rem Jar delle estensioni (alternativa al deploy): caricalo da Estensioni > "Carica jar", vale per tutti i tenant.
call "%~dp0mvnw.cmd" -f "%~dp0pom.xml" -q package -DskipTests
if errorlevel 1 exit /b 1
echo.
echo Jar pronto:
dir /b "%~dp0target\*.jar"
echo Caricalo dalla pagina Estensioni ^> "Carica jar"
pause
