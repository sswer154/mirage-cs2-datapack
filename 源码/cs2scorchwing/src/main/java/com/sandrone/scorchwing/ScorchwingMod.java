package com.sandrone.scorchwing;

import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

@Mod(ScorchwingMod.MOD_ID)
public final class ScorchwingMod {
    public static final String MOD_ID = "cs2scorchwing";
    private static final DeferredRegister<EntityType<?>> ENTITIES =
        DeferredRegister.create(Registries.ENTITY_TYPE, MOD_ID);
    public static final DeferredHolder<EntityType<?>, EntityType<ScorchwingEntity>> TYPE =
        ENTITIES.register("scorchwing", () -> EntityType.Builder
            .of(ScorchwingEntity::new, MobCategory.MISC)
            .fireImmune().noSave().noSummon().sized(3.0F, 4.5F)
            .clientTrackingRange(12).updateInterval(1).build(MOD_ID + ":scorchwing"));

    public ScorchwingMod(IEventBus bus) {
        PortTypes.register(ENTITIES);
        ENTITIES.register(bus);
        bus.addListener(this::attributes);
        bus.addListener(ShopWire::register);
        NeoForge.EVENT_BUS.addListener(ArenaCommands::register);
        NeoForge.EVENT_BUS.addListener(PortCommands::register);
        Rainport.register();
        NeoForge.EVENT_BUS.addListener(PortTypes::tick);
        NeoForge.EVENT_BUS.addListener(PortTypes::unload);
    }

    private void attributes(EntityAttributeCreationEvent event) {
        PortTypes.attributes(event);
        event.put(TYPE.get(), Mob.createMobAttributes()
            .add(Attributes.MAX_HEALTH, 1000.0)
            .add(Attributes.MOVEMENT_SPEED, 0)
            .add(Attributes.KNOCKBACK_RESISTANCE, 1)
            .add(Attributes.FOLLOW_RANGE, 96)
            .build());
    }
}
