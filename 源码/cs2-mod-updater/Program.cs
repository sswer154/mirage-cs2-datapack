using System;
using System.Collections.Generic;
using System.IO;
using System.IO.Compression;
using System.Net;
using System.Runtime.InteropServices;
using System.Text;
using System.Threading;
using System.Windows.Forms;

namespace CS2ModUpdater
{
    static class Program
    {
        [DllImport("user32.dll")]
        private static extern bool SetProcessDPIAware();

        [STAThread]
        static int Main(string[] args)
        {
            try
            {
                ServicePointManager.SecurityProtocol = (SecurityProtocolType)3072 | (SecurityProtocolType)768 | SecurityProtocolType.Tls;
            }
            catch
            {
                ServicePointManager.SecurityProtocol = SecurityProtocolType.Tls12;
            }

            if (args != null && args.Length > 0)
            {
                if (string.Equals(args[0], "--self-test", StringComparison.OrdinalIgnoreCase))
                {
                    return RunSelfTest();
                }
                if (string.Equals(args[0], "--check", StringComparison.OrdinalIgnoreCase) && args.Length >= 2)
                {
                    return RunHeadlessCheck(args[1]);
                }
                if (string.Equals(args[0], "--screenshot", StringComparison.OrdinalIgnoreCase) && args.Length >= 2)
                {
                    try { SetProcessDPIAware(); } catch { }
                    Application.EnableVisualStyles();
                    Application.SetCompatibleTextRenderingDefault(false);
                    string tabMode = args.Length >= 3 ? args[2] : "announcement";
                    MainForm form = new MainForm();
                    form.CaptureScreenshot(args[1], tabMode);
                    return 0;
                }
            }

            try
            {
                SetProcessDPIAware();
            }
            catch
            {
            }

            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            Application.Run(new MainForm());
            return 0;
        }

        private static void Assert(bool condition, string message)
        {
            if (!condition) throw new InvalidOperationException("ASSERTION FAILED: " + message);
        }

