using System;
using System.Collections.Generic;
using System.IO;
using System.IO.Compression;
using System.Net;
using System.Net.Http;
using System.Security.Cryptography;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;

namespace CS2ModUpdater
{
    public sealed class RemoteEntry
    {
        public string Name { get; set; }
        public string Path { get; set; }
        public string Sha { get; set; }
        public string Sha256 { get; set; }
        public long Size { get; set; }
        public string DownloadUrl { get; set; }
    }

    public sealed class FolderSyncResult
    {
        public string Label { get; set; }
        public int TotalRemote { get; set; }
        public int UpToDate { get; set; }
        public int Downloaded { get; set; }
        public int ToDownload { get; set; }
        public int RemovedOld { get; set; }
        public int ToRemoveOld { get; set; }
        public List<string> Details { get; set; }

        public FolderSyncResult()
        {
            Details = new List<string>();
        }
    }

    public sealed class SyncProgress
    {
        public int Percent { get; set; }
        public string Status { get; set; }
    }

    public static partial class GitHubSyncEngine
    {
        public const string AppVersion = "1.4.0";
        public const string RepoOwner = "sswer154";
        public const string RepoName = "mirage-cs2-datapack";
        public const string Branch = "master";
        public const string RemoteClientMods = "模组/mods/客户端模组";
        public const string RemoteResourcePacks = "资源包";
        public const string RemoteAnnouncementPath = "更新公告.md";
        public const string FallbackAnnouncementPath = "README.md";
        public const string RemoteUpdaterPath = "更新器/CS2模组更新器.exe";
        public const string RemoteUpdaterMetaPath = "更新器/updater-version.json";
        public const string ModsManifestName = ".sync-manifest.txt";
        public const string ResourcePackManifestName = ".sync-manifest-rp.txt";

        internal static readonly HttpClient Client = CreateHttpClient();

        private static HttpClient CreateHttpClient()
        {
            HttpClientHandler handler = new HttpClientHandler();
            handler.UseProxy = true;
            // An official metadata request must stay on the pinned HTTPS origin.
            handler.AllowAutoRedirect = false;
            handler.AutomaticDecompression = DecompressionMethods.GZip | DecompressionMethods.Deflate;
            HttpClient client = new HttpClient(handler);
            client.Timeout = TimeSpan.FromSeconds(45);
            client.DefaultRequestHeaders.UserAgent.ParseAdd("CS2ModUpdater/1.0");
            return client;
        }

        public static string MirrorLabel(int mirrorMode)
        {
            switch (mirrorMode)
            {
                case 1: return "ghfast.top 镜像";
                case 2: return "gh-proxy.com 镜像";
                case 3: return "自定义镜像";
                default: return "GitHub 直连";
            }
        }

        internal static bool ValidMirrorPrefix(string value)
        {
            Uri uri;
            return !string.IsNullOrWhiteSpace(value) && value.IndexOf('\\') < 0
                && Uri.TryCreate(value.Trim(), UriKind.Absolute, out uri)
                && uri.Scheme == Uri.UriSchemeHttps && !string.IsNullOrEmpty(uri.Host)
                && uri.UserInfo.Length == 0 && uri.Query.Length == 0 && uri.Fragment.Length == 0;
        }

        public static string BuildDownloadUrl(string rawUrl, int mirrorMode, string customPrefix)
        {
            string prefix = "";
            if (mirrorMode == 1) prefix = "https://ghfast.top/";
            else if (mirrorMode == 2) prefix = "https://gh-proxy.com/";
            else if (mirrorMode == 3)
            {
                if (!ValidMirrorPrefix(customPrefix))
                    throw new ArgumentException("请填写有效的 HTTPS 镜像前缀，不要包含登录信息、查询参数或片段。");
                prefix = customPrefix.Trim();
            }

            if (string.IsNullOrEmpty(prefix)) return rawUrl;
            if (!prefix.EndsWith("/")) prefix = prefix + "/";
            return prefix + rawUrl;
        }

        public static string BuildRawFileUrl(string repoPath, int mirrorMode, string customPrefix, bool cacheBust)
        {
            string rawUrl = "https://raw.githubusercontent.com/" + RepoOwner + "/" + RepoName + "/"
                + Branch + "/" + EncodeRepoPath(repoPath);
            if (cacheBust)
            {
                long ts = (long)(DateTime.UtcNow - new DateTime(1970, 1, 1, 0, 0, 0, DateTimeKind.Utc)).TotalSeconds;
                rawUrl = rawUrl + "?t=" + ts.ToString();
            }
            return BuildDownloadUrl(rawUrl, mirrorMode, customPrefix);
        }

        public static string TryReadLocalAnnouncement(string baseDir)
        {
            if (string.IsNullOrWhiteSpace(baseDir)) return null;
            try
            {
                string dir = Path.GetFullPath(baseDir).TrimEnd(Path.DirectorySeparatorChar, Path.AltDirectorySeparatorChar);
                string[] candidates = new string[]
                {
                    Path.Combine(dir, RemoteAnnouncementPath),
                    string.IsNullOrEmpty(Path.GetDirectoryName(dir)) ? null : Path.Combine(Path.GetDirectoryName(dir), RemoteAnnouncementPath)
                };
                for (int i = 0; i < candidates.Length; i++)
                {
                    string path = candidates[i];
                    if (string.IsNullOrEmpty(path) || !File.Exists(path)) continue;
                    string text = File.ReadAllText(path, Encoding.UTF8);
                    if (text != null && text.Length > 0 && text[0] == '\uFEFF') text = text.Substring(1);
                    if (!string.IsNullOrWhiteSpace(text)) return text;
                }
            }
            catch
            {
            }
            return null;
        }

