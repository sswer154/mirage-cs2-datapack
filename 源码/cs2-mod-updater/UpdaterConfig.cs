using System;
using System.Collections.Generic;
using System.IO;
using System.Text;
using System.Web.Script.Serialization;

namespace CS2ModUpdater
{
    public sealed class UpdaterConfig
    {
        public string GameDir { get; set; }
        public bool SyncResourcePacks { get; set; }
        public bool ConfirmRecovery { get; set; }
        public int MirrorMode { get; set; }
        public string CustomMirrorPrefix { get; set; }

        public UpdaterConfig()
        {
            GameDir = "";
            SyncResourcePacks = true;
            MirrorMode = 0;
            CustomMirrorPrefix = "https://ghfast.top/";
        }

        public static string ConfigPath()
        {
            string appData = Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData);
            return Path.Combine(Path.Combine(appData, "CS2ModUpdater"), "config.json");
        }

        public static UpdaterConfig Load()
        {
            try
            {
                string path = ConfigPath();
                if (!File.Exists(path)) return new UpdaterConfig();
                string json = File.ReadAllText(path, Encoding.UTF8);
                JavaScriptSerializer serializer = new JavaScriptSerializer();
                UpdaterConfig cfg = serializer.Deserialize<UpdaterConfig>(json);
                if (cfg == null) return new UpdaterConfig();
                if (cfg.GameDir == null) cfg.GameDir = "";
                if (cfg.CustomMirrorPrefix == null) cfg.CustomMirrorPrefix = "";
                if (cfg.MirrorMode < 0 || cfg.MirrorMode > 3) cfg.MirrorMode = 0;
                return cfg;
            }
            catch
            {
                return new UpdaterConfig();
            }
        }

