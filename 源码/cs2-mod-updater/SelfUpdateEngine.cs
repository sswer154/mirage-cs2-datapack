using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Net.Http;
using System.Reflection;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;
using System.Web.Script.Serialization;
using System.Windows.Forms;

namespace CS2ModUpdater
{
    public sealed class UpdaterMeta
    {
        public string Version { get; private set; }
        public string File { get { return GitHubSyncEngine.RemoteUpdaterPath; } }
        public string Sha256 { get; private set; }
        public string GitBlobSha1 { get; private set; }
        public long Size { get; private set; }
        internal bool Official { get; private set; }

        internal UpdaterMeta(string version, string sha256, string sha1, long size, bool official)
        {
            Version = version;
            Sha256 = sha256;
            GitBlobSha1 = sha1;
            Size = size;
            Official = official;
        }
    }

    public sealed class SelfUpdateCheckResult
    {
        public bool UpdateAvailable { get; set; }
        public string CurrentVersion { get; set; }
        public string RemoteVersion { get; set; }
        public UpdaterMeta RemoteMeta { get; set; }
        public string SourceLabel { get; set; }
    }

    public static class SelfUpdateEngine
    {
        private const string TempHelperPrefix = "cs2_updater_new_";

        public static string GetCurrentExePath()
        {
            try
            {
                using (Process current = Process.GetCurrentProcess())
                {
                    if (current.MainModule != null && !string.IsNullOrEmpty(current.MainModule.FileName))
                    {
                        return Path.GetFullPath(current.MainModule.FileName);
                    }
                }
            }
            catch
            {
            }
            string loc = Assembly.GetExecutingAssembly().Location;
            return string.IsNullOrEmpty(loc) ? "" : Path.GetFullPath(loc);
        }

        public static int CompareVersion(string left, string right)
        {
            int[] a = ParseVersionParts(left);
            int[] b = ParseVersionParts(right);
            int len = Math.Max(a.Length, b.Length);
            for (int i = 0; i < len; i++)
            {
                int va = i < a.Length ? a[i] : 0;
                int vb = i < b.Length ? b[i] : 0;
                if (va != vb) return va < vb ? -1 : 1;
            }
            return 0;
        }

        private static int[] ParseVersionParts(string version)
        {
            if (string.IsNullOrWhiteSpace(version)) return new int[0];
            string clean = version.Trim();
            if (clean.StartsWith("v", StringComparison.OrdinalIgnoreCase)) clean = clean.Substring(1);
            int dash = clean.IndexOfAny(new char[] { '-', '+' });
            if (dash >= 0) clean = clean.Substring(0, dash);
            string[] segs = clean.Split('.');
            int[] parts = new int[segs.Length];
            for (int i = 0; i < segs.Length; i++)
            {
                int n;
                parts[i] = int.TryParse(segs[i].Trim(), out n) && n >= 0 ? n : 0;
            }
            return parts;
        }

        public static bool IsValidPeExecutable(string filePath)
        {
            if (string.IsNullOrEmpty(filePath) || !File.Exists(filePath)) return false;
            try
            {
                FileInfo fi = new FileInfo(filePath);
                if (fi.Length < 16384) return false;
                byte[] magic = new byte[2];
                using (FileStream fs = new FileStream(filePath, FileMode.Open, FileAccess.Read, FileShare.ReadWrite))
                {
                    if (fs.Read(magic, 0, 2) != 2) return false;
                }
                return magic[0] == (byte)'M' && magic[1] == (byte)'Z';
            }
            catch
            {
                return false;
            }
        }

        public static UpdaterMeta ParseUpdaterMeta(string json)
        {
            return ParseUpdaterMeta(json, false);
        }

