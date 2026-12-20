package com.sandrone.scorchwing;

import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class PortTypes {
    public static final Map<String, DeferredHolder<EntityType<?>, EntityType<PortMob>>> TYPES = new LinkedHashMap<>();

    static void register(DeferredRegister<EntityType<?>> registry) {
        for (PortKind k:PortKind.values()) {
            boolean hound=k==PortKind.HUNTER;
            TYPES.put(k.id,registry.register(k.id,()->EntityType.Builder
                    .<PortMob>of((type,level)->new PortMob(type,level,k),MobCategory.MISC)
                    .noSave().noSummon().sized(hound ? 1.12f : k.heavy() ? 1.02f : .94f, hound ? 1.15f : 2.0f)
                    .clientTrackingRange(10).updateInterval(1).build(ScorchwingMod.MOD_ID+":"+k.id)));
        }
    }
    static void attributes(EntityAttributeCreationEvent event) {
        for (PortKind k:PortKind.values()) {
            event.put(TYPES.get(k.id).get(),Mob.createMobAttributes()
                .add(Attributes.MAX_HEALTH,k.hp(1)).add(Attributes.ARMOR,k.armor(1))
                .add(Attributes.MOVEMENT_SPEED,k.movement()).add(Attributes.ATTACK_DAMAGE,PortKind.melee(1))
                .add(Attributes.KNOCKBACK_RESISTANCE,k.heavy() ? .8 : .25)
                .add(Attributes.FOLLOW_RANGE,80).build());
        }
    }
    static void tick(LevelTickEvent.Post event) {
        if (event.getLevel() instanceof ServerLevel l && l.dimension()==Level.OVERWORLD) PortHazards.tick(l);
    }
    static void unload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel l) PortHazards.clear(l);
    }
    private PortTypes(){}
}
