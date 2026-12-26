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
using System.Web.Script.Serialization;

namespace CS2ModUpdater
{
    public sealed class RemoteEntry
    {
        public string Name { get; set; }
        public string Path { get; set; }
        public string Sha { get; set; }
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

    public static class GitHubSyncEngine
    {
        public const string AppVersion = "1.3.0";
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

        public static string BuildDownloadUrl(string rawUrl, int mirrorMode, string customPrefix)
        {
            string prefix = "";
            if (mirrorMode == 1) prefix = "https://ghfast.top/";
            else if (mirrorMode == 2) prefix = "https://gh-proxy.com/";
            else if (mirrorMode == 3) prefix = customPrefix == null ? "" : customPrefix.Trim();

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
            using (CancellationTokenSource timeoutCts = CancellationTokenSource.CreateLinkedTokenSource(ct))
            {
                timeoutCts.CancelAfter(TimeSpan.FromSeconds(15));
                CancellationToken token = timeoutCts.Token;

                bool primaryNotFound = false;
                string primaryErr = null;
                AnnouncementResult primary = await TryFetchRawTextAsync(
                    RemoteAnnouncementPath, mirrorMode, customMirrorPrefix, token,
                    delegate(bool notFound, string err)
                    {
                        primaryNotFound = notFound;
                        primaryErr = err;
                    });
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
                        FallbackAnnouncementPath, mirrorMode, customMirrorPrefix, token,
                        delegate(bool notFound, string err) { fbErr = err; });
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
                    using (HttpRequestMessage req = new HttpRequestMessage(HttpMethod.Get, url))
                    {
                        req.Headers.CacheControl = new System.Net.Http.Headers.CacheControlHeaderValue { NoCache = true };
                        using (HttpResponseMessage resp = await Client.SendAsync(req, ct))
                        {
                            if (resp.StatusCode == HttpStatusCode.NotFound)
                            {
                                sawNotFound = true;
                                lastErr = "远端文件不存在（HTTP 404）";
                                continue;
                            }
                            resp.EnsureSuccessStatusCode();
                            byte[] bytes = await resp.Content.ReadAsByteArrayAsync();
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
                    if (ct.IsCancellationRequested)
                    {
                        lastErr = "请求超时";
                        break;
                    }
                    throw;
                }
                catch (Exception ex)
                {
                    lastErr = ex.Message;
                }
            }

            if (reportFailure != null) reportFailure(sawNotFound, lastErr);
            return null;
        }

