package com.sandrone.cs2fairplay;

import io.netty.buffer.ByteBuf;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/** A single challenge's read-only team feed. No client-to-server gameplay data. */
final class ChallengeHud {
    private static final int MAX_MEMBERS = 4;
    private static final int HEARTBEAT = 10;
    private final Set<UUID> audience = new HashSet<>();
    private Frame last;
    private int sentAt;

    enum Status { ACTIVE, DOWN, SPECTATOR, OFFLINE }

    record Member(String name, float health, float maxHealth, float shield, Status status,
                  int downTicks, boolean rescuing, boolean ready, int builds) {
        // Bit 7 was unused. Keep the v1 packet layout and four build bits intact.
        private static final int RESCUE_LOCK = 0x80;

        Member {
            if (name.length() > 32) name = name.substring(0, 32);
            maxHealth = Float.isFinite(maxHealth) ? Math.clamp(maxHealth, 0f, 1024f) : 0;
            health = Float.isFinite(health) ? Math.clamp(health, 0f, maxHealth) : 0;
            shield = Float.isFinite(shield) ? Math.clamp(shield, 0f, 1024f) : 0;
            downTicks = status == Status.DOWN ? Math.clamp(downTicks, 0, 600) : 0;
            rescuing &= status == Status.DOWN;
            ready &= status == Status.ACTIVE;
            builds &= 15;
        }

        int flags() {
            return status.ordinal() | (ready ? 4 : 0) | (builds << 3) | (rescuing ? RESCUE_LOCK : 0);
        }

        String downLabel(int elapsed) {
            return rescuing ? "救援中 · 已锁定 " + seconds(downTicks, 0) + "s"
                    : "倒地 " + seconds(downTicks, elapsed) + "s";
        }

        private static final StreamCodec<ByteBuf, String> NAME = ByteBufCodecs.stringUtf8(32);

        private void write(ByteBuf out) {
            NAME.encode(out, name);
            out.writeByte(flags()).writeFloat(health).writeFloat(maxHealth).writeFloat(shield);
            if (status == Status.DOWN) ByteBufCodecs.VAR_INT.encode(out, downTicks);
        }

        private static Member read(ByteBuf in) {
            String name = NAME.decode(in);
            int flags = in.readUnsignedByte();
            Status status = Status.values()[flags & 3];
            float hp = in.readFloat(), max = in.readFloat(), shield = in.readFloat();
            int ticks = status == Status.DOWN ? ByteBufCodecs.VAR_INT.decode(in) : 0;
            return new Member(name, hp, max, shield, status, ticks, (flags & RESCUE_LOCK) != 0,
                    (flags & 4) != 0, (flags >>> 3) & 15);
        }
    }

