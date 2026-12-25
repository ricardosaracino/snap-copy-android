#Requires -Version 5.1
[CmdletBinding()]
param(
  [string]$KeystorePath,
  [string]$KeyAlias = 'snapcopy-release',
  [string]$PasswordFile,
  [string]$SdkPath = $env:ANDROID_HOME,
  [switch]$IncludePlayBundle
)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

$projectRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$buildDirectory = Join-Path $projectRoot 'app/build/outputs/apk/release'
$releaseDirectory = Join-Path $projectRoot 'releases/latest/download'

function Write-SnapCopyArtifact([string]$File, [string]$Directory) {
  $name = [System.IO.Path]::GetFileName($File)
  $output = Join-Path $Directory $name
  $checksum = (Get-FileHash -Algorithm SHA256 -LiteralPath $File).Hash.ToLowerInvariant()
  Set-Content -LiteralPath "$File.sha256" -Value "$checksum  $name" -Encoding ASCII
  New-Item -ItemType Directory -Path $Directory -Force | Out-Null
  Move-Item -LiteralPath $File -Destination $output -Force
  Move-Item -LiteralPath "$File.sha256" -Destination "$output.sha256" -Force
  Write-Output "Ready: $output"
  Write-Output "SHA-256: $checksum"
}

if (-not $KeystorePath) {
  $KeystorePath = Join-Path $projectRoot '.signing/snapcopy-release.p12'
}

if (-not $PasswordFile) {
  $PasswordFile = Join-Path $projectRoot '.signing/release-password.dpapi'
}

if (-not $env:JAVA_HOME -or -not (Test-Path (Join-Path $env:JAVA_HOME 'bin/java.exe'))) {
  throw 'Set JAVA_HOME to your JDK 21 installation before running this script.'
}

if (-not (Test-Path -LiteralPath $KeystorePath -PathType Leaf)) {
  throw "Release keystore not found: $KeystorePath. Restore the existing release key."
}

if (-not $env:SNAPCOPY_KEYSTORE_PASSWORD -and -not (Test-Path -LiteralPath $PasswordFile -PathType Leaf)) {
  throw 'Provide SNAPCOPY_KEYSTORE_PASSWORD or the Windows-protected release-password.dpapi file.'
}

