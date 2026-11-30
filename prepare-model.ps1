$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
$dest = Join-Path $PSScriptRoot 'app\src\main\assets\dcnn.js'
$cache = Join-Path $PSScriptRoot '.personal-model'
$version = '3.0.1'
$node = Get-Command node.exe -ErrorAction Stop
$npm = Get-Command npm.cmd -ErrorAction Stop
if (Test-Path $dest) {
    & $node.Source scripts\check-model.js $dest
    if ($LASTEXITCODE -ne 0) { throw 'Existing model failed validation. Delete dcnn.js and retry.' }
    Write-Host 'Personal model already bundled.'
    exit 0
}
New-Item -ItemType Directory -Force -Path $cache | Out-Null
# npm verifies registry package integrity. Do not execute lifecycle scripts.
& $npm.Source pack "dcnn-eval@$version" --ignore-scripts --pack-destination $cache
if ($LASTEXITCODE -ne 0) { throw "Published dcnn-eval@$version package could not be obtained." }
$tgz = Join-Path $cache "dcnn-eval-$version.tgz"
& tar.exe -xf $tgz -C $cache package/.bin/dcnn.js
if ($LASTEXITCODE -ne 0) { throw 'Published package has no bundled model at package/.bin/dcnn.js.' }
$asset = Join-Path $cache 'package\.bin\dcnn.js'
if (!(Test-Path $asset) -or (Get-Item $asset).Length -lt 100000) { throw 'Model is missing or incomplete.' }
& $node.Source scripts\check-model.js $asset
if ($LASTEXITCODE -ne 0) { throw 'Published model failed the value/policy smoke test.' }
Copy-Item $asset $dest
Get-FileHash $dest -Algorithm SHA256
Write-Host 'Model copied into APK assets for personal use. No runtime download.'
