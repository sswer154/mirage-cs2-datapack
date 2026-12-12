package com.sandrone.cs2fairplay;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.network.PacketDistributor;

final class FootstepDistanceConfig {
    private static final String FILE = "cs2fairplay-footsteps.json";
    private static final Path CONFIG_PATH = Cs2ConfigLayout.prepare(FILE);
    private static final FootstepWire.Ranges DEFAULTS = new FootstepWire.Ranges(Map.of());
    private static FootstepWire.Ranges current = DEFAULTS;

    static int distance(FootstepWire.Kind kind) {
        return current.distance(kind);
    }

    private FootstepDistanceConfig() {}

    @SubscribeEvent
    public static void starting(ServerStartingEvent event) {
        current = DEFAULTS;
        try {
            current = load(path());
        } catch (IOException | RuntimeException error) {
            Cs2FairPlay.LOGGER.warn("Could not load {}; using default footstep distances", FILE, error);
        }
    }

    @SubscribeEvent
    public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) send(player);
    }

    @SubscribeEvent
    public static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("cs2footsteps")
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("reload").executes(context -> reload(context.getSource()))));
    }

    private static int reload(CommandSourceStack source) {
        try {
            current = load(path());
        } catch (IOException | RuntimeException error) {
            Cs2FairPlay.LOGGER.warn("Could not reload {}; keeping current footstep distances", FILE, error);
            source.sendFailure(Component.literal("脚步声距离配置重载失败，继续使用当前设置。请检查 " + FILE));
            return 0;
        }
        for (ServerPlayer player : source.getServer().getPlayerList().getPlayers()) send(player);
        source.sendSuccess(() -> Component.literal("脚步声距离配置已重载，并同步给在线兼容客户端。"), false);
        return 1;
    }

    private static void send(ServerPlayer player) {
        if (Cs2FairPlay.hasChannel(player, FootstepWire.Ranges.TYPE.id())) {
            PacketDistributor.sendToPlayer(player, current);
        }
    }

    private static Path path() {
        return CONFIG_PATH;
    }

    static FootstepWire.Ranges load(Path file) throws IOException {
        if (Files.notExists(file)) {
            var defaults = new JsonObject();
            for (var kind : FootstepWire.Kind.values()) defaults.addProperty(key(kind), kind.defaultDistance);
            Files.writeString(file, new GsonBuilder().setPrettyPrinting().create().toJson(defaults)
                    + System.lineSeparator(), StandardOpenOption.CREATE_NEW);
            return DEFAULTS;
        }

        JsonObject json = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        var distances = new EnumMap<FootstepWire.Kind, Integer>(FootstepWire.Kind.class);
        for (var kind : FootstepWire.Kind.values()) {
            String key = key(kind);
            if (!json.has(key)) continue;
            var value = json.get(key);
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
                throw new IllegalArgumentException(key + " must be a positive integer");
            }
            int distance = value.getAsBigDecimal().intValueExact();
            if (distance <= 0) throw new IllegalArgumentException(key + " must be a positive integer");
            distances.put(kind, distance);
        }
        return new FootstepWire.Ranges(distances);
    }

    private static String key(FootstepWire.Kind kind) {
        return kind.name().toLowerCase(Locale.ROOT);
    }
}