if (-not $SdkPath) {
  $sdkProperty = Get-Content (Join-Path $projectRoot 'local.properties') |
    Where-Object { $_ -match '^sdk\.dir=' } | Select-Object -First 1

  if (-not $sdkProperty) {
    throw 'Set ANDROID_HOME or pass -SdkPath with the Android SDK directory.'
  }

  $SdkPath = $sdkProperty.Substring('sdk.dir='.Length).Replace('\:', ':').Replace('\\', '\')
}

$buildTools = Join-Path $SdkPath 'build-tools/36.0.0'
$zipalign = Join-Path $buildTools 'zipalign.exe'
$apksigner = Join-Path $buildTools 'apksigner.bat'

$tools = @($zipalign, $apksigner)
$tasks = @(':app:assembleRelease', ':app:lintRelease', ':app:testDebugUnitTest')
if ($IncludePlayBundle) {
  $jarsigner = Join-Path $env:JAVA_HOME 'bin/jarsigner.exe'
  $tools += $jarsigner
  $tasks += ':app:bundleRelease'
}

foreach ($tool in $tools) {
  if (-not (Test-Path -LiteralPath $tool -PathType Leaf)) {
    throw "Missing signing tool: $tool"
  }
}

# Resolve caller-supplied relative paths before moving to the project root.
$KeystorePath = (Resolve-Path -LiteralPath $KeystorePath).Path

if (Test-Path -LiteralPath $PasswordFile -PathType Leaf) {
  $PasswordFile = (Resolve-Path -LiteralPath $PasswordFile).Path
}

$temporaryDirectory = $null
$securePassword = $null
$passwordPointer = [IntPtr]::Zero
$previousStorePassword = $env:SNAPCOPY_APK_STORE_PASSWORD
$previousKeyPassword = $env:SNAPCOPY_APK_KEY_PASSWORD

Push-Location $projectRoot

try {

  & (Join-Path $projectRoot 'gradlew.bat') @tasks --console=plain

  if ($LASTEXITCODE -ne 0) {
    throw 'Release build or checks failed.'
  }

  $metadata = Get-Content (Join-Path $buildDirectory 'output-metadata.json') -Raw | ConvertFrom-Json

  if (@($metadata.elements).Count -ne 1 -or $metadata.applicationId -ne 'cc.snapcopy.app') {
    throw 'Expected one universal release APK for cc.snapcopy.app.'
  }

  $release = $metadata.elements[0]
  $unsignedApk = Join-Path $buildDirectory $release.outputFile
  if ($IncludePlayBundle) {
    $unsignedBundle = Join-Path $projectRoot 'app/build/outputs/bundle/release/app-release.aab'
    if (-not (Test-Path -LiteralPath $unsignedBundle -PathType Leaf)) {
      throw 'Gradle did not produce a release bundle.'
    }
    $version = "$($release.versionName)-$($release.versionCode)"
    if ($version -match '[/\\:]') { throw 'Invalid release directory name.' }
    $bundleDirectory = Join-Path $projectRoot "build/play-release/$version"
  }

  & (Join-Path $PSScriptRoot 'check-release-apk.ps1') -ApkPath $unsignedApk -SdkPath $SdkPath

  $temporaryDirectory = Join-Path $buildDirectory ('.signing-' + [guid]::NewGuid().ToString('N'))
  New-Item -ItemType Directory -Path $temporaryDirectory | Out-Null
  $alignedApk = Join-Path $temporaryDirectory 'aligned.apk'
  $signedApk = Join-Path $temporaryDirectory 'snapcopy.apk'

  & $zipalign -f -P 16 4 $unsignedApk $alignedApk

  if ($LASTEXITCODE -ne 0) {
    throw 'APK alignment failed.'
  }

  # Decrypt only for the signing process; never pass passwords on the command line.
  if ($env:SNAPCOPY_KEYSTORE_PASSWORD) {
    $env:SNAPCOPY_APK_STORE_PASSWORD = $env:SNAPCOPY_KEYSTORE_PASSWORD
  } else {
    $securePassword = ConvertTo-SecureString ((Get-Content -LiteralPath $PasswordFile -Raw).Trim())
    $passwordPointer = [System.Runtime.InteropServices.Marshal]::SecureStringToBSTR($securePassword)
    $env:SNAPCOPY_APK_STORE_PASSWORD = [System.Runtime.InteropServices.Marshal]::PtrToStringBSTR($passwordPointer)
  }

  $env:SNAPCOPY_APK_KEY_PASSWORD = if ($env:SNAPCOPY_KEY_PASSWORD) {
    $env:SNAPCOPY_KEY_PASSWORD
  } else {
    $env:SNAPCOPY_APK_STORE_PASSWORD
  }

  & $apksigner sign --ks $KeystorePath --ks-key-alias $KeyAlias --ks-pass env:SNAPCOPY_APK_STORE_PASSWORD --key-pass env:SNAPCOPY_APK_KEY_PASSWORD --v4-signing-enabled false --out $signedApk $alignedApk

  if ($LASTEXITCODE -ne 0) {
    throw 'APK signing failed.'
  }

  if ($IncludePlayBundle) {
    $signedBundle = Join-Path $temporaryDirectory 'app-release.aab'
    $storeOptions = @('-keystore', $KeystorePath, '-storepass:env', 'SNAPCOPY_APK_STORE_PASSWORD')
    & $jarsigner @storeOptions -keypass:env SNAPCOPY_APK_KEY_PASSWORD -signedjar $signedBundle $unsignedBundle $KeyAlias
    if ($LASTEXITCODE -ne 0) { throw 'Play bundle signing failed.' }

    # Verify every entry against the same alias used by the APK.
    & $jarsigner -verify -strict @storeOptions $signedBundle $KeyAlias
    if ($LASTEXITCODE -ne 0) { throw 'Play bundle signature verification failed.' }
  }

  $env:SNAPCOPY_APK_STORE_PASSWORD = $previousStorePassword
  $env:SNAPCOPY_APK_KEY_PASSWORD = $previousKeyPassword

  $verification = & $apksigner verify --verbose --print-certs $signedApk

  if ($LASTEXITCODE -ne 0) {
    throw 'APK signature verification failed.'
  }

  $verification | Write-Output
  $certificate = [regex]::Match(($verification -join "`n"), 'Signer #1 certificate SHA-256 digest: ([0-9a-fA-F]{64})')
  $associations = Get-Content (Join-Path $projectRoot 'assetlinks.json') -Raw | ConvertFrom-Json
  $allowedFingerprints = @($associations | Where-Object {
    $_.target.namespace -eq 'android_app' -and $_.target.package_name -eq $metadata.applicationId
  } | ForEach-Object { $_.target.sha256_cert_fingerprints } | ForEach-Object { $_.Replace(':', '') })

  if (-not $certificate.Success -or $allowedFingerprints -notcontains $certificate.Groups[1].Value) {
    throw 'The signing certificate does not match assetlinks.json.'
  }

  & $zipalign -c -P 16 4 $signedApk

  if ($LASTEXITCODE -ne 0) {
    throw 'Signed APK alignment verification failed.'
  }

  Write-Output "Version: $($release.versionName) (code $($release.versionCode))"
  Write-SnapCopyArtifact -File $signedApk -Directory $releaseDirectory
  if ($IncludePlayBundle) {
    Write-SnapCopyArtifact -File $signedBundle -Directory $bundleDirectory
  }

} finally {

  $env:SNAPCOPY_APK_STORE_PASSWORD = $previousStorePassword
  $env:SNAPCOPY_APK_KEY_PASSWORD = $previousKeyPassword

  if ($passwordPointer -ne [IntPtr]::Zero) {
    [System.Runtime.InteropServices.Marshal]::ZeroFreeBSTR($passwordPointer)
  }

  if ($null -ne $securePassword) {
    $securePassword.Dispose()
  }

  if ($temporaryDirectory -and (Test-Path -LiteralPath $temporaryDirectory)) {
    $staging = Get-Item -LiteralPath $temporaryDirectory -Force
    if ($staging.Parent.FullName -ne [System.IO.Path]::GetFullPath($buildDirectory) -or
        $staging.Name -notmatch '^\.signing-[0-9a-f]{32}$' -or
        $staging.Attributes.HasFlag([System.IO.FileAttributes]::ReparsePoint)) {
      throw 'Unexpected signing directory.'
    }
    Remove-Item -LiteralPath $staging.FullName -Recurse -Force
  }

  Pop-Location
}
