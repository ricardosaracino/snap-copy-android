param(
  [string]$AndroidCli = (Join-Path $HOME '.android\bin\android-cli.exe')
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$output = Join-Path $root "build\screenshots\$([guid]::NewGuid())"
$screens = [ordered]@{
  Home                = 'home.png'
  SelectFiles         = 'before-download.jpg'
  TransferGallery     = 'transfer-gallery.jpg'
  TransferKey         = 'transfer-key.png'
  DownloadComplete    = 'after-download.jpg'
  RetryFailed         = 'retry-failed.jpg'
  Deduplicate         = 'deduplicate.png'
  Theme               = 'theme.png'
  SaveLocation        = 'save-location.png'
  Privacy             = 'privacy.png'
  SetTransferKey      = 'set-transfer-key.png'
  ReviewUploads       = 'review-uploads.jpg'
  ReviewSecureUploads = 'review-secure-uploads.jpg'
  RemoteDeletion      = 'remote-deletion.jpg'
  BurnSettings        = 'burn-settings.jpg'
  Burned              = 'burned.jpg'
  AfterBurn           = 'after-burn.jpg'
  BurnFiles           = 'burn-files.jpg'
  Burning             = 'burning.jpg'
  BurnComplete        = 'burn-complete.png'
}
$listing = @{
  SelectFiles         = '01-select-files.jpg'
  DownloadComplete    = '02-download-complete.jpg'
  ReviewUploads       = '03-review-uploads.jpg'
  ReviewSecureUploads = '04-secure-uploads.jpg'
}

Push-Location -LiteralPath $root
try {
  $targets = $screens.Keys | ForEach-Object {
    "--fqn=cc.snapcopy.app.ui.TransferGalleryPreviewKt.${_}Preview"
  }
  & $AndroidCli preview render :app @targets "--output=$output"
  if ($LASTEXITCODE -ne 0) { throw "Preview rendering failed ($LASTEXITCODE)" }

  # Check every render and prepare the JPEGs before replacing any tracked assets.
  Add-Type -AssemblyName System.Drawing
  $jpeg = [Drawing.Imaging.ImageCodecInfo]::GetImageEncoders() |
    Where-Object MimeType -eq 'image/jpeg'
  $options = [Drawing.Imaging.EncoderParameters]::new(1)
  $options.Param[0] = [Drawing.Imaging.EncoderParameter]::new(
    [Drawing.Imaging.Encoder]::Quality, [long]92
  )
  try {
    foreach ($name in $screens.Keys) {
      $files = @(Get-ChildItem -LiteralPath $output -Recurse -File -Filter "${name}Preview_*.png")
      if ($files.Count -ne 1) { throw "Expected one render for $name, found $($files.Count)" }
      $destination = Join-Path $output $screens[$name]
      $image = [Drawing.Image]::FromFile($files[0].FullName)
      try {
        if ($image.Width -ne 1134 -or $image.Height -ne 2016) {
          throw "Unexpected size for $name ($($image.Width) x $($image.Height))"
        }
        if ($destination.EndsWith('.jpg')) {
          $image.Save($destination, $jpeg, $options)
        } else {
          Copy-Item -LiteralPath $files[0].FullName -Destination $destination
        }
      } finally {
        $image.Dispose()
      }
    }
  } finally {
    $options.Dispose()
  }

  foreach ($name in $screens.Keys) {
    $source = Join-Path $output $screens[$name]
    Copy-Item -LiteralPath $source -Destination 'docs\screenshots'
    if ($listing.ContainsKey($name)) {
      Copy-Item -LiteralPath $source -Destination (Join-Path 'store\phone-screenshots' $listing[$name])
    }
  }
  Write-Output "Updated $($screens.Count) screenshots and $($listing.Count) Google Play images."
} finally {
  Pop-Location
}