        private static UpdaterMeta ParseUpdaterMeta(string json, bool official)
        {
            if (string.IsNullOrWhiteSpace(json)) throw new InvalidDataException("更新器清单为空。");
            var dict = new JavaScriptSerializer().Deserialize<Dictionary<string, object>>(json.TrimStart('\uFEFF'));
            if (dict == null || GetString(dict, "file") != GitHubSyncEngine.RemoteUpdaterPath)
                throw new InvalidDataException("更新器清单的文件路径不是官方固定路径。");
            string version = GetString(dict, "version");
            string sha256 = GetString(dict, "sha256");
            string sha1 = GetString(dict, "git_blob_sha1");
            long size = GetLong(dict, "size");
            Version parsed;
            if (!Regex.IsMatch(version, @"\A[0-9]+\.[0-9]+\.[0-9]+\z") || !Version.TryParse(version, out parsed)
                || size < 16384 || size > 64 * 1024 * 1024
                || !Regex.IsMatch(sha256, @"\A[0-9a-fA-F]{64}\z")
                || !Regex.IsMatch(sha1, @"\A[0-9a-fA-F]{40}\z"))
                throw new InvalidDataException("更新器清单的版本、大小或哈希无效。");
            return new UpdaterMeta(version, sha256.ToLowerInvariant(), sha1.ToLowerInvariant(), size, official);
        }

        public static bool NeedsSelfUpdate(string localSha256, string currentVersion, UpdaterMeta remote)
        {
            return remote != null && CompareVersion(remote.Version, currentVersion) >= 0
                && !string.Equals(localSha256, remote.Sha256, StringComparison.OrdinalIgnoreCase);
        }

        public static Task<SelfUpdateCheckResult> CheckForUpdateAsync(
            int mirrorMode, string customMirrorPrefix, CancellationToken ct)
        {
            return CheckForUpdateAsync(mirrorMode, customMirrorPrefix, ct, GitHubSyncEngine.Client);
        }

        internal static async Task<SelfUpdateCheckResult> CheckForUpdateAsync(
            int mirrorMode, string customMirrorPrefix, CancellationToken ct, HttpClient http)
        {
            if (mirrorMode == 3 && !GitHubSyncEngine.ValidMirrorPrefix(customMirrorPrefix))
                throw new ArgumentException("请填写有效的 HTTPS 镜像前缀。");
            // Until a signing key is provisioned, only the official HTTPS origin can
            // authorize executable hashes. Never fall back to mirror metadata or SHA-1 alone.
            string url = GitHubSyncEngine.BuildRawFileUrl(GitHubSyncEngine.RemoteUpdaterMetaPath, 0, "", true);
            string json = await GitHubSyncEngine.ReadListingAsync(http, url, false, ct).ConfigureAwait(false);
            var meta = ParseUpdaterMeta(json, true);
            string localSha256 = GitHubSyncEngine.ComputeSha256(GetCurrentExePath(), ct);
            return new SelfUpdateCheckResult
            {
                UpdateAvailable = NeedsSelfUpdate(localSha256, GitHubSyncEngine.AppVersion, meta),
                CurrentVersion = GitHubSyncEngine.AppVersion,
                RemoteVersion = meta.Version,
                RemoteMeta = meta,
                SourceLabel = GitHubSyncEngine.MirrorLabel(0)
            };
        }

        private static void RequireOfficial(UpdaterMeta meta)
        {
            if (meta == null || !meta.Official || CompareVersion(meta.Version, GitHubSyncEngine.AppVersion) < 0)
                throw new InvalidDataException("缺少有效的官方版本清单，已停止自更新。");
        }

        public static void EnsureDirectoryWritable(string targetExePath)
        {
            string dir = Path.GetDirectoryName(targetExePath);
            if (string.IsNullOrEmpty(dir) || !Directory.Exists(dir))
            {
                throw new IOException("更新器所在目录不存在：" + dir);
            }
            string probe = Path.Combine(dir, ".cs2_updater_write_test_" + Guid.NewGuid().ToString("N") + ".tmp");
            try
            {
                File.WriteAllBytes(probe, new byte[] { 1 });
                File.Delete(probe);
            }
            catch (Exception ex)
            {
                TryDelete(probe);
                throw new IOException("当前目录没有写入权限，请将更新器放到可写目录或以管理员身份运行后再更新：" + ex.Message, ex);
            }
        }

