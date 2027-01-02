using System;
using System.Collections.Generic;
using System.IO;
using System.Net.Http;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;
using System.Web.Script.Serialization;

namespace CS2ModUpdater
{
    internal sealed class ClientListing
    {
        internal readonly List<RemoteEntry> Mods = new List<RemoteEntry>();
        internal readonly List<RemoteEntry> Packs = new List<RemoteEntry>();
        internal int DownloadMirror;
    }

    public static partial class GitHubSyncEngine
    {
        private const string ClientListPath = "更新器/client-manifest.json";
        private const int MaxListingBytes = 128 * 1024;

        // The local copy authenticates a mirror response. Never install from it alone:
        // an old updater might contain a snapshot from before the server changed versions.
        internal static string EmbeddedListing()
        {
            using (Stream source = typeof(GitHubSyncEngine).Assembly.GetManifestResourceStream("client-manifest.json"))
            using (var reader = new StreamReader(source, Encoding.UTF8))
                return reader.ReadToEnd().Replace("\r\n", "\n");
        }

        internal static async Task<ClientListing> FetchClientListingAsync(
            int mirrorMode, string customPrefix, bool includePacks, Action<string> log,
            CancellationToken ct, HttpClient http = null)
        {
            if (http == null) http = Client;
            if (log == null) log = delegate { };
            ct.ThrowIfCancellationRequested();
            if (mirrorMode == 3 && !ValidMirrorPrefix(customPrefix))
                throw new ArgumentException("请填写有效的 HTTPS 镜像前缀。");
            int downloadMirror = mirrorMode;
            string mirrorListing = null;
            if (mirrorMode != 0)
            {
                try
                {
                    string json = await ReadListingAsync(http, BuildRawFileUrl(ClientListPath, mirrorMode, customPrefix, true), false, ct).ConfigureAwait(false);
                    // A proxy must not be able to supply both arbitrary JARs and their hashes.
                    mirrorListing = json.Replace("\r\n", "\n");
                    if (mirrorListing == EmbeddedListing())
                    {
                        ClientListing result = ParseListing(json);
                        result.DownloadMirror = mirrorMode;
                        log("清单已核对，来自 " + MirrorLabel(mirrorMode) + "。");
                        return result;
                    }
                    log(MirrorLabel(mirrorMode) + " 的清单与内置版本不同，改向 GitHub 核实当前发布。");
                }
                catch (Exception ex)
                {
                    ct.ThrowIfCancellationRequested();
                    downloadMirror = 0;
                    log(MirrorLabel(mirrorMode) + " 清单读取失败，改用直连。" + ex.Message);
                }
            }

            string source = null;
            IOException unavailable = null;
            try
            {
                source = await ReadListingAsync(http, BuildRawFileUrl(ClientListPath, 0, "", true), false, ct).ConfigureAwait(false);
            }
            catch (IOException failure)
            {
                ct.ThrowIfCancellationRequested();
                unavailable = failure;
            }
            if (unavailable != null)
            {
                // Only transport failures can use the legacy endpoint. A broken official
                // document must never be interpreted as a request to delete local files.
                log("GitHub 直连清单不可用，尝试备用 GitHub API。" + unavailable.Message);
                try
                {
                    var fallback = new ClientListing { DownloadMirror = mirrorMode };
                    await ReadDirectoryAsync(http, fallback.Mods, RemoteClientMods, ".jar", ct).ConfigureAwait(false);
                    if (includePacks) await ReadDirectoryAsync(http, fallback.Packs, RemoteResourcePacks, ".zip", ct).ConfigureAwait(false);
                    ValidateLayout(fallback, includePacks);
                    log("已通过备用 GitHub API 核对清单。");
                    return fallback;
                }
                catch (Exception ex)
                {
                    ct.ThrowIfCancellationRequested();
                    throw new IOException("直连清单不可用（" + unavailable.Message + "），备用 GitHub API 失败。" + ex.Message, ex);
                }
            }
            ClientListing listing = ParseListing(source);
            listing.DownloadMirror = mirrorListing == null || mirrorListing == source.Replace("\r\n", "\n")
                ? downloadMirror : 0;
            if (listing.DownloadMirror != downloadMirror) log("镜像清单与官方源不一致，后续文件使用直连。");
            log("已读取 GitHub 直连清单。");
            return listing;
        }