        public static string EncodeRepoPath(string repoPath)
        {
            string[] parts = repoPath.Split(new char[] { '/' }, StringSplitOptions.RemoveEmptyEntries);
            for (int i = 0; i < parts.Length; i++)
            {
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
            string[] lines = toml.Split(new char[] { '\r', '\n' }, StringSplitOptions.RemoveEmptyEntries);
            for (int i = 0; i < lines.Length; i++)
            {
                string line = lines[i].Trim();
                int hashIdx = line.IndexOf('#');
                if (hashIdx >= 0 && !line.Contains("\"")) line = line.Substring(0, hashIdx).Trim();
                if (line.StartsWith("[[") && line.EndsWith("]]"))
                {
                    inModsSection = string.Equals(line, "[[mods]]", StringComparison.OrdinalIgnoreCase);
                    continue;
                }
                if (inModsSection)
                {
                    Match m = Regex.Match(line, "^modId\\s*=\\s*[\"']([^\"']+)[\"']");
                    if (m.Success)
                    {
                        string id = m.Groups[1].Value.Trim();
                        if (!string.IsNullOrEmpty(id) && !ids.Contains(id)) ids.Add(id);
                    }
                }
            }
            return ids;
        }

        public static async Task<List<RemoteEntry>> FetchRemoteEntriesAsync(
            string remoteDir,
            string extensionFilter,
            Action<string> log,
            CancellationToken ct)
        {
            string apiUrl = "https://api.github.com/repos/" + RepoOwner + "/" + RepoName
                + "/contents/" + EncodeRepoPath(remoteDir) + "?ref=" + Uri.EscapeDataString(Branch);

            string json = await GetStringWithRetryAsync(apiUrl, log, ct);
            JavaScriptSerializer serializer = new JavaScriptSerializer();
            object[] rawItems = serializer.Deserialize<object[]>(json);
            List<RemoteEntry> entries = new List<RemoteEntry>();
            if (rawItems == null) return entries;

            for (int i = 0; i < rawItems.Length; i++)
            {
                ct.ThrowIfCancellationRequested();
                Dictionary<string, object> dict = rawItems[i] as Dictionary<string, object>;
                if (dict == null) continue;
                string type = GetString(dict, "type");
                string name = GetString(dict, "name");
                if (!string.Equals(type, "file", StringComparison.OrdinalIgnoreCase)) continue;
                if (!string.IsNullOrEmpty(extensionFilter) && !name.EndsWith(extensionFilter, StringComparison.OrdinalIgnoreCase)) continue;

                RemoteEntry entry = new RemoteEntry();
                entry.Name = name;
                entry.Path = GetString(dict, "path");
                entry.Sha = GetString(dict, "sha").ToLowerInvariant();
                entry.Size = GetLong(dict, "size");
                string rawUrl = "https://raw.githubusercontent.com/" + RepoOwner + "/" + RepoName + "/"
                    + Branch + "/" + EncodeRepoPath(entry.Path);
                entry.DownloadUrl = rawUrl;
                entries.Add(entry);
            }

            entries.Sort(delegate(RemoteEntry a, RemoteEntry b)
            {
                return StringComparer.OrdinalIgnoreCase.Compare(a.Name, b.Name);
            });
            return entries;
        }

        private static string GetString(Dictionary<string, object> dict, string key)
        {
            object val;
            if (!dict.TryGetValue(key, out val) || val == null) return "";
            return val.ToString();
        }

        private static long GetLong(Dictionary<string, object> dict, string key)
        {
            object val;
            if (!dict.TryGetValue(key, out val) || val == null) return 0L;
            return Convert.ToInt64(val);
        }

        private static async Task<string> GetStringWithRetryAsync(string url, Action<string> log, CancellationToken ct)
        {
            Exception lastErr = null;
            for (int attempt = 1; attempt <= 3; attempt++)
            {
                ct.ThrowIfCancellationRequested();
                try
                {
                    using (HttpRequestMessage req = new HttpRequestMessage(HttpMethod.Get, url))
                    {
                        req.Headers.Accept.ParseAdd("application/vnd.github.v3+json");
                        using (HttpResponseMessage resp = await Client.SendAsync(req, ct))
                        {
                            if (resp.StatusCode == HttpStatusCode.Forbidden || (int)resp.StatusCode == 429)
                            {
                                string resetMsg = "";
                                IEnumerable<string> resetVals;
                                if (resp.Headers.TryGetValues("X-RateLimit-Reset", out resetVals))
                                {
                                    foreach (string v in resetVals)
                                    {
                                        long unix;
                                        if (long.TryParse(v, out unix))
                                        {
                                            DateTime localReset = new DateTime(1970, 1, 1, 0, 0, 0, DateTimeKind.Utc).AddSeconds(unix).ToLocalTime();
                                            resetMsg = "（预计恢复时间：" + localReset.ToString("HH:mm:ss") + "）";
                                        }
                                        break;
                                    }
                                }
                                throw new InvalidOperationException("GitHub API 访问受限或触发匿名限流" + resetMsg + "，请开启代理或稍后重试。");
                            }
                            resp.EnsureSuccessStatusCode();
                            return await resp.Content.ReadAsStringAsync();
                        }
                    }
                }
                catch (OperationCanceledException)
                {
                    throw;
                }
                catch (InvalidOperationException)
                {
                    throw;
                }
                catch (Exception ex)
                {
                    if (ct.IsCancellationRequested) throw new OperationCanceledException(ct);
                    lastErr = ex;
                    if (attempt < 3)
                    {
                        if (log != null) log("获取清单失败（第 " + attempt + " 次），正在重试：" + ex.Message);
                    }
                }
                if (attempt < 3)
                {
                    await Task.Delay(1200 * attempt, ct);
                }
            }
            throw new IOException("无法连接 GitHub 获取更新清单：" + (lastErr == null ? "未知错误" : lastErr.Message), lastErr);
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
                remoteNames.Add(entry.Name);
                string localFile = Path.Combine(localDir, entry.Name);
                bool match = false;
                if (File.Exists(localFile))
                {
                    try
                    {
                        FileInfo fi = new FileInfo(localFile);
                        if (fi.Length == entry.Size)
                        {
                            string localSha = ComputeGitBlobSha1(localFile, ct);
                            if (string.Equals(localSha, entry.Sha, StringComparison.OrdinalIgnoreCase))
                            {
                                match = true;
                            }
                        }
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

            if (!checkOnly)
            {
                for (int i = 0; i < needDownload.Count; i++)
                {
                    ct.ThrowIfCancellationRequested();
                    RemoteEntry entry = needDownload[i];
                    string targetPath = Path.Combine(localDir, entry.Name);
                    string url = BuildDownloadUrl(entry.DownloadUrl, mirrorMode, customMirrorPrefix);
                    int fileBase = basePercent + (int)((double)i / Math.Max(1, needDownload.Count) * spanPercent);
                    int fileSpan = Math.Max(1, spanPercent / Math.Max(1, needDownload.Count));

                    if (log != null) log("正在下载 " + entry.Name + " (" + FormatBytes(entry.Size) + ")...");
                    await DownloadAndVerifyAsync(url, targetPath, entry, fileBase, fileSpan, progress, log, ct);
                    ct.ThrowIfCancellationRequested();
                    result.Downloaded++;
                    if (log != null) log("完成：" + entry.Name);
                }
            }

            ct.ThrowIfCancellationRequested();

            // Collect all remote mod IDs (including multi-mod bundles and legacy absorbed IDs) for cleanup.
            HashSet<string> remoteModIds = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            if (isModDir && Directory.Exists(localDir))
            {
                for (int i = 0; i < remoteEntries.Count; i++)
                {
                    ct.ThrowIfCancellationRequested();
                    string remoteLocal = Path.Combine(localDir, remoteEntries[i].Name);
                    if (File.Exists(remoteLocal))
                    {
                        List<string> modIds = ExtractModIdsFromJar(remoteLocal);
                        for (int j = 0; j < modIds.Count; j++) remoteModIds.Add(modIds[j]);
                    }
                }
                if (remoteModIds.Contains("cs2fairplay"))
                {
                    remoteModIds.Add("nearbyradar");
                }
            }

            ct.ThrowIfCancellationRequested();
            List<string> obsolete = FindObsoleteFiles(localDir, manifestName, remoteNames, isModDir ? remoteModIds : null, isModDir ? ".jar" : ".zip");
            if (checkOnly)
            {
                result.ToRemoveOld = obsolete.Count;
                for (int i = 0; i < obsolete.Count; i++)
                {
                    result.Details.Add("[待清理旧版] " + obsolete[i]);
                }
            }
            else
            {
                for (int i = 0; i < obsolete.Count; i++)
                {
                    ct.ThrowIfCancellationRequested();
                    string path = Path.Combine(localDir, obsolete[i]);
                    try
                    {
                        if (File.Exists(path))
                        {
                            File.Delete(path);
                            result.RemovedOld++;
                            if (log != null) log("已清理旧版：" + obsolete[i]);
                        }
                    }
                    catch (Exception ex)
                    {
                        throw new IOException("无法删除旧文件 " + obsolete[i] + "（可能正在被 Minecraft 占用，请先关闭游戏后重试）：" + ex.Message, ex);
                    }
                }

                ct.ThrowIfCancellationRequested();
                string manifestPath = Path.Combine(localDir, manifestName);
                List<string> manifestLines = new List<string>();
                for (int i = 0; i < remoteEntries.Count; i++) manifestLines.Add(remoteEntries[i].Name);
                File.WriteAllLines(manifestPath, manifestLines.ToArray(), new UTF8Encoding(false));
            }

            ct.ThrowIfCancellationRequested();
            if (progress != null)
            {
                progress(new SyncProgress { Percent = Math.Min(100, basePercent + spanPercent), Status = label + "处理完成" });
            }
            return result;
        }

        public static List<string> FindObsoleteFiles(
            string localDir,
            string manifestName,
            HashSet<string> remoteNames,
            HashSet<string> remoteModIds,
            string extensionFilter)
        {
            List<string> obsolete = new List<string>();
            if (!Directory.Exists(localDir)) return obsolete;
            HashSet<string> added = new HashSet<string>(StringComparer.OrdinalIgnoreCase);

            // 1. Files tracked in previous manifest that no longer exist remotely.
            string manifestPath = Path.Combine(localDir, manifestName);
            if (File.Exists(manifestPath))
            {
                string[] lines = File.ReadAllLines(manifestPath, Encoding.UTF8);
                for (int i = 0; i < lines.Length; i++)
                {
                    string name = lines[i].Trim();
                    if (string.IsNullOrEmpty(name)) continue;
                    if (!remoteNames.Contains(name) && File.Exists(Path.Combine(localDir, name)))
                    {
                        if (added.Add(name)) obsolete.Add(name);
                    }
                }
            }

            // 2. Remove older local JARs sharing any modId declared inside a remote mod or bundle.
            if (remoteModIds != null && remoteModIds.Count > 0)
            {
                string[] localFiles = Directory.GetFiles(localDir, "*" + extensionFilter);
                for (int i = 0; i < localFiles.Length; i++)
                {
                    string fileName = Path.GetFileName(localFiles[i]);
                    if (remoteNames.Contains(fileName)) continue;
                    List<string> modIds = ExtractModIdsFromJar(localFiles[i]);
                    for (int j = 0; j < modIds.Count; j++)
                    {
                        if (remoteModIds.Contains(modIds[j]))
                        {
                            if (added.Add(fileName)) obsolete.Add(fileName);
                            break;
                        }
                    }
                }
            }

            obsolete.Sort(StringComparer.OrdinalIgnoreCase);
            return obsolete;
        }

        internal static async Task DownloadToTempFileAsync(
            string url,
            string tempPath,
            long fallbackTotal,
            string displayName,
            int fileBase,
            int fileSpan,
            Action<SyncProgress> progress,
            CancellationToken ct)
        {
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
                    HttpResponseMessage resp = await Client.GetAsync(url, HttpCompletionOption.ResponseHeadersRead, ct);
                    lock (abortLock)
                    {
                        activeResp = resp;
                    }
                    ct.ThrowIfCancellationRequested();
                    resp.EnsureSuccessStatusCode();
                    long total = resp.Content.Headers.ContentLength.HasValue ? resp.Content.Headers.ContentLength.Value : fallbackTotal;
                    Stream netStream = await resp.Content.ReadAsStreamAsync();
                    lock (abortLock)
                    {
                        activeStream = netStream;
                    }
                    ct.ThrowIfCancellationRequested();
                    using (FileStream fs = new FileStream(tempPath, FileMode.Create, FileAccess.Write, FileShare.None))
                    {
                        byte[] buffer = new byte[65536];
                        long copied = 0;
                        int read;
                        int lastPct = -1;
                        while ((read = await netStream.ReadAsync(buffer, 0, buffer.Length, ct)) > 0)
                        {
                            ct.ThrowIfCancellationRequested();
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
            string url,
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
                    await DownloadToTempFileAsync(url, tempPath, entry.Size, entry.Name, fileBase, fileSpan, progress, ct);

                    ct.ThrowIfCancellationRequested();
                    FileInfo tempInfo = new FileInfo(tempPath);
                    if (entry.Size > 0 && tempInfo.Length != entry.Size)
                    {
                        throw new IOException("下载大小校验失败（期望 " + entry.Size + " 字节，实际 " + tempInfo.Length + " 字节）");
                    }
                    if (!string.IsNullOrEmpty(entry.Sha))
                    {
                        string sha = ComputeGitBlobSha1(tempPath, ct);
                        if (!string.Equals(sha, entry.Sha, StringComparison.OrdinalIgnoreCase))
                        {
                            throw new IOException("下载哈希校验失败（期望 " + entry.Sha.Substring(0, 8) + "，实际 " + sha.Substring(0, 8) + "）");
                        }
                    }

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
                catch (OperationCanceledException)
                {
                    TryDelete(tempPath);
                    throw;
                }
                catch (Exception ex)
                {
                    TryDelete(tempPath);
                    if (ct.IsCancellationRequested) throw new OperationCanceledException(ct);
                    lastErr = ex;
                    if (ex.Message.Contains("占用")) throw;
                    if (attempt < 3)
                    {
                        if (log != null) log("下载 " + entry.Name + " 失败（第 " + attempt + " 次），重试中：" + ex.Message);
                    }
                }
                if (attempt < 3)
                {
                    await Task.Delay(1200 * attempt, ct);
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