        public static Task<string> DownloadSelfUpdateAsync(
            UpdaterMeta meta, int mirrorMode, string customMirrorPrefix,
            Action<string> log, Action<SyncProgress> progress, CancellationToken ct)
        {
            return DownloadSelfUpdateAsync(meta, mirrorMode, customMirrorPrefix, log, progress, ct, GitHubSyncEngine.Client);
        }

        internal static async Task<string> DownloadSelfUpdateAsync(
            UpdaterMeta meta, int mirrorMode, string customMirrorPrefix,
            Action<string> log, Action<SyncProgress> progress, CancellationToken ct, HttpClient http)
        {
            RequireOfficial(meta);
            var urls = new List<string>();
            var labels = new List<string>();
            urls.Add(GitHubSyncEngine.BuildRawFileUrl(GitHubSyncEngine.RemoteUpdaterPath, mirrorMode, customMirrorPrefix, true));
            labels.Add(GitHubSyncEngine.MirrorLabel(mirrorMode));
            if (mirrorMode != 0)
            {
                urls.Add(GitHubSyncEngine.BuildRawFileUrl(GitHubSyncEngine.RemoteUpdaterPath, 0, "", true));
                labels.Add(GitHubSyncEngine.MirrorLabel(0));
            }

            string tempExe = Path.Combine(Path.GetTempPath(), TempHelperPrefix + Guid.NewGuid().ToString("N") + ".exe");
            Exception lastErr = null;

            for (int i = 0; i < urls.Count; i++)
            {
                ct.ThrowIfCancellationRequested();
                try
                {
                    TryDelete(tempExe);
                    if (log != null) log("正在下载更新器（" + labels[i] + "）...");
                    await GitHubSyncEngine.DownloadToTempFileAsync(
                        urls[i], tempExe, meta.Size, "CS2模组更新器.exe", 10, 80, progress, ct, http).ConfigureAwait(false);

                    ct.ThrowIfCancellationRequested();
                    VerifyDownloadedUpdater(tempExe, meta, ct);
                    if (progress != null)
                    {
                        progress(new SyncProgress { Percent = 95, Status = "更新器校验通过，准备重启替换..." });
                    }
                    return tempExe;
                }
                catch (OperationCanceledException)
                {
                    TryDelete(tempExe);
                    throw;
                }
                catch (Exception ex)
                {
                    TryDelete(tempExe);
                    if (ct.IsCancellationRequested) throw new OperationCanceledException(ct);
                    lastErr = ex;
                    if (log != null) log("通过 " + labels[i] + " 下载/校验失败：" + ex.Message);
                    if (i + 1 < urls.Count && log != null) log("正在切换至 " + labels[i + 1] + " 重试...");
                }
            }

            throw new IOException("下载更新器失败：" + (lastErr == null ? "未知错误" : lastErr.Message), lastErr);
        }

        public static void VerifyDownloadedUpdater(string downloadedPath, UpdaterMeta meta, CancellationToken ct)
        {
            ct.ThrowIfCancellationRequested();
            RequireOfficial(meta);
            FileInfo fi = new FileInfo(downloadedPath);
            if (!fi.Exists) throw new IOException("下载文件不存在");
            if (fi.Length != meta.Size)
            {
                throw new IOException("更新器大小校验失败（期望 " + meta.Size + " 字节，实际 " + fi.Length + " 字节）");
            }
            if (!IsValidPeExecutable(downloadedPath))
            {
                throw new IOException("下载内容不是有效的 Windows 可执行文件（可能镜像返回了错误页面）");
            }
            string actualSha256 = GitHubSyncEngine.ComputeSha256(downloadedPath, ct);
            if (!string.Equals(actualSha256, meta.Sha256, StringComparison.OrdinalIgnoreCase))
                throw new IOException("更新器 SHA-256 校验失败（期望 " + ShortHash(meta.Sha256) + "，实际 " + ShortHash(actualSha256) + "）");
            string actualSha1 = GitHubSyncEngine.ComputeGitBlobSha1(downloadedPath, ct);
            if (!string.Equals(actualSha1, meta.GitBlobSha1, StringComparison.OrdinalIgnoreCase))
                throw new IOException("更新器 Git SHA-1 校验失败。");
        }

