@echo off
chcp 65001 >nul
title IPTV TV APK olustur
cd /d "%~dp0android-tv"
set "JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-25.0.4.7-hotspot"
call "%USERPROFILE%\.omp-android\gradle-9.3.1\bin\gradle.bat" assembleDebug || (echo. & echo DERLEME BASARISIZ & pause & exit /b 1)
copy /y "app\build\outputs\apk\debug\app-debug.apk" "..\tv.apk" >nul
echo.
echo Hazir: %~dp0tv.apk
pause
