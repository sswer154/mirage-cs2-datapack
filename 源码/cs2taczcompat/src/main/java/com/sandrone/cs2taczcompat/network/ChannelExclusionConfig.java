package com.sandrone.cs2taczcompat.network;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.minecraft.resources.ResourceLocation;
import com.sandrone.cs2taczcompat.Cs2ConfigLayout;
import org.slf4j.Logger;

/**
 * Configurable channel/namespace exclusion list for network optimization mods (#603).
 * Entries ending with ":" (e.g. "tacz:") or ":*" match an entire namespace;
 * entries of the form "namespace:path" match an exact packet/payload channel ID.
 */
public final class ChannelExclusionConfig {
    public static final String FILE_NAME = "cs2taczcompat-network.json";
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final List<String> DEFAULT_CHANNELS = List.of("tacz:");

    private final boolean enabled;
    private final List<String> rawEntries;
    private final Set<String> excludedNamespaces;
    private final Set<String> excludedExactIds;
    private final Path sourcePath;

    private static final class RawFile {
        Boolean enabled;
        List<String> excluded_channels;
    }

    private ChannelExclusionConfig(boolean enabled, List<String> rawEntries, Path sourcePath) {
        this.enabled = enabled;
        this.rawEntries = Collections.unmodifiableList(rawEntries);
        this.sourcePath = sourcePath;
        Set<String> namespaces = new HashSet<>();
        Set<String> exactIds = new HashSet<>();
        for (String entry : rawEntries) {
            if (entry == null) continue;
            String normalized = entry.trim().toLowerCase(Locale.ROOT);
            if (normalized.isEmpty()) continue;
            if (normalized.endsWith(":*")) {
                String ns = normalized.substring(0, normalized.length() - 2);
                if (!ns.isEmpty()) namespaces.add(ns);
            } else if (normalized.endsWith(":")) {
                String ns = normalized.substring(0, normalized.length() - 1);
                if (!ns.isEmpty()) namespaces.add(ns);
            } else if (!normalized.contains(":")) {
                namespaces.add(normalized);
            } else {
                exactIds.add(normalized);
            }
        }
        this.excludedNamespaces = Collections.unmodifiableSet(namespaces);
        this.excludedExactIds = Collections.unmodifiableSet(exactIds);
    }

    public static ChannelExclusionConfig loadOrCreate() {
        Path path = configPath();
        try {
            if (Files.notExists(path)) {
                Files.createDirectories(path.getParent());
                RawFile defaults = new RawFile();
                defaults.enabled = Boolean.TRUE;
                defaults.excluded_channels = new ArrayList<>(DEFAULT_CHANNELS);
                Files.writeString(path, GSON.toJson(defaults) + "\n", StandardCharsets.UTF_8);
                return new ChannelExclusionConfig(true, DEFAULT_CHANNELS, path);
            }
            String content = Files.readString(path, StandardCharsets.UTF_8);
            RawFile parsed = GSON.fromJson(content, RawFile.class);
            if (parsed == null) {
                LOGGER.warn("[cs2taczcompat] Empty network exclusion config {}; using defaults.", path);
                return new ChannelExclusionConfig(true, DEFAULT_CHANNELS, path);
            }
            boolean enabled = parsed.enabled == null || parsed.enabled;
            List<String> entries = parsed.excluded_channels == null
                    ? DEFAULT_CHANNELS
                    : parsed.excluded_channels.stream()
                            .filter(s -> s != null && !s.isBlank())
                            .map(String::trim)
                            .toList();
            return new ChannelExclusionConfig(enabled, entries, path);
        } catch (IOException | RuntimeException error) {
            LOGGER.warn("[cs2taczcompat] Failed to load {}; falling back to default tacz: exclusion.", path, error);
            return new ChannelExclusionConfig(true, DEFAULT_CHANNELS, path);
        }
    }

    private static final Path CONFIG_PATH = Cs2ConfigLayout.prepare(FILE_NAME);

    public static Path configPath() {
        return CONFIG_PATH;
    }

    public boolean enabled() {
        return enabled;
    }

    public List<String> entries() {
        return rawEntries;
    }

    public Set<String> excludedNamespaces() {
        return excludedNamespaces;
    }

    public Set<String> excludedExactIds() {
        return excludedExactIds;
    }

    public Path sourcePath() {
        return sourcePath;
    }

    public boolean matches(ResourceLocation id) {
        if (!enabled || id == null) {
            return false;
        }
        return excludedNamespaces.contains(id.getNamespace()) || excludedExactIds.contains(id.toString());
    }

    public boolean matches(String channelId) {
        if (!enabled || channelId == null || channelId.isEmpty()) {
            return false;
        }
        String normalized = channelId.toLowerCase(Locale.ROOT);
        if (excludedExactIds.contains(normalized)) {
            return true;
        }
        int colon = normalized.indexOf(':');
        return colon > 0 && excludedNamespaces.contains(normalized.substring(0, colon));
    }
}
