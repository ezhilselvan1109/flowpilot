@echo off
setlocal enabledelayedexpansion
rem Windows launcher wrapper for FLOWPILOT executable shaded JAR (TASK-101, DOC-901).

for %%I in ("%~dp0..") do set "ROOT_DIR=%%~fI"
set "JAR_PATH="

if defined FLOWPILOT_JAR (
    set "JAR_PATH=%FLOWPILOT_JAR%"
) else (
    for %%D in ("%ROOT_DIR%\flowpilot-cli\target" "%ROOT_DIR%\lib" "%ROOT_DIR%") do (
        if not defined JAR_PATH if exist "%%~D" (
            for %%F in ("%%~D\flowpilot-cli-*.jar") do (
                if not defined JAR_PATH (
                    set "CAND_NAME=%%~nxF"
                    if /I not "!CAND_NAME:~0,9!"=="original-" if /I not "!CAND_NAME:~-12!"=="-sources.jar" if /I not "!CAND_NAME:~-12!"=="-javadoc.jar" (
                        set "JAR_PATH=%%~fF"
                    )
                )
            )
        )
    )
)

if not defined JAR_PATH (
    echo Error: FLOWPILOT shaded JAR not found. Build with: mvn -pl flowpilot-cli -am package 1>&2
    exit /b 1
)
if not exist "%JAR_PATH%" (
    echo Error: Specified FLOWPILOT_JAR does not exist: %JAR_PATH% 1>&2
    exit /b 1
)

set "JAVA_EXE="
if defined JAVA_HOME (
    if exist "%JAVA_HOME%\bin\java.exe" (
        set "JAVA_EXE=%JAVA_HOME%\bin\java.exe"
    ) else (
        echo Error: Specified JAVA_HOME does not contain bin\java.exe: %JAVA_HOME% 1>&2
        exit /b 1
    )
) else (
    where java >nul 2>nul
    if not errorlevel 1 (
        set "JAVA_EXE=java"
    )
)
if not defined JAVA_EXE (
    echo Error: Java 21+ runtime not found. Set JAVA_HOME or add java.exe to PATH. 1>&2
    exit /b 1
)

"%JAVA_EXE%" -jar "%JAR_PATH%" %*
set "EXIT_CODE=%ERRORLEVEL%"
endlocal & exit /b %EXIT_CODE%
