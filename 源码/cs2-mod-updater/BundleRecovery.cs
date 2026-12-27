using System;
using System.Collections.Generic;
using System.IO;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;

namespace CS2ModUpdater
{
    // Upgrade recovery never installs files, rewrites the sync manifest or touches resource packs.
    public static partial class GitHubSyncEngine
    {
        // The first combined releases can be repaired offline, including during the staged rollout.
        // Future combinations must match the live repository listing before any files are moved.
        private static readonly Dictionary<string, string> FirstBundles =
            new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase)
            {
                { "cs2ai-0.5.24.jar", "663ac1cd3472c7860bf98a1fb2f83c33a704a3a7" },
                { "cs2ai-0.5.25.jar", "ac0fb16033f19cfa5356e9e3be0d603ee9974d6d" },
                { "cs2ai-0.5.26.jar", "c892fec635d17de51f28f5bc209826298873ea6c" },
                { "cs2fairplay-0.8.0.jar", "0ea749267b0940a40030d92e8a37140005d8e201" },
                { "cs2footsteps-0.3.7.jar", "ca948e6fc9e8c1d9f7a9529a621402b4666361d9" },
                { "cs2pve-1.0.0.jar", "f72f8dcf6b88a98be1bacd5f70e58d4672f728d7" }
            };

        internal sealed class RecoveryPlan
        {
            internal string DirectoryPath;
            internal Dictionary<string, string> Keep;
            internal Dictionary<string, string> Retire;
            internal bool PreviouslySynced;
        }

        private static readonly Regex ClientFile = new Regex(
            @"^(cs2ai|cs2fairplay|cs2pve|cs2footsteps)-([0-9]+\.[0-9]+\.[0-9]+)\.jar$",
            RegexOptions.IgnoreCase | RegexOptions.CultureInvariant);

        private static readonly Regex SeparateFile = new Regex(
            @"^(cs2-team-radar|cs2coopmodels|cs2scorchwing)-[0-9][0-9a-z.\-]*\.jar$",
            RegexOptions.IgnoreCase | RegexOptions.CultureInvariant);

        private static void RequireRegular(string path)
        {
            if ((File.GetAttributes(path) & FileAttributes.ReparsePoint) != 0)
                throw new IOException("跳过链接路径 " + path);
        }

        private static HashSet<string> InstalledRelease(string dir, CancellationToken ct)
        {
            var best = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
            var versions = new Dictionary<string, Version>(StringComparer.OrdinalIgnoreCase);
            bool separate = false;
            int clientCount = 0;
            foreach (string path in Directory.GetFiles(dir, "*.jar"))
            {
                ct.ThrowIfCancellationRequested();
                string name = Path.GetFileName(path);
                Match m = ClientFile.Match(name);
                Version version;
                if (!m.Success || !Version.TryParse(m.Groups[2].Value, out version))
                {
                    if (SeparateFile.IsMatch(name))
                        separate = true;
                    continue;
                }
                clientCount++;
                string id = m.Groups[1].Value;
                Version existing;
                if (!versions.TryGetValue(id, out existing) || version > existing)
                {
                    best[id] = name;
                    versions[id] = version;
                }
            }
            // Old release (six independent client JARs) must still work in phase one.
            bool hasPve = best.ContainsKey("cs2pve");
            bool hasRadar = best.ContainsKey("cs2fairplay") && versions["cs2fairplay"] >= new Version(0, 8, 0);
            if (!hasPve && !hasRadar) return null;
            // Most launches need only the directory listing, even for large modpacks.
            bool oldFairPlay = hasPve && best.ContainsKey("cs2fairplay") && !hasRadar;
            if (!separate && clientCount == best.Count && !oldFairPlay) return null;
            if (!hasPve || !hasRadar || best.Count != 4)
                throw new IOException("新版客户端模组尚未齐全，已保留旧包。");
            return new HashSet<string>(best.Values, StringComparer.OrdinalIgnoreCase);
        }

        private static List<string> RecoveryCandidates(string dir, HashSet<string> names)
        {
            var managed = ReleaseIds(names);
            var manifest = Path.Combine(dir, ModsManifestName);
            if (File.Exists(manifest)) RequireRegular(manifest);
            var files = FindObsoleteFiles(dir, ModsManifestName, names, managed, ".jar");
            // A damaged, untracked legacy JAR must not disappear from the plan silently.
            foreach (string path in Directory.GetFiles(dir, "*.jar"))
            {
                string name = Path.GetFileName(path);
                if (!names.Contains(name) && (SeparateFile.IsMatch(name) || ClientFile.IsMatch(name))
                    && !files.Contains(name)) throw Conflict(name);
            }
            foreach (string name in files)
            {
                // A third-party repack with an overlapping ID needs explicit review.
                string path = Path.Combine(dir, name);
                RequireRegular(path);
                Match m = ClientFile.Match(name);
                if (!m.Success && !SeparateFile.IsMatch(name)) throw Conflict(name);
                if (!ExpectedIds(name).SetEquals(ExtractModIdsFromJar(path))) throw Conflict(name);
                if (m.Success)
                {
                    Version oldVersion;
                    if (!Version.TryParse(m.Groups[2].Value, out oldVersion)) throw Conflict(name);
                    bool older = false;
                    foreach (string keep in names)
                    {
                        Match target = ClientFile.Match(keep);
                        if (string.Equals(target.Groups[1].Value, m.Groups[1].Value, StringComparison.OrdinalIgnoreCase)
                            && oldVersion < Version.Parse(target.Groups[2].Value)) older = true;
                    }
                    if (!older) throw Conflict(name);
                }
            }
            return files;
        }

