package com.sandrone.cs2pve.hunt;

import com.tacz.guns.api.event.common.EntityHurtByGunEvent;
import com.tacz.guns.api.event.common.GunDamageSourcePart;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.LogicalSide;

/** One tick of server-local attribution. TaCZ fires the kill event after LivingDeathEvent. */
final class HuntGunHits {
    private record Hit(ServerPlayer shooter, DamageSource regular, DamageSource piercing) {}
    private final Map<LivingEntity, Hit> heads = new IdentityHashMap<>();

    void clear() {
        heads.clear();
    }

    boolean consume(LivingEntity victim, ServerPlayer shooter, DamageSource source) {
        Hit hit = heads.remove(victim);
        return hit != null && hit.shooter() == shooter && (hit.regular() == source || hit.piercing() == source);
    }

    // Keep optional TaCZ event types out of the class loaded by the standalone hunt.
    static final class TaCZ {
        static void register(IEventBus bus) {
            bus.addListener(EventPriority.LOWEST, TaCZ::remember);
        }

        private static void remember(EntityHurtByGunEvent.Pre event) {
            if (event.getLogicalSide() != LogicalSide.SERVER
                    || !(event.getHurtEntity() instanceof LivingEntity victim)) return;
            var session = HuntCommands.active();
            if (session == null || session.level != victim.level() || !session.horde.owns(victim)) return;
            var heads = session.gunHits.heads;
            heads.remove(victim);
            if (event.isHeadShot() && event.getAttacker() instanceof ServerPlayer shooter
                    && session.isCombatant(shooter)) {
                heads.put(victim, new Hit(shooter,
                        event.getDamageSource(GunDamageSourcePart.NON_ARMOR_PIERCING),
                        event.getDamageSource(GunDamageSourcePart.ARMOR_PIERCING)));
            }
        }
    }
}
