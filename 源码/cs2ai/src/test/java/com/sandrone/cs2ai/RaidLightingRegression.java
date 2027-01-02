package com.sandrone.cs2ai;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.HashSet;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

final class RaidLightingRegression {
    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    private static void near(float actual, float expected) {
        check(Math.abs(actual - expected) < .0001, actual + " vs " + expected);
    }

    private static void reject(Runnable test) {
        try {
            test.run();
            throw new AssertionError("accepted invalid light plan");
        } catch (IllegalArgumentException expected) { }
    }

    static void verify(RaidWorldPlan plan, JsonObject file, JsonObject events) {
        var ship = plan.ship();
        var lights = RaidLighting.parse(ship, file);
        lights.validate(plan.chunkTickets());
        check(lights.lamps.size() == 72 + 34 + 37 + 8 + 6 + 4, "dim and emergency counts");
        check(lights.lamps.stream().filter(l -> !l.beacon() && l.area() == RaidLighting.Area.DECK).count() == 34
                && lights.lamps.stream().filter(l -> !l.beacon() && l.area() == RaidLighting.Area.BEND).count() == 37,
                "leave the two U-turn overhead guides, cut redundant ceiling pairs");
        var candidates = new HashSet<BlockPos>();
        var circuits = new HashSet<Integer>();
        for (var row : events.getAsJsonArray("lamps")) {
            var p = RaidRules.pos(row.getAsJsonArray());
            check(RaidLighting.Area.ENGINE.contains(p) && candidates.add(p), "duplicate or outside engine");
        }
        check(candidates.size() == 260 && candidates.size() <= RaidLighting.LIMIT, "outage budget");
        for (var lamp : lights.lamps) {
            boolean off = lamp.area() == RaidLighting.Area.ENGINE && !lamp.beacon();
            check(candidates.remove(lamp.pos()) == off, "outage overlaps another circuit");
        }
        for (var p : candidates) circuits.add(RaidLighting.circuit(p.getZ()));
        check(candidates.size() == 188 && circuits.size() == 3, "three return circuits");
        check(RaidLighting.parse(null, file).lamps.isEmpty() && RaidLighting.parse(ship, null).lamps.isEmpty(),
                "custom map and legacy pack");
        var bad = file.deepCopy();
        var rows = bad.getAsJsonArray("deckDim");
        rows.add(rows.get(0));
        reject(() -> RaidLighting.parse(ship, bad));
        rows.set(rows.size() - 1, JsonParser.parseString("[0,68,-101]"));
        reject(() -> RaidLighting.parse(ship, bad));
        var delta = new BlockPos(1028, -19, -2912);
        var moved = RaidLighting.parse(new RaidShipDoors(delta, List.of(), List.of()), file);
        moved.validate(new RaidWorldPlan.ChunkTickets(62, 66, -191, -174));
        reject(() -> moved.validate(plan.chunkTickets()));
        for (int i = 0; i < lights.lamps.size(); ++i)
            check(lights.lamps.get(i).pos().offset(delta).equals(moved.lamps.get(i).pos()), "exactly one shift");

        var bulb = Blocks.WAXED_COPPER_BULB.defaultBlockState();
        check(!RaidLighting.source(bulb) && RaidLighting.source(bulb.setValue(BlockStateProperties.LIT, true))
                && RaidLighting.source(Blocks.OCHRE_FROGLIGHT.defaultBlockState())
                && RaidLighting.source(Blocks.SEA_LANTERN.defaultBlockState())
                && !RaidLighting.source(Blocks.BARREL.defaultBlockState()), "only lit ship fixtures");
        var installed = RaidLighting.replacement(true);
        var tag = new RaidLighting.Change(delta, bulb, installed).snapshot();
        check(RaidLighting.mayRestore(tag, installed) && !RaidLighting.mayRestore(tag, installed.cycle(BlockStateProperties.LIT))
                && !RaidLighting.mayRestore(tag, Blocks.STONE.defaultBlockState()), "guard foreign edits");
        var legacy = new CompoundTag();
        legacy.putBoolean("raidBlackout", true);
        check(RaidLighting.mayRestore(legacy, RaidLighting.replacement(false))
                && !RaidLighting.mayRestore(legacy, installed), "legacy recovery");
        scene(moved);
        System.out.println("Raid lighting: 260 blackout, 188 additional, 3 circuits, translation, recovery and scene OK");
    }

    public static void main(String[] args) {
        vision();
        System.out.println("RaidLightingRegression vision passed");
    }