        public static string QuoteArg(string arg)
        {
            if (arg == null) return "\"\"";
            StringBuilder sb = new StringBuilder();
            sb.Append('"');
            int backslashes = 0;
            for (int i = 0; i < arg.Length; i++)
            {
                char c = arg[i];
                if (c == '\\')
                {
                    backslashes++;
                }
                else if (c == '"')
                {
                    sb.Append('\\', backslashes * 2 + 1);
                    sb.Append('"');
                    backslashes = 0;
                }
                else
                {
                    if (backslashes > 0)
                    {
                        sb.Append('\\', backslashes);
                        backslashes = 0;
                    }
                    sb.Append(c);
                }
            }
            if (backslashes > 0) sb.Append('\\', backslashes * 2);
            sb.Append('"');
            return sb.ToString();
        }

        public static void LaunchApplyUpdateHelper(string downloadedExePath, string targetExePath, UpdaterMeta meta, CancellationToken ct)
        {
            int pid = Process.GetCurrentProcess().Id;
            ProcessStartInfo psi = new ProcessStartInfo();
            psi.FileName = downloadedExePath;
            psi.Arguments = "--apply-update " + pid.ToString() + " " + QuoteArg(targetExePath);
            psi.UseShellExecute = false;
            psi.CreateNoWindow = true;
            string dir = Path.GetDirectoryName(targetExePath);
            if (!string.IsNullOrEmpty(dir) && Directory.Exists(dir)) psi.WorkingDirectory = dir;
            using (var guard = new FileStream(downloadedExePath, FileMode.Open, FileAccess.Read, FileShare.Read))
            {
                VerifyDownloadedUpdater(downloadedExePath, meta, ct);
                ct.ThrowIfCancellationRequested();
                using (var helper = Process.Start(psi))
                {
                    if (helper == null) throw new IOException("无法启动更新器替换进程。");
                }
            }
        }

        public static int RunApplyUpdateMode(string[] args)
        {
            if (args == null || args.Length < 3) return 2;
            int parentPid;
            if (!int.TryParse(args[1], out parentPid)) return 2;
            string targetExe = Path.GetFullPath(args[2]);
            bool relaunch = true;
            for (int i = 3; i < args.Length; i++)
            {
                if (string.Equals(args[i], "--no-relaunch", StringComparison.OrdinalIgnoreCase))
                {
                    relaunch = false;
                }
            }

            if (parentPid > 0)
            {
                try
                {
                    using (Process parent = Process.GetProcessById(parentPid))
                    {
                        if (!parent.HasExited) parent.WaitForExit(15000);
                    }
                }
                catch
                {
                }
            }

            string selfExe = GetCurrentExePath();
            try
            {
                ApplyReplaceWithRetry(selfExe, targetExe, 30, 200);
            }
            catch (Exception ex)
            {
                if (relaunch)
                {
                    try
                    {
                        MessageBox.Show(
                            "更新器自替换失败：" + ex.Message + "\n\n原程序已尽量保留，请稍后重试或手动下载新版。",
                            "CS2 模组更新器",
                            MessageBoxButtons.OK,
                            MessageBoxIcon.Error);
                    }
                    catch
                    {
                    }
                }
                return 1;
            }

            if (relaunch)
            {
                try
                {
                    ProcessStartInfo psi = new ProcessStartInfo();
                    psi.FileName = targetExe;
                    psi.Arguments = "--cleanup-updater " + QuoteArg(selfExe);
                    psi.UseShellExecute = false;
                    string dir = Path.GetDirectoryName(targetExe);
                    if (!string.IsNullOrEmpty(dir) && Directory.Exists(dir)) psi.WorkingDirectory = dir;
                    Process.Start(psi);
                }
                catch
                {
                }
            }
            return 0;
        }

