param([string]$IgoRoot = (Join-Path $PSScriptRoot '..\igo-review-overlay'))
$ErrorActionPreference='Stop'
$root=$PSScriptRoot
$src=(Resolve-Path $IgoRoot).Path
$native=Join-Path $root 'app\src\main\jniLibs\arm64-v8a'
$assets=Join-Path $root 'app\src\main\assets\katago'
$private=Join-Path $root '.personal-engine'
New-Item -ItemType Directory -Force $native,$assets,$private | Out-Null
function Copy-Verified([string]$from,[string]$to,[string]$expected){
    if(!(Test-Path $from -PathType Leaf)){throw "Missing: $from"}
    if((Get-FileHash -Algorithm SHA256 $from).Hash.ToLowerInvariant() -ne $expected){throw "Checksum mismatch: $from"}
    Copy-Item -Force $from $to
}
Copy-Verified (Join-Path $src 'app\src\main\jniLibs\arm64-v8a\libkatago.so') (Join-Path $native 'libkatago.so') '4b3be7761136c6f753e8175f304885b6d5b819296830582972dce35d56ef4dc6'
Copy-Verified (Join-Path $src 'third_party\KataGo-models\model.bin.gz.asset\0000.part') (Join-Path $assets 'model.bin.gz.asset') 'f57fddf4672364d385d6ab177364ab819810d1123e229cb2649c4f337a2160b1'
$gpu=Join-Path $src 'app\src\main\jniLibs\arm64-v8a\libkatago_opencl.so'
$gpuSha=Join-Path $src 'third_party\KataGo.opencl.arm64.sha256'
$destGpu=Join-Path $native 'libkatago_opencl.so'
if((Test-Path $gpu) -and (Test-Path $gpuSha)){
    $expected=(Get-Content $gpuSha -Raw).Trim().ToLowerInvariant()
    Copy-Verified $gpu $destGpu $expected
    Set-Content -Encoding ascii (Join-Path $private 'opencl.sha256') $expected
    Write-Host 'OpenCL engine bundled.'
}else{
    if(Test-Path $destGpu){Remove-Item -Force $destGpu}
    Write-Host 'OpenCL unavailable in sibling checkout; using CPU.'
}
$old=Join-Path $root 'app\src\main\assets\dcnn.js'
if(Test-Path $old){Remove-Item -Force $old}
Write-Host 'KataGo and model ready for offline APK.'