        public static async Task<AnnouncementResult> FetchAnnouncementAsync(
            int mirrorMode,
            string customMirrorPrefix,
            CancellationToken ct)
        {
            bool primaryNotFound = false;
            string primaryErr = null;
            AnnouncementResult primary = await TryFetchRawTextAsync(
                RemoteAnnouncementPath, mirrorMode, customMirrorPrefix, ct,
                delegate(bool notFound, string err)
                {
                    primaryNotFound = notFound;
                    primaryErr = err;
                }).ConfigureAwait(false);
            if (primary != null) return primary;

            string baseDir = AppDomain.CurrentDomain.BaseDirectory;
            string localText = TryReadLocalAnnouncement(baseDir);
            if (primaryNotFound && localText != null)
            {
                return new AnnouncementResult
                {
                    Content = localText,
                    SourceLabel = "本地预览",
                    IsLocalFallback = true
                };
            }

            if (primaryNotFound)
            {
                string fbErr = null;
                AnnouncementResult fallback = await TryFetchRawTextAsync(
                    FallbackAnnouncementPath, mirrorMode, customMirrorPrefix, ct,
                    delegate(bool notFound, string err) { fbErr = err; }).ConfigureAwait(false);
                if (fallback != null)
                {
                    fallback.SourceLabel = fallback.SourceLabel + "（README）";
                    return fallback;
                }
                if (!string.IsNullOrEmpty(fbErr)) primaryErr = fbErr;
            }

            if (localText != null)
            {
                return new AnnouncementResult
                {
                    Content = localText,
                    SourceLabel = "本地缓存",
                    IsLocalFallback = true
                };
            }

            throw new IOException("无法拉取更新公告：" + (string.IsNullOrEmpty(primaryErr) ? "网络连接失败" : primaryErr));
        }

        private static async Task<AnnouncementResult> TryFetchRawTextAsync(
            string repoPath,
            int mirrorMode,
            string customMirrorPrefix,
            CancellationToken ct,
            Action<bool, string> reportFailure)
        {
            List<int> modes = new List<int>();
            modes.Add(mirrorMode);
            if (mirrorMode != 0) modes.Add(0);

            bool sawNotFound = false;
            string lastErr = null;

            for (int i = 0; i < modes.Count; i++)
            {
                ct.ThrowIfCancellationRequested();
                int mode = modes[i];
                string url = BuildRawFileUrl(repoPath, mode, customMirrorPrefix, true);
                try
                {
                    using (var timeout = CancellationTokenSource.CreateLinkedTokenSource(ct))
                    using (HttpRequestMessage req = new HttpRequestMessage(HttpMethod.Get, url))
                    {
                        timeout.CancelAfter(TimeSpan.FromSeconds(7));
                        req.Headers.CacheControl = new System.Net.Http.Headers.CacheControlHeaderValue { NoCache = true };
                        using (HttpResponseMessage resp = await Client.SendAsync(req, timeout.Token).ConfigureAwait(false))
                        {
                            if (resp.StatusCode == HttpStatusCode.NotFound)
                            {
                                sawNotFound = true;
                                lastErr = "远端文件不存在（HTTP 404）";
                                continue;
                            }
                            resp.EnsureSuccessStatusCode();
                            byte[] bytes = await resp.Content.ReadAsByteArrayAsync().ConfigureAwait(false);
                            string text = Encoding.UTF8.GetString(bytes);
                            if (text.Length > 0 && text[0] == '\uFEFF') text = text.Substring(1);
                            if (!string.IsNullOrWhiteSpace(text))
                            {
                                return new AnnouncementResult
                                {
                                    Content = text,
                                    SourceLabel = MirrorLabel(mode),
                                    IsLocalFallback = false
                                };
                            }
                            lastErr = "远端公告内容为空";
                        }
                    }
                }
                catch (OperationCanceledException)
                {
                    ct.ThrowIfCancellationRequested();
                    lastErr = "请求超时";
                }
                catch (Exception ex)
                {
                    ct.ThrowIfCancellationRequested();
                    lastErr = ex.Message;
                }
            }

            if (reportFailure != null) reportFailure(sawNotFound, lastErr);
            return null;
        }

        public static string EncodeRepoPath(string repoPath)
        {
            if (string.IsNullOrEmpty(repoPath) || repoPath.IndexOfAny(new[] { '\\', '%', '?', '#' }) >= 0)
                throw new ArgumentException("仓库路径无效。");
            string[] parts = repoPath.Split('/');
            for (int i = 0; i < parts.Length; i++)
            {
                if (parts[i].Length == 0 || parts[i] == "." || parts[i] == ".."
                    || parts[i] != parts[i].Trim() || parts[i].IndexOfAny(Path.GetInvalidFileNameChars()) >= 0)
                    throw new ArgumentException("仓库路径无效。");
                parts[i] = Uri.EscapeDataString(parts[i]);
            }
            return string.Join("/", parts);
        }

        public static string ComputeGitBlobSha1(string filePath)
        {
            return ComputeGitBlobSha1(filePath, CancellationToken.None);
        }

