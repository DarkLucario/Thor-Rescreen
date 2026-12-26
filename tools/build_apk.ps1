# Builds out\ThorRescreen.apk: Rust library, resources, Java, then signing. No Gradle.
# Needs the Android SDK (with an NDK), a JDK, Python, and: rustup target add aarch64-linux-android
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$native = Join-Path $root "native"
$and = Join-Path $root "android"
$out = Join-Path $root "out"
$build = Join-Path $and "build"

$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } elseif ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else { "$env:LOCALAPPDATA\Android\Sdk" }
$ndkDir = Get-ChildItem "$sdk\ndk" -Directory | Where-Object { Test-Path "$($_.FullName)\toolchains\llvm\prebuilt" } | Sort-Object Name -Descending | Select-Object -First 1
if (-not $ndkDir) { throw "No Android NDK found under $sdk\ndk" }
$clang = Get-ChildItem "$($ndkDir.FullName)\toolchains\llvm\prebuilt\*\bin\aarch64-linux-android*-clang.cmd" | Sort-Object Name -Descending | Select-Object -First 1
if (-not $clang) { throw "No aarch64-linux-android clang linker found in $($ndkDir.FullName)" }
$env:CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER = $clang.FullName

$btDir = Get-ChildItem "$sdk\build-tools" -Directory | Sort-Object Name -Descending | Select-Object -First 1
$bt = $btDir.FullName
$platDir = Get-ChildItem "$sdk\platforms" -Directory | Sort-Object Name -Descending | Select-Object -First 1
$androidJar = Join-Path $platDir.FullName "android.jar"

$javacCmd = (Get-Command javac -ErrorAction SilentlyContinue)
$jdk = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME "bin" } elseif ($javacCmd) { Split-Path -Parent $javacCmd.Source } else { "C:\Program Files\Eclipse Adoptium\jdk-21.0.12.101-hotspot\bin" }

Push-Location $native
cargo build --target aarch64-linux-android --release
$code = $LASTEXITCODE
Pop-Location
if ($code -ne 0) { exit $code }

Remove-Item -Recurse -Force $build -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path "$build\res_compiled", "$build\classes", "$build\dex", "$build\apk\lib\arm64-v8a", "$build\gen" | Out-Null

& "$bt\aapt2.exe" compile --dir "$and\res" -o "$build\res_compiled"
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

$flatFiles = @(Get-ChildItem "$build\res_compiled\*.flat" | ForEach-Object { $_.FullName })
& "$bt\aapt2.exe" link -I $androidJar --manifest "$and\AndroidManifest.xml" -A "$and\assets" -o "$build\base.apk" --java "$build\gen" @flatFiles
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

$javaFiles = @(Get-ChildItem -Recurse -Filter *.java "$build\gen", "$and\src" | ForEach-Object { $_.FullName })
& "$jdk\javac.exe" --release 11 -classpath $androidJar -d "$build\classes" @javaFiles
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

$classFiles = @(Get-ChildItem -Recurse "$build\classes\*.class" | ForEach-Object { $_.FullName })
& "$bt\d8.bat" --min-api 29 --lib $androidJar --output "$build\dex" @classFiles
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Copy-Item "$native\target\aarch64-linux-android\release\libthor_120hz.so" "$build\apk\lib\arm64-v8a\libthor_120hz.so" -Force
python -c "
import zipfile
with zipfile.ZipFile(r'$build\base.apk', 'a') as z:
    z.write(r'$build\dex\classes.dex', 'classes.dex')
    z.write(r'$build\apk\lib\arm64-v8a\libthor_120hz.so', 'lib/arm64-v8a/libthor_120hz.so')
    # A program, not a library. Android only installs files with a library's name.
    z.write(r'$native\target\aarch64-linux-android\release\thor_color', 'lib/arm64-v8a/libthor_color.so')
"
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

& "$bt\zipalign.exe" -f 4 "$build\base.apk" "$build\aligned.apk"
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

# Keep this file: Android only updates an installed app if the new APK has the same signature.
$ks = "$and\debug.keystore"
if (-not (Test-Path $ks)) {
    & "$jdk\keytool.exe" -genkeypair -v -keystore $ks -storepass android -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US"
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
}

New-Item -ItemType Directory -Force -Path $out | Out-Null
$outApk = "$out\ThorRescreen.apk"
& "$bt\apksigner.bat" sign --ks $ks --ks-pass pass:android --key-pass pass:android --out $outApk "$build\aligned.apk"
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Write-Host "Built APK: $outApk"