        internal static async Task<RecoveryPlan> InspectRecoveryAsync(
            string dir, Func<CancellationToken, Task<List<RemoteEntry>>> fetch, CancellationToken ct)
        {
            ct.ThrowIfCancellationRequested();
            if (string.IsNullOrEmpty(dir) || !Directory.Exists(dir)) return null;
            dir = Path.GetFullPath(dir);
            RequireRegular(dir);
            var names = InstalledRelease(dir, ct);
            if (names == null) return null;
            var obsolete = RecoveryCandidates(dir, names);
            if (obsolete.Count == 0) return null;

            var keep = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
            foreach (string name in names)
            {
                string sha;
                if (FirstBundles.TryGetValue(name, out sha)) keep.Add(name, sha);
            }
            if (keep.Count != names.Count)
            {
                // No download and no rollback to an older remote release during recovery.
                var entries = await fetch(ct).ConfigureAwait(false);
                ct.ThrowIfCancellationRequested();
                keep.Clear();
                foreach (RemoteEntry entry in entries)
                {
                    if (!names.Contains(entry.Name) || keep.ContainsKey(entry.Name) || string.IsNullOrEmpty(entry.Sha))
                        throw new IOException("客户端版本与远端分发清单不一致。");
                    keep.Add(entry.Name, entry.Sha);
                }
                if (keep.Count != 4) throw new IOException("客户端分发清单不完整。");
            }
            foreach (var file in keep)
            {
                string path = Path.Combine(dir, file.Key);
                RequireRegular(path);
                if (!ExpectedIds(file.Key).SetEquals(ExtractModIdsFromJar(path)) ||
                    !string.Equals(ComputeGitBlobSha1(path, ct), file.Value, StringComparison.OrdinalIgnoreCase))
                    throw new IOException(file.Key + " 未通过完整性检查，已保留旧包。");
            }
            var retire = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
            foreach (string file in obsolete) retire.Add(file, ComputeGitBlobSha1(Path.Combine(dir, file), ct));
            ct.ThrowIfCancellationRequested();
            string manifest = Path.Combine(dir, ModsManifestName);
            return new RecoveryPlan
            {
                DirectoryPath = dir, Keep = keep, Retire = retire,
                PreviouslySynced = File.Exists(manifest) && names.SetEquals(File.ReadAllLines(manifest))
            };
        }

        private static IOException DirectoryChanged()
        {
            return new IOException("检查期间模组目录有变动，已停止清理。");
        }

        // Hold the verified contents read-only through the move. Only retired files allow a rename.
        private static void LockSnapshot(string dir, Dictionary<string, string> files, bool retiring,
                                         List<FileStream> locks, CancellationToken ct)
        {
            foreach (var file in files)
            {
                ct.ThrowIfCancellationRequested();
                string path = Path.Combine(dir, file.Key);
                RequireRegular(path);
                using (File.Open(path, FileMode.Open, FileAccess.Read, FileShare.None)) { }
                FileShare share = retiring ? FileShare.Read | FileShare.Delete : FileShare.Read;
                locks.Add(File.Open(path, FileMode.Open, FileAccess.Read, share));
                if (!string.Equals(ComputeGitBlobSha1(path, ct), file.Value, StringComparison.OrdinalIgnoreCase))
                    throw DirectoryChanged();
            }
        }

        internal static string ApplyRecovery(RecoveryPlan plan, CancellationToken ct)
        {
            ct.ThrowIfCancellationRequested();
            string dir = plan.DirectoryPath;
            RequireRegular(dir);
            var locks = new List<FileStream>();
            try
            {
                LockSnapshot(dir, plan.Keep, false, locks, ct);
                LockSnapshot(dir, plan.Retire, true, locks, ct);
                var names = InstalledRelease(dir, ct);
                if (names == null || !names.SetEquals(plan.Keep.Keys)) throw DirectoryChanged();
                var obsolete = RecoveryCandidates(dir, names);
                if (!SamePlan(obsolete, new List<string>(plan.Retire.Keys))) throw DirectoryChanged();
                ct.ThrowIfCancellationRequested();
                // No cancellations between moves. CommitStage restores earlier moves on failure.
                return CommitStage(dir, null, new List<string>(), obsolete, null);
            }
            finally
            {
                foreach (var handle in locks) handle.Dispose();
            }
        }
    }
}