        private static string Header(HttpResponseMessage response, string name)
        {
            IEnumerable<string> values;
            if (response.Headers.TryGetValues(name, out values))
                foreach (string value in values) return value.Trim();
            return "";
        }

        private static string FailureReason(HttpResponseMessage response, bool api)
        {
            int code = (int)response.StatusCode;
            string message = "HTTP " + code;
            bool quota = api && (code == 403 || code == 429) && Header(response, "X-RateLimit-Remaining") == "0";
            if (quota) message += "，GitHub API 请求额度已用完";
            else if (code == 429) message += "，请求过于频繁";
            else if (code == 403) message += "，访问被拒绝";
            else if (code == 404) message += "，未找到清单";
            long seconds;
            if (long.TryParse(Header(response, "Retry-After"), out seconds) && seconds > 0)
                return message + "，请在 " + seconds + " 秒后重试。";
            if (quota && long.TryParse(Header(response, "X-RateLimit-Reset"), out seconds) && seconds > 0 && seconds < 253402214400L)
            {
                DateTime reset = new DateTime(1970, 1, 1, 0, 0, 0, DateTimeKind.Utc).AddSeconds(seconds);
                if (reset > DateTime.UtcNow) message += "，预计恢复时间 " + reset.ToLocalTime().ToString("MM-dd HH:mm:ss");
            }
            return message + "。";
        }

        internal static async Task<string> ReadListingAsync(HttpClient http, string url, bool api, CancellationToken ct)
        {
            using (var timeout = CancellationTokenSource.CreateLinkedTokenSource(ct))
            using (var request = new HttpRequestMessage(HttpMethod.Get, url))
            {
                timeout.CancelAfter(TimeSpan.FromSeconds(6));
                request.Headers.CacheControl = new System.Net.Http.Headers.CacheControlHeaderValue { NoCache = true };
                if (api) request.Headers.Accept.ParseAdd("application/vnd.github.v3+json");
                try
                {
                    using (var response = await http.SendAsync(request, HttpCompletionOption.ResponseHeadersRead, timeout.Token).ConfigureAwait(false))
                    using (timeout.Token.Register(response.Dispose))
                    {
                        timeout.Token.ThrowIfCancellationRequested();
                        if (!response.IsSuccessStatusCode) throw new IOException(FailureReason(response, api));
                        if (response.Content == null || response.Content.Headers.ContentLength > MaxListingBytes)
                            throw new InvalidDataException("清单为空或过大，已停止同步。");
                        using (var stream = await response.Content.ReadAsStreamAsync().ConfigureAwait(false))
                        using (var buffer = new MemoryStream())
                        {
                            byte[] block = new byte[4096];
                            int count;
                            while ((count = await stream.ReadAsync(block, 0, block.Length, timeout.Token).ConfigureAwait(false)) > 0)
                            {
                                if (buffer.Length + count > MaxListingBytes)
                                    throw new InvalidDataException("清单过大，已停止同步。");
                                buffer.Write(block, 0, count);
                            }
                            timeout.Token.ThrowIfCancellationRequested();
                            return new UTF8Encoding(false, true).GetString(buffer.ToArray()).TrimStart('\uFEFF');
                        }
                    }
                }
                catch (Exception ex)
                {
                    ct.ThrowIfCancellationRequested();
                    if (timeout.IsCancellationRequested || ex is OperationCanceledException)
                        throw new IOException("获取清单超时。", ex);
                    if (ex is HttpRequestException) throw new IOException("网络连接失败。", ex);
                    throw;
                }
            }
        }

        private static object ListingJson(string json)
        {
            try
            {
                return new JavaScriptSerializer { RecursionLimit = 12, MaxJsonLength = MaxListingBytes }.DeserializeObject(json);
            }
            catch (Exception ex)
            {
                throw new InvalidDataException("清单不是有效的 JSON，已停止同步。", ex);
            }
        }

        private static string Field(Dictionary<string, object> row, string key)
        {
            object value;
            return row != null && row.TryGetValue(key, out value) ? value as string ?? "" : "";
        }

