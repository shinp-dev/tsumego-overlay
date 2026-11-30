# Fetch the exact upstream 19x19 FTL reference model for local development.
# This does NOT install or activate a replacement Android engine.
$ErrorActionPreference = 'Stop'
$root = Join-Path $PSScriptRoot '..\..'
$out = Join-Path $root '.personal-rzs'
New-Item -ItemType Directory -Force $out | Out-Null
$revision = '325e0ecd506dfebd547a9d7329829a9d8c1b7b12'
$base = "https://raw.githubusercontent.com/rockmanray/rzone/$revision/database/dcnn/model_19"
function Get-GitBlobSha([string]$file) {
    $bytes = [System.IO.File]::ReadAllBytes($file)
    $prefix = [System.Text.Encoding]::ASCII.GetBytes("blob $($bytes.Length)" + [char]0)
    $sha = [System.Security.Cryptography.SHA1]::Create()
    try {
        [void]$sha.TransformBlock($prefix,0,$prefix.Length,$prefix,0)
        [void]$sha.TransformFinalBlock($bytes,0,$bytes.Length)
        return ([System.BitConverter]::ToString($sha.Hash)).Replace('-','').ToLowerInvariant()
    } finally { $sha.Dispose() }
}
$assets = @(
    @{ Name='Zero19_5Bx64_FTL.pb'; Sha='1e1d4e230cb3341a6cf8c3b98468a48897cc3ccb' },
    @{ Name='19_FTL_weight.pb'; Sha='babff747d4001fc12c51ce04fa867bccb9b91d59' }
)
foreach ($a in $assets) {
    $dest = Join-Path $out $a.Name
    if (!(Test-Path $dest) -or (Get-GitBlobSha $dest) -ne $a.Sha) {
        $tmp = "$dest.tmp"
        try {
            Invoke-WebRequest -UseBasicParsing -Uri "$base/$($a.Name)" -OutFile $tmp
            if ((Get-GitBlobSha $tmp) -ne $a.Sha) { throw "Git blob SHA mismatch: $($a.Name)" }
            Move-Item -Force $tmp $dest
        } finally { if (Test-Path $tmp) { Remove-Item -Force $tmp } }
    }
    Write-Host "Verified $($a.Name) $($a.Sha)"
}
Write-Host 'Reference files ready locally. Android engine is not switched.'
