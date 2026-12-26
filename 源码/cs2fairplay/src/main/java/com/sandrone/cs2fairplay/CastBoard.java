package com.sandrone.cs2fairplay;

import io.netty.buffer.ByteBuf;
import java.util.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/** Server owns the audience and roster. No inventory NBT or client requests on this channel. */
final class CastBoard {
    static final List<String> UTIL = List.of("he","he_fast","he_impact","flash","smoke","fire","surgery_kit","golden_star");
    static final int DEAD = 1, KIT = 2, BOMB = 4;
    record Row(int entity, String name, int side, int flags, int hp, int max, int armor, String weapon, int items) {}
    record Frame(int phase, int bomb, int target, List<Row> rows) implements CustomPacketPayload {
        static final Type<Frame> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Cs2FairPlay.MOD_ID, "cast_board_v1"));
        static final StreamCodec<ByteBuf, Frame> CODEC = StreamCodec.of((buf, f) -> {
            var b = new FriendlyByteBuf(buf);
            b.writeByte(f.phase); b.writeByte(f.bomb); b.writeVarInt(f.target);
            b.writeVarInt(f.rows.size());
            for (var r : f.rows) {
                b.writeVarInt(r.entity); b.writeUtf(r.name, 64);
                b.writeByte(r.side); b.writeByte(r.flags);
                b.writeVarInt(r.hp); b.writeVarInt(r.max); b.writeVarInt(r.armor);
                b.writeUtf(r.weapon, 128); b.writeInt(r.items);
            }
        }, buf -> {
            var b = new FriendlyByteBuf(buf);
            int phase = b.readByte(), bomb = b.readByte(), target = b.readVarInt(), count = b.readVarInt();
            if (count < 0 || count > 128) throw new IllegalArgumentException("Invalid roster");
            var rows = new ArrayList<Row>(count);
            for (int i = 0; i < count; i++) rows.add(new Row(b.readVarInt(), b.readUtf(64),
                    b.readByte(), b.readByte(), b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readUtf(128), b.readInt()));
            return new Frame(phase, bomb, target, List.copyOf(rows));
        });
        public Type<Frame> type() { return TYPE; }

        boolean urgent(Frame old) {
            if (old == null || phase != old.phase || bomb != old.bomb || target != old.target
                    || rows.size() != old.rows.size()) return true;
            for (int i = 0; i < rows.size(); i++) {
                Row a = rows.get(i), b = old.rows.get(i);
                if (a.entity != b.entity || a.side != b.side || a.flags != b.flags) return true;
            }
            return false;
        }
    }
    static final Frame CLEAR = new Frame(0, 0, 0, List.of());
    static final int REFRESH_INTERVAL = 5;
    private static final Map<ServerPlayer, Frame> sent = new IdentityHashMap<>();
    private static List<Row> cachedRoster = List.of();
    private static int cachedTick = Integer.MIN_VALUE;
    private static int cachedPhase = -1;
    private static int cachedBomb = -1;
    private static boolean dirty = true;

    static void markDirty() {
        dirty = true;
    }

    static boolean shouldRebuild(boolean dirtyFlag, int lastTick, int nowTick,
                                 int lastPhase, int phase, int lastBomb, int bomb) {
        return dirtyFlag || lastPhase != phase || lastBomb != bomb
                || nowTick < lastTick || nowTick - lastTick >= REFRESH_INTERVAL
                || (nowTick != lastTick && nowTick % REFRESH_INTERVAL == 0);
    }

    static void register(PayloadRegistrar protocol) {
        protocol.playToClient(Frame.TYPE, Frame.CODEC, (frame, ctx) -> CastBoardClient.accept(frame));
    }

    private static int score(ServerPlayer p, String key) {
        return MatchFairPlay.score(p.server, p, key);
    }

    private static Row member(ServerPlayer p, int phase, int bomb) {
        boolean dm = phase == 8;
        if (dm ? !Deathmatch.hasParticipant(p) : !MatchFairPlay.participant(p)) return null;
        int side = dm ? Deathmatch.boardSide(p) : p.getTeam().getName().equals("cs2_t") ? 1 : 2;
        boolean up = p.isAlive() && !p.isSpectator() && (dm ? Deathmatch.canFight(p)
                : phase < 2 || phase > 5 || score(p, "cs2_alive") == 1);
        int flags = up ? 0 : DEAD;
        boolean canCarry = up && !dm && side == 1 && bomb != 3;
        if (canCarry && score(p, "cs2_carrier") == 1) flags |= BOMB;
        if (up && side == 2 && !dm && score(p, "cs2_kit") == 1) flags |= KIT;
        int items = 0;
        var inv = p.getInventory();
        for (int i = 0; up && i < inv.getContainerSize(); i++) {
            var stack = inv.getItem(i);
            var custom = stack.get(DataComponents.CUSTOM_DATA);
            if (custom == null) continue;
            var tag = custom.copyTag();
            if (canCarry && stack.is(Items.NAUTILUS_SHELL) && tag.getBoolean("cs2_bomb")) flags |= BOMB;
            if (!tag.contains("cs2_util")) continue;
            int index = UTIL.indexOf(tag.getString("cs2_util"));
            if (index >= 0) items = add(items, index, stack.getCount());
        }
        var hand = p.getMainHandItem();
        String weapon = "";
        if (up && !hand.isEmpty()) {
            var model = hand.get(DataComponents.CUSTOM_MODEL_DATA);
            var data = hand.get(DataComponents.CUSTOM_DATA);
            if (hand.is(Items.IRON_INGOT) && model != null && model.value() == 725001) weapon = "电击枪";
            else if (data != null && data.contains("GunId")) weapon = data.copyTag().getString("GunId");
            else weapon = hand.getHoverName().getString();
            if (weapon.length() > 128) weapon = weapon.substring(0, 128);
        }
        return new Row(p.getId(), p.getGameProfile().getName(), side, flags,
                up ? (int)Math.ceil(p.getHealth()) : 0, Math.max(1, (int)Math.ceil(p.getMaxHealth())),
                up ? p.getArmorValue() : 0, weapon, items);
    }

    static int add(int packed, int slot, int count) {
        int shift = slot * 4;
        return packed + (Math.min(count, 15 - ((packed >>> shift) & 15)) << shift);
    }

    static void tick(MinecraftServer server) {
        var players = server.getPlayerList().getPlayers();
        sent.keySet().removeIf(p -> server.getPlayerList().getPlayer(p.getUUID()) != p);
        int phase = MatchFairPlay.state(server, "#state", "cs2_state");
        boolean active = phase == 8 ? Deathmatch.inProgress(server) : phase >= 1 && phase <= 6;
        if (!active && sent.isEmpty()) return;
        int bomb = active && phase != 8 ? MatchFairPlay.state(server, "#bomb", "cs2_bomb_state") : 0;
        int now = server.getTickCount();
        List<Row> roster = null;
        for (var viewer : players) {
            boolean allowed = active && MatchFairPlay.boardCaster(viewer) && Cs2FairPlay.ready(viewer);
            if (!allowed && !sent.containsKey(viewer)) continue;
            boolean channel = Cs2FairPlay.hasChannel(viewer, Frame.TYPE.id());
            if (!allowed || !channel) {
                if (sent.remove(viewer) != null && channel) PacketDistributor.sendToPlayer(viewer, CLEAR);
                continue;
            }
            if (roster == null) {
                if (shouldRebuild(dirty, cachedTick, now, cachedPhase, phase, cachedBomb, bomb)) {
                    cachedRoster = players.stream().map(p -> member(p, phase, bomb))
                            .filter(Objects::nonNull).limit(128).toList();
                    cachedTick = now;
                    cachedPhase = phase;
                    cachedBomb = bomb;
                    dirty = false;
                }
                roster = cachedRoster;
            }
            int target = viewer.getCamera() == viewer ? 0 : viewer.getCamera().getId();
            Frame next = new Frame(phase, bomb, target, roster), old = sent.get(viewer);
            if (next.urgent(old) || now % REFRESH_INTERVAL == 0 && !next.equals(old)) {
                PacketDistributor.sendToPlayer(viewer, next);
                sent.put(viewer, next);
            }
        }
    }

    static void forget(ServerPlayer viewer) { sent.remove(viewer); }

    static void stop() {
        sent.clear();
        cachedRoster = List.of();
        cachedTick = Integer.MIN_VALUE;
        cachedPhase = -1;
        cachedBomb = -1;
        dirty = true;
    }
}