        public void Save()
        {
            try
            {
                string path = ConfigPath();
                string dir = Path.GetDirectoryName(path);
                if (!Directory.Exists(dir)) Directory.CreateDirectory(dir);
                JavaScriptSerializer serializer = new JavaScriptSerializer();
                File.WriteAllText(path, serializer.Serialize(this), new UTF8Encoding(false));
            }
            catch
            {
                // Non-fatal: continue even if config directory is read-only.
            }
        }
    }

    public sealed class TargetPaths
    {
        public string VersionDir { get; set; }
        public string ModsDir { get; set; }
        public string ResourcePacksDir { get; set; }
        public bool Valid { get; set; }
        public string Message { get; set; }
    }

    public static class PathResolver
    {
        private static readonly string[] PreferredVersionNames = new string[]
        {
            "Mirage内部人员正式包",
            "Mirage",
            "1.21.1"
        };

        public static TargetPaths ResolveTarget(string inputDir)
        {
            TargetPaths result = new TargetPaths();
            result.VersionDir = "";
            result.ModsDir = "";
            result.ResourcePacksDir = "";
            result.Valid = false;

            if (string.IsNullOrWhiteSpace(inputDir))
            {
                result.Message = "请选择游戏版本目录（或 .minecraft / mods 目录）";
                return result;
            }

            string clean = inputDir.Trim().Trim('"').TrimEnd(Path.DirectorySeparatorChar, Path.AltDirectorySeparatorChar);
            if (string.IsNullOrEmpty(clean))
            {
                result.Message = "目录路径为空";
                return result;
            }

            try
            {
                clean = Path.GetFullPath(clean).TrimEnd(Path.DirectorySeparatorChar, Path.AltDirectorySeparatorChar);
            }
            catch
            {
                result.Message = "目录路径格式无效";
                return result;
            }

            string leaf = Path.GetFileName(clean);
            if (string.Equals(leaf, "mods", StringComparison.OrdinalIgnoreCase))
            {
                string parent = Path.GetDirectoryName(clean);
                if (!string.IsNullOrEmpty(parent))
                {
                    result.VersionDir = parent;
                    result.ModsDir = clean;
                    result.ResourcePacksDir = Path.Combine(parent, "resourcepacks");
                    result.Valid = true;
                    result.Message = "已识别为 mods 目录";
                    return result;
                }
            }

            if (string.Equals(leaf, "resourcepacks", StringComparison.OrdinalIgnoreCase))
            {
                string parent = Path.GetDirectoryName(clean);
                if (!string.IsNullOrEmpty(parent))
                {
                    result.VersionDir = parent;
                    result.ModsDir = Path.Combine(parent, "mods");
                    result.ResourcePacksDir = clean;
                    result.Valid = true;
                    result.Message = "已识别为 resourcepacks 目录";
                    return result;
                }
            }

            // If user selected .minecraft folder, locate the best version under versions/
            string versionsDir = Path.Combine(clean, "versions");
            if (string.Equals(leaf, ".minecraft", StringComparison.OrdinalIgnoreCase) && Directory.Exists(versionsDir))
            {
                string chosen = PickBestVersion(versionsDir);
                if (!string.IsNullOrEmpty(chosen))
                {
                    result.VersionDir = chosen;
                    result.ModsDir = Path.Combine(chosen, "mods");
                    result.ResourcePacksDir = Path.Combine(chosen, "resourcepacks");
                    result.Valid = true;
                    result.Message = "已从 .minecraft 自动匹配版本：" + Path.GetFileName(chosen);
                    return result;
                }
            }

            // Standard version root directory
            string directMods = Path.Combine(clean, "mods");
            string directRp = Path.Combine(clean, "resourcepacks");
            if (Directory.Exists(directMods) || Directory.Exists(directRp))
            {
                result.VersionDir = clean;
                result.ModsDir = directMods;
                result.ResourcePacksDir = directRp;
                result.Valid = true;
                result.Message = "已识别游戏版本目录：" + leaf;
                return result;
            }

            // Fallback: check nested .minecraft\versions
            string nestedMc = Path.Combine(clean, ".minecraft");
            if (Directory.Exists(Path.Combine(nestedMc, "versions")))
            {
                string chosen = PickBestVersion(Path.Combine(nestedMc, "versions"));
                if (!string.IsNullOrEmpty(chosen))
                {
                    result.VersionDir = chosen;
                    result.ModsDir = Path.Combine(chosen, "mods");
                    result.ResourcePacksDir = Path.Combine(chosen, "resourcepacks");
                    result.Valid = true;
                    result.Message = "已自动匹配版本：" + Path.GetFileName(chosen);
                    return result;
                }
            }

            if (Directory.Exists(clean))
            {
                result.VersionDir = clean;
                result.ModsDir = directMods;
                result.ResourcePacksDir = directRp;
                result.Valid = true;
                result.Message = "未发现现有 mods 子目录，更新时将自动创建";
                return result;
            }

            result.Message = "目录不存在：" + clean;
            return result;
        }

        public static string AutoDetectGameDir(string savedDir)
        {
            if (!string.IsNullOrWhiteSpace(savedDir))
            {
                TargetPaths saved = ResolveTarget(savedDir);
                if (saved.Valid && Directory.Exists(saved.VersionDir)) return saved.VersionDir;
            }

            List<string> candidates = new List<string>();
            string exeDir = AppDomain.CurrentDomain.BaseDirectory;
            if (!string.IsNullOrEmpty(exeDir))
            {
                candidates.Add(exeDir);
                DirectoryInfo parent = Directory.GetParent(exeDir.TrimEnd(Path.DirectorySeparatorChar));
                if (parent != null) candidates.Add(parent.FullName);
            }

            for (int i = 0; i < candidates.Count; i++)
            {
                string c = candidates[i];
                if (Directory.Exists(Path.Combine(c, "mods")))
                {
                    return c.TrimEnd(Path.DirectorySeparatorChar);
                }
                string mcVersions = Path.Combine(Path.Combine(c, ".minecraft"), "versions");
                if (Directory.Exists(mcVersions))
                {
                    string picked = PickBestVersion(mcVersions);
                    if (!string.IsNullOrEmpty(picked)) return picked;
                }
                string versions = Path.Combine(c, "versions");
                if (Directory.Exists(versions))
                {
                    string picked = PickBestVersion(versions);
                    if (!string.IsNullOrEmpty(picked)) return picked;
                }
            }

            string[] commonSubPaths = new string[]
            {
                @"幻梦奇谭\.minecraft\versions\Mirage内部人员正式包",
                @"MC\PCL\.minecraft\versions\Mirage内部人员正式包",
                @"PCL\.minecraft\versions\Mirage内部人员正式包",
                @".minecraft\versions\Mirage内部人员正式包"
            };

            DriveInfo[] drives = DriveInfo.GetDrives();
            for (int d = 0; d < drives.Length; d++)
            {
                if (drives[d].DriveType != DriveType.Fixed) continue;
                string root = drives[d].Name;
                for (int s = 0; s < commonSubPaths.Length; s++)
                {
                    string full = Path.Combine(root, commonSubPaths[s]);
                    if (Directory.Exists(full)) return full;
                }
            }

            return "";
        }

        private static string PickBestVersion(string versionsDir)
        {
            string[] dirs;
            try
            {
                dirs = Directory.GetDirectories(versionsDir);
            }
            catch
            {
                return "";
            }
            if (dirs.Length == 0) return "";

            for (int p = 0; p < PreferredVersionNames.Length; p++)
            {
                for (int i = 0; i < dirs.Length; i++)
                {
                    string name = Path.GetFileName(dirs[i]);
                    if (name.IndexOf(PreferredVersionNames[p], StringComparison.OrdinalIgnoreCase) >= 0)
                    {
                        return dirs[i];
                    }
                }
            }

            for (int i = 0; i < dirs.Length; i++)
            {
                if (Directory.Exists(Path.Combine(dirs[i], "mods"))) return dirs[i];
            }
            return dirs[0];
        }
    }
}