        private static int RunSelfTest()
        {
            string tempRoot = Path.Combine(Path.GetTempPath(), "cs2_updater_selftest_" + Guid.NewGuid().ToString("N"));
            try
            {
                Directory.CreateDirectory(tempRoot);

                // 1. Git Blob SHA-1 known vector: "hello\n" -> ce013625030ba8dba906f756967f9e9ca394464a
                string helloFile = Path.Combine(tempRoot, "hello.txt");
                File.WriteAllBytes(helloFile, Encoding.ASCII.GetBytes("hello\n"));
                string helloSha = GitHubSyncEngine.ComputeGitBlobSha1(helloFile);
                Assert(helloSha == "ce013625030ba8dba906f756967f9e9ca394464a", "Git Blob SHA-1 mismatch: " + helloSha);

                // 2. Mirror URL builder
                string raw = "https://raw.githubusercontent.com/sswer154/mirage-cs2-datapack/master/test.jar";
                Assert(GitHubSyncEngine.BuildDownloadUrl(raw, 0, "") == raw, "Direct mirror URL");
                Assert(GitHubSyncEngine.BuildDownloadUrl(raw, 1, "") == "https://ghfast.top/" + raw, "ghfast mirror URL");
                Assert(GitHubSyncEngine.BuildDownloadUrl(raw, 2, "") == "https://gh-proxy.com/" + raw, "gh-proxy mirror URL");
                Assert(GitHubSyncEngine.BuildDownloadUrl(raw, 3, "https://mirror.example") == "https://mirror.example/" + raw, "Custom mirror URL");

                // 3. TOML modId parsing
                string sampleToml = "modLoader=\"javafml\"\n[[mods]]\nmodId = \"nearbyradar\"\nversion = \"2.1.1\"\n[[dependencies.nearbyradar]]\nmodId=\"neoforge\"\n";
                Assert(GitHubSyncEngine.ParseModIdFromToml(sampleToml) == "nearbyradar", "TOML modId parse");

                // 4. PathResolver for .minecraft, version dir, and mods dir
                string fakeMc = Path.Combine(tempRoot, ".minecraft");
                string fakeVer = Path.Combine(Path.Combine(fakeMc, "versions"), "Mirage内部人员正式包");
                string fakeMods = Path.Combine(fakeVer, "mods");
                Directory.CreateDirectory(fakeMods);
                TargetPaths p1 = PathResolver.ResolveTarget(fakeMc);
                Assert(p1.Valid && string.Equals(p1.ModsDir, fakeMods, StringComparison.OrdinalIgnoreCase), "Resolve .minecraft");
                TargetPaths p2 = PathResolver.ResolveTarget(fakeVer);
                Assert(p2.Valid && string.Equals(p2.ModsDir, fakeMods, StringComparison.OrdinalIgnoreCase), "Resolve version dir");
                TargetPaths p3 = PathResolver.ResolveTarget(fakeMods);
                Assert(p3.Valid && string.Equals(p3.ModsDir, fakeMods, StringComparison.OrdinalIgnoreCase), "Resolve mods dir");

                // 5. Same-modId old JAR cleanup + manifest cleanup without touching third-party mods
                string oldRadar = Path.Combine(fakeMods, "cs2-team-radar-1.21.1-neoforge-2.1.0.jar");
                string newRadar = Path.Combine(fakeMods, "cs2-team-radar-1.21.1-neoforge-2.1.1.jar");
                string thirdParty = Path.Combine(fakeMods, "tacz-1.1.8.jar");
                string oldTracked = Path.Combine(fakeMods, "cs2old-0.1.0.jar");
                CreateFakeJar(oldRadar, "nearbyradar", "2.1.0");
                CreateFakeJar(newRadar, "nearbyradar", "2.1.1");
                CreateFakeJar(thirdParty, "tacz", "1.1.8");
                CreateFakeJar(oldTracked, "cs2old", "0.1.0");
                File.WriteAllLines(Path.Combine(fakeMods, GitHubSyncEngine.ModsManifestName),
                    new string[] { "cs2old-0.1.0.jar", "cs2-team-radar-1.21.1-neoforge-2.1.1.jar" }, new UTF8Encoding(false));

                HashSet<string> remoteNames = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
                remoteNames.Add("cs2-team-radar-1.21.1-neoforge-2.1.1.jar");
                HashSet<string> remoteModIds = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
                remoteModIds.Add("nearbyradar");

                List<string> obsolete = GitHubSyncEngine.FindObsoleteFiles(fakeMods, GitHubSyncEngine.ModsManifestName, remoteNames, remoteModIds, ".jar");
                Assert(obsolete.Count == 2, "Expected 2 obsolete files, got " + obsolete.Count);
                Assert(obsolete.Contains("cs2-team-radar-1.21.1-neoforge-2.1.0.jar"), "Old same-modId jar removed");
                Assert(obsolete.Contains("cs2old-0.1.0.jar"), "Manifest-tracked removed jar detected");
                Assert(!obsolete.Contains("tacz-1.1.8.jar"), "Third-party jar must be preserved");
                Assert(!obsolete.Contains("cs2-team-radar-1.21.1-neoforge-2.1.1.jar"), "Current jar must be preserved");

                // 6. Real EncodeRepoPath with Chinese segments
                string encoded = GitHubSyncEngine.EncodeRepoPath(GitHubSyncEngine.RemoteClientMods);
                Assert(!encoded.Contains("模组") && encoded.Contains("/mods/"), "Encoded Chinese path: " + encoded);

                // 7. Announcement raw URL builder (Chinese path + 4 mirror modes)
                string annDirect = GitHubSyncEngine.BuildRawFileUrl(GitHubSyncEngine.RemoteAnnouncementPath, 0, "", false);
                Assert(annDirect.StartsWith("https://raw.githubusercontent.com/sswer154/mirage-cs2-datapack/master/")
                    && !annDirect.Contains("更新公告"), "Announcement direct URL: " + annDirect);
                string annGhfast = GitHubSyncEngine.BuildRawFileUrl(GitHubSyncEngine.RemoteAnnouncementPath, 1, "", true);
                Assert(annGhfast.StartsWith("https://ghfast.top/https://raw.githubusercontent.com/") && annGhfast.Contains("?t="),
                    "Announcement ghfast URL: " + annGhfast);
                string annGhproxy = GitHubSyncEngine.BuildRawFileUrl(GitHubSyncEngine.RemoteAnnouncementPath, 2, "", false);
                Assert(annGhproxy.StartsWith("https://gh-proxy.com/https://raw.githubusercontent.com/"),
                    "Announcement gh-proxy URL: " + annGhproxy);
                string annCustom = GitHubSyncEngine.BuildRawFileUrl(GitHubSyncEngine.RemoteAnnouncementPath, 3, "https://m.example", false);
                Assert(annCustom.StartsWith("https://m.example/https://raw.githubusercontent.com/"),
                    "Announcement custom URL: " + annCustom);

                // 8. Local announcement fallback (current dir & parent dir + BOM strip)
                string subDir = Path.Combine(tempRoot, "bin");
                Directory.CreateDirectory(subDir);
                string localAnnPath = Path.Combine(tempRoot, GitHubSyncEngine.RemoteAnnouncementPath);
                File.WriteAllBytes(localAnnPath, Encoding.UTF8.GetBytes("\uFEFF# 测试公告\n- 条目"));
                string readFromSelf = GitHubSyncEngine.TryReadLocalAnnouncement(tempRoot);
                Assert(readFromSelf != null && readFromSelf.StartsWith("# 测试公告"), "Local announcement self dir");
                string readFromChild = GitHubSyncEngine.TryReadLocalAnnouncement(subDir);
                Assert(readFromChild != null && readFromChild.StartsWith("# 测试公告"), "Local announcement parent dir");

                // 9. Markdown parser
                string sampleMd = "# 标题\n\n---\n\n## 章节\n- **重点** 与 `cs2ai-0.5.16.jar`\n  - *提示*\n普通段落";
                List<AnnouncementLine> parsed = AnnouncementParser.Parse(sampleMd);
                Assert(parsed.Count == 8, "Expected 8 parsed lines, got " + parsed.Count);
                Assert(parsed[0].Kind == AnnouncementLineKind.Heading1 && parsed[0].Spans[0].Text == "标题", "Parse H1");
                Assert(parsed[2].Kind == AnnouncementLineKind.Divider, "Parse Divider");
                Assert(parsed[4].Kind == AnnouncementLineKind.Heading2 && parsed[4].Spans[0].Text == "章节", "Parse H2");
                Assert(parsed[5].Kind == AnnouncementLineKind.Bullet
                    && parsed[5].Spans[0].Kind == InlineKind.Bold && parsed[5].Spans[0].Text == "重点"
                    && parsed[5].Spans[2].Kind == InlineKind.Code && parsed[5].Spans[2].Text == "cs2ai-0.5.16.jar",
                    "Parse Bullet inline spans");
                Assert(parsed[6].Kind == AnnouncementLineKind.SubBullet && parsed[6].Spans[0].Kind == InlineKind.Italic, "Parse SubBullet italic");
                Assert(parsed[7].Kind == AnnouncementLineKind.Paragraph, "Parse Paragraph");

                Console.WriteLine("SELF_TEST_PASSED (SHA-1, MirrorURL, TOML modId, PathResolver, Cleanup, Encoding, AnnouncementURL, LocalFallback, MarkdownParser)");
                return 0;
            }
            catch (Exception ex)
            {
                Console.WriteLine("SELF_TEST_FAILED: " + ex.Message);
                return 1;
            }
            finally
            {
                try
                {
                    if (Directory.Exists(tempRoot)) Directory.Delete(tempRoot, true);
                }
                catch
                {
                }
            }
        }