        public static string ComputeGitBlobSha1(string filePath, CancellationToken ct)
        {
            FileInfo fi = new FileInfo(filePath);
            using (FileStream fs = new FileStream(filePath, FileMode.Open, FileAccess.Read, FileShare.ReadWrite))
            using (SHA1 sha1 = SHA1.Create())
            {
                byte[] header = Encoding.ASCII.GetBytes("blob " + fi.Length.ToString() + "\0");
                sha1.TransformBlock(header, 0, header.Length, null, 0);
                byte[] buffer = new byte[65536];
                int read;
                while ((read = fs.Read(buffer, 0, buffer.Length)) > 0)
                {
                    ct.ThrowIfCancellationRequested();
                    sha1.TransformBlock(buffer, 0, read, null, 0);
                }
                sha1.TransformFinalBlock(new byte[0], 0, 0);
                return BytesToHex(sha1.Hash);
            }
        }

        public static string ComputeSha256(string filePath)
        {
            return ComputeSha256(filePath, CancellationToken.None);
        }

        public static string ComputeSha256(string filePath, CancellationToken ct)
        {
            using (FileStream fs = new FileStream(filePath, FileMode.Open, FileAccess.Read, FileShare.ReadWrite))
            using (SHA256 sha256 = SHA256.Create())
            {
                byte[] buffer = new byte[65536];
                int read;
                while ((read = fs.Read(buffer, 0, buffer.Length)) > 0)
                {
                    ct.ThrowIfCancellationRequested();
                    sha256.TransformBlock(buffer, 0, read, null, 0);
                }
                sha256.TransformFinalBlock(new byte[0], 0, 0);
                return BytesToHex(sha256.Hash);
            }
        }

        private static string BytesToHex(byte[] bytes)
        {
            StringBuilder sb = new StringBuilder(bytes.Length * 2);
            for (int i = 0; i < bytes.Length; i++)
            {
                sb.Append(bytes[i].ToString("x2"));
            }
            return sb.ToString();
        }

        public static string ExtractModIdFromJar(string jarPath)
        {
            List<string> ids = ExtractModIdsFromJar(jarPath);
            return ids.Count > 0 ? ids[0] : null;
        }

        public static List<string> ExtractModIdsFromJar(string jarPath)
        {
            List<string> empty = new List<string>();
            try
            {
                using (ZipArchive zip = ZipFile.OpenRead(jarPath))
                {
                    ZipArchiveEntry entry = zip.GetEntry("META-INF/neoforge.mods.toml");
                    if (entry == null) entry = zip.GetEntry("META-INF/mods.toml");
                    if (entry == null) return empty;
                    using (Stream stream = entry.Open())
                    using (StreamReader reader = new StreamReader(stream, Encoding.UTF8))
                    {
                        string content = reader.ReadToEnd();
                        return ParseModIdsFromToml(content);
                    }
                }
            }
            catch
            {
                return empty;
            }
        }

        public static string ParseModIdFromToml(string toml)
        {
            List<string> ids = ParseModIdsFromToml(toml);
            return ids.Count > 0 ? ids[0] : null;
        }

        public static List<string> ParseModIdsFromToml(string toml)
        {
            List<string> ids = new List<string>();
            if (string.IsNullOrEmpty(toml)) return ids;
            bool inModsSection = false;
            int declarations = 0;
            string[] lines = toml.Split(new char[] { '\r', '\n' }, StringSplitOptions.RemoveEmptyEntries);
            for (int i = 0; i < lines.Length; i++)
            {
                string line = lines[i].Trim();
                int hashIdx = line.IndexOf('#');
                if (hashIdx >= 0 && !line.Contains("\"")) line = line.Substring(0, hashIdx).Trim();
                if (line.StartsWith("["))
                {
                    inModsSection = Regex.IsMatch(line, @"^\[\[\s*mods\s*\]\]$", RegexOptions.IgnoreCase);
                    if (inModsSection) declarations++;
                    continue;
                }
                if (inModsSection)
                {
                    Match m = Regex.Match(line, "^[\"']?modId[\"']?\\s*=\\s*[\"']([^\"']+)[\"']");
                    if (m.Success)
                    {
                        string id = m.Groups[1].Value.Trim();
                        if (!string.IsNullOrEmpty(id) && !ids.Contains(id)) ids.Add(id);
                    }
                }
            }
            // A partial parse must never make a mixed bundle look fully managed.
            if (declarations != ids.Count && ids.Count > 0) ids.Add("<unresolved>");
            return ids;
        }

        private static bool MatchesEntry(string file, RemoteEntry entry, CancellationToken ct)
        {
            return new FileInfo(file).Length == entry.Size &&
                string.Equals(ComputeGitBlobSha1(file, ct), entry.Sha, StringComparison.OrdinalIgnoreCase) &&
                (string.IsNullOrEmpty(entry.Sha256) ||
                 string.Equals(ComputeSha256(file, ct), entry.Sha256, StringComparison.OrdinalIgnoreCase));
        }

