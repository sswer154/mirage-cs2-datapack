using System;
using System.Collections.Generic;
using System.IO;
using System.Net;
using System.Net.Http;
using System.Text;
using System.Threading;
using System.Threading.Tasks;
using System.Web.Script.Serialization;

namespace CS2ModUpdater
{
    static partial class Program
    {
        // Never call a real mirror or the player's GitHub API during --self-test.
        private sealed class ListingHandler : HttpMessageHandler
        {
            internal readonly List<Uri> Requests = new List<Uri>();
            internal Func<Uri, HttpResponseMessage> Reply;

            protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken ct)
            {
                ct.ThrowIfCancellationRequested();
                Assert(request.Headers.Authorization == null, "No credentials in public requests");
                Requests.Add(request.RequestUri);
                return Task.FromResult(Reply(request.RequestUri));
            }
        }

        private static HttpResponseMessage Response(int status, string content)
        {
            return new HttpResponseMessage((HttpStatusCode)status)
            {
                Content = new StringContent(content, Encoding.UTF8, "application/json")
            };
        }

        private static void RunListingTests()
        {
            string json = GitHubSyncEngine.EmbeddedListing();
            var valid = GitHubSyncEngine.ParseListing(json);
            Assert(valid.Mods.Count >= 4 && valid.Packs.Count == 2, "Supported release");
            string[] hosts = { "raw.githubusercontent.com", "ghfast.top", "gh-proxy.com", "mirror.invalid" };
            var mock = new ListingHandler();
            using (var http = new HttpClient(mock))
            {
                Func<int, bool, ClientListing> load = (mode, packs) => {
                    mock.Requests.Clear();
                    return GitHubSyncEngine.FetchClientListingAsync(mode, "https://mirror.invalid",
                        packs, null, CancellationToken.None, http).GetAwaiter().GetResult();
                };
                mock.Reply = uri => uri.Host == "api.github.com" ? Response(403, "") : Response(200, json);
                for (int mode = 0; mode < hosts.Length; mode++)
                {
                    ClientListing result = load(mode, true);
                    Assert(mock.Requests.Count == 1 && mock.Requests[0].Host == hosts[mode] &&
                        mock.Requests[0].AbsolutePath.EndsWith("/client-manifest.json") &&
                        mock.Requests[0].Query.Contains("t=") && result.DownloadMirror == mode &&
                        result.Mods.Count == valid.Mods.Count && result.Packs.Count == 2, "Single request without API " + mode);
                }
                mock.Reply = uri => uri.Host == hosts[0] ? Response(200, json) : Response(503, "");
                Assert(load(1, true).DownloadMirror == 0 && mock.Requests.Count == 2 &&
                    mock.Requests[1].Host == hosts[0], "Unavailable mirror falls back to raw");
                string firstHash = valid.Mods[0].Sha256;
                mock.Reply = uri => Response(200, uri.Host == hosts[0] ? json : json.Replace(firstHash, new string('0', 64)));
                ClientListing confirmed = load(2, false);
                Assert(confirmed.Mods[0].Sha256 == firstHash && confirmed.DownloadMirror == 0 &&
                    mock.Requests.Count == 2, "Confirm unexpected mirror content");

                string firstPath = valid.Mods[0].Path;
                foreach (string invalid in new[] { "", "<html>error</html>", "{}", "{\"schema\":1,\"files\":[]}",
                    json.Replace(firstHash, "x"), json.Replace(firstPath, "../other.jar"),
                    json.Replace(firstPath, valid.Mods[1].Path), json.Replace(firstPath, "模组/mods/服务端模组/file.jar"),
                    json.Replace(valid.Packs[0].Path, valid.Packs[1].Path), new string('x', 130 * 1024) })
                {
                    mock.Reply = uri => Response(200, invalid);
                    bool rejected = false;
                    try { load(1, true); }
                    catch (InvalidDataException) { rejected = true; }
                    Assert(rejected && mock.Requests.Count == 2, "Invalid authoritative listing must stop");
                }

                var apiRows = new List<object>();
                foreach (var entry in valid.Mods)
                    apiRows.Add(new { type = "file", name = entry.Name, path = entry.Path, size = entry.Size, sha = entry.Sha });
                var serializer = new JavaScriptSerializer();
                mock.Reply = uri => uri.Host == "api.github.com" ? Response(200, serializer.Serialize(apiRows)) : Response(404, "");
                Assert(load(0, false).Mods.Count == valid.Mods.Count && mock.Requests.Count == 2, "Legacy mod-only fallback");
                apiRows.RemoveAt(0);
                bool partial = false;
                try { load(0, false); }
                catch (IOException) { partial = true; }
                Assert(partial, "Reject incomplete fallback");

                foreach (int code in new[] { 403, 429 })
                foreach (string remaining in new[] { "0", "41" })
                {
                    mock.Reply = uri => {
                        if (uri.Host != "api.github.com") return Response(503, "");
                        var error = Response(code, "");
                        error.Headers.TryAddWithoutValidation("X-RateLimit-Remaining", remaining);
                        error.Headers.TryAddWithoutValidation("Retry-After", "120");
                        return error;
                    };
                    string errorText = "";
                    try { load(2, true); }
                    catch (IOException ex) { errorText = ex.Message; }
                    Assert(errorText.Contains("HTTP " + code) && errorText.Contains("120") &&
                        errorText.Contains("额度已用完") == (remaining == "0") && mock.Requests.Count == 3,
                        "Differentiate access failure from quota " + code + "/" + remaining);
                }
                using (var cancel = new CancellationTokenSource())
                {
                    mock.Requests.Clear();
                    mock.Reply = uri => { cancel.Cancel(); return Response(503, ""); };
                    bool stopped = false;
                    try { GitHubSyncEngine.FetchClientListingAsync(1, "", true, null, cancel.Token, http).GetAwaiter().GetResult(); }
                    catch (OperationCanceledException) { stopped = true; }
                    Assert(stopped && mock.Requests.Count == 1, "Cancellation prevents network fallback");
                }
            }
        }
    }
}
