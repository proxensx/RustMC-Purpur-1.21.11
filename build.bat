@echo off
title Build RustMC - Purpur 1.21.11
echo Budowanie RustMC...
mvn clean package
echo.
if errorlevel 1 (
    echo BLAD: kompilacja nie powiodla sie.
) else (
    echo GOTOWE: target\RustMC-Purpur-1.21.11.jar
)
pause
