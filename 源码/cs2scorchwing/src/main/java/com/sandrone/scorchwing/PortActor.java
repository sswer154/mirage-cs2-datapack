package com.sandrone.scorchwing;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.server.level.ServerEntity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.Level;

/**
 * Transient actors use a vanilla attribute supplier. Their concrete class is created by
 * the optional spawn payload on both sides, so metadata and part IDs stay in lockstep.
 * No custom key is added to the login-time entity type registry.
 */
abstract class PortActor extends PathfinderMob {
    private final String model;
    private final EntityDimensions size;

    PortActor(Level level, String model, float width, float height) {
        super(EntityType.IRON_GOLEM, level);
        this.model = model;
        this.size = EntityDimensions.scalable(width, height);
        getAttribute(Attributes.STEP_HEIGHT).setBaseValue(0.6);
        refreshDimensions();
    }

    @Override protected EntityDimensions getDefaultDimensions(Pose pose) {
        // LivingEntity can call this during its own construction.
        return size == null ? super.getDefaultDimensions(pose) : size;
    }

    @Override protected Component getTypeName() {
        return Component.translatable("entity.cs2scorchwing." + model);
    }

    @Override public boolean broadcastToPlayer(ServerPlayer player) {
        // The tracking check also scopes all subsequent vanilla metadata and removal packets.
        return ShopWire.supported(player) && super.broadcastToPlayer(player);
    }

    @Override public void push(Entity other) {
        if (!(other instanceof ServerPlayer p) || ShopWire.supported(p)) super.push(other);
    }

    @Override protected void doPush(Entity other) {
        if (!(other instanceof ServerPlayer p) || ShopWire.supported(p)) super.doPush(other);
    }

    @Override public Packet<ClientGamePacketListener> getAddEntityPacket(ServerEntity tracker) {
        return PortVisuals.spawn(this, tracker, model);
    }

    @Override public void tick() {
        super.tick();
        // Keep the original one-tick tracking cadence, including high-speed flybys.
        if (!level().isClientSide) hasImpulse = true;
    }

    @Override public boolean shouldBeSaved() { return false; }
    @Override public boolean saveAsPassenger(CompoundTag tag) { return false; }
    @Override protected void dropAllDeathLoot(ServerLevel level, DamageSource source) {}
    @Override public boolean shouldDropExperience() { return false; }
}