    record Frame(String mode, int wave, int totalWaves, int enemies, int restTicks, List<Member> cards)
            implements CustomPacketPayload {
        static final Type<Frame> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
                Cs2FairPlay.MOD_ID, "challenge_team_v1"));
        static final Frame CLEAR = new Frame("", 0, 0, 0, -1, List.of());
        static final Frame TOGGLE = new Frame("toggle", 0, 0, 0, -1, List.of());
        private static final StreamCodec<ByteBuf, String> MODE = ByteBufCodecs.stringUtf8(16);
        static final StreamCodec<ByteBuf, Frame> CODEC = StreamCodec.of(Frame::encode, Frame::decode);

        Frame(String mode, int wave, int enemies, int restTicks, List<Member> cards) {
            this(mode, wave, 0, enemies, restTicks, cards);
        }

        Frame {
            if (cards.size() > MAX_MEMBERS) throw new IllegalArgumentException("challenge roster too large");
            cards = List.copyOf(cards);
            wave = Math.max(0, wave);
            totalWaves = Math.max(0, totalWaves);
            enemies = Math.max(0, enemies);
            restTicks = Math.clamp(restTicks, -1, 72000);
        }

        @Override
        public Type<Frame> type() { return TYPE; }

        // A zero-length team clears the display. 0xff toggles the local display preference.
        private static void encode(ByteBuf out, Frame frame) {
            out.writeByte(frame == TOGGLE ? 255 : frame.cards.size());
            if (frame.cards.isEmpty()) return;
            MODE.encode(out, frame.mode);
            ByteBufCodecs.VAR_INT.encode(out, frame.wave);
            ByteBufCodecs.VAR_INT.encode(out, frame.totalWaves);
            ByteBufCodecs.VAR_INT.encode(out, frame.enemies);
            ByteBufCodecs.VAR_INT.encode(out, frame.restTicks + 1);
            for (var card : frame.cards) card.write(out);
        }

        private static Frame decode(ByteBuf in) {
            int size = in.readUnsignedByte();
            if (size == 0) return CLEAR;
            if (size == 255) return TOGGLE;
            if (size > MAX_MEMBERS) throw new IllegalArgumentException("challenge roster too large");
            String mode = MODE.decode(in);
            int wave = ByteBufCodecs.VAR_INT.decode(in);
            int totalWaves = ByteBufCodecs.VAR_INT.decode(in);
            int enemies = ByteBufCodecs.VAR_INT.decode(in);
            int remaining = ByteBufCodecs.VAR_INT.decode(in) - 1;
            var cards = new ArrayList<Member>(size);
            for (int i = 0; i < size; i++) cards.add(Member.read(in));
            return new Frame(mode, wave, totalWaves, enemies, remaining, cards);
        }

        String readiness() {
            int ready = 0, eligible = 0;
            for (Member m : cards) {
                if (m.status != Status.ACTIVE) continue;
                eligible++;
                if (m.ready) ready++;
            }
            return ready + "/" + eligible;
        }

        ChallengeDifficulty difficulty() {
            return ChallengeDifficulty.fromHudMode(mode);
        }

        String baseMode() {
            return ChallengeDifficulty.stripHudSuffix(mode);
        }

        String modeLabel() {
            String base = switch (baseMode()) {
                case "SURVIVAL" -> "生存";
                case "CAMPAIGN", "EVACUATION", "RELAY" -> "战役";
                case "ENDLESS" -> "无尽";
                case "WEEKLY" -> "每周";
                default -> "挑战";
            };
            return switch (difficulty()) {
                case HARD -> base + "·困";
                case HELL -> base + "·狱";
                case NORMAL -> base;
            };
        }

        String waveLabel() {
            return totalWaves > 0 ? wave + "/" + totalWaves + "波" : wave + "波";
        }

        int remainingWaves() {
            if (totalWaves <= 0) return -1;
            return Math.max(0, totalWaves - wave + (restTicks >= 0 ? 1 : 0));
        }

        String waveDetail() {
            if (totalWaves <= 0) return (restTicks >= 0 ? "准备第 " : "第 ") + wave + " 波";
            int rem = remainingWaves();
            return (restTicks >= 0 ? "准备第 " : "第 ") + wave + "/" + totalWaves + " 波 · 余 " + rem + " 波";
        }

        String progress(int elapsed) {
            if (restTicks >= 0) return "休整 " + seconds(restTicks, elapsed) + "s   准备 " + readiness();
            return switch (baseMode()) {
                case "EVACUATION" -> "撤离集合";
                case "RELAY" -> "终端同步";
                default -> "剩余 " + enemies;
            };
        }
    }

    static int seconds(int ticks, int elapsed) {
        return Math.max(0, ticks - elapsed + 19) / 20;
    }

    static String amount(float value) {
        int tenths = Math.round(value * 10);
        if (tenths == 0 && value > 0) return "<0.1";
        return tenths % 10 == 0 ? Integer.toString(tenths / 10) : tenths / 10 + "." + tenths % 10;
    }

    // HP, shields and enemy counts use the heartbeat. Immediately send a roster, phase,
    // countdown deadline, downed, readiness or build change without flooding every timer tick.
    boolean changed(int now, Frame next) {
        int age = now - sentAt;
        boolean send = last == null || age < 0 || age >= HEARTBEAT || last.wave != next.wave
                || last.totalWaves != next.totalWaves
                || !last.mode.equals(next.mode) || last.cards.size() != next.cards.size()
                || (last.restTicks < 0) != (next.restTicks < 0)
                || next.restTicks >= 0 && last.restTicks - age != next.restTicks;
        for (int i = 0; !send && i < next.cards.size(); i++) {
            var before = last.cards.get(i);
            var after = next.cards.get(i);
            send = !before.name.equals(after.name) || before.flags() != after.flags();
        }
        if (!send) return false;
        last = next;
        sentAt = now;
        return true;
    }

    void update(MinecraftServer server, List<ServerPlayer> recipients, int now, String mode, int wave, int totalWaves,
                int enemies, int restTicks, List<Member> cards) {
        var frame = new Frame(mode, wave, totalWaves, enemies, restTicks, cards);
        boolean broadcast = changed(now, frame);
        var currentIds = new HashSet<UUID>(recipients.size());
        for (var player : recipients) {
            UUID id = player.getUUID();
            currentIds.add(id);
            boolean joined = audience.add(id);
            if (broadcast || joined) send(player, frame);
        }
        if (server != null) {
            var it = audience.iterator();
            while (it.hasNext()) {
                UUID id = it.next();
                if (!currentIds.contains(id)) {
                    it.remove();
                    var departed = server.getPlayerList().getPlayer(id);
                    if (departed != null) clear(departed);
                }
            }
        } else {
            audience.retainAll(currentIds);
        }
    }

    void reset(MinecraftServer server, List<ServerPlayer> online) {
        var toClear = new HashSet<UUID>(audience);
        audience.clear();
        last = null;
        for (var player : online) {
            toClear.remove(player.getUUID());
            clear(player);
        }
        if (server != null) {
            for (UUID id : toClear) {
                var viewer = server.getPlayerList().getPlayer(id);
                if (viewer != null) clear(viewer);
            }
        }
    }

    void reset(List<ServerPlayer> online) {
        reset(null, online);
    }

    static void clear(ServerPlayer player) { send(player, Frame.CLEAR); }

    static int toggle(ServerPlayer player) {
        if (send(player, Frame.TOGGLE)) return 1;
        player.sendSystemMessage(Component.literal("请使用配套版本的 Fair Play 客户端查看队伍面板。"));
        return 0;
    }

    private static boolean send(ServerPlayer player, Frame frame) {
        if (player.connection == null || player.connection.getConnection() == null
                || player.connection.getConnection().channel() == null
                || !Cs2FairPlay.hasChannel(player, Frame.TYPE.id())) return false;
        PacketDistributor.sendToPlayer(player, frame);
        return true;
    }

    static void register(PayloadRegistrar registrar) {
        registrar.playToClient(Frame.TYPE, Frame.CODEC, (frame, context) -> ChallengeHudClient.accept(frame));
    }

    // Keep the reticle clear at vanilla's minimum GUI width. Drop below the centered
    // boss strip when the panel cannot fit in its left margin.
    record Layout(int left, int top, int width, float scale) {
        static final int HEADER = 18, CARD = 33;

        static Layout fit(int width, int height, int members) {
            int panel = Math.clamp(width / 2 - 20, 144, 164);
            int top = panel + 6 <= width / 2 - 96 ? 6 : 34;
            float spaceX = Math.max(1, Math.min(width / 2 - 18, width * .36f));
            float spaceY = Math.max(1, height - top - 48);
            float scale = Math.min(1, Math.min(spaceX / panel, spaceY / (HEADER + members * CARD)));
            return new Layout(6, top, panel, scale);
        }
    }

    /** Client-local lifetime, independent of common state in an integrated server. */
    static final class View {
        private Frame current;
        private boolean hidden;
        private int age;

        void accept(Frame next) {
            if (next == Frame.TOGGLE) {
                hidden = !hidden;
                return;
            }
            current = next.cards.isEmpty() ? null : next;
            age = 0;
        }

        void tick() {
            if (current != null && ++age >= 80) current = null;
        }

        // Toggling the panel is purely cosmetic; only a fresh, active roster grants input.
        boolean canCast(String playerName) {
            return current != null && current.restTicks() < 0 && current.cards().stream()
                    .anyMatch(card -> card.status() == Status.ACTIVE && card.name().equals(playerName));
        }

        Frame visible() { return hidden ? null : current; }
        boolean hidden() { return hidden; }
        int age() { return age; }
    }
}
