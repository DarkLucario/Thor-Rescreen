# Collects everything a release ships in out\release, ready to attach on GitHub, and copies the APK to release\.
# Run tools\build_apk.ps1 first, and update release\README.md yourself (version and what's new).
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$release = Join-Path $root "out\release"

$files = @(
    "out\ThorRescreen.apk",
    "release\README.md",
    "device-scripts\*.sh",
    "desktop\live_tuner.py",
    "desktop\dtbo_baker.py",
    "docs\GAMMA_MAPPING.md",
    "docs\DISPLAY_FINDINGS.md",
    "docs\TEST_RESULTS.md",
    "docs\screenshot.png",
    "LICENSE"
)
# The hard rule for scripts run from Thor settings (docs\ARCHITECTURE.md).
foreach ($s in Get-ChildItem (Join-Path $root "device-scripts\*.sh")) {
    $t = [IO.File]::ReadAllText($s.FullName)
    $comment = $t.IndexOf(" #")
    $command = if ($comment -lt 0) { $t.Length - 1 } else { $comment + 2 }
    if ($t.IndexOf("`n") -ne $t.Length - 1 -or $t.Length -gt 1024 -or $command -gt 255 -or $t.StartsWith("#")) {
        throw "$($s.Name) breaks the rule for AYN's runner: one row under 1024 characters, its command within 255"
    }
}
if (Test-Path $release) { Remove-Item -Recurse -Force $release }
New-Item -ItemType Directory $release | Out-Null
foreach ($f in $files) {
    $from = Join-Path $root $f
    if (-not (Test-Path $from)) { throw "Missing $from" }
    Copy-Item $from $release -Force
}
# The screenshot is next to the notes there.
$notes = Join-Path $release "README.md"
[IO.File]::WriteAllText($notes, [IO.File]::ReadAllText($notes).Replace("../docs/", ""))
New-Item -ItemType Directory (Join-Path $release "tapmaps") | Out-Null
Copy-Item (Join-Path $root "docs\tapmaps\*.txt") (Join-Path $release "tapmaps") -Force
Copy-Item (Join-Path $root "out\ThorRescreen.apk") (Join-Path $root "release") -Force
Get-ChildItem $release -File | Select-Object Name, Length, LastWriteTime
