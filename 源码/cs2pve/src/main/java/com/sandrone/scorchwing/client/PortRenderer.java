package com.sandrone.scorchwing.client;

import com.sandrone.scorchwing.PortMob;
import net.minecraft.client.renderer.entity.EntityRendererProvider;

final class PortRenderer extends RigidRenderer<PortMob> {
    PortRenderer(EntityRendererProvider.Context context, String id) {
        super(context, id);
        shadowRadius = 0.44f;
    }

    @Override String clip(PortMob entity) { return entity.clipName(); }
    @Override float seconds(PortMob entity, float partialTick) { return entity.clipSeconds(partialTick); }
    @Override boolean hideShield(PortMob entity) { return entity.brokenShield(); }
}
