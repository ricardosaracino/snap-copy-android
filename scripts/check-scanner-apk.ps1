#Requires -Version 5.1
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string]$ApkPath,
    [Parameter(Mandatory = $true)]
    [string]$SdkPath
)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$analyzer = Join-Path $SdkPath 'cmdline-tools/latest/bin/apkanalyzer.bat'
if (-not (Test-Path -LiteralPath $analyzer -PathType Leaf)) {
    throw 'Install Android SDK Command-line Tools (latest) to check scanner release packaging.'
}
$ApkPath = (Resolve-Path -LiteralPath $ApkPath).Path

# These manifest-registered classes are instantiated reflectively by ML Kit.
# Check the packaged DEX, since debug tests cannot detect release-only R8 removal.
$registrars = @(
    'com.google.mlkit.common.internal.CommonComponentRegistrar',
    'com.google.mlkit.vision.common.internal.VisionCommonRegistrar',
    'com.google.mlkit.vision.barcode.internal.BarcodeRegistrar'
)
foreach ($registrar in $registrars) {
    $code = & $analyzer dex code --class $registrar $ApkPath
    if ($LASTEXITCODE -ne 0) { throw "Could not inspect scanner component: $registrar" }
    if (($code -join "`n") -notmatch '(?m)^\s*\.method public constructor <init>\(\)V\s*$') {
        throw "Scanner constructor missing from APK: $registrar. Check app/proguard-rules.pro."
    }
    Write-Output "Verified scanner constructor: $registrar"
}