        public static async Task<FolderSyncResult> SyncFolderAsync(
            string label,
            string localDir,
            string manifestName,
            List<RemoteEntry> remoteEntries,
            bool isModDir,
            bool checkOnly,
            int mirrorMode,
            string customMirrorPrefix,
            Action<string> log,
            Action<SyncProgress> progress,
            int basePercent,
            int spanPercent,
            CancellationToken ct)
        {
            FolderSyncResult result = new FolderSyncResult();
            result.Label = label;
            result.TotalRemote = remoteEntries.Count;
            ct.ThrowIfCancellationRequested();
            if (remoteEntries.Count == 0) throw new IOException("远端清单为空，停止同步。");

            if (!checkOnly && !Directory.Exists(localDir))
            {
                Directory.CreateDirectory(localDir);
            }

            HashSet<string> remoteNames = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            List<RemoteEntry> needDownload = new List<RemoteEntry>();

            for (int i = 0; i < remoteEntries.Count; i++)
            {
                ct.ThrowIfCancellationRequested();
                RemoteEntry entry = remoteEntries[i];
                if (!SafeName(entry.Name, isModDir ? ".jar" : ".zip") || !remoteNames.Add(entry.Name))
                    throw new IOException("远端文件名异常或重复，停止同步。");
                string localFile = Path.Combine(localDir, entry.Name);
                bool match = false;
                if (File.Exists(localFile))
                {
                    try
                    {
                        match = MatchesEntry(localFile, entry, ct);
                    }
                    catch (OperationCanceledException)
                    {
                        throw;
                    }
                    catch
                    {
                        match = false;
                    }
                }
                if (match)
                {
                    result.UpToDate++;
                    result.Details.Add("[最新] " + entry.Name);
                }
                else
                {
                    needDownload.Add(entry);
                    result.ToDownload++;
                    result.Details.Add("[需更新] " + entry.Name + " (" + FormatBytes(entry.Size) + ")");
                }
            }

            if (log != null)
            {
                log("[" + label + "] 远端 " + remoteEntries.Count + " 个文件：最新 " + result.UpToDate + " 个，需更新 " + needDownload.Count + " 个。");
            }

            // Derive ownership from the release layout, never from a stale local copy of a target.
            HashSet<string> managed = isModDir ? ReleaseIds(remoteNames) : null;
            List<string> obsolete = FindObsoleteFiles(localDir, manifestName, remoteNames, managed, isModDir ? ".jar" : ".zip");
            if (isModDir) CheckReplacements(localDir, needDownload, managed);
            result.ToRemoveOld = obsolete.Count;
            foreach (string name in obsolete) result.Details.Add("[待清理旧版] " + name);
            ct.ThrowIfCancellationRequested();
            string previous = Path.Combine(localDir, manifestName);
            bool updateManifest = !File.Exists(previous) || !remoteNames.SetEquals(File.ReadAllLines(previous, Encoding.UTF8));
            if (!checkOnly && (updateManifest || obsolete.Count != 0 || needDownload.Count != 0))
            {
                string stage = Path.Combine(localDir, ".cs2-stage-" + Guid.NewGuid().ToString("N"));
                Directory.CreateDirectory(stage);
                try
                {
                    List<string> incoming = new List<string>();
                    for (int i = 0; i < needDownload.Count; i++)
                    {
                        ct.ThrowIfCancellationRequested();
                        RemoteEntry entry = needDownload[i];
                        int fileBase = basePercent + i * spanPercent / needDownload.Count;
                        int fileSpan = Math.Max(1, spanPercent / needDownload.Count);
                        if (log != null) log("正在下载 " + entry.Name + " (" + FormatBytes(entry.Size) + ")...");
                        await DownloadAndVerifyAsync(mirrorMode, customMirrorPrefix, Path.Combine(stage, entry.Name), entry, fileBase, fileSpan, progress, log, ct).ConfigureAwait(false);
                        incoming.Add(entry.Name);
                    }
                    // Recheck unchanged files as well. A local file may have
                    // changed while the rest of this release was downloading.
                    foreach (RemoteEntry entry in remoteEntries)
                    {
                        string verified = Path.Combine(incoming.Contains(entry.Name) ? stage : localDir, entry.Name);
                        if (!MatchesEntry(verified, entry, ct))
                            throw new IOException(entry.Name + " 在同步期间发生变化，已停止替换。");
                    }
                    if (isModDir)
                    {
                        CheckReplacements(localDir, needDownload, managed);
                        if (!SamePlan(obsolete, FindObsoleteFiles(localDir, manifestName, remoteNames, managed, ".jar")))
                            throw new IOException("下载期间模组目录已更改，请重新检查。");
                        foreach (string name in remoteNames)
                        {
                            string path = Path.Combine(incoming.Contains(name) ? stage : localDir, name);
                            if (!ExpectedIds(name).SetEquals(ExtractModIdsFromJar(path)))
                                throw new IOException(name + " 的模组声明与发布清单不符，请检查更新器版本。");
                        }
                    }
                    File.WriteAllLines(Path.Combine(stage, manifestName), new List<string>(remoteNames).ToArray(), new UTF8Encoding(false));
                    incoming.Add(manifestName);
                    ct.ThrowIfCancellationRequested();
                    // Cancellation is safe before the transaction, never halfway through a replacement.
                    CommitStage(localDir, stage, incoming, obsolete, log);
                    result.Downloaded = needDownload.Count;
                    result.RemovedOld = obsolete.Count;
                }
                finally
                {
                    try { Directory.Delete(stage, true); }
                    catch (IOException) { if (log != null) log("临时目录待清理：" + stage); }
                    catch (UnauthorizedAccessException) { if (log != null) log("临时目录待清理：" + stage); }
                }
            }

            if (progress != null)
            {
                progress(new SyncProgress { Percent = Math.Min(100, basePercent + spanPercent), Status = label + "处理完成" });
            }
            return result;
        }

        private static bool SafeName(string name, string suffix)
        {
            return !string.IsNullOrEmpty(name) && name.IndexOfAny(Path.GetInvalidFileNameChars()) < 0
                && name == Path.GetFileName(name) && name.EndsWith(suffix, StringComparison.OrdinalIgnoreCase);
        }