    private static void vision() {
        for (int key : new int[]{49, 50, 51, 65, 66, 67, 68, 71, 72, 73, 76, 78, 80, 81, 83, 84, 256, 293})
            check(RaidVision.debugChord(key), "vanilla debug chord " + key);
        check(!RaidVision.debugChord(74) && !RaidVision.debugChord(87), "separate J and W bindings");
        var view = new RaidVision();
        view.permit(true);
        view.toggle(true);
        check(!view.playing() && !view.enabled(true), "spectator never inherits goggles");
        var owner = java.util.UUID.randomUUID();
        var camera = new RaidVisionWire.View(17, owner);
        var wire = io.netty.buffer.Unpooled.buffer();
        try {
            RaidVisionWire.View.CODEC.encode(wire, camera);
            RaidVisionWire.Switch.CODEC.encode(wire, new RaidVisionWire.Switch(true));
            view.observe(RaidVisionWire.View.CODEC.decode(wire), 50);
            check(RaidVisionWire.Switch.CODEC.decode(wire).on() && !wire.isReadable(), "switch and view codec");
        } finally {
            wire.release();
        }
        check(view.observed(true, 17, owner, 51) && !view.available(), "observer receives light only");
        check(!view.observed(false, 17, owner, 51), "free camera and third person");
        check(!view.observed(true, 18, owner, 51) && !view.observed(true, 17, java.util.UUID.randomUUID(), 51), "rebind");
        check(!view.observed(true, 17, owner, 150), "lost channel expires");
        view.observe(RaidVisionWire.View.OFF, 151);
        check(!view.observed(true, 17, owner, 151), "owner disabled");
        view.observe(camera, 152);
        view.playing(true);
        check(!view.observed(true, 17, owner, 153), "new match clears view");
        view.toggle(true);
        check(view.playing() && !view.enabled(true), "participant debug restriction does not grant goggles");
        view.permit(true);
        check(!view.enabled(true), "off on purchase");
        view.toggle(true);
        check(view.enabled(true) && !view.enabled(false), "only own view");
        view.perspective(false);
        check(!view.enabled(true), "camera changes reset goggles");
        view.toggle(true);
        view.permit(false);
        view.permit(true);
        check(view.playing() && !view.enabled(true), "revive starts off");
        view.toggle(true);
        view.playing(false);
        check(!view.playing() && !view.enabled(true), "leave restores debug and vision");
        view.playing(true);
        view.permit(true);
        check(!view.enabled(true), "reconnect and second round start off");
        var dark = RaidVision.lift(new org.joml.Vector3f(.05f));
        var lit = RaidVision.lift(new org.joml.Vector3f(.8f));
        check(dark.x > .05f && dark.y > dark.x && dark.y < .30f && lit.x == .8f && lit.y == .8f, "lift shadows only");
        near(RaidVision.shade(.35f, false), .35f);
        near(RaidVision.shade(-.08f, true), -.08f);
        check(RaidVision.shade(.35f, true) > RaidVision.shade(.15f, true) && RaidVision.shade(.15f, true) > 0,
                "blackout still has contrast");
    }

    private static void scene(RaidLighting lights) {
        vision();
        var p = lights.offset.offset(5, 68, -20);
        var deck = lights.offset.offset(0, 76, -98);
        var bend = lights.offset.offset(0, 68, -98);
        var scene = new RaidScene();
        var normal = new RaidSceneWire.State(true, true, false, false);
        var cut = new RaidSceneWire.State(true, true, true, false);
        var pause = new RaidSceneWire.State(true, true, true, true);
        var viewer = new RaidSceneWire.State(false, true, true, false);
        scene.receive(RaidSceneWire.describe(lights, normal, cut, 0), p);
        near(scene.shade(p, false, 0), .35f);
        int starts = 0;
        boolean last = false;
        for (int i = 0; i < 60; ++i) {
            if (scene.flicker(false) && !last) starts++;
            last = scene.flicker(false);
            check(!scene.flicker(true), "reduced flashes");
            scene.step(p);
        }
        check(starts == 2, "two fault pulses");
        near(scene.shade(p, false, 0), .35f);
        for (int i = 0; i < 70; ++i) scene.step(deck);
        near(scene.shade(deck, false, 0), 0);
        near(scene.shade(p, false, 0), .25f);
        scene.receive(RaidSceneWire.describe(lights, cut, pause, 130), p);
        for (int i = 0; i < 100; ++i) scene.step(p);
        near(scene.shade(p, false, 0), .25f);
        scene.receive(RaidSceneWire.describe(lights, pause, cut, 130), p);
        for (int i = 0; i < 70; ++i) scene.step(p);
        near(scene.shade(p, false, 0), .15f);
        near(scene.shade(null, false, 0), 0);
        scene.receive(RaidSceneWire.describe(lights, cut, normal, -1), p);
        near(scene.shade(p, false, 0), -.08f);
        near(scene.shade(p, true, 0), 0);
        for (int i = 0; i < 10; ++i) scene.step(p);
        near(scene.shade(p, false, 0), 0);
        scene.receive(RaidSceneWire.describe(lights, null, cut, 4), p);
        check(!scene.flicker(false), "reconnect must not replay the pulse");
        scene.receive(RaidSceneWire.describe(lights, null, cut, 1600), p);
        near(scene.shade(p, false, 0), .15f);
        scene.receive(RaidSceneWire.describe(lights, cut, viewer, 1601), p);
        near(scene.shade(p, false, 0), 0);
        check(scene.snow && scene.inside(RaidLighting.Area.DECK, deck) && !scene.inside(RaidLighting.Area.DECK, bend)
                && scene.inside(RaidLighting.Area.BEND, bend), "spectator weather, distinct floors");
        near(RaidScene.gust(60), 1);
        near(RaidScene.gust(180), 0);
    }
}
