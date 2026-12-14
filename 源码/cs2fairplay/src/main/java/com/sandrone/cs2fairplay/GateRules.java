package com.sandrone.cs2fairplay;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.internal.Streams;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;

/** Immutable, per-map data. Reload publishes the whole catalog at once. */
record GateRules(Set<String> modes, boolean teleportOnStage, String anchorRole, BlockPos anchorOrigin,
                 List<Region> gates, List<Region> zones) {
    private static final String PREFIX = "challenge/gates/";
    private static volatile Map<String, GateRules> catalog = Map.of();

    enum Kind { RELAY, WAVE, EVACUATION }

    record Trigger(Kind kind, int wave) {
        static Trigger parse(String value) {
            if (value.equals("evacuation")) return new Trigger(Kind.EVACUATION, 0);
            if (!value.matches("(relay|wave):[1-9][0-9]{0,3}")) throw new IllegalArgumentException("unlock " + value);
            int n = Integer.parseInt(value.substring(value.indexOf(':') + 1));
            if (n > 100 && value.startsWith("relay:")) throw new IllegalArgumentException(value);
            return new Trigger(value.startsWith("relay:") ? Kind.RELAY : Kind.WAVE, n);
        }

        Trigger resolve(Set<Integer> relays) {
            return kind == Kind.RELAY && !relays.contains(wave) ? new Trigger(Kind.WAVE, wave + 1) : this;
        }

        @Override public String toString() {
            return switch (kind) {
                case EVACUATION -> "evacuation";
                case RELAY -> "relay:" + wave;
                case WAVE -> "wave:" + wave;
            };
        }
    }

    record Region(String id, String name, BlockPos min, BlockPos max, Trigger unlock) {
        boolean alongX() { return min.getZ() == max.getZ(); }

        boolean footprint(BlockPos p) {
            return p.getX() >= min.getX() && p.getX() <= max.getX()
                    && p.getZ() >= min.getZ() && p.getZ() <= max.getZ();
        }

        boolean contains(BlockPos p) {
            return footprint(p) && p.getY() >= min.getY() && p.getY() <= max.getY();
        }

        Region resolve(BlockPos delta, Set<Integer> relays) {
            return new Region(id, name, min.offset(delta), max.offset(delta), unlock.resolve(relays));
        }
    }

    static GateRules get(String id) { return catalog.get(id); }

    static void reload(ResourceManager resources) {
        var files = resources.listResources("challenge/gates", id -> id.getNamespace().equals("cs2")
                && id.getPath().endsWith(".json"));
        catalog = load(files, Resource::openAsReader,
                (id, invalid) -> Cs2FairPlay.LOGGER.warn("Skipping invalid challenge gates {}: {}", id, invalid.toString()));
    }

    @FunctionalInterface
    interface Opener<T> { Reader open(T resource) throws IOException; }

    static <T> Map<String, GateRules> load(Map<ResourceLocation, T> files, Opener<T> opener,
                                          BiConsumer<ResourceLocation, Exception> error) {
        var next = new LinkedHashMap<String, GateRules>();
        files.forEach((id, resource) -> {
            String map = id.getPath().substring(PREFIX.length(), id.getPath().length() - 5);
            try (var reader = opener.open(resource)) {
                if (!map.matches("[a-z0-9_-]+")) throw new IllegalArgumentException("map id");
                next.put(map, parse(reader));
            } catch (Exception invalid) {
                error.accept(id, invalid);
            }
        });
        return Map.copyOf(next);
    }

    static GateRules parse(Reader source) throws IOException {
        // Gson's default tree parser silently accepts malformed JSON such as unquoted keys.
        var reader = new JsonReader(source);
        JsonObject root = Streams.parse(reader).getAsJsonObject();
        if (reader.peek() != JsonToken.END_DOCUMENT) throw new IllegalArgumentException("trailing JSON");
        var modes = new HashSet<String>();
        for (var item : root.getAsJsonArray("modes")) {
            String mode = string(item);
            if (mode.equals("standard")) mode = "survival";
            if (!Set.of("campaign", "survival", "weekly", "endless").contains(mode) || !modes.add(mode))
                throw new IllegalArgumentException("mode " + mode);
        }
        if (modes.isEmpty()) throw new IllegalArgumentException("empty modes");
        boolean teleport = true;
        if (root.has("teleportOnStage")) {
            var flag = root.getAsJsonPrimitive("teleportOnStage");
            if (!flag.isBoolean()) throw new IllegalArgumentException("teleportOnStage");
            teleport = flag.getAsBoolean();
        }
        var origin = root.has("anchorOrigin") ? position(root, "anchorOrigin") : null;
        String role = root.has("anchorRole") ? string(root.get("anchorRole")) : "player";
        if (!role.matches("[a-z][a-z0-9_]{0,31}")) throw new IllegalArgumentException("anchorRole");
        var ids = new HashSet<String>();
        var gates = regions(root, "gates", ids);
        var zones = regions(root, "zones", ids);
        if (gates.isEmpty()) throw new IllegalArgumentException("empty gates");
        return new GateRules(Set.copyOf(modes), teleport, role, origin, gates, zones);
    }

    private static List<Region> regions(JsonObject root, String key, Set<String> ids) {
        var result = new ArrayList<Region>();
        var occupied = new HashSet<BlockPos>();
        if (key.equals("zones") && !root.has(key)) return List.of();
        for (var item : root.getAsJsonArray(key)) {
            var region = item.getAsJsonObject();
            String id = string(region.get("id"));
            if (!id.matches("[a-z0-9_-]{1,64}") || !ids.add(id) || ids.size() > 128)
                throw new IllegalArgumentException("duplicate, invalid or excessive region " + id);
            String name = region.has("name") ? string(region.get("name")) : id;
            var min = position(region, "min");
            var max = position(region, "max");
            int dx = max.getX() - min.getX(), dy = max.getY() - min.getY(), dz = max.getZ() - min.getZ();
            if (dx < 0 || dy < 0 || dz < 0) throw new IllegalArgumentException("reversed bounds " + id);
            if (key.equals("gates")) {
                if (region.has("style") && !string(region.get("style")).equals("energy_red"))
                    throw new IllegalArgumentException("unsupported style " + id);
                if (dx != 0 && dz != 0 || dx + dz > 255 || dy > 63)
                    throw new IllegalArgumentException("expected bounded vertical plane " + id);
                for (var p : BlockPos.betweenClosed(min, max))
                    if (!occupied.add(p.immutable()) || occupied.size() > 4096)
                        throw new IllegalArgumentException("overlapping or excessive gate cells " + id);
            }
            result.add(new Region(id, name, min, max, Trigger.parse(string(region.get("unlock")))));
        }
        return List.copyOf(result);
    }

    private static String string(JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()
                || value.getAsString().isBlank()) throw new IllegalArgumentException("expected nonempty string");
        return value.getAsString();
    }

    private static BlockPos position(JsonObject object, String key) {
        var array = object.getAsJsonArray(key);
        if (array == null || array.size() != 3) throw new IllegalArgumentException(key);
        int[] xyz = new int[3];
        for (int i = 0; i < 3; i++) {
            var n = array.get(i).getAsJsonPrimitive();
            if (!n.isNumber() || !n.getAsString().matches("-?[0-9]{1,8}")) throw new IllegalArgumentException(key);
            xyz[i] = n.getAsInt();
            if (Math.abs(xyz[i]) > (i == 1 ? 4096 : 30000000)) throw new IllegalArgumentException(key);
        }
        return new BlockPos(xyz[0], xyz[1], xyz[2]);
    }

    static boolean teleport(GateRules config, String mode) {
        return config == null || !config.modes.contains(mode) || config.teleportOnStage;
    }

    BlockPos offset(BlockPos registered) {
        return anchorOrigin == null || registered == null ? BlockPos.ZERO : registered.subtract(anchorOrigin);
    }

    GateRules resolve(BlockPos delta, Set<Integer> relays) {
        return new GateRules(modes, teleportOnStage, anchorRole, anchorOrigin,
                gates.stream().map(g -> g.resolve(delta, relays)).toList(),
                zones.stream().map(z -> z.resolve(delta, relays)).toList());
    }

    boolean blocked(BlockPos pos, Set<Trigger> opened) {
        boolean blocked = false;
        for (var zone : zones) {
            if (!zone.contains(pos)) continue;
            if (opened.contains(zone.unlock())) return false;
            blocked = true;
        }
        // A player touching a thin pane can already stand in its block on the near side.
        if (blocked) for (var gate : gates) if (gate.footprint(pos)) return false;
        return blocked;
    }
}