        private static HashSet<string> ExpectedIds(string name)
        {
            Match m = Regex.Match(name, @"^(cs2ai|cs2fairplay|cs2pve|cs2footsteps|cs2coopmodels|cs2scorchwing|cs2-team-radar)-[0-9].*\.jar$", RegexOptions.IgnoreCase);
            if (!m.Success) throw new IOException("未知分发文件 " + name + "，请先升级更新器。");
            string key = m.Groups[1].Value.ToLowerInvariant();
            HashSet<string> ids = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            ids.Add(key == "cs2-team-radar" ? "nearbyradar" : key);
            if (key == "cs2pve") ids.UnionWith(new string[] { "cs2coopmodels", "cs2scorchwing" });
            return ids;
        }

        private static HashSet<string> ReleaseIds(HashSet<string> names)
        {
            HashSet<string> ids = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            foreach (string name in names)
            {
                HashSet<string> declared = ExpectedIds(name);
                if (ids.Overlaps(declared)) throw new IOException("远端模组版本重复，请稍后重试。");
                ids.UnionWith(declared);
            }
            if (ids.Contains("cs2pve"))
            {
                if (ids.Contains("nearbyradar") || !ids.Contains("cs2fairplay"))
                    throw new IOException("新旧分发文件混用，请稍后重试。");
                ids.Add("nearbyradar");
            }
            return ids;
        }

        private static void CheckReplacements(string dir, List<RemoteEntry> updates, HashSet<string> managed)
        {
            foreach (RemoteEntry entry in updates)
            {
                string path = Path.Combine(dir, entry.Name);
                if (!File.Exists(path)) continue;
                List<string> ids = ExtractModIdsFromJar(path);
                if (ids.Count == 0 || !managed.IsSupersetOf(ids))
                    throw Conflict(entry.Name);
            }
        }

        private static IOException Conflict(string name)
        {
            return new IOException("文件 " + name + " 含其他模组或无法确认归属。已停止同步，请先备份并手动移出冲突文件。");
        }

        private static bool SamePlan(List<string> a, List<string> b)
        {
            return new HashSet<string>(a, StringComparer.OrdinalIgnoreCase).SetEquals(b);
        }

        public static List<string> FindObsoleteFiles(
            string localDir, string manifestName, HashSet<string> remoteNames,
            HashSet<string> remoteModIds, string extensionFilter)
        {
            List<string> obsolete = new List<string>();
            if (!Directory.Exists(localDir)) return obsolete;
            string manifestPath = Path.Combine(localDir, manifestName);
            HashSet<string> tracked = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            if (File.Exists(manifestPath))
                foreach (string line in File.ReadAllLines(manifestPath, Encoding.UTF8))
                    if (SafeName(line.Trim(), extensionFilter)) tracked.Add(line.Trim());

            foreach (string path in Directory.GetFiles(localDir, "*" + extensionFilter))
            {
                string name = Path.GetFileName(path);
                if (!SafeName(name, extensionFilter) || remoteNames.Contains(name)) continue;
                if (remoteModIds == null)
                {
                    if (tracked.Contains(name)) obsolete.Add(name);
                    continue;
                }
                List<string> ids = ExtractModIdsFromJar(path);
                if (ids.Count == 0)
                {
                    if (tracked.Contains(name)) throw Conflict(name);
                    continue;
                }
                if (!remoteModIds.Overlaps(ids)) continue;
                if (!remoteModIds.IsSupersetOf(ids)) throw Conflict(name);
                obsolete.Add(name);
            }
            obsolete.Sort(StringComparer.OrdinalIgnoreCase);
            return obsolete;
        }

        internal static string CommitStage(string dir, string stage, List<string> incoming,
                                         List<string> obsolete, Action<string> log)
        {
            string backup = Path.Combine(dir, ".cs2-backup-" + Guid.NewGuid().ToString("N"));
            Directory.CreateDirectory(backup);
            List<string> saved = new List<string>();
            List<string> installed = new List<string>();
            try
            {
                List<string> retiring = new List<string>(obsolete);
                retiring.AddRange(incoming);
                foreach (string name in retiring)
                {
                    string path = Path.Combine(dir, name);
                    if (!File.Exists(path)) continue;
                    File.Move(path, Path.Combine(backup, name + ".bak"));
                    saved.Add(name);
                }
                foreach (string name in incoming)
                {
                    File.Move(Path.Combine(stage, name), Path.Combine(dir, name));
                    installed.Add(name);
                }
            }
            catch (Exception original)
            {
                List<string> failed = new List<string>();
                foreach (string name in installed)
                {
                    try { File.Move(Path.Combine(dir, name), Path.Combine(stage, name)); }
                    catch (Exception) { failed.Add(name); }
                }
                foreach (string name in saved)
                {
                    try { File.Move(Path.Combine(backup, name + ".bak"), Path.Combine(dir, name)); }
                    catch (Exception) { failed.Add(name); }
                }
                if (failed.Count > 0)
                    throw new IOException("回退未完成，请从 " + backup + " 恢复 " + string.Join(", ", failed.ToArray()), original);
                RemoveEmptyBackup(backup, log);
                throw new IOException("文件替换失败，已回退，请关闭游戏后重试。" + original.Message, original);
            }
            if (saved.Count == 0)
            {
                RemoveEmptyBackup(backup, log);
                return null;
            }
            if (log != null) log("旧文件已备份到 " + backup);
            try
            {
                // Only a completed transaction gets a marker. Keep older unmarked
                // folders, failed rollbacks and any directory the player modified.
                File.WriteAllLines(Path.Combine(backup, ".complete"), saved.ToArray(), new UTF8Encoding(false));
                var previous = new List<DirectoryInfo>();
                foreach (var folder in new DirectoryInfo(dir).GetDirectories(".cs2-backup-*"))
                {
                    Guid id;
                    if (folder.FullName == Path.GetFullPath(backup)
                        || !Guid.TryParseExact(folder.Name.Substring(".cs2-backup-".Length), "N", out id)
                        || CompletedBackup(folder) == null) continue;
                    previous.Add(folder);
                }
                previous.Sort((a, b) => b.LastWriteTimeUtc.CompareTo(a.LastWriteTimeUtc));
                // Keep the new snapshot and its most recent predecessor.
                for (int i = 1; i < previous.Count; i++)
                {
                    var folder = previous[i];
                    var names = CompletedBackup(folder);
                    if (names == null) continue;
                    string marker = Path.Combine(folder.FullName, ".complete");
                    File.Delete(marker);
                    foreach (string name in names)
                        File.Delete(Path.Combine(folder.FullName, name + ".bak"));
                    folder.Delete(false);
                }
            }
            catch (Exception ex)
            {
                if (log != null) log("文件已更新，无法轮转历史备份。" + ex.Message);
            }
            return backup;
        }