        private static RemoteEntry BuildEntry(Dictionary<string, object> row, string dir, string suffix, bool api)
        {
            string path = Field(row, "path");
            string name = path.Substring(path.LastIndexOf('/') + 1);
            string sha = Field(row, "sha");
            string sha256 = api ? "" : Field(row, "sha256");
            object size;
            if (path != dir + "/" + name || !SafeName(name, suffix) ||
                (api && Field(row, "name") != name) ||
                !Regex.IsMatch(sha, @"\A[0-9a-f]{40}\z") ||
                (!api && !Regex.IsMatch(sha256, @"\A[0-9a-f]{64}\z")) ||
                !row.TryGetValue("size", out size) || (!(size is int) && !(size is long)) ||
                Convert.ToInt64(size) <= 0 || Convert.ToInt64(size) > 1024L * 1024 * 1024)
                throw new InvalidDataException("清单路径、大小或校验值异常，已停止同步。");
            return new RemoteEntry {
                Name = name, Path = path, Size = Convert.ToInt64(size), Sha = sha, Sha256 = sha256,
                DownloadUrl = BuildRawFileUrl(path, 0, "", false) + "?v=" + sha
            };
        }

        internal static ClientListing ParseListing(string json)
        {
            var listing = ReadEntries(json);
            ValidateLayout(listing, true);
            return listing;
        }

        private static ClientListing ReadEntries(string json)
        {
            var document = ListingJson(json) as Dictionary<string, object>;
            object schema, files;
            if (document == null || !document.TryGetValue("schema", out schema) || !object.Equals(schema, 1) ||
                !document.TryGetValue("files", out files) || !(files is object[]))
                throw new InvalidDataException("无法识别清单格式，请检查更新器版本。");
            var listing = new ClientListing();
            foreach (object item in (object[])files)
            {
                var row = item as Dictionary<string, object>;
                if (Field(row, "path").StartsWith(RemoteClientMods + "/", StringComparison.Ordinal))
                    listing.Mods.Add(BuildEntry(row, RemoteClientMods, ".jar", false));
                else
                    listing.Packs.Add(BuildEntry(row, RemoteResourcePacks, ".zip", false));
            }
            return listing;
        }

        private static async Task ReadDirectoryAsync(HttpClient http, List<RemoteEntry> entries,
            string dir, string suffix, CancellationToken ct)
        {
            string url = "https://api.github.com/repos/" + RepoOwner + "/" + RepoName
                + "/contents/" + EncodeRepoPath(dir) + "?ref=" + Uri.EscapeDataString(Branch);
            var rows = ListingJson(await ReadListingAsync(http, url, true, ct).ConfigureAwait(false)) as object[];
            if (rows == null) throw new InvalidDataException("目录列表格式错误。");
            foreach (object item in rows)
            {
                var row = item as Dictionary<string, object>;
                if (Field(row, "type") == "file" && Field(row, "name").EndsWith(suffix, StringComparison.OrdinalIgnoreCase))
                    entries.Add(BuildEntry(row, dir, suffix, true));
            }
        }

        private static void ValidateLayout(ClientListing listing, bool includePacks)
        {
            var names = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            foreach (var entry in listing.Mods)
                if (!names.Add(entry.Name)) throw new InvalidDataException("客户端模组重复。");
            // Compare logical IDs, not package counts. ReleaseIds also checks
            // bundle ownership and duplicate versions before any file is retired.
            var reference = ReadEntries(EmbeddedListing());
            var expected = ReleaseIds(new HashSet<string>(reference.Mods.ConvertAll(e => e.Name), StringComparer.OrdinalIgnoreCase));
            var ids = ReleaseIds(names);
            bool bundled = ids.Remove("cs2pve");
            expected.Remove("cs2pve");
            if (expected.Count == 0 || !ids.SetEquals(expected))
                throw new InvalidDataException("客户端模组清单不完整，已停止同步。");
            foreach (var entry in listing.Mods)
            {
                const string prefix = "cs2fairplay-";
                if (!entry.Name.StartsWith(prefix, StringComparison.OrdinalIgnoreCase)) continue;
                Version version;
                if (!Version.TryParse(Path.GetFileNameWithoutExtension(entry.Name).Substring(prefix.Length), out version)
                    || bundled != (version >= new Version(0, 8, 0)))
                    throw new InvalidDataException("清单混用了不同阶段的模组，已停止同步。");
            }
            if (!includePacks) return;
            names.Clear();
            foreach (var entry in listing.Packs)
                if (!names.Add(entry.Name)) throw new InvalidDataException("资源包重复。");
            if (names.Count == 0 || !names.SetEquals(reference.Packs.ConvertAll(e => e.Name)))
                throw new InvalidDataException("客户端资源包清单不完整或有未知文件，已停止同步。");
        }
    }
}
