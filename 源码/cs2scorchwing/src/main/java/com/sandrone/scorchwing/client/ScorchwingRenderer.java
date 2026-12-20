package com.sandrone.scorchwing.client;

import com.sandrone.scorchwing.PortTypes;
import com.sandrone.scorchwing.ScorchwingEntity;
import com.sandrone.scorchwing.ScorchwingMod;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

@EventBusSubscriber(modid = ScorchwingMod.MOD_ID, value = Dist.CLIENT)
public final class ScorchwingRenderer extends RigidRenderer<ScorchwingEntity> {
    @SubscribeEvent
    public static void register(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(ScorchwingMod.TYPE.get(), ScorchwingRenderer::new);
        PortTypes.TYPES.forEach((id, type) ->
            event.registerEntityRenderer(type.get(), context -> new PortRenderer(context, id)));
    }

    private ScorchwingRenderer(EntityRendererProvider.Context context) {
        super(context, "scorchwing");
    }

    @Override String clip(ScorchwingEntity entity) { return entity.clip(); }
    @Override float seconds(ScorchwingEntity entity, float partialTick) { return entity.clipSeconds(partialTick); }
}