        private static string[] CompletedBackup(DirectoryInfo folder)
        {
            folder.Refresh();
            if (!folder.Exists || (folder.Attributes & FileAttributes.ReparsePoint) != 0) return null;
            var files = new HashSet<string>(StringComparer.Ordinal);
            foreach (var file in folder.GetFileSystemInfos())
            {
                if ((file.Attributes & (FileAttributes.ReparsePoint | FileAttributes.Directory)) != 0) return null;
                files.Add(file.Name);
            }
            if (!files.Remove(".complete") || files.Count == 0) return null;
            var marker = new FileInfo(Path.Combine(folder.FullName, ".complete"));
            if (marker.Length > 65536) return null;
            var names = File.ReadAllLines(marker.FullName);
            foreach (string name in names)
                if (!files.Remove(name + ".bak")) return null;
            return files.Count == 0 ? names : null;
        }

        private static void RemoveEmptyBackup(string path, Action<string> log)
        {
            try { Directory.Delete(path, false); }
            catch (Exception ex) { if (log != null) log("空备份目录待清理。" + ex.Message); }
        }

        internal static async Task DownloadToTempFileAsync(
            string url,
            string tempPath,
            long fallbackTotal,
            string displayName,
            int fileBase,
            int fileSpan,
            Action<SyncProgress> progress,
            CancellationToken ct,
            HttpClient http = null)
        {
            // Each candidate gets a fresh inactivity deadline. Large packs may take
            // longer than eight seconds in total as long as data keeps arriving.
            using (var attempt = CancellationTokenSource.CreateLinkedTokenSource(ct))
            {
                attempt.CancelAfter(TimeSpan.FromSeconds(8));
                try
                {
                    await DownloadOnceAsync(http ?? Client, url, tempPath, fallbackTotal, displayName,
                        fileBase, fileSpan, progress, attempt).ConfigureAwait(false);
                }
                catch (Exception ex)
                {
                    ct.ThrowIfCancellationRequested();
                    if (attempt.IsCancellationRequested || ex is OperationCanceledException)
                        throw new IOException("下载超时。", ex);
                    throw;
                }
            }
        }

        private static async Task DownloadOnceAsync(HttpClient http, string url, string tempPath,
            long fallbackTotal, string displayName, int fileBase, int fileSpan, Action<SyncProgress> progress,
            CancellationTokenSource attempt)
        {
            CancellationToken ct = attempt.Token;
            if (File.Exists(tempPath)) File.Delete(tempPath);
            object abortLock = new object();
            bool requestFinished = false;
            HttpResponseMessage activeResp = null;
            Stream activeStream = null;
            // On .NET Framework 4.x, ConnectStream.ReadAsync does not abort an in-flight socket read
            // when CancellationToken fires; dispose the response first to break out immediately.
            using (CancellationTokenRegistration abortReg = ct.Register(delegate
            {
                lock (abortLock)
                {
                    if (requestFinished) return;
                    SafeDispose(activeResp);
                    SafeDispose(activeStream);
                }
            }))
            {
                try
                {
                    HttpResponseMessage resp = await http.GetAsync(url, HttpCompletionOption.ResponseHeadersRead, ct).ConfigureAwait(false);
                    lock (abortLock)
                    {
                        activeResp = resp;
                    }
                    ct.ThrowIfCancellationRequested();
                    resp.EnsureSuccessStatusCode();
                    long total = resp.Content.Headers.ContentLength.HasValue ? resp.Content.Headers.ContentLength.Value : fallbackTotal;
                    Stream netStream = await resp.Content.ReadAsStreamAsync().ConfigureAwait(false);
                    lock (abortLock)
                    {
                        activeStream = netStream;
                    }
                    ct.ThrowIfCancellationRequested();
                    using (FileStream fs = new FileStream(tempPath, FileMode.CreateNew, FileAccess.Write, FileShare.None))
                    {
                        byte[] buffer = new byte[65536];
                        long copied = 0;
                        int read;
                        int lastPct = -1;
                        while ((read = await netStream.ReadAsync(buffer, 0, buffer.Length, ct).ConfigureAwait(false)) > 0)
                        {
                            ct.ThrowIfCancellationRequested();
                            attempt.CancelAfter(TimeSpan.FromSeconds(8));
                            if (fallbackTotal > 0 && copied + read > fallbackTotal)
                                throw new IOException("下载内容超过文件清单大小。");
                            fs.Write(buffer, 0, read);
                            copied += read;
                            if (progress != null && total > 0 && !ct.IsCancellationRequested)
                            {
                                int pct = fileBase + (int)((double)copied / total * fileSpan);
                                pct = Math.Max(0, Math.Min(99, pct));
                                if (pct != lastPct)
                                {
                                    lastPct = pct;
                                    progress(new SyncProgress
                                    {
                                        Percent = pct,
                                        Status = "下载 " + displayName + " (" + FormatBytes(copied) + " / " + FormatBytes(total) + ")"
                                    });
                                }
                            }
                        }
                    }
                }
                finally
                {
                    lock (abortLock)
                    {
                        requestFinished = true;
                        SafeDispose(activeStream);
                        activeStream = null;
                        SafeDispose(activeResp);
                        activeResp = null;
                    }
                }
            }
        }

