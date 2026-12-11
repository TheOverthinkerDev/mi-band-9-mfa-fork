# Builds the Band OTP APK. Uses a JDK 17 that Gradle downloaded, if there is one, and a temp folder inside the project.
$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$jdk = Join-Path $env:USERPROFILE '.gradle\jdks\eclipse_adoptium-17-amd64-windows.2'
if (Test-Path $jdk) { $env:JAVA_HOME = $jdk }
$tmp = Join-Path $root '.gradle-tmp'
New-Item -ItemType Directory -Force $tmp | Out-Null
$env:TMP = $tmp; $env:TEMP = $tmp
$env:JAVA_TOOL_OPTIONS = "-Djdk.net.unixdomain.tmpdir=$tmp -Djava.io.tmpdir=$tmp"
Set-Location $root
& .\gradlew.bat --no-daemon :app:assembleRelease @args
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
Get-ChildItem "$root\app\build\outputs\apk\release\*.apk" | ForEach-Object { Write-Host "OUT: $($_.FullName)" }