        public static void ApplyReplaceWithRetry(string sourceExe, string targetExe, int maxAttempts, int delayMs)
        {
            if (string.IsNullOrEmpty(sourceExe) || !File.Exists(sourceExe))
            {
                throw new FileNotFoundException("更新源文件不存在", sourceExe);
            }
            string targetDir = Path.GetDirectoryName(targetExe);
            if (!string.IsNullOrEmpty(targetDir) && !Directory.Exists(targetDir))
            {
                Directory.CreateDirectory(targetDir);
            }

            string swapPath = targetExe + ".swap";
            string backupPath = targetExe + ".old";
            Exception lastErr = null;

            for (int attempt = 1; attempt <= Math.Max(1, maxAttempts); attempt++)
            {
                bool movedOld = false;
                try
                {
                    TryDelete(swapPath);
                    File.Copy(sourceExe, swapPath, true);
                    TryDelete(backupPath);
                    if (File.Exists(targetExe))
                    {
                        File.Move(targetExe, backupPath);
                        movedOld = true;
                    }
                    File.Move(swapPath, targetExe);
                    TryDelete(backupPath);
                    return;
                }
                catch (Exception ex)
                {
                    lastErr = ex;
                    TryDelete(swapPath);
                    if (movedOld && !File.Exists(targetExe) && File.Exists(backupPath))
                    {
                        try { File.Move(backupPath, targetExe); } catch { }
                    }
                    if (attempt < maxAttempts) Thread.Sleep(delayMs);
                }
            }

            throw new IOException("无法替换目标文件 " + targetExe + "：" + (lastErr == null ? "文件被占用" : lastErr.Message), lastErr);
        }

        public static void ScheduleCleanupAfterUpdate(string tempHelperPath, string currentExePath)
        {
            Task.Run(delegate
            {
                string safeTemp = null;
                if (!string.IsNullOrEmpty(tempHelperPath))
                {
                    try
                    {
                        string full = Path.GetFullPath(tempHelperPath);
                        string tempDir = Path.GetFullPath(Path.GetTempPath()).TrimEnd(Path.DirectorySeparatorChar, Path.AltDirectorySeparatorChar) + Path.DirectorySeparatorChar;
                        string name = Path.GetFileName(full);
                        if (full.StartsWith(tempDir, StringComparison.OrdinalIgnoreCase)
                            && name.StartsWith(TempHelperPrefix, StringComparison.OrdinalIgnoreCase)
                            && name.EndsWith(".exe", StringComparison.OrdinalIgnoreCase))
                        {
                            safeTemp = full;
                        }
                    }
                    catch
                    {
                    }
                }

                for (int i = 0; i < 15; i++)
                {
                    bool allDone = true;
                    if (!string.IsNullOrEmpty(safeTemp) && File.Exists(safeTemp))
                    {
                        try { File.Delete(safeTemp); } catch { allDone = false; }
                    }
                    if (!string.IsNullOrEmpty(currentExePath))
                    {
                        TryDelete(currentExePath + ".old");
                        TryDelete(currentExePath + ".swap");
                    }
                    if (allDone) break;
                    Thread.Sleep(300);
                }
            });
        }

        private static string ShortHash(string hash)
        {
            if (string.IsNullOrEmpty(hash)) return "";
            return hash.Length <= 8 ? hash : hash.Substring(0, 8);
        }

        private static string GetString(Dictionary<string, object> dict, string key)
        {
            object val;
            if (!dict.TryGetValue(key, out val) || val == null) return "";
            return val as string ?? "";
        }

        private static long GetLong(Dictionary<string, object> dict, string key)
        {
            object val;
            if (!dict.TryGetValue(key, out val) || val == null) return 0L;
            return val is int || val is long ? Convert.ToInt64(val) : 0L;
        }

        private static void TryDelete(string path)
        {
            try
            {
                if (File.Exists(path)) File.Delete(path);
            }
            catch
            {
            }
        }
    }
}
