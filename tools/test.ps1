# Runs every test on this PC; no Thor needed. Rust library, app code, desktop tuner.
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } elseif ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else { "$env:LOCALAPPDATA\Android\Sdk" }
$androidJar = Get-ChildItem "$sdk\platforms\*\android.jar" | Sort-Object FullName -Descending | Select-Object -First 1
if (-not $androidJar) { throw "No Android platform found under $sdk\platforms" }
$out = Join-Path $root "android\build-test"
$git = Get-Command git -ErrorAction SilentlyContinue
$sh = if ($git) { Join-Path (Split-Path (Split-Path $git.Source)) "bin\sh.exe" } else { "" }
if (-not $sh -or -not (Test-Path $sh)) { $sh = "sh" }

function Invoke-Step($name, $exe, $arguments) {
    Write-Host "== $name"
    & $exe @arguments
    if ($LASTEXITCODE -ne 0) { throw "$name failed" }
}

Push-Location $root
try {
    Invoke-Step "Rust library" "cargo" @("test", "--quiet", "--manifest-path", "native/Cargo.toml")
    Invoke-Step "Build the library for this PC" "cargo" @("build", "--quiet", "--lib", "--manifest-path", "native/Cargo.toml")

    if (Test-Path $out) { Remove-Item -Recurse -Force $out }
    New-Item -ItemType Directory $out | Out-Null
    # R.java comes from the resources, which these tests don't need: compile only what they reach.
    Invoke-Step "Compile the app tests" "javac" @("--release", "11", "-Xlint:-options", "-d", $out, "-classpath", $androidJar.FullName,
        "-sourcepath", "android/src;android/test", "android/test/com/thor/fix120hz/AppTests.java")
    Invoke-Step "App code" "java" @("-Djava.library.path=native/target/debug", "-Dsh=$sh", "-classpath", "$out;$($androidJar.FullName)",
        "com.thor.fix120hz.AppTests")

    Invoke-Step "Desktop tuner" "python" @("-m", "unittest", "discover", "-s", "desktop")
} finally {
    Pop-Location
}
Write-Host "All tests passed."
