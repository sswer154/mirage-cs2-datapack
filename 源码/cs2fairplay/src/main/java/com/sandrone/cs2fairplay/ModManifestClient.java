package com.sandrone.cs2fairplay;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.network.handling.IPayloadContext;

final class ModManifestClient {
    private static CompletableFuture<String> manifest;

    private ModManifestClient() {}

    static void reply(IPayloadContext context) {
        if (manifest == null) {
            manifest = CompletableFuture.supplyAsync(ModManifestClient::collect).exceptionally(error -> {
                Cs2FairPlay.LOGGER.warn("Could not collect CS2 mod manifest", error);
                return "";
            });
        }
        manifest.copy().completeOnTimeout("", 10, TimeUnit.SECONDS)
                .thenAccept(text -> context.reply(new ModAdmission.Response(text)));
    }

    static boolean hasRestrictedMod() {
        return ModList.get().getMods().stream()
                .filter(mod -> ModAdmission.RESTRICTED.contains(mod.getModId()))
                .anyMatch(mod -> {
                    var owner = mod.getOwningFile();
                    var path = owner == null ? null : owner.getFile().getFilePath();
                    var entry = new ModAdmission.Entry(mod.getModId(), mod.getVersion().toString(),
                            path == null ? "-" : hash(path));
                    return !ModAdmission.isOfficialTeamRadar(entry);
                });
    }

    private static String collect() {
        var mods = ModList.get().getMods().stream().sorted(Comparator.comparing(mod -> mod.getModId())).toList();
        if (mods.size() > ModAdmission.MAX_MODS) return "";
        var hashes = new HashMap<Path, String>();
        var text = new StringBuilder();
        for (var mod : mods) {
            var owner = mod.getOwningFile();
            var file = owner == null ? null : owner.getFile().getFilePath();
            String hash = file == null || mod.getModId().equals("minecraft") || mod.getModId().equals("neoforge")
                    ? "-" : hashes.computeIfAbsent(file, ModManifestClient::hash);
            String version = mod.getVersion().toString();
            if (version.isEmpty() || version.length() > 96 || version.chars().anyMatch(c -> c < 32 || c > 126)) {
                version = "unknown";
            }
            if (!text.isEmpty()) text.append('\n');
            text.append(mod.getModId()).append('\t').append(version).append('\t').append(hash);
        }
        return text.length() <= ModAdmission.MAX_CHARS ? text.toString() : "";
    }

    private static String hash(Path file) {
        if (!Files.isRegularFile(file)) return "-";
        var digest = ModAdmission.sha256();
        try (var input = new DigestInputStream(Files.newInputStream(file), digest)) {
            input.transferTo(OutputStream.nullOutputStream());
            return HexFormat.of().formatHex(digest.digest());
        } catch (IOException | SecurityException error) {
            return "-";
        }
    }
}
