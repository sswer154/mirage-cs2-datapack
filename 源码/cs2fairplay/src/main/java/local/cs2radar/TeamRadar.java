package local.cs2radar;

import io.netty.buffer.ByteBuf;
import java.util.List;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

public final class TeamRadar {
    // Keeps the legacy channel namespace so built-in radar stays wire-compatible.
    static final String ID = "nearbyradar";

    public static void register(IEventBus bus) {
        bus.addListener(TeamRadar::registerPackets);
        NeoForge.EVENT_BUS.register(MatchRadar.class);
        if (FMLEnvironment.dist == Dist.CLIENT) RadarHud.register(bus);
    }

    /** Local input must not change the preference in a lobby or another dimension. */
    public static boolean active(String dimension) {
        return FMLEnvironment.dist == Dist.CLIENT && RadarHud.active(dimension);
    }

    private static void registerPackets(RegisterPayloadHandlersEvent event) {
        event.registrar("cs2-2").optional().playToClient(Frame.TYPE, Frame.CODEC,
                (frame, context) -> RadarHud.receive(frame));
    }

    /** Teammate blip with facing yaw, stable CS2 slot color index, and T-side C4 carrier flag. */
    record Ally(double x, double y, double z, float yaw, int color, boolean hasBomb) {
        static final StreamCodec<ByteBuf, Ally> CODEC = StreamCodec.composite(
                ByteBufCodecs.DOUBLE, Ally::x,
                ByteBufCodecs.DOUBLE, Ally::y,
                ByteBufCodecs.DOUBLE, Ally::z,
                ByteBufCodecs.FLOAT, Ally::yaw,
                ByteBufCodecs.VAR_INT, Ally::color,
                ByteBufCodecs.BOOL, Ally::hasBomb,
                Ally::new);
    }

    /** Shared enemy blip: live spotted red dot or fading last-known '?' mark after losing LOS. */
    record Enemy(double x, double y, double z, boolean live, float fade) {
        static final StreamCodec<ByteBuf, Enemy> CODEC = StreamCodec.composite(
                ByteBufCodecs.DOUBLE, Enemy::x,
                ByteBufCodecs.DOUBLE, Enemy::y,
                ByteBufCodecs.DOUBLE, Enemy::z,
                ByteBufCodecs.BOOL, Enemy::live,
                ByteBufCodecs.FLOAT, Enemy::fade,
                Enemy::new);
    }

    /** World C4 marker: state 0=none, 1=dropped on ground, 2=planted (pulsing). */
    record Bomb(int state, double x, double y, double z) {
        static final Bomb NONE = new Bomb(0, 0, 0, 0);
        static final StreamCodec<ByteBuf, Bomb> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Bomb::state,
                ByteBufCodecs.DOUBLE, Bomb::x,
                ByteBufCodecs.DOUBLE, Bomb::y,
                ByteBufCodecs.DOUBLE, Bomb::z,
                Bomb::new);
    }

    /** Bomb site letter anchor (A / B). */
    record Site(String label, double x, double z) {
        static final StreamCodec<ByteBuf, Site> CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, Site::label,
                ByteBufCodecs.DOUBLE, Site::x,
                ByteBufCodecs.DOUBLE, Site::z,
                Site::new);
    }

    /** Short-lived teammate death cross marker. */
    record DeathMark(double x, double z, float fade) {
        static final StreamCodec<ByteBuf, DeathMark> CODEC = StreamCodec.composite(
                ByteBufCodecs.DOUBLE, DeathMark::x,
                ByteBufCodecs.DOUBLE, DeathMark::z,
                ByteBufCodecs.FLOAT, DeathMark::fade,
                DeathMark::new);
    }

    record Frame(boolean active, String dimension, List<Ally> allies, List<Enemy> enemies,
                 Bomb bomb, List<Site> sites, List<DeathMark> deaths) implements CustomPacketPayload {
        static final Frame OFF = new Frame(false, "", List.of(), List.of(), Bomb.NONE, List.of(), List.of());
        static final Type<Frame> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ID, "team_radar"));
        static final StreamCodec<ByteBuf, Frame> CODEC = new StreamCodec<>() {
            @Override
            public Frame decode(ByteBuf buf) {
                boolean active = ByteBufCodecs.BOOL.decode(buf);
                String dim = ByteBufCodecs.STRING_UTF8.decode(buf);
                List<Ally> allies = Ally.CODEC.apply(ByteBufCodecs.list()).decode(buf);
                List<Enemy> enemies = Enemy.CODEC.apply(ByteBufCodecs.list()).decode(buf);
                Bomb bomb = Bomb.CODEC.decode(buf);
                List<Site> sites = Site.CODEC.apply(ByteBufCodecs.list()).decode(buf);
                List<DeathMark> deaths = DeathMark.CODEC.apply(ByteBufCodecs.list()).decode(buf);
                return new Frame(active, dim, allies, enemies, bomb, sites, deaths);
            }

            @Override
            public void encode(ByteBuf buf, Frame f) {
                ByteBufCodecs.BOOL.encode(buf, f.active());
                ByteBufCodecs.STRING_UTF8.encode(buf, f.dimension());
                Ally.CODEC.apply(ByteBufCodecs.list()).encode(buf, f.allies());
                Enemy.CODEC.apply(ByteBufCodecs.list()).encode(buf, f.enemies());
                Bomb.CODEC.encode(buf, f.bomb());
                Site.CODEC.apply(ByteBufCodecs.list()).encode(buf, f.sites());
                DeathMark.CODEC.apply(ByteBufCodecs.list()).encode(buf, f.deaths());
            }
        };

        @Override
        public Type<Frame> type() {
            return TYPE;
        }
    }
}
