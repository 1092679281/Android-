# R27 local release build. Requires Android SDK, JDK, and keystore.properties.
# Never sends a key or password to the network. Requires the R23 long-term signer.
param(
    [string]$ExpectedCertSha256 = '44368f6b284b613c5e297d305dbe09f1fd684cf930fce3bebe809c4460b31512'
)
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
if ($ExpectedCertSha256 -notmatch '^[0-9a-fA-F]{64}$') { throw 'Expected certificate SHA-256 must contain exactly 64 hex characters.' }
if (!(Test-Path 'keystore.properties')) { throw 'Missing private keystore.properties. Configure your existing signing key locally; never commit it.' }
$sdk = $env:ANDROID_HOME
if (!$sdk) { $sdk = $env:ANDROID_SDK_ROOT }
if (!$sdk) { throw 'Set ANDROID_HOME to your Android SDK directory.' }
$signer = Join-Path $sdk 'build-tools\35.0.0\apksigner.bat'
$aapt = Join-Path $sdk 'build-tools\35.0.0\aapt.exe'
if (!(Test-Path $signer) -or !(Test-Path $aapt)) { throw 'Install Android SDK Build Tools 35.0.0.' }
& .\gradlew.bat --no-daemon spotlessApply spotlessCheck :app:testStandardDebugUnitTest :app:testRemoteDebugUnitTest :app:lintStandardDebug -Pmcarplay.requireReleaseSigning=true -Pmcarplay.releaseTag=v0.1.14-test.1 :app:assembleStandardRelease
if ($LASTEXITCODE -ne 0) { throw 'Gradle verification/build failed.' }
$apk = 'app\build\outputs\apk\standard\release\app-standard-release.apk'
if (!(Test-Path $apk)) { throw 'Release APK missing.' }
$verify = & $signer verify --verbose --print-certs $apk
if ($LASTEXITCODE -ne 0) { throw 'APK signature verification failed.' }
$verify | Write-Output
$cert = @($verify | Select-String '^Signer #\d+ certificate SHA-256 digest:\s*([0-9a-fA-F]{64})\s*$')
if ($cert.Count -ne 1 -or $cert[0].Matches[0].Groups[1].Value.ToLowerInvariant() -ne $ExpectedCertSha256.ToLowerInvariant()) { throw 'Certificate mismatch: cannot claim in-place upgrade. APK not copied to dist.' }
$meta = & $aapt dump badging $apk
if ($LASTEXITCODE -ne 0 -or !($meta | Select-String "^package: name='com\.mcarplay\.app' versionCode='1140000'")) { throw 'Unexpected package name or versionCode.' }
New-Item -ItemType Directory -Force dist | Out-Null
$out = 'dist\mcarplay-0.1.14.apk'
Copy-Item $apk $out -Force
Get-FileHash $out -Algorithm SHA256
Write-Output 'Signed APK verified against expected certificate and package/version.'
