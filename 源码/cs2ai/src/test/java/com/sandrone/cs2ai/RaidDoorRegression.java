package com.sandrone.cs2ai;

import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.tacz.guns.api.event.common.GunFireEvent;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockSetType;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.ICancellableEvent;
import net.neoforged.fml.LogicalSide;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;

/** Shared by the project's JavaExec check and the JUnit entry points. No server or world save needed. */
public final class RaidDoorRegression {
    private static final BlockPos POS = new BlockPos(-7, 64, -21);
    private static int checks;

    static void bootstrap() {
        // FeatureFlagLoader expects a mod list even in an otherwise vanilla registry bootstrap.
        if (LoadingModList.get() == null) LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    static BlockGetter grid(Map<BlockPos, BlockState> cells) {
        return new BlockGetter() {
            public int getHeight() { return 384; }
            public int getMinBuildHeight() { return -64; }
            public BlockEntity getBlockEntity(BlockPos pos) { return null; }
            public BlockState getBlockState(BlockPos pos) { return cells.getOrDefault(pos, Blocks.AIR.defaultBlockState()); }
            public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
        };
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
        checks++;
    }

    static void hinges(Direction facing, Direction right, Direction left) {
        for (var hinge : DoorHingeSide.values()) {
            var other = POS.relative(hinge == DoorHingeSide.LEFT ? right : left);
            var first = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, facing)
                    .setValue(DoorBlock.HINGE, hinge);
            var upper = first.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER);
            var second = Blocks.WAXED_WEATHERED_COPPER_DOOR.defaultBlockState().setValue(DoorBlock.FACING, facing)
                    .setValue(DoorBlock.HINGE, hinge == DoorHingeSide.LEFT ? DoorHingeSide.RIGHT : DoorHingeSide.LEFT);
            var world = grid(Map.of(POS, first, POS.above(), upper, other, second));
            check(other.equals(RaidDoors.findPartner(world, POS, first)), facing + "/" + hinge);
            check(POS.equals(RaidDoors.findPartner(world, other, second)), "reciprocal hinge " + facing);
            check(other.equals(RaidDoors.findPartner(world, POS.above(), upper)), "clicked upper " + facing);
            check(RaidDoors.lowerPos(POS.above(), upper).equals(POS), "normalize upper");
            check(RaidDoors.findPartner(grid(Map.of(POS, first)), POS, first) == null, "single door");
            for (var mismatch : List.of(second.setValue(DoorBlock.FACING, facing.getOpposite()),
                    second.setValue(DoorBlock.HINGE, hinge), second.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER),
                    Blocks.IRON_DOOR.defaultBlockState().setValue(DoorBlock.FACING, facing)
                            .setValue(DoorBlock.HINGE, second.getValue(DoorBlock.HINGE)))) {
                check(RaidDoors.findPartner(grid(Map.of(POS, first, other, mismatch)), POS, first) == null,
                        "false pair " + mismatch);
            }
        }
    }

    static void materials() {
        check(BlockSetType.COPPER.canOpenByHand() && !BlockSetType.IRON.canOpenByHand(), "vanilla materials");
        for (var block : List.of(Blocks.OAK_DOOR, Blocks.CRIMSON_DOOR, Blocks.COPPER_DOOR, Blocks.EXPOSED_COPPER_DOOR,
                Blocks.WEATHERED_COPPER_DOOR, Blocks.OXIDIZED_COPPER_DOOR, Blocks.WAXED_COPPER_DOOR,
                Blocks.WAXED_EXPOSED_COPPER_DOOR, Blocks.WAXED_WEATHERED_COPPER_DOOR, Blocks.WAXED_OXIDIZED_COPPER_DOOR)) {
            var state = block.defaultBlockState();
            check(RaidDoors.handOpenable(state) && DoorBlock.isWoodenDoor(state), block.toString());
            check(RaidDoors.lockedMessage(state) == null, "unlocked " + block);
        }
        var iron = Blocks.IRON_DOOR.defaultBlockState();
        check(!RaidDoors.handOpenable(iron) && !RaidDoors.handOpenable(Blocks.OAK_TRAPDOOR.defaultBlockState()), "excluded");
        check("§7该刷卡门已锁定（暂未开放）".equals(RaidDoors.lockedMessage(iron)), "locked branch message");
    }

    private static RaidRules rules() throws Exception {
        var path = Path.of("../../数据包/cs2_bomb_datapack/data/cs2/icebreaker/raid_v3.json");
        return new RaidRules(JsonParser.parseString(Files.readString(path)).getAsJsonObject(), 0);
    }

    static void timing(boolean initiallyOpen) throws Exception {
        var rules = rules();
        check(rules.stage == 1 && rules.points == 0 && rules.opened.isEmpty(), "no prerequisites");
        var member = new RaidLoop.Member(null);
        var state = Blocks.WAXED_COPPER_DOOR.defaultBlockState().setValue(DoorBlock.OPEN, initiallyOpen);
        int ticks = initiallyOpen ? 12 : 16;
        member.startDoor(rules, POS, state, 4);
        check(member.door.ticks() == ticks, "duration");
        check(member.door.label().equals(initiallyOpen ? "关闭舱门" : "开启舱门"), "action bar");
        for (int elapsed = 1; elapsed <= ticks; elapsed++) {
            member.startDoor(rules, POS, state, 4);
            var done = member.stepDoor(4, Vec3.atCenterOf(POS).add(5, 0, 0), state, rules.interactReach);
            if (elapsed < ticks) check(done == null && member.progress == elapsed, "repeated click at " + elapsed);
            else check(done != null && done.targetOpen() != initiallyOpen && done.pos().equals(POS), "complete");
        }
        check(member.door == null && member.progress == 0, "completed exactly once");
        member.startDoor(rules, POS, Blocks.IRON_DOOR.defaultBlockState(), 4);
        check(member.door == null, "no iron action");
    }

    static void interruption() throws Exception {
        var rules = rules();
        var member = new RaidLoop.Member(null);
        var state = Blocks.OAK_DOOR.defaultBlockState();
        var near = Vec3.atCenterOf(POS);
        Runnable start = () -> {
            member.startDoor(rules, POS, state, 2);
            member.stepDoor(2, near, state, rules.interactReach);
            check(member.progress == 1, "new action after cancellation");
        };
        for (var event : List.<ICancellableEvent>of(
                new GunFireEvent(null, ItemStack.EMPTY, LogicalSide.SERVER) {
                    @Override public void postEventToKubeJS(GunFireEvent ignored) {} // No KubeJS in the unit JVM.
                }, new AttackEntityEvent(null, null), new LivingIncomingDamageEvent(null, null))) {
            start.run();
            RaidLoop.interrupt(member, event);
            check(member.door == null && member.progress == 0 && !event.isCanceled(), "interrupt " + event.getClass());
        }
        start.run();
        member.stepDoor(3, near, state, rules.interactReach);
        check(member.door == null && member.progress == 0, "slot switch");
        start.run();
        member.stepDoor(2, near.add(5.01, 0, 0), state, rules.interactReach);
        check(member.door == null, "out of reach");
        start.run();
        member.stepDoor(2, near, state.setValue(DoorBlock.OPEN, true), rules.interactReach);
        check(member.door == null, "a bot already opened the door");
        start.run();
        member.stepDoor(2, near, Blocks.AIR.defaultBlockState(), rules.interactReach);
        check(member.door == null, "door removed mid-action");
        start.run();
        member.cancel();
        check(member.door == null && member.progress == 0, "command cancellation");
        start.run();
        member.bleed = 1;
        member.stepDoor(2, near, state, rules.interactReach);
        member.startDoor(rules, POS, state, 2);
        check(member.door == null && member.progress == 0, "downed");
    }

    private static Resource resource(String text) {
        return new Resource(null, () -> new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
    }

    static void manifests() {
        var v3 = ResourceLocation.parse("cs2:icebreaker/raid_v3.json");
        var v4 = ResourceLocation.parse("cs2:icebreaker/raid_v4.json");
        var files = new HashMap<ResourceLocation, Resource>();
        files.put(v4, resource("{\"version\":4}"));
        check(RaidWorld.manifest(ResourceProvider.fromMap(files)).get("version").getAsInt() == 4, "fallback");
        files.put(v3, resource("{\"version\":3}"));
        check(RaidWorld.manifest(ResourceProvider.fromMap(files)).get("version").getAsInt() == 3, "v3 priority");
        files.put(v3, resource("{"));
        try {
            RaidWorld.manifest(ResourceProvider.fromMap(files));
            throw new AssertionError("malformed v3 silently fell back");
        } catch (JsonParseException expected) {
            checks++;
        }
    }

    static void recovery() throws Exception {
        var range = new CompoundTag();
        range.putInt("minChunkX", -4);
        range.putInt("maxChunkX", 2);
        range.putInt("minChunkZ", -13);
        range.putInt("maxChunkZ", 11);
        var root = new CompoundTag();
        root.put("chunkTickets", range);
        var raid = new RaidWorld(root);
        var file = Files.createTempFile("cs2ai-raid-doors", ".dat");
        try {
            var writes = new AtomicInteger();
            Runnable persist = () -> {
                raid.setDirty();
                raid.save(file.toFile(), null);
                writes.incrementAndGet();
            };
            var cells = new HashMap<BlockPos, BlockState>();
            var grid = grid(cells);
            var first = Blocks.OAK_DOOR.defaultBlockState();
            var second = Blocks.WAXED_COPPER_DOOR.defaultBlockState().setValue(DoorBlock.HINGE, DoorHingeSide.RIGHT);
            cells.put(POS, first);
            cells.put(POS.east(), second);
            var partner = RaidDoors.findPartner(grid, POS, first);
            BiConsumer<BlockPos, Boolean> journal = (pos, initial) -> raid.recordDoor(pos, initial, persist);
            var changes = RaidDoors.prepare(grid, POS, partner, true, journal);
            check(changes.size() == 2 && writes.get() == 2, "both leaves durable before mutation");
            for (var leaf : changes) {
                var opened = leaf.state().setValue(DoorBlock.OPEN, true);
                cells.put(leaf.pos(), opened);
                cells.put(leaf.pos().above(), opened.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
            }
            check(RaidDoors.prepare(grid, POS, partner, true, journal).isEmpty(), "bot only opens");
            check(RaidDoors.prepare(grid, POS, partner, false, journal).size() == 2 && writes.get() == 2,
                    "player close preserves both initial snapshots");
            journal.accept(POS.west(), true);
            cells.put(POS.west(), first);
            journal.accept(POS.north(), false);
            cells.put(POS.north(), Blocks.STONE.defaultBlockState());

            // Read the actual compressed file as a fresh SavedData instance with no manifest or players.
            var data = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap()).getCompound("data");
            var doors = data.getList("doors", Tag.TAG_COMPOUND);
            check(doors.size() == 4 && !doors.getCompound(0).getBoolean("open")
                    && doors.getCompound(0).getLong("pos") == POS.asLong(), "first-write-wins NBT");
            var recovered = new RaidWorld(data);
            check(recovered.active() && range.equals(recovered.save(new CompoundTag(), null).get("chunkTickets")),
                    "recovery independent of current tickets");
            recovered.restoreDoors(grid::getBlockState, cells::put);
            for (var p : List.of(POS, POS.above(), POS.east(), POS.east().above())) {
                check(!cells.get(p).getValue(DoorBlock.OPEN), "restored " + p);
            }
            check(cells.get(POS.west()).getValue(DoorBlock.OPEN), "initially open door retained");
            check(cells.get(POS.north()).is(Blocks.STONE), "do not replace unrelated blocks");
            var after = Map.copyOf(cells);
            recovered.restoreDoors(grid::getBlockState, cells::put);
            check(cells.equals(after), "idempotent replay after another crash");
            recovered.finishReset(() -> check(recovered.active(), "flush before clear"), () -> {
                check(!recovered.active(), "checkpoint after clear");
                recovered.setDirty();
                recovered.save(file.toFile(), null);
            });
            var clean = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap()).getCompound("data");
            check(!new RaidWorld(clean).active() && clean.getList("doors", Tag.TAG_COMPOUND).isEmpty(), "durable clear");
        } finally {
            Files.deleteIfExists(file);
        }
    }

    static void failedCheckpoint() {
        var raid = new RaidWorld(new CompoundTag());
        Runnable fail = () -> { throw new IllegalStateException("simulated write failure"); };
        try {
            raid.recordDoor(POS, false, fail);
            throw new AssertionError("missing checkpoint failure");
        } catch (IllegalStateException expected) {
            check(!raid.active(), "failed write must not count as recorded");
        }
        raid.recordDoor(POS, false, () -> {});
        check(raid.active(), "retry records door");
        for (boolean flush : List.of(true, false)) {
            try {
                raid.finishReset(flush ? fail : () -> {}, flush ? () -> {} : fail);
                throw new AssertionError("missing reset failure");
            } catch (IllegalStateException expected) {
                check(raid.active(), "keep journal on failed reset");
            }
        }
    }

    public static void main(String[] args) throws Exception {
        bootstrap();
        hinges(Direction.NORTH, Direction.EAST, Direction.WEST);
        hinges(Direction.EAST, Direction.SOUTH, Direction.NORTH);
        hinges(Direction.SOUTH, Direction.WEST, Direction.EAST);
        hinges(Direction.WEST, Direction.NORTH, Direction.SOUTH);
        materials();
        timing(false);
        timing(true);
        interruption();
        manifests();
        recovery();
        failedCheckpoint();
        System.out.println("RaidDoorRegression: " + checks + " checks passed");
    }
}
