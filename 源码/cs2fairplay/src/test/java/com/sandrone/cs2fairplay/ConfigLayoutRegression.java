package com.sandrone.cs2fairplay;

import java.io.IOException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class ConfigLayoutRegression {
    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    static void verify(Path root) throws IOException {
        var legacy = root.resolve("sample.json");
        var folder = root.resolve("cs2");
        var target = folder.resolve("sample.json");
        Files.writeString(legacy, "original");
        Files.writeString(folder, "blocked");
        check(Cs2ConfigLayout.prepare(root, "sample.json").equals(legacy), "keep legacy during I/O failure");
        Files.delete(folder);
        check(Cs2ConfigLayout.prepare(root, "sample.json").equals(target)
                && !Files.exists(legacy) && Files.readString(target).equals("original"),
                "next load migrates after recovery");
        Files.writeString(legacy, "second");
        var backup = root.resolve("sample.json.legacy.bak");
        Files.writeString(backup, "older");
        check(Cs2ConfigLayout.prepare(root, "sample.json").equals(target)
                && Files.readString(target).equals("original") && Files.readString(backup).equals("older")
                && Files.readString(root.resolve("sample.json.legacy.1.bak")).equals("second"),
                "canonical file and earlier backups are never overwritten");

        var link = root.resolve("linked.json");
        try {
            Files.createSymbolicLink(link, backup.getFileName());
        } catch (FileSystemException | UnsupportedOperationException unavailable) {
            // Windows may require an explicit privilege. Linux CI exercises the real symlink.
            if (!root.getFileSystem().getSeparator().equals("\\")) throw unavailable;
            System.out.println("Symbolic links unavailable on this filesystem");
            return;
        }
        check(Cs2ConfigLayout.prepare(root, "linked.json").equals(folder.resolve("linked.json"))
                && Files.isSymbolicLink(link) && Files.readSymbolicLink(link).equals(backup.getFileName())
                && Files.readString(link).equals("older")
                && Files.notExists(folder.resolve("linked.json"), java.nio.file.LinkOption.NOFOLLOW_LINKS),
                "relative legacy symlink stays in place");
        Files.writeString(folder.resolve("linked.json"), "canonical");
        Cs2ConfigLayout.prepare(root, "linked.json");
        check(Files.isSymbolicLink(link) && Files.readString(link).equals("older")
                && Files.notExists(root.resolve("linked.json.legacy.bak"), java.nio.file.LinkOption.NOFOLLOW_LINKS),
                "never back up a symlink as a regular file");
        System.out.println("Relative symlink preserved");
    }

    public static void main(String[] args) throws IOException {
        var temp = Files.createTempDirectory("cs2-config-layout-");
        try {
            verify(temp);
            System.out.println("ConfigLayoutRegression PASSED");
        } finally {
            try (var paths = Files.walk(temp)) {
                for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }
}
