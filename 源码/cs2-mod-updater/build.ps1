$ErrorActionPreference = 'Stop'
$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$csc = 'C:\Windows\Microsoft.NET\Framework64\v4.0.30319\csc.exe'
if (-not (Test-Path -LiteralPath $csc)) {
    throw "未找到 .NET Framework 4.x 编译器: $csc"
}

$outDir = Join-Path $scriptDir 'bin'
New-Item -ItemType Directory -Path $outDir -Force | Out-Null
$outExe = Join-Path $outDir 'CS2模组更新器.exe'

$sources = @(
    (Join-Path $scriptDir 'Program.cs'),
    (Join-Path $scriptDir 'UpdaterConfig.cs'),
    (Join-Path $scriptDir 'GitHubSyncEngine.cs'),
    (Join-Path $scriptDir 'MainForm.cs')
)

$manifest = Join-Path $scriptDir 'app.manifest'

& $csc /nologo /target:winexe /optimize+ /platform:anycpu /utf8output /codepage:65001 `
    "/out:$outExe" `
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
$hash = (Get-FileHash -LiteralPath $outExe -Algorithm SHA256).Hash.ToLowerInvariant()
Write-Output "BUILD_OK: $($fi.FullName) ($($fi.Length) bytes, sha256:$hash)"
