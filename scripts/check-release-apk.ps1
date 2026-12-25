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
  throw 'Install Android SDK Command-line Tools (latest) to check release packaging.'
}

$ApkPath = (Resolve-Path -LiteralPath $ApkPath).Path

# ML Kit and JNA use reflection. Debug tests cannot detect constructors removed by R8.
$classes = @(
  'com.google.mlkit.common.internal.CommonComponentRegistrar',
  'com.google.mlkit.vision.common.internal.VisionCommonRegistrar',
  'com.google.mlkit.vision.barcode.internal.BarcodeRegistrar',
  'com.sun.jna.ptr.IntByReference'
)

foreach ($className in $classes) {
  $code = & $analyzer dex code --class $className $ApkPath

  if ($LASTEXITCODE -ne 0) {
    throw "Could not inspect $className in the release APK"
  }

  if (($code -join "`n") -notmatch '(?m)^\s*\.method public constructor <init>\(\)V\s*$') {
    throw "Missing public no-argument constructor for $className in the APK. Check app/proguard-rules.pro."
  }

  Write-Output "Verified public no-argument constructor for $className"
}