        private static void CreateFakeJar(string path, string modId, string version)
        {
            using (FileStream fs = new FileStream(path, FileMode.Create, FileAccess.Write))
            using (ZipArchive zip = new ZipArchive(fs, ZipArchiveMode.Create))
            {
                ZipArchiveEntry entry = zip.CreateEntry("META-INF/neoforge.mods.toml");
                using (StreamWriter writer = new StreamWriter(entry.Open(), new UTF8Encoding(false)))
                {
                    writer.Write("modLoader=\"javafml\"\n[[mods]]\nmodId=\"" + modId + "\"\nversion=\"" + version + "\"\n");
                }
            }
        }

        private static int RunHeadlessCheck(string targetDir)
        {
            try
            {
                TargetPaths paths = PathResolver.ResolveTarget(targetDir);
                if (!paths.Valid)
                {
                    Console.WriteLine("CHECK_FAILED: " + paths.Message);
                    return 2;
                }
                Console.WriteLine("TARGET_MODS=" + paths.ModsDir);
                Console.WriteLine("TARGET_RP=" + paths.ResourcePacksDir);

                List<RemoteEntry> mods = GitHubSyncEngine.FetchRemoteEntriesAsync(
                    GitHubSyncEngine.RemoteClientMods, ".jar", Console.WriteLine, CancellationToken.None).GetAwaiter().GetResult();
                FolderSyncResult modRes = GitHubSyncEngine.SyncFolderAsync(
                    "客户端模组", paths.ModsDir, GitHubSyncEngine.ModsManifestName, mods, true, true, 0, "",
                    Console.WriteLine, null, 0, 50, CancellationToken.None).GetAwaiter().GetResult();
                for (int i = 0; i < modRes.Details.Count; i++) Console.WriteLine("  MOD " + modRes.Details[i]);

                List<RemoteEntry> rps = GitHubSyncEngine.FetchRemoteEntriesAsync(
                    GitHubSyncEngine.RemoteResourcePacks, ".zip", Console.WriteLine, CancellationToken.None).GetAwaiter().GetResult();
                FolderSyncResult rpRes = GitHubSyncEngine.SyncFolderAsync(
                    "资源包", paths.ResourcePacksDir, GitHubSyncEngine.ResourcePackManifestName, rps, false, true, 0, "",
                    Console.WriteLine, null, 50, 50, CancellationToken.None).GetAwaiter().GetResult();
                for (int i = 0; i < rpRes.Details.Count; i++) Console.WriteLine("  RP  " + rpRes.Details[i]);

                Console.WriteLine("CHECK_OK mods=" + modRes.TotalRemote + " mod_up_to_date=" + modRes.UpToDate
                    + " mod_need=" + modRes.ToDownload + " mod_old=" + modRes.ToRemoveOld
                    + " rps=" + rpRes.TotalRemote + " rp_up_to_date=" + rpRes.UpToDate + " rp_need=" + rpRes.ToDownload);
                return 0;
            }
            catch (Exception ex)
            {
                Console.WriteLine("CHECK_FAILED: " + ex.Message);
                return 1;
            }
        }
    }
}