        private static async Task DownloadAndVerifyAsync(
            int mirrorMode,
            string customPrefix,
            string targetPath,
            RemoteEntry entry,
            int fileBase,
            int fileSpan,
            Action<SyncProgress> progress,
            Action<string> log,
            CancellationToken ct)
        {
            string tempPath = targetPath + ".downloading";
            Exception lastErr = null;

            for (int attempt = 1; attempt <= 3; attempt++)
            {
                ct.ThrowIfCancellationRequested();
                try
                {
                    int mode = attempt == 1 ? mirrorMode : 0;
                    string url = BuildDownloadUrl(entry.DownloadUrl, mode, customPrefix);
                    await DownloadToTempFileAsync(url, tempPath, entry.Size, entry.Name, fileBase, fileSpan, progress, ct).ConfigureAwait(false);

                    ct.ThrowIfCancellationRequested();
                    if (!MatchesEntry(tempPath, entry, ct))
                        throw new IOException("文件大小或哈希校验失败。");

                    ct.ThrowIfCancellationRequested();
                    try
                    {
                        if (File.Exists(targetPath)) File.Delete(targetPath);
                        File.Move(tempPath, targetPath);
                    }
                    catch (Exception moveEx)
                    {
                        throw new IOException("无法写入 " + entry.Name + "，文件可能正在被 Minecraft 占用，请先关闭游戏后重试！", moveEx);
                    }
                    return;
                }
                catch (Exception ex)
                {
                    TryDelete(tempPath);
                    if (ct.IsCancellationRequested) throw new OperationCanceledException(ct);
                    lastErr = ex;
                    if (ex.Message.Contains("占用")) throw;
                    if (attempt < 3)
                    {
                        string retry = attempt == 1 && mirrorMode != 0 ? "切换至 GitHub 直连" : "直连重试";
                        if (log != null) log("下载 " + entry.Name + " 失败，" + retry + "。" + ex.Message);
                    }
                }
                if (attempt < 3)
                {
                    if (attempt != 1 || mirrorMode == 0) await Task.Delay(1200 * attempt, ct).ConfigureAwait(false);
                }
            }

            throw new IOException("下载 " + entry.Name + " 失败：" + (lastErr == null ? "未知错误" : lastErr.Message), lastErr);
        }

        internal static void SafeDispose(IDisposable resource)
        {
            if (resource == null) return;
            try
            {
                resource.Dispose();
            }
            catch
            {
            }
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

        public static string FormatBytes(long bytes)
        {
            if (bytes >= 1024 * 1024) return (bytes / 1048576.0).ToString("0.00") + " MB";
            if (bytes >= 1024) return (bytes / 1024.0).ToString("0.0") + " KB";
            return bytes.ToString() + " B";
        }
    }

    public sealed class AnnouncementResult
    {
        public string Content { get; set; }
        public string SourceLabel { get; set; }
        public bool IsLocalFallback { get; set; }
    }

    public enum AnnouncementLineKind
    {
        Blank,
        Heading1,
        Heading2,
        Heading3,
        Divider,
        Bullet,
        SubBullet,
        ItalicNote,
        Paragraph
    }

    public enum InlineKind
    {
        Normal,
        Bold,
        Code,
        Italic
    }

    public sealed class InlineSpan
    {
        public string Text { get; set; }
        public InlineKind Kind { get; set; }

        public InlineSpan(string text, InlineKind kind)
        {
            Text = text;
            Kind = kind;
        }
    }

    public sealed class AnnouncementLine
    {
        public AnnouncementLineKind Kind { get; set; }
        public List<InlineSpan> Spans { get; set; }

        public AnnouncementLine(AnnouncementLineKind kind)
        {
            Kind = kind;
            Spans = new List<InlineSpan>();
        }
    }

