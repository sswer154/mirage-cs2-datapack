using System;
using System.Collections.Generic;
using System.IO;
using System.IO.Compression;
using System.Net;
using System.Net.Http;
using System.Web.Script.Serialization;
using System.Net.Sockets;
using System.Runtime.InteropServices;
using System.Text;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Forms;

namespace CS2ModUpdater
{
    static partial class Program
    {
        [DllImport("user32.dll")]
        private static extern bool SetProcessDPIAware();

        [STAThread]
        static int Main(string[] args)
        {
            try
            {
                ServicePointManager.SecurityProtocol = SecurityProtocolType.Tls12 | (SecurityProtocolType)12288; // TLS 1.3
            }
            catch (NotSupportedException)
            {
                ServicePointManager.SecurityProtocol = SecurityProtocolType.Tls12;
            }

            if (args != null && args.Length > 0)
            {
                if (string.Equals(args[0], "--apply-update", StringComparison.OrdinalIgnoreCase))
                {
                    return SelfUpdateEngine.RunApplyUpdateMode(args);
                }
                if (string.Equals(args[0], "--cleanup-updater", StringComparison.OrdinalIgnoreCase) && args.Length >= 2)
                {
                    SelfUpdateEngine.ScheduleCleanupAfterUpdate(args[1], SelfUpdateEngine.GetCurrentExePath());
                }
                else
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
            }
            else
            {
                SelfUpdateEngine.ScheduleCleanupAfterUpdate(null, SelfUpdateEngine.GetCurrentExePath());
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
            Application.Run(new MainForm(true));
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

                // 5. Same-modId old JAR cleanup + manifest cleanup + multi-mod bundle cleanup without touching third-party mods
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
                Assert(obsolete.Count == 1, "Expected 1 obsolete files, got " + obsolete.Count);
                Assert(obsolete.Contains("cs2-team-radar-1.21.1-neoforge-2.1.0.jar"), "Old same-modId jar removed");
                Assert(!obsolete.Contains("cs2old-0.1.0.jar"), "A manifest alone cannot establish ownership");
                Assert(!obsolete.Contains("tacz-1.1.8.jar"), "Third-party jar must be preserved");
                Assert(!obsolete.Contains("cs2-team-radar-1.21.1-neoforge-2.1.1.jar"), "Current jar must be preserved");

                // 5b. Consolidated multi-mod bundle cleanup (cs2pve -> cs2coopmodels + cs2scorchwing, cs2fairplay -> nearbyradar)
                string bundleDir = Path.Combine(tempRoot, "bundle_mods");
                Directory.CreateDirectory(bundleDir);
                string bundlePve = Path.Combine(bundleDir, "cs2pve-1.0.0.jar");
                string bundleFp = Path.Combine(bundleDir, "cs2fairplay-0.8.0.jar");
                string legacyCoop = Path.Combine(bundleDir, "cs2coopmodels-0.2.1.jar");
                string legacyScorch = Path.Combine(bundleDir, "cs2scorchwing-0.10.2.jar");
                string legacyRadar = Path.Combine(bundleDir, "cs2-team-radar-1.21.1-neoforge-2.1.2.jar");
                string keepThird = Path.Combine(bundleDir, "sodium-0.6.0.jar");
                CreateFakeMultiModJar(bundlePve, new string[] { "cs2pve", "cs2coopmodels", "cs2scorchwing" }, "1.0.0");
                CreateFakeJar(bundleFp, "cs2fairplay", "0.8.0");
                CreateFakeJar(legacyCoop, "cs2coopmodels", "0.2.1");
                CreateFakeJar(legacyScorch, "cs2scorchwing", "0.10.2");
                CreateFakeJar(legacyRadar, "nearbyradar", "2.1.2");
                CreateFakeJar(keepThird, "sodium", "0.6.0");

                List<string> pveIds = GitHubSyncEngine.ExtractModIdsFromJar(bundlePve);
                Assert(pveIds.Count == 3 && pveIds.Contains("cs2pve") && pveIds.Contains("cs2coopmodels") && pveIds.Contains("cs2scorchwing"),
                    "Multi-mod TOML ids parsed");
                HashSet<string> bundleRemoteNames = new HashSet<string>(StringComparer.OrdinalIgnoreCase) { "cs2pve-1.0.0.jar", "cs2fairplay-0.8.0.jar" };
                HashSet<string> bundleRemoteIds = new HashSet<string>(StringComparer.OrdinalIgnoreCase) { "cs2pve", "cs2coopmodels", "cs2scorchwing", "cs2fairplay", "nearbyradar" };
                List<string> bundleObsolete = GitHubSyncEngine.FindObsoleteFiles(bundleDir, GitHubSyncEngine.ModsManifestName, bundleRemoteNames, bundleRemoteIds, ".jar");
                Assert(bundleObsolete.Contains("cs2coopmodels-0.2.1.jar"), "Legacy cs2coopmodels cleaned by cs2pve bundle");
                Assert(bundleObsolete.Contains("cs2scorchwing-0.10.2.jar"), "Legacy cs2scorchwing cleaned by cs2pve bundle");
                Assert(bundleObsolete.Contains("cs2-team-radar-1.21.1-neoforge-2.1.2.jar"), "Legacy radar cleaned by cs2fairplay alias");
                Assert(!bundleObsolete.Contains("sodium-0.6.0.jar"), "Unrelated third-party jar must stay");
                Assert(!bundleObsolete.Contains("cs2pve-1.0.0.jar") && !bundleObsolete.Contains("cs2fairplay-0.8.0.jar"), "New bundles must stay");

                RunMigrationTests(bundleDir, bundlePve, bundleFp, keepThird);
                RunRecoveryTests(Path.Combine(tempRoot, "startup"));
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

                RunListingTests();

                // 10. Cancel stalled HTTP body download immediately without replacing files, deleting old mods, or writing manifest
                long cancelMs = RunStalledDownloadCancelTest(tempRoot);

                // 11. Pre-cancelled token prevents cleanup/manifest write & interrupts hashing
                RunPreCancelledSyncTest(tempRoot, helloFile);

                // 12. Self-update metadata parsing, version compare, PE check, and anti-downgrade guard
                RunSelfUpdateMetaTests(tempRoot);

                // 13. Self-update download + PE/SHA-256 verification + HTML rejection + cancel support
                RunSelfUpdateDownloadTests(tempRoot);

                // 14. End-to-end --apply-update replacement in Chinese path via child process
                RunSelfUpdateApplyProcessTest(tempRoot);

                Console.WriteLine("SELF_TEST_PASSED (SHA-1, MirrorURL, ClientManifest, TOML modId, PathResolver, Cleanup, BundleRecovery, Encoding, AnnouncementURL, LocalFallback, MarkdownParser, CancelStalled=" + cancelMs + "ms, PreCancel, SelfUpdateMeta, SelfUpdateDownload, SelfUpdateApply)");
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

        private static void ExpectRecoveryStop(Action action, string scenario)
        {
            try { action(); }
            catch (IOException) { return; }
            Assert(false, "Recovery must stop: " + scenario);
        }

        private static void RunRecoveryTests(string dir)
        {
            Directory.CreateDirectory(dir);
            string radar = Path.Combine(dir, "cs2-team-radar-1.21.1-neoforge-2.1.2.jar");
            string coop = Path.Combine(dir, "cs2coopmodels-0.2.1.jar");
            string scorch = Path.Combine(dir, "cs2scorchwing-0.10.2.jar");
            string third = Path.Combine(dir, "user.jar");
            string manifest = Path.Combine(dir, GitHubSyncEngine.ModsManifestName);
            CreateFakeJar(radar, "nearbyradar", "2.1.2");
            CreateFakeJar(coop, "cs2coopmodels", "0.2.1");
            CreateFakeJar(scorch, "cs2scorchwing", "0.10.2");
            CreateFakeJar(third, "sodium", "1.0");
            CreateFakeJar(Path.Combine(dir, "cs2ai-0.5.23.jar"), "cs2ai", "0.5.23");
            CreateFakeJar(Path.Combine(dir, "cs2fairplay-0.7.29.jar"), "cs2fairplay", "0.7.29");
            var listing = new List<RemoteEntry>();
            int calls = 0;
            Func<GitHubSyncEngine.RecoveryPlan> inspect = () =>
                GitHubSyncEngine.InspectRecoveryAsync(dir, token => { calls++; return Task.FromResult(listing); },
                    CancellationToken.None).GetAwaiter().GetResult();
            Assert(inspect() == null && calls == 0, "Old-only release must stay offline and unchanged");
            string pve = Path.Combine(dir, "cs2pve-1.1.0.jar");
            CreateFakeMultiModJar(pve, new string[] { "cs2pve", "cs2coopmodels", "cs2scorchwing" }, "1.1.0");
            ExpectRecoveryStop(() => inspect(), "partial installation");
            var names = new string[] { "cs2ai-0.5.27.jar", "cs2fairplay-0.8.1.jar", "cs2footsteps-0.3.8.jar", Path.GetFileName(pve) };
            foreach (string name in names)
            {
                string path = Path.Combine(dir, name);
                if (path != pve) CreateFakeJar(path, name.Split('-')[0], "1.0");
                listing.Add(new RemoteEntry { Name = name, Sha = GitHubSyncEngine.ComputeGitBlobSha1(path) });
            }
            string sha = listing[0].Sha;
            listing[0].Sha = "wrong";
            ExpectRecoveryStop(() => inspect(), "unverified new release");
            listing[0].Sha = sha;
            Assert(!inspect().PreviouslySynced, "No silent recovery without a matching sync record");
            File.WriteAllText(manifest, "../outside.jar\nuser.jar\n");
            Assert(!inspect().PreviouslySynced, "Stale manifest requires confirmation");
            File.WriteAllLines(manifest, names);
            string before = File.ReadAllText(manifest);
            string mixed = Path.Combine(dir, "mixed.jar");
            CreateFakeMultiModJar(mixed, new string[] { "sodium", "nearbyradar" }, "1");
            ExpectRecoveryStop(() => inspect(), "user repack");
            File.Move(mixed, mixed + ".disabled");
            var plan = inspect();
            Assert(plan.PreviouslySynced && plan.Retire.Count == 5 && plan.Keep.Count == 4,
                   "1.2.0 manifest with leftover standalone and same-ID jars");
            bool cancelled = false;
            try { GitHubSyncEngine.ApplyRecovery(plan, new CancellationToken(true)); }
            catch (OperationCanceledException) { cancelled = true; }
            Assert(cancelled, "Cancel before moving any files");
            using (File.Open(radar, FileMode.Open, FileAccess.Read, FileShare.None))
                ExpectRecoveryStop(() => GitHubSyncEngine.ApplyRecovery(plan, CancellationToken.None), "locked JAR");
            foreach (string changed in new string[] { pve, coop })
            {
                byte[] original = File.ReadAllBytes(changed);
                File.AppendAllText(changed, "changed");
                ExpectRecoveryStop(() => GitHubSyncEngine.ApplyRecovery(plan, CancellationToken.None), "changed JAR");
                File.WriteAllBytes(changed, original);
            }
            Assert(Directory.GetFiles(dir, "*.jar").Length == 10 && Directory.GetDirectories(dir).Length == 0,
                   "Blocked recovery cannot alter the installation");
            string backup = GitHubSyncEngine.ApplyRecovery(plan, CancellationToken.None);
            foreach (var file in plan.Retire)
                Assert(!File.Exists(Path.Combine(dir, file.Key))
                    && GitHubSyncEngine.ComputeGitBlobSha1(Path.Combine(backup, file.Key + ".bak")) == file.Value,
                    "Lossless recovery backup: " + file.Key);
            int doneCalls = calls;
            Assert(inspect() == null && calls == doneCalls && File.Exists(third)
                   && File.ReadAllText(manifest) == before && Directory.GetDirectories(dir).Length == 1,
                   "Second launch is a no-op and leaves manifest and third-party JARs alone");
        }

        private static void RunMigrationTests(string dir, string pve, string fp, string third)
        {
            var entries = new List<RemoteEntry>();
            foreach (string file in new string[] { pve, fp })
                entries.Add(new RemoteEntry { Name = Path.GetFileName(file), Size = new FileInfo(file).Length,
                    Sha = GitHubSyncEngine.ComputeGitBlobSha1(file) });
            Func<bool, FolderSyncResult> sync = check => GitHubSyncEngine.SyncFolderAsync("迁移", dir,
                GitHubSyncEngine.ModsManifestName, entries, true, check, 0, "", null, null, 0, 100,
                CancellationToken.None).GetAwaiter().GetResult();
            File.Move(pve, pve + ".part");
            File.Move(fp, fp + ".part");
            Assert(sync(true).ToRemoveOld == 3, "Pre-download plan without manifest");
            string manifest = Path.Combine(dir, GitHubSyncEngine.ModsManifestName);
            string mixed = Path.Combine(dir, "user-bundle.jar");
            CreateFakeMultiModJar(mixed, new string[] { "unrelated", "cs2scorchwing" }, "1");
            File.WriteAllLines(manifest, new string[] { Path.GetFileName(mixed), "../outside.jar", Path.GetFileName(third) });
            foreach (bool check in new bool[] { true, false })
            {
                bool blocked = false;
                try { sync(check); }
                catch (IOException error) { blocked = error.Message.Contains("user-bundle.jar"); }
                Assert(blocked && File.Exists(mixed) && !File.Exists(pve), "Conflict blocks sync before writes");
            }
            File.Move(mixed, mixed + ".disabled");
            CreateFakeMultiModJar(pve, new string[] { "cs2pve", "other" }, "0.9");
            bool sameNameBlocked = false;
            try { sync(false); }
            catch (IOException error) { sameNameBlocked = error.Message.Contains(Path.GetFileName(pve)); }
            Assert(sameNameBlocked, "Do not overwrite third-party bundle at incoming path");
            File.Move(pve, pve + ".disabled");
            File.Move(pve + ".part", pve);
            File.Move(fp + ".part", fp);
            Assert(sync(true).ToRemoveOld == 3 && sync(false).RemovedOld == 3, "Preview and cleanup agree");
            Assert(File.Exists(third) && sync(true).ToRemoveOld == 0, "Keep unrelated tracked JAR and converge");
            int before = Directory.GetDirectories(dir, ".cs2-backup-*").Length;
            string stage = Path.Combine(dir, "rollback");
            using (FileStream locked = new FileStream(pve, FileMode.Open, FileAccess.Read, FileShare.None))
            {
                bool busy = false;
                try { GitHubSyncEngine.CommitStage(dir, stage, new List<string>(), new List<string> { Path.GetFileName(fp), Path.GetFileName(pve) }, null); }
                catch (IOException) { busy = true; }
                Assert(busy && File.Exists(fp), "Restore files on sharing violation");
            }
            Directory.CreateDirectory(stage);
            string original = File.ReadAllText(manifest);
            File.WriteAllText(Path.Combine(stage, GitHubSyncEngine.ModsManifestName), "replacement");
            bool rolledBack = false;
            try
            {
                GitHubSyncEngine.CommitStage(dir, stage, new List<string> { GitHubSyncEngine.ModsManifestName, "missing.jar" },
                    new List<string> { Path.GetFileName(pve) }, null);
            }
            catch (IOException) { rolledBack = true; }
            Assert(rolledBack && File.ReadAllText(manifest) == original && File.Exists(pve), "Restore on failed install");
            Assert(Directory.GetDirectories(dir, ".cs2-backup-*").Length == before, "No empty rollback backups");
            string partial = Directory.CreateDirectory(Path.Combine(dir, ".cs2-backup-" + Guid.NewGuid().ToString("N"))).FullName;
            File.WriteAllText(Path.Combine(partial, "recover.jar.bak"), "keep");
            string first = null;
            for (int i = 0; i < 4; i++)
            {
                File.WriteAllText(Path.Combine(stage, GitHubSyncEngine.ModsManifestName), i.ToString());
                string backup = GitHubSyncEngine.CommitStage(dir, stage,
                    new List<string> { GitHubSyncEngine.ModsManifestName }, new List<string>(), null);
                if (i == 0) first = backup;
                Directory.SetLastWriteTimeUtc(backup, DateTime.UtcNow.AddMinutes(i + 1));
            }
            Assert(Directory.GetDirectories(dir, ".cs2-backup-*").Length == 3 && !Directory.Exists(first)
                && File.Exists(Path.Combine(partial, "recover.jar.bak")), "Keep two complete backups plus unresolved transactions");
        }

        private static long RunStalledDownloadCancelTest(string tempRoot)
        {
            string testDir = Path.Combine(tempRoot, "cancel_stalled");
            Directory.CreateDirectory(testDir);
            string targetFile = Path.Combine(testDir, "cs2ai-2.jar");
            string obsoleteFile = Path.Combine(testDir, "cs2ai-1.jar");
            string manifestPath = Path.Combine(testDir, GitHubSyncEngine.ModsManifestName);
            string originalManifest = "cs2ai-1.jar\r\n";
            CreateFakeJar(targetFile, "cs2ai", "1.9");
            string oldHash = GitHubSyncEngine.ComputeSha256(targetFile);
            CreateFakeJar(obsoleteFile, "cs2ai", "1.0");
            File.WriteAllText(manifestPath, originalManifest, new UTF8Encoding(false));

            TcpListener listener = new TcpListener(IPAddress.Loopback, 0);
            listener.Start();
            int port = ((IPEndPoint)listener.LocalEndpoint).Port;
            ManualResetEventSlim sentPartial = new ManualResetEventSlim(false);
            ManualResetEventSlim stopServer = new ManualResetEventSlim(false);

            Task serverTask = Task.Run(delegate
            {
                try
                {
                    using (TcpClient client = listener.AcceptTcpClient())
                    using (NetworkStream ns = client.GetStream())
                    {
                        byte[] reqBuf = new byte[4096];
                        ns.Read(reqBuf, 0, reqBuf.Length);
                        byte[] header = Encoding.ASCII.GetBytes(
                            "HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Length: 5242880\r\nConnection: close\r\n\r\n");
                        ns.Write(header, 0, header.Length);
                        byte[] chunk = new byte[2048];
                        ns.Write(chunk, 0, chunk.Length);
                        ns.Flush();
                        sentPartial.Set();
                        stopServer.Wait(8000);
                    }
                }
                catch
                {
                }
            });

            try
            {
                List<RemoteEntry> entries = new List<RemoteEntry>();
                entries.Add(new RemoteEntry
                {
                    Name = "cs2ai-2.jar",
                    Path = "cs2ai-2.jar",
                    Sha = "0000000000000000000000000000000000000000",
                    Size = 5242880,
                    DownloadUrl = "http://127.0.0.1:" + port + "/cs2ai-2.jar"
                });

                bool sawCompleteProgress = false;
                bool sawCancelled = false;
                long elapsedCancelMs = -1;
                using (CancellationTokenSource testCts = new CancellationTokenSource())
                {
                    Task<FolderSyncResult> syncTask = GitHubSyncEngine.SyncFolderAsync(
                        "取消测试",
                        testDir,
                        GitHubSyncEngine.ModsManifestName,
                        entries,
                        true,
                        false,
                        0,
                        "",
                        null,
                        delegate(SyncProgress p)
                        {
                            if (p.Status != null && p.Status.Contains("处理完成")) sawCompleteProgress = true;
                        },
                        0,
                        100,
                        testCts.Token);

                    Assert(sentPartial.Wait(5000), "Local stalled HTTP server never sent headers");
                    Thread.Sleep(150);
                    System.Diagnostics.Stopwatch sw = System.Diagnostics.Stopwatch.StartNew();
                    testCts.Cancel();
                    Task completed = Task.WhenAny(syncTask, Task.Delay(3500)).GetAwaiter().GetResult();
                    sw.Stop();
                    elapsedCancelMs = sw.ElapsedMilliseconds;
                    Assert(completed == syncTask, "Stalled download did not cancel within 3500ms");
                    Assert(syncTask.IsCanceled, "Expected canceled task status, got " + syncTask.Status + (syncTask.Exception == null ? "" : " err=" + syncTask.Exception.GetBaseException().Message));
                    sawCancelled = true;
                }

                Assert(sawCancelled, "SyncFolderAsync must throw OperationCanceledException");
                Assert(!sawCompleteProgress, "Progress must not report completion after cancel");
                Assert(!File.Exists(targetFile + ".downloading"), "Temp .downloading file must be removed on cancel");
                Assert(GitHubSyncEngine.ComputeSha256(targetFile) == oldHash, "Existing target file must not be modified on cancel");
                Assert(File.Exists(obsoleteFile), "Obsolete file must not be deleted on cancel");
                Assert(File.ReadAllText(manifestPath, Encoding.UTF8) == originalManifest, "Manifest must not be overwritten on cancel");
                return elapsedCancelMs;
            }
            finally
            {
                stopServer.Set();
                try { listener.Stop(); } catch { }
                try { serverTask.Wait(1000); } catch { }
                sentPartial.Dispose();
                stopServer.Dispose();
            }
        }

        private static void RunPreCancelledSyncTest(string tempRoot, string sampleFile)
        {
            string testDir = Path.Combine(tempRoot, "cancel_pre");
            Directory.CreateDirectory(testDir);
            string obsoleteFile = Path.Combine(testDir, "old.jar");
            string manifestPath = Path.Combine(testDir, GitHubSyncEngine.ModsManifestName);
            File.WriteAllText(obsoleteFile, "old", new UTF8Encoding(false));
            File.WriteAllText(manifestPath, "old.jar\r\n", new UTF8Encoding(false));

            using (CancellationTokenSource cancelled = new CancellationTokenSource())
            {
                cancelled.Cancel();
                bool hashCancelled = false;
                try
                {
                    GitHubSyncEngine.ComputeGitBlobSha1(sampleFile, cancelled.Token);
                }
                catch (OperationCanceledException)
                {
                    hashCancelled = true;
                }
                Assert(hashCancelled, "ComputeGitBlobSha1 must honor CancellationToken");

                bool syncCancelled = false;
                try
                {
                    GitHubSyncEngine.SyncFolderAsync(
                        "预取消测试",
                        testDir,
                        GitHubSyncEngine.ModsManifestName,
                        new List<RemoteEntry>(),
                        false,
                        false,
                        0,
                        "",
                        null,
                        null,
                        0,
                        100,
                        cancelled.Token).GetAwaiter().GetResult();
                }
                catch (OperationCanceledException)
                {
                    syncCancelled = true;
                }
                Assert(syncCancelled, "SyncFolderAsync must abort immediately when token is pre-cancelled");
                Assert(File.Exists(obsoleteFile), "Pre-cancelled sync must not delete obsolete files");
                Assert(File.ReadAllText(manifestPath, Encoding.UTF8) == "old.jar\r\n", "Pre-cancelled sync must not overwrite manifest");
            }
        }

        private static void RunSelfUpdateMetaTests(string tempRoot)
        {
            Assert(SelfUpdateEngine.CompareVersion("1.2.0", "1.2.0") == 0, "CompareVersion equal");
            Assert(SelfUpdateEngine.CompareVersion("1.10.0", "1.2.0") > 0, "CompareVersion minor 10 > 2");
            Assert(SelfUpdateEngine.CompareVersion("v1.1.9", "1.2.0") < 0, "CompareVersion downgrade check");

            string json = ReleaseJson(new string('A', 64), new string('b', 40), 91648);
            var meta = SelfUpdateEngine.ParseUpdaterMeta("\uFEFF" + json);
            Assert(meta.Version == "99.0.0" && meta.Size == 91648 && !meta.Official, "Parsed metadata alone is untrusted");
            Assert(!SelfUpdateEngine.NeedsSelfUpdate(new string('a', 64), "1.2.0", meta), "Same SHA-256");
            Assert(SelfUpdateEngine.NeedsSelfUpdate("xxxx", "1.2.0", meta), "New release");
            Assert(!SelfUpdateEngine.NeedsSelfUpdate("xxxx", "100.0.0", meta), "No downgrade");
            foreach (string bad in new[] {
                json.Replace(meta.File, "../../../other/repo/main/evil.exe"),
                json.Replace(meta.File, ""), json.Replace(meta.File, " " + meta.File),
                json.Replace(new string('A', 64), ""), json.Replace(new string('b', 40), "x"),
                json.Replace("91648", "91648.1"), json.Replace("99.0.0", "not a version") })
            {
                bool rejected = false;
                try { SelfUpdateEngine.ParseUpdaterMeta(bad); }
                catch (InvalidDataException) { rejected = true; }
                Assert(rejected, "Invalid updater metadata");
            }
            foreach (string prefix in new[] { "", "http://mirror.invalid/", "file:///tmp", "https://user@mirror.invalid/", "https://mirror.invalid/#" })
            {
                bool rejected = false;
                try { GitHubSyncEngine.BuildRawFileUrl(meta.File, 3, prefix, false); }
                catch (ArgumentException) { rejected = true; }
                Assert(rejected, "Invalid custom prefix");
            }
            foreach (string path in new[] { "../../../other/repo/main/evil.exe", @"dir\..\evil.exe", "%2e%2e/file", "/file", "dir//file" })
            {
                bool rejected = false;
                try { GitHubSyncEngine.EncodeRepoPath(path); }
                catch (ArgumentException) { rejected = true; }
                Assert(rejected, "Invalid repository path");
            }

            string badHtml = Path.Combine(tempRoot, "err.html");
            File.WriteAllText(badHtml, "<html>502 Bad Gateway</html>", new UTF8Encoding(false));
            Assert(!SelfUpdateEngine.IsValidPeExecutable(badHtml), "HTML must fail PE validation");

            string fakePe = Path.Combine(tempRoot, "fake.exe");
            byte[] peBytes = new byte[20480];
            peBytes[0] = (byte)'M';
            peBytes[1] = (byte)'Z';
            File.WriteAllBytes(fakePe, peBytes);
            Assert(SelfUpdateEngine.IsValidPeExecutable(fakePe), "Valid MZ >= 16KB must pass PE validation");
            string sha256 = GitHubSyncEngine.ComputeSha256(fakePe);
            Assert(sha256.Length == 64, "ComputeSha256 length");

            Assert(SelfUpdateEngine.QuoteArg(@"F:\幻梦奇谭\CS2 模组\更新器.exe") == "\"F:\\幻梦奇谭\\CS2 模组\\更新器.exe\"", "QuoteArg Unicode");
        }

        private static string ReleaseJson(string sha256, string sha1, long size)
        {
            return new JavaScriptSerializer().Serialize(new { version = "99.0.0",
                file = GitHubSyncEngine.RemoteUpdaterPath, sha256 = sha256, git_blob_sha1 = sha1, size = size });
        }

        private static void RunSelfUpdateDownloadTests(string tempRoot)
        {
            string fake = Path.Combine(tempRoot, "fake.exe");
            byte[] bytes = File.ReadAllBytes(fake);
            string sha = GitHubSyncEngine.ComputeSha256(fake);
            string json = ReleaseJson(sha, GitHubSyncEngine.ComputeGitBlobSha1(fake), bytes.Length);
            string forged = json.Replace(sha, new string('0', 64));
            var mock = new ListingHandler();
            var ct = CancellationToken.None;
            using (var http = new HttpClient(mock))
            {
                const string origin = "raw.githubusercontent.com";
                Func<UpdaterMeta> check = () => SelfUpdateEngine.CheckForUpdateAsync(1, "", ct, http).GetAwaiter().GetResult().RemoteMeta;
                Func<UpdaterMeta, string> download = meta => SelfUpdateEngine.DownloadSelfUpdateAsync(
                    meta, 1, "", null, null, ct, http).GetAwaiter().GetResult();
                mock.Reply = uri => uri.Host == origin ? Response(503, "") : Response(200, forged);
                bool rejected = false;
                try { check(); }
                catch (IOException) { rejected = true; }
                Assert(rejected && mock.Requests.Count == 1 && mock.Requests[0].Host == origin, "Official failure cannot fall back to mirror metadata");
                foreach (var metadata in new[] { json, forged })
                {
                    rejected = false;
                    try { download(SelfUpdateEngine.ParseUpdaterMeta(metadata)); }
                    catch (InvalidDataException) { rejected = true; }
                    Assert(rejected && mock.Requests.Count == 1, "Untrusted metadata cannot trigger a binary request");
                }
                mock.Requests.Clear();
                mock.Reply = uri => Response(200, uri.Host == origin ? json : forged);
                var approved = check();
                Assert(approved.Official && approved.Sha256 == sha && mock.Requests.Count == 1
                    && mock.Requests[0].Scheme == "https" && mock.Requests[0].Host == origin
                    && mock.Requests[0].AbsolutePath.EndsWith("/updater-version.json"), "Only official manifest is authoritative");
                var tampered = (byte[])bytes.Clone();
                tampered[333] = 1;
                for (int scenario = 0; scenario < 3; scenario++)
                {
                    mock.Requests.Clear();
                    mock.Reply = uri => new HttpResponseMessage(HttpStatusCode.OK) {
                        Content = new ByteArrayContent(scenario == 2 || (scenario == 1 && uri.Host != origin) ? tampered : bytes)
                    };
                    string downloaded = null;
                    try
                    {
                        try { downloaded = download(approved); }
                        catch (IOException) { if (scenario != 2) throw; }
                        Assert(mock.Requests.Count == (scenario == 0 ? 1 : 2)
                            && mock.Requests[0].Host == "ghfast.top" && (scenario == 0 || mock.Requests[1].Host == origin),
                            "Mirror fallback selection");
                        foreach (var request in mock.Requests)
                            Assert(request.Scheme == "https" && Uri.UnescapeDataString(request.AbsolutePath).EndsWith("/" + approved.File),
                                "Only fixed HTTPS executable URL");
                        if (scenario == 2) Assert(downloaded == null, "Reject tampered executable even on direct route");
                        else Assert(GitHubSyncEngine.ComputeSha256(downloaded) == sha, "Verified mirror or direct binary");
                    }
                    finally { if (downloaded != null) File.Delete(downloaded); }
                }
            }
        }

        private static void RunSelfUpdateApplyProcessTest(string tempRoot)
        {
            string zhDir = Path.Combine(tempRoot, "自更新 测试目录");
            Directory.CreateDirectory(zhDir);
            string targetExe = Path.Combine(zhDir, "CS2模组更新器.exe");
            File.WriteAllText(targetExe, "old-placeholder-exe", new UTF8Encoding(false));

            string selfExe = SelfUpdateEngine.GetCurrentExePath();
            string expectedSha256 = GitHubSyncEngine.ComputeSha256(selfExe);

            System.Diagnostics.ProcessStartInfo psi = new System.Diagnostics.ProcessStartInfo();
            psi.FileName = selfExe;
            psi.Arguments = "--apply-update 0 " + SelfUpdateEngine.QuoteArg(targetExe) + " --no-relaunch";
            psi.UseShellExecute = false;
            psi.CreateNoWindow = true;
            using (System.Diagnostics.Process p = System.Diagnostics.Process.Start(psi))
            {
                Assert(p.WaitForExit(10000), "--apply-update child process timed out");
                Assert(p.ExitCode == 0, "--apply-update child exit code: " + p.ExitCode);
            }

            Assert(File.Exists(targetExe), "Target exe missing after --apply-update");
            Assert(GitHubSyncEngine.ComputeSha256(targetExe) == expectedSha256, "Replaced exe SHA-256 mismatch");
            Assert(!File.Exists(targetExe + ".old"), "Backup .old should be cleaned after replace");
            Assert(!File.Exists(targetExe + ".swap"), "Temp .swap should be cleaned after replace");
        }

        private static void CreateFakeJar(string path, string modId, string version)
        {
            CreateFakeMultiModJar(path, new string[] { modId }, version);
        }

        private static void CreateFakeMultiModJar(string path, string[] modIds, string version)
        {
            using (FileStream fs = new FileStream(path, FileMode.Create, FileAccess.Write))
            using (ZipArchive zip = new ZipArchive(fs, ZipArchiveMode.Create))
            {
                ZipArchiveEntry entry = zip.CreateEntry("META-INF/neoforge.mods.toml");
                using (StreamWriter writer = new StreamWriter(entry.Open(), new UTF8Encoding(false)))
                {
                    writer.Write("modLoader=\"javafml\"\n");
                    for (int i = 0; i < modIds.Length; i++)
                    {
                        writer.Write("[[mods]]\nmodId=\"" + modIds[i] + "\"\nversion=\"" + version + "\"\n");
                    }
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

                UpdaterConfig cfg = UpdaterConfig.Load();
                ClientListing listing = GitHubSyncEngine.FetchClientListingAsync(cfg.MirrorMode, cfg.CustomMirrorPrefix,
                    true, Console.WriteLine, CancellationToken.None).GetAwaiter().GetResult();
                FolderSyncResult modRes = GitHubSyncEngine.SyncFolderAsync(
                    "客户端模组", paths.ModsDir, GitHubSyncEngine.ModsManifestName, listing.Mods, true, true, listing.DownloadMirror, cfg.CustomMirrorPrefix,
                    Console.WriteLine, null, 0, 50, CancellationToken.None).GetAwaiter().GetResult();
                for (int i = 0; i < modRes.Details.Count; i++) Console.WriteLine("  MOD " + modRes.Details[i]);

                FolderSyncResult rpRes = GitHubSyncEngine.SyncFolderAsync(
                    "资源包", paths.ResourcePacksDir, GitHubSyncEngine.ResourcePackManifestName, listing.Packs, false, true, listing.DownloadMirror, cfg.CustomMirrorPrefix,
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
