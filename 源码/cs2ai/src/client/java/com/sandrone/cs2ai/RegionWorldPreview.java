package com.sandrone.cs2ai;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

final class RegionWorldPreview {
    private String dimension = "";
    private ListTag boxes = new ListTag();
    private ListTag segments = new ListTag();
    private long until;

    void show(CompoundTag preview) {
        dimension = preview.getString("preview_dimension");
        boxes = preview.getList("boxes", Tag.TAG_COMPOUND);
        segments = preview.getList("segments", Tag.TAG_COMPOUND);
        var level = Minecraft.getInstance().level;
        until = level == null ? 0 : level.getGameTime() + 600;
    }

    void clear() {
        boxes.clear();
        segments.clear();
        until = 0;
    }

    void render(RenderLevelStageEvent event) {
        if (boxes.isEmpty() || event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        var client = Minecraft.getInstance();
        var level = client.level;
        if (level == null || level.getGameTime() >= until || !dimension.equals(level.dimension().location().toString())) {
            clear();
            return;
        }
        var camera = event.getCamera().getPosition();
        var buffers = client.renderBuffers().bufferSource();
        var lines = buffers.getBuffer(RenderType.lines());
        var poses = event.getPoseStack();
        poses.pushPose();
        poses.translate(-camera.x, -camera.y, -camera.z);
        for (var value : boxes) {
            var row = (CompoundTag) value;
            var box = new AABB(row.getDouble("x"), row.getDouble("y"), row.getDouble("z"),
                    row.getDouble("endX"), row.getDouble("endY"), row.getDouble("endZ"));
            int role = row.getInt("role");
            LevelRenderer.renderLineBox(poses, lines, box, role == 3 || role == 4 ? 1f : .24f,
                    role == 1 ? .48f : .88f, role == 0 ? .67f : .92f, .9f);
        }
        var pose = poses.last();
        for (var value : segments) {
            var segment = (CompoundTag) value;
            var start = new net.minecraft.world.phys.Vec3(segment.getDouble("x"), segment.getDouble("y"), segment.getDouble("z"));
            var end = new net.minecraft.world.phys.Vec3(segment.getDouble("endX"), segment.getDouble("endY"), segment.getDouble("endZ"));
            var direction = end.subtract(start).normalize();
            float red = segment.getBoolean("spawn") ? 1f : .24f;
            for (var point : new net.minecraft.world.phys.Vec3[]{start, end}) {
                lines.addVertex(pose, (float) point.x, (float) point.y, (float) point.z)
                        .setColor(red, .86f, .45f, .9f)
                        .setNormal(pose, (float) direction.x, (float) direction.y, (float) direction.z);
            }
        }
        buffers.endBatch(RenderType.lines());
        poses.popPose();
    }
}
