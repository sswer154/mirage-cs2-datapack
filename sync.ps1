param(
    [string]$Title = "sync: 更新数据包/模组/资源包",
    [string]$Body = "",
    [switch]$Push,
    [string]$ServerRoot = "F:\mc\cs2server",
    [string]$ClientRoot = "F:\mc\.minecraft\versions\1.21.1 tacz1.1.8"
)

$ErrorActionPreference = 'Stop'
$repo = $PSScriptRoot
$branch = & git -C $repo branch --show-current
if ($LASTEXITCODE -ne 0 -or -not $branch -or $branch -in @('master', 'main')) {
    throw '请在仓库的独立工作分支运行 sync.ps1。'
}
$changes = & git -C $repo status --porcelain --untracked-files=all
if ($LASTEXITCODE -ne 0 -or $changes) {
    throw '当前工作区有未提交的改动，请使用干净的工作分支同步。'
}

$release = Join-Path $repo '工具/release_manifest.py'
$build = Join-Path $repo '源码/cs2-mod-updater/build.ps1'
$updaterFiles = @('CS2模组更新器.exe', 'updater-version.json', 'client-manifest.json')
$scratchName = '.cs2-sync-' + [Guid]::NewGuid().ToString('N')
$paths = [Collections.Generic.List[string]]::new()
$tracked = [Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
$targets = [Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)
$utf8 = [Text.UTF8Encoding]::new($false)

function Resolve-SyncTarget([string]$Relative, [switch]$Directory) {
    $path = $repo
    $parts = $Relative.Split('/')
    for ($i = 0; $i -lt $parts.Length; $i++) {
        $part = $parts[$i]
        if (!$part -or $part -in @('.', '..', '.git') -or $part.IndexOfAny([IO.Path]::GetInvalidFileNameChars()) -ge 0) {
            throw "无效的同步路径 $Relative"
        }
        $path = [IO.Path]::GetFullPath([IO.Path]::Combine($path, $part))
        if (!$path.StartsWith($repo + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) {
            throw "同步目标超出仓库范围 $Relative"
        }
        try {
            $attributes = [IO.File]::GetAttributes($path)
        } catch [IO.FileNotFoundException] {
            continue
        } catch [IO.DirectoryNotFoundException] {
            continue
        }
        if ($attributes -band [IO.FileAttributes]::ReparsePoint) {
            throw "拒绝写入链接或联接目录 $path"
        }
        $isDirectory = ($attributes -band [IO.FileAttributes]::Directory) -ne 0
        if ($isDirectory -ne ($Directory.IsPresent -or $i -lt $parts.Length - 1)) {
            throw "文件或目录类型不符合预期 $path"
        }
    }
    return $path
}

function Register-SyncTarget([string]$Relative, [switch]$Remove) {
    $path = Resolve-SyncTarget $Relative
    if (!$targets.Add($path)) { throw "重复的同步目标 $Relative" }
    if (($Remove -or [IO.File]::Exists($path)) -and !$tracked.Contains($Relative)) {
        throw "拒绝删除或覆盖未受版本控制的文件 $Relative"
    }
    $paths.Add($Relative)
}

function Copy-SyncFile([string]$Source, [string]$Relative) {
    $path = Resolve-SyncTarget $Relative
    [IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($path)) | Out-Null
    [IO.File]::Copy($Source, $path, $tracked.Contains($Relative))
}

if ([IO.File]::GetAttributes($repo) -band [IO.FileAttributes]::ReparsePoint) {
    throw '拒绝在链接或联接目录中同步。'
}
# Read the index once. Windows paths cannot contain quotes or line breaks.
$previousEncoding = [Console]::OutputEncoding
try {
    [Console]::OutputEncoding = $utf8
    $indexed = & git -C $repo -c core.quotepath=false ls-files --cached
    if ($LASTEXITCODE -ne 0) { throw '无法读取同步前的索引。' }
    foreach ($path in $indexed) { $null = $tracked.Add($path) }
} finally {
    [Console]::OutputEncoding = $previousEncoding
}

$scratch = Resolve-SyncTarget $scratchName -Directory
New-Item -Path $scratch -ItemType Directory -ErrorAction Stop | Out-Null
try {
    $temporaryZip = Resolve-SyncTarget "$scratchName/pack.tmp"
    $pathspec = Resolve-SyncTarget "$scratchName/paths.nul"
    $json = & python -X utf8 $release --sync-plan $ServerRoot $ClientRoot $temporaryZip
    if ($LASTEXITCODE -ne 0) { throw '同步预检失败，未修改分发文件。' }
    $plan = $json | ConvertFrom-Json

    # Preflight every destination, including ignored files, before the first mutation.
    foreach ($relative in $plan.remove) { Register-SyncTarget $relative -Remove }
    foreach ($file in $plan.copy) { Register-SyncTarget $file.target }
    if ($plan.archive) { Register-SyncTarget $plan.archive }
    if ($plan.rebuild) {
        if (Compare-Object $updaterFiles $plan.updater -CaseSensitive) { throw '未知更新器输出文件。' }
        foreach ($name in $updaterFiles) { Register-SyncTarget "更新器/$name" }
    }
    if ($paths.Count) {
        $OutputEncoding = $utf8
        $ignored = $paths | & git -C $repo check-ignore --stdin
        if ($LASTEXITCODE -notin @(0, 1)) { throw '无法确认同步路径的忽略规则。' }
        if ($ignored) { throw "同步目标被 Git 忽略 $ignored" }
        [IO.File]::WriteAllText($pathspec, [string]::Join([string][char]0, $paths.ToArray()) + [char]0, $utf8)
    }

    foreach ($relative in $plan.remove) {
        Remove-Item -LiteralPath (Resolve-SyncTarget $relative) -Force
    }
    foreach ($file in $plan.copy) { Copy-SyncFile $file.source $file.target }
    if ($plan.archive) {
        $zipPath = Resolve-SyncTarget $plan.archive
        if ($tracked.Contains($plan.archive) -and [IO.File]::Exists($zipPath)) {
            [IO.File]::Replace($temporaryZip, $zipPath, [NullString]::Value)
        } else {
            [IO.File]::Move($temporaryZip, $zipPath)
        }
        Write-Output '已重打包数据包 ZIP。'
    }
    if ($plan.rebuild) {
        Write-Output '客户端清单或更新器已过期，正在重编更新器。'
        & $build -OutputDirectory (Resolve-SyncTarget $scratchName -Directory)
        foreach ($name in $updaterFiles) {
            Copy-SyncFile (Resolve-SyncTarget "$scratchName/$name") "更新器/$name"
        }
    }
    & python -X utf8 $release --check-client
    if ($LASTEXITCODE -ne 0) { throw '发布文件校验失败，保留同步后的文件供检查，未暂存或提交。' }
    if (!$paths.Count) { Write-Output '没有变更需要同步'; return }

    # Keep long file lists out of the Windows command line. The index started clean.
    & git -C $repo --literal-pathspecs add -A "--pathspec-from-file=$pathspec" --pathspec-file-nul
    if ($LASTEXITCODE -ne 0) { throw '无法暂存同步文件。' }
    $changes = & git -C $repo diff --cached --name-status
    if ($LASTEXITCODE -ne 0) { throw '无法检查同步结果。' }
    if (!$changes) { Write-Output '没有变更需要同步'; return }
    $changes | ForEach-Object { "  " + $_.Trim() }
    $commitArgs = @('-m', $Title)
    if ($Body) { $commitArgs += @('-m', $Body) }
    & git -C $repo --literal-pathspecs commit --only @commitArgs "--pathspec-from-file=$pathspec" --pathspec-file-nul
    if ($LASTEXITCODE -ne 0) { throw '提交失败。' }
} finally {
    # Only this invocation's new directory and these exact outputs may be removed.
    foreach ($name in (@('pack.tmp', 'paths.nul') + $updaterFiles)) {
        $path = Resolve-SyncTarget "$scratchName/$name"
        if ([IO.Path]::GetDirectoryName($path) -ne $scratch) { throw "临时输出路径异常 $path" }
        if ([IO.File]::Exists($path)) { Remove-Item -LiteralPath $path -Force }
    }
    $checked = Resolve-SyncTarget $scratchName -Directory
    if ($checked -ne $scratch -or [IO.Path]::GetDirectoryName($checked) -ne $repo) {
        throw '临时目录路径异常。'
    }
    [IO.Directory]::Delete($checked, $false)
}
Write-Output "已本地提交：$Title"
if ($Push) {
    & git -C $repo push origin HEAD
    if ($LASTEXITCODE -ne 0) { throw '推送失败，已保留本地提交。' }
} else {
    Write-Output '未推送（加 -Push 才推）'
}
