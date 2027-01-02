param([string]$OutputDirectory)

$ErrorActionPreference = 'Stop'
$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$csc = 'C:\Windows\Microsoft.NET\Framework64\v4.0.30319\csc.exe'
if (-not (Test-Path -LiteralPath $csc)) {
    throw "未找到 .NET Framework 4.x 编译器: $csc"
}

$outDir = if ($OutputDirectory) {
    [IO.Path]::GetFullPath($OutputDirectory)
} else {
    Join-Path $scriptDir 'bin'
}
[IO.Directory]::CreateDirectory($outDir) | Out-Null
$outExe = Join-Path $outDir 'CS2模组更新器.exe'

$sources = @(
    (Join-Path $scriptDir 'Program.cs'),
    (Join-Path $scriptDir 'UpdaterConfig.cs'),
    (Join-Path $scriptDir 'GitHubSyncEngine.cs'),
    (Join-Path $scriptDir 'ClientManifest.cs'),
    (Join-Path $scriptDir 'ClientManifestTests.cs'),
    (Join-Path $scriptDir 'BundleRecovery.cs'),
    (Join-Path $scriptDir 'SelfUpdateEngine.cs'),
    (Join-Path $scriptDir 'MainForm.cs')
)

$manifest = Join-Path $scriptDir 'app.manifest'
$clientList = Join-Path $outDir 'client-manifest.json'
& python -X utf8 (Join-Path $scriptDir '../../工具/release_manifest.py') --client-manifest $clientList
if ($LASTEXITCODE -ne 0) { throw '客户端发布清单生成失败。' }

& $csc /nologo /target:winexe /optimize+ /platform:anycpu /utf8output /codepage:65001 `
    "/out:$outExe" `
    "/resource:$clientList,client-manifest.json" `
    "/win32manifest:$manifest" `
    /r:System.dll `
    /r:System.Core.dll `
    /r:System.Drawing.dll `
    /r:System.Windows.Forms.dll `
    /r:System.Net.Http.dll `
    /r:System.Web.Extensions.dll `
    /r:System.IO.Compression.dll `
    /r:System.IO.Compression.FileSystem.dll `
    @sources

if ($LASTEXITCODE -ne 0) {
    throw "编译失败，退出码: $LASTEXITCODE"
}

$fi = Get-Item -LiteralPath $outExe
$exeBytes = [System.IO.File]::ReadAllBytes($outExe)
$sha256Alg = [System.Security.Cryptography.SHA256]::Create()
try {
    $hash = ([System.BitConverter]::ToString($sha256Alg.ComputeHash($exeBytes)) -replace '-', '').ToLowerInvariant()
} finally {
    $sha256Alg.Dispose()
}

# Extract AppVersion from GitHubSyncEngine.cs (single source of truth)
$engineSrc = Get-Content -LiteralPath (Join-Path $scriptDir 'GitHubSyncEngine.cs') -Raw -Encoding UTF8
$verMatch = [regex]::Match($engineSrc, 'AppVersion\s*=\s*"([^"]+)"')
if (-not $verMatch.Success) {
    throw "无法从 GitHubSyncEngine.cs 解析 AppVersion"
}
$appVer = $verMatch.Groups[1].Value

# Compute Git Blob SHA-1 ("blob <len>\0<bytes>")
$headerBytes = [System.Text.Encoding]::ASCII.GetBytes("blob $($exeBytes.Length)`0")
$sha1Alg = [System.Security.Cryptography.SHA1]::Create()
try {
    [void]$sha1Alg.TransformBlock($headerBytes, 0, $headerBytes.Length, $null, 0)
    [void]$sha1Alg.TransformFinalBlock($exeBytes, 0, $exeBytes.Length)
    $gitSha1 = ([System.BitConverter]::ToString($sha1Alg.Hash) -replace '-', '').ToLowerInvariant()
} finally {
    $sha1Alg.Dispose()
}

$metaPath = Join-Path $outDir 'updater-version.json'
$metaJson = "{`n  `"version`": `"$appVer`",`n  `"file`": `"更新器/CS2模组更新器.exe`",`n  `"sha256`": `"$hash`",`n  `"git_blob_sha1`": `"$gitSha1`",`n  `"size`": $($fi.Length)`n}`n"
[System.IO.File]::WriteAllText($metaPath, $metaJson, (New-Object System.Text.UTF8Encoding($false)))

& python -X utf8 (Join-Path $scriptDir '../../工具/release_manifest.py') --updater-dir $outDir
if ($LASTEXITCODE -ne 0) { throw '更新器内嵌清单或发布元数据校验失败。' }

Write-Output "BUILD_OK: $($fi.FullName) (v$appVer, $($fi.Length) bytes, sha256:$hash, git_sha1:$gitSha1)"
Write-Output "META_OK: $metaPath"