    public static class AnnouncementParser
    {
        public static List<AnnouncementLine> Parse(string markdown)
        {
            List<AnnouncementLine> result = new List<AnnouncementLine>();
            if (string.IsNullOrEmpty(markdown)) return result;

            string normalized = markdown.Replace("\r\n", "\n").Replace("\r", "\n");
            if (normalized.Length > 0 && normalized[0] == '\uFEFF') normalized = normalized.Substring(1);
            string[] lines = normalized.Split('\n');

            for (int i = 0; i < lines.Length; i++)
            {
                string raw = lines[i];
                string trimmed = raw.Trim();

                if (trimmed.Length == 0)
                {
                    if (result.Count > 0 && result[result.Count - 1].Kind != AnnouncementLineKind.Blank)
                    {
                        result.Add(new AnnouncementLine(AnnouncementLineKind.Blank));
                    }
                    continue;
                }

                if (trimmed == "---" || trimmed == "***" || trimmed == "___")
                {
                    result.Add(new AnnouncementLine(AnnouncementLineKind.Divider));
                    continue;
                }

                if (trimmed.StartsWith("### "))
                {
                    AnnouncementLine line = new AnnouncementLine(AnnouncementLineKind.Heading3);
                    line.Spans = ParseInline(trimmed.Substring(4).Trim());
                    result.Add(line);
                    continue;
                }

                if (trimmed.StartsWith("## "))
                {
                    AnnouncementLine line = new AnnouncementLine(AnnouncementLineKind.Heading2);
                    line.Spans = ParseInline(trimmed.Substring(3).Trim());
                    result.Add(line);
                    continue;
                }

                if (trimmed.StartsWith("# "))
                {
                    AnnouncementLine line = new AnnouncementLine(AnnouncementLineKind.Heading1);
                    line.Spans = ParseInline(trimmed.Substring(2).Trim());
                    result.Add(line);
                    continue;
                }

                int leadingSpaces = 0;
                while (leadingSpaces < raw.Length && (raw[leadingSpaces] == ' ' || raw[leadingSpaces] == '\t'))
                {
                    leadingSpaces++;
                }

                if (trimmed.StartsWith("- ") || trimmed.StartsWith("* "))
                {
                    AnnouncementLine line = new AnnouncementLine(
                        leadingSpaces >= 2 || (leadingSpaces >= 1 && raw[0] == '\t')
                            ? AnnouncementLineKind.SubBullet
                            : AnnouncementLineKind.Bullet);
                    line.Spans = ParseInline(trimmed.Substring(2).Trim());
                    result.Add(line);
                    continue;
                }

                if (trimmed.Length >= 2 && trimmed[0] == '*' && trimmed[trimmed.Length - 1] == '*'
                    && !trimmed.StartsWith("**") && !trimmed.EndsWith("**"))
                {
                    AnnouncementLine line = new AnnouncementLine(AnnouncementLineKind.ItalicNote);
                    line.Spans = ParseInline(trimmed.Substring(1, trimmed.Length - 2).Trim(), InlineKind.Italic);
                    result.Add(line);
                    continue;
                }

                AnnouncementLine para = new AnnouncementLine(AnnouncementLineKind.Paragraph);
                para.Spans = ParseInline(trimmed);
                result.Add(para);
            }

            while (result.Count > 0 && result[result.Count - 1].Kind == AnnouncementLineKind.Blank)
            {
                result.RemoveAt(result.Count - 1);
            }
            return result;
        }

        public static List<InlineSpan> ParseInline(string text)
        {
            return ParseInline(text, InlineKind.Normal);
        }

        private static List<InlineSpan> ParseInline(string text, InlineKind baseKind)
        {
            List<InlineSpan> spans = new List<InlineSpan>();
            if (string.IsNullOrEmpty(text)) return spans;

            StringBuilder buf = new StringBuilder();
            int i = 0;
            while (i < text.Length)
            {
                if (i + 1 < text.Length && text[i] == '*' && text[i + 1] == '*')
                {
                    int close = text.IndexOf("**", i + 2, StringComparison.Ordinal);
                    if (close > i + 2)
                    {
                        FlushSpan(spans, buf, baseKind);
                        spans.Add(new InlineSpan(text.Substring(i + 2, close - i - 2), InlineKind.Bold));
                        i = close + 2;
                        continue;
                    }
                }

                if (text[i] == '`')
                {
                    int close = text.IndexOf('`', i + 1);
                    if (close > i + 1)
                    {
                        FlushSpan(spans, buf, baseKind);
                        spans.Add(new InlineSpan(text.Substring(i + 1, close - i - 1), InlineKind.Code));
                        i = close + 1;
                        continue;
                    }
                }

                if (text[i] == '*' && (i + 1 >= text.Length || text[i + 1] != '*'))
                {
                    int close = FindSingleAsterisk(text, i + 1);
                    if (close > i + 1)
                    {
                        FlushSpan(spans, buf, baseKind);
                        spans.Add(new InlineSpan(text.Substring(i + 1, close - i - 1), InlineKind.Italic));
                        i = close + 1;
                        continue;
                    }
                }

                buf.Append(text[i]);
                i++;
            }

            FlushSpan(spans, buf, baseKind);
            return spans;
        }

        private static int FindSingleAsterisk(string text, int start)
        {
            for (int j = start; j < text.Length; j++)
            {
                if (text[j] == '*')
                {
                    bool prevStar = j > 0 && text[j - 1] == '*';
                    bool nextStar = j + 1 < text.Length && text[j + 1] == '*';
                    if (!prevStar && !nextStar) return j;
                }
            }
            return -1;
        }

        private static void FlushSpan(List<InlineSpan> spans, StringBuilder buf, InlineKind kind)
        {
            if (buf.Length > 0)
            {
                spans.Add(new InlineSpan(buf.ToString(), kind));
                buf.Length = 0;
            }
        }
    }
}
