"""Exercise sync.ps1 in a disposable Windows Git repository with no remotes or hooks."""
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

from release_manifest import PACK, ROOT, UPDATER_FILES, local_files, validate


def isolated_environment(base):
    env = {key: value for key, value in os.environ.items() if not key.upper().startswith("GIT_")}
    empty = base / "empty"
    empty.mkdir()
    config = base / "empty.gitconfig"
    config.touch()
    env.update(GIT_CONFIG_NOSYSTEM="1", GIT_CONFIG_GLOBAL=str(config), GIT_ATTR_NOSYSTEM="1",
               GIT_TEMPLATE_DIR=str(empty), GIT_TERMINAL_PROMPT="0", GIT_ALLOW_PROTOCOL="",
               HOME=str(base), XDG_CONFIG_HOME=str(empty), PYTHONDONTWRITEBYTECODE="1", PYTHONUTF8="1")
    settings = {"core.hooksPath": empty.as_posix(), "core.autocrlf": "false",
                "core.longpaths": "true", "commit.gpgsign": "false"}
    env["GIT_CONFIG_COUNT"] = str(len(settings))
    for index, (key, value) in enumerate(settings.items()):
        env[f"GIT_CONFIG_KEY_{index}"] = key
        env[f"GIT_CONFIG_VALUE_{index}"] = value
    identity = ("GIT_AUTHOR_NAME", "GIT_AUTHOR_EMAIL", "GIT_COMMITTER_NAME", "GIT_COMMITTER_EMAIL")
    if all(os.environ.get(key) for key in identity):
        env.update({key: os.environ[key] for key in identity})
    else:
        for role in ("AUTHOR", "COMMITTER"):
            env[f"GIT_{role}_NAME"] = "CS2 Sync CI Fixture"
            env[f"GIT_{role}_EMAIL"] = "sync-ci@example.invalid"
    return env


