package com.sandrone.scorchwing.client;

import com.sandrone.scorchwing.PortMob;
import com.sandrone.scorchwing.PortTypes;
import com.sandrone.scorchwing.ScorchwingEntity;
import com.sandrone.scorchwing.ScorchwingMod;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RenderLivingEvent;

@EventBusSubscriber(modid = ScorchwingMod.MOD_ID, value = Dist.CLIENT)
public final class ScorchwingRenderer extends RigidRenderer<ScorchwingEntity> {
    private static ScorchwingRenderer boss;
    private static final Map<String, PortRenderer> troops = new HashMap<>();

    @SubscribeEvent
    public static void reload(EntityRenderersEvent.AddLayers event) {
        var context = event.getContext();
        boss = new ScorchwingRenderer(context);
        troops.clear();
        for (String id : PortTypes.modelIds()) troops.put(id, new PortRenderer(context, id));
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void renderActor(RenderLivingEvent.Pre<?, ?> event) {
        if (event.getEntity() instanceof ScorchwingEntity entity) {
            event.setCanceled(true);
            boss.render(entity, entity.getYRot(), event.getPartialTick(), event.getPoseStack(),
                    event.getMultiBufferSource(), event.getPackedLight());
        } else if (event.getEntity() instanceof PortMob entity) {
            event.setCanceled(true);
            troops.get(entity.kindId()).render(entity, entity.getYRot(), event.getPartialTick(), event.getPoseStack(),
                    event.getMultiBufferSource(), event.getPackedLight());
        }
    }

    private ScorchwingRenderer(EntityRendererProvider.Context context) {
        super(context, "scorchwing");
    }

    @Override String clip(ScorchwingEntity entity) { return entity.clip(); }
    @Override float seconds(ScorchwingEntity entity, float partialTick) { return entity.clipSeconds(partialTick); }
}
