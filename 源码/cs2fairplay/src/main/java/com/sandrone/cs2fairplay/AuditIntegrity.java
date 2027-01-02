package com.sandrone.cs2fairplay;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

final class AuditIntegrity {
    private static final String FORMAT = "cs2fairplay-audit-seal-v1";
    private static final String KEY = "ed25519.key";
    private static final String PENDING = "pending";
    private static final int MAX_SEAL_BYTES = 1024 * 1024;
    private static final Gson JSON = new Gson();

    enum State { VERIFIED, UNSEALED, UNKNOWN, INVALID }

    record Result(State state, String detail) {}
    private record FileDigest(String name, String sha256) {}
    private record Manifest(String format, String match, List<FileDigest> files) {}

    private AuditIntegrity() {}

    static Path anchors(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("serverconfig/cs2fairplay-audit-integrity");
    }

    static Path anchor(Path anchors, String match) {
        return anchors.resolve(match + ".seal");
    }

    static void reserve(Path anchors, String match) throws IOException {
        Files.createDirectories(anchors);
        Files.writeString(anchor(anchors, match), PENDING, StandardOpenOption.CREATE_NEW);
    }

    static void seal(Path anchors, Path directory) throws IOException, GeneralSecurityException {
        String match = directory.getFileName().toString();
        Path seal = anchor(anchors, match);
        if (!PENDING.equals(readSeal(seal))) throw new IOException("Audit seal is already finalized");
        byte[] payload = JSON.toJson(new Manifest(FORMAT, match, digests(directory))).getBytes(StandardCharsets.UTF_8);
        var signature = Signature.getInstance("Ed25519");
        signature.initSign(keyPair(anchors, true).getPrivate());
        signature.update(payload);
        String encoded = Base64.getEncoder().encodeToString(payload) + "\n"
                + Base64.getEncoder().encodeToString(signature.sign());
        if (encoded.length() > MAX_SEAL_BYTES) throw new IOException("Audit manifest exceeds the size limit");
        writeAtomically(seal, encoded, false);
    }

    static Result verify(Path anchors, Path directory) {
        String match = directory.getFileName().toString();
        Path seal = anchor(anchors, match);
        if (Files.notExists(seal, LinkOption.NOFOLLOW_LINKS)) {
            return new Result(State.UNKNOWN, "无签名记录（可能是旧档）");
        }
        try {
            String signed = readSeal(seal);
            if (PENDING.equals(signed)) return new Result(State.UNSEALED, "已开始记录，签名尚未完成");
            String[] lines = signed.split("\n", -1);
            if (lines.length != 2) return invalid("签名清单格式错误");
            byte[] payload = Base64.getDecoder().decode(lines[0]);
            var signature = Signature.getInstance("Ed25519");
            signature.initVerify(keyPair(anchors, false).getPublic());
            signature.update(payload);
            if (!signature.verify(Base64.getDecoder().decode(lines[1]))) return invalid("清单签名无效");
            var manifest = JSON.fromJson(new String(payload, StandardCharsets.UTF_8), Manifest.class);
            if (manifest == null || !FORMAT.equals(manifest.format()) || !match.equals(manifest.match())
                    || manifest.files() == null) return invalid("清单与场次不符");
            var files = digests(directory);
            if (!manifest.files().equals(files)) return invalid("归档文件已更改、缺失或增加");
            return new Result(State.VERIFIED, "签名和 " + files.size() + " 个证据文件校验通过");
        } catch (IOException | GeneralSecurityException | RuntimeException error) {
            return invalid("无法读取证据、签名或服务器验签密钥");
        }
    }

    private static Result invalid(String detail) {
        return new Result(State.INVALID, detail);
    }

    private static List<FileDigest> digests(Path directory) throws IOException, GeneralSecurityException {
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Missing audit directory");
        List<Path> paths;
        try (var items = Files.list(directory)) {
            paths = items.filter(path -> isEvidence(path.getFileName().toString())).sorted().toList();
        }
        var result = new ArrayList<FileDigest>(paths.size());
        var digest = MessageDigest.getInstance("SHA-256");
        var buffer = new byte[8192];
        for (Path path : paths) {
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid audit evidence file");
            try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
                int read;
                while ((read = input.read(buffer)) != -1) digest.update(buffer, 0, read);
            }
            result.add(new FileDigest(path.getFileName().toString(), HexFormat.of().formatHex(digest.digest())));
        }
        return result;
    }

    private static boolean isEvidence(String name) {
        return name.endsWith(".server.tsv") || name.endsWith(".client-received.tsv") || name.endsWith(AuditCompare.UPLOAD)
                || name.equals(ModAdmission.FILE) || name.equals(VisibilityStudy.FILE)
                || name.equals(MatchReview.FILE) || name.equals(ShootTimeline.FILE)
                || name.equals(ReviewScreening.FILE);
    }

    private static synchronized KeyPair keyPair(Path anchors, boolean create)
            throws IOException, GeneralSecurityException {
        Path key = anchors.resolve(KEY);
        if (create && Files.notExists(key, LinkOption.NOFOLLOW_LINKS)) {
            var pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
            var encoder = Base64.getEncoder();
            writeAtomically(key, encoder.encodeToString(pair.getPublic().getEncoded()) + "\n"
                    + encoder.encodeToString(pair.getPrivate().getEncoded()), true);
            return pair;
        }
        String[] lines = readSeal(key).split("\n", -1);
        if (lines.length != 2) throw new IOException("Invalid audit key file");
        var factory = KeyFactory.getInstance("Ed25519");
        var decoder = Base64.getDecoder();
        return new KeyPair(factory.generatePublic(new X509EncodedKeySpec(decoder.decode(lines[0]))),
                factory.generatePrivate(new PKCS8EncodedKeySpec(decoder.decode(lines[1]))));
    }

    private static String readSeal(Path path) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) > MAX_SEAL_BYTES) {
            throw new IOException("Missing or invalid audit integrity file");
        }
        try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = input.readNBytes(MAX_SEAL_BYTES + 1);
            if (bytes.length > MAX_SEAL_BYTES) throw new IOException("Audit integrity file exceeds size limit");
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }

    private static void writeAtomically(Path destination, String contents, boolean privateFile) throws IOException {
        Path directory = destination.getParent();
        Path temp = privateFile && Files.getFileStore(directory).supportsFileAttributeView("posix")
                ? Files.createTempFile(directory, "audit-", ".tmp",
                        PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
                : Files.createTempFile(directory, "audit-", ".tmp");
        try {
            Files.writeString(temp, contents);
            if (privateFile) Files.move(temp, destination, StandardCopyOption.ATOMIC_MOVE);
            else Files.move(temp, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