@unittest.skipUnless(os.name == "nt", "WinForms updater build requires Windows")
class SyncChecks(unittest.TestCase):
    def test_upgrade_and_removal(self):
        with tempfile.TemporaryDirectory() as directory:
            base = Path(directory)
            env = isolated_environment(base)
            repo, server, client = (base / name for name in ("同步 repo", "server", "client"))
            repo.mkdir()

            def git(*args):
                return subprocess.run(["git", *args], env=env, cwd=repo, check=True, timeout=120,
                                      stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                                      creationflags=subprocess.CREATE_NO_WINDOW).stdout

            def sync(success):
                result = subprocess.run(
                    ["powershell.exe", "-NoProfile", "-NonInteractive", "-File", str(repo / "sync.ps1"),
                     "-ServerRoot", str(server), "-ClientRoot", str(client)],
                    env=env, cwd=repo, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                    timeout=240, creationflags=subprocess.CREATE_NO_WINDOW)
                self.assertEqual(result.returncode == 0, success, result.stdout.decode("utf-8", "replace"))
                self.assertEqual(git("status", "--porcelain", "--untracked-files=all"), b"")
                self.assertFalse(list(repo.glob(".cs2-sync-*")), "temporary directory left behind")
                self.assertFalse((repo / "源码/cs2-mod-updater/bin").exists(), "local build output polluted checkout")
                self.assertEqual(git("remote"), b"")
                return git("rev-parse", "HEAD")

            def snapshot():
                return {p.relative_to(repo): hashlib.sha256(p.read_bytes()).digest()
                        for p in repo.rglob("*") if ".git" not in p.parts and p.is_file()}

            def reject_unchanged():
                before = snapshot()
                head = git("rev-parse", "HEAD")
                self.assertEqual(sync(False), head)
                self.assertEqual(snapshot(), before, "failed preflight changed working files")

            git("init", "--initial-branch=fixture")
            self.assertEqual(git("remote"), b"")
            files = local_files()
            report = validate(files)
            for name, data in files.items():
                path = repo / name
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_bytes(data)
            for path in ("工具/release_manifest.py", "sync.ps1", *("更新器/" + p for p in UPDATER_FILES)):
                (repo / path).parent.mkdir(parents=True, exist_ok=True)
                shutil.copyfile(ROOT / path, repo / path)
            src = "源码/cs2-mod-updater"
            shutil.copytree(ROOT / src, repo / src, ignore=shutil.ignore_patterns("bin", "obj"))
            shutil.copytree(repo / PACK, server / "world/datapacks" / Path(PACK).name)
            for row in report["files"]:
                path = row["path"]
                if path == PACK + ".zip":
                    continue
                target = server if row["side"] == "服务端" else client
                destination = target / ("mods" if path.endswith(".jar") else "resourcepacks")
                destination.mkdir(parents=True, exist_ok=True)
                shutil.copyfile(repo / path, destination / Path(path).name)
            jar = next((repo / "模组/mods/客户端模组").glob("cs2ai-*.jar"))
            old = jar.with_name("cs2ai-0.0.0.jar")
            jar.rename(old)
            ghost = repo / PACK / "data/cs2/obsolete.json"
            ghost.write_bytes(b"{}")
            voice = "资源包/Icebreaker-Voice-Pack.zip"
            (repo / voice).write_bytes(b"obsolete")
            (repo / "更新器/client-manifest.json").write_bytes(b"{}")
            server_voice = client / "resourcepacks" / Path(voice).name
            git("add", "-A")
            git("commit", "-m", "Seed disposable old distribution")

            server_voice.rename(server_voice.with_suffix(".missing"))
            reject_unchanged()
            server_voice.with_suffix(".missing").rename(server_voice)

            # Each path must independently prevent every mutation, even though status is clean.
            for victim in (old, repo / voice, repo / (PACK + ".zip"), repo / "更新器/client-manifest.json"):
                relative = victim.relative_to(repo).as_posix()
                with self.subTest(ignored=relative):
                    (repo / ".git/info").mkdir(exist_ok=True)
                    (repo / ".git/info/exclude").write_text("/" + relative + "\n", encoding="utf-8")
                    git("rm", "--cached", "--", relative)
                    git("commit", "-m", "Untrack local copy for preflight")
                    self.assertEqual(git("status", "--porcelain", "--untracked-files=all"), b"")
                    reject_unchanged()
                    git("add", "--force", "--", relative)
                    git("commit", "-m", "Restore managed file")
            (repo / ".git/info/exclude").write_text("", encoding="utf-8")

            before = git("rev-parse", "HEAD")
            upgrade = sync(True)
            self.assertNotEqual(upgrade, before)
            self.assertEqual(git("rev-parse", "HEAD^"), before)
            self.assertTrue(jar.is_file())
            self.assertFalse(old.exists() or ghost.exists())
            self.assertEqual((repo / voice).read_bytes(), files[voice])
            self.assertEqual((repo / "更新器/client-manifest.json").read_bytes().replace(b"\r\n", b"\n"),
                             (ROOT / "更新器/client-manifest.json").read_bytes().replace(b"\r\n", b"\n"))
            self.assertEqual(sync(True), upgrade, "unchanged sync created another commit")

            # A single expanded argument list would exceed the Windows process limit.
            pack = server / "world/datapacks" / Path(PACK).name
            bulk = [f"data/cs2/function/sync_fixture/mass_update_number_{i:04d}.mcfunction" for i in range(500)]
            expected = {f"{PACK}/{name}" for name in bulk} | {PACK + ".zip"}
            self.assertGreater(sum(map(len, expected)), 32767)
            (pack / bulk[0]).parent.mkdir(parents=True)
            for name in bulk:
                (pack / name).write_bytes(b"# sync fixture\n")
            updated = sync(True)
            self.assertNotEqual(updated, upgrade)
            self.assertEqual(git("rev-parse", "HEAD^"), upgrade)
            names = git("diff", "--name-only", "-z", "HEAD^", "HEAD").decode("utf-8")
            self.assertEqual(set(names.rstrip("\0").split("\0")), expected)
            self.assertEqual(sync(True), updated)


if __name__ == "__main__":
    unittest.main()
