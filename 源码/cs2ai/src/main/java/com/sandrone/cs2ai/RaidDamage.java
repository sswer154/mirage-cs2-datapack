package com.sandrone.cs2ai;

import com.sandrone.cs2ai.mixin.RaidBulletAccess;
import com.sandrone.cs2grenade.GrenadeExplosionDamageSource;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.entity.EntityKineticBullet;
import net.minecraft.network.chat.Component;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.entity.projectile.Projectile;
import com.tacz.guns.api.event.common.EntityHurtByGunEvent;
import com.tacz.guns.api.event.common.EntityKillByGunEvent;
import com.tacz.guns.api.event.common.GunDamageSourcePart;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.LogicalSide;
import net.neoforged.neoforge.event.entity.living.ArmorHurtEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Apply the cap once before TaCZ splits a hit into armored and piercing portions. */
record RaidDamage(double head, double penetration, double highPen, double outgoing, double cap) {
    static RaidDamage read(CompoundTag tag, BotRole role) {
        return new RaidDamage(value(tag, "headMultiplier", 4, 1, 8),
                value(tag, "penetrationBonus", .65, 0, 2),
                value(tag, "highPenThreshold", .29, .01, 1),
                value(tag, "damageScale", role.damage, 0, 2),
                value(tag, "shotCap", role.cap, 1, role.cap));
    }

    private static double value(CompoundTag tag, String key, double fallback, double min, double max) {
        double v = tag.getDouble(key);
        return !tag.contains(key, 99) || !Double.isFinite(v) ? fallback : Math.clamp(v, min, max);
    }

    private static final ResourceLocation AWM = ResourceLocation.parse("tacz:ai_awp");
    private static final ResourceLocation M1014 = ResourceLocation.parse("tacz:m1014");
    private static final ResourceLocation AA12 = ResourceLocation.parse("tacz:aa12");

    double playerDamage(double base, double ap, boolean headshot, ResourceLocation gunId) {
        double amount = base * (1 + penetration * ap);
        if (!headshot) return amount;
        double critical = amount * head;
        // A full-power penetrating round has a bounded headshot band. No pellet amplification.
        return ap >= highPen && base >= 4 ? Math.clamp(critical, 32.01, AWM.equals(gunId) ? 150 : 48) : critical;
    }

    static double botDamage(double base, boolean headshot) {
        return base * (headshot ? 2.5 : 1);
    }

    double bounded(double total, double spent) {
        return Math.clamp(total * outgoing, 0, Math.max(0, cap - spent));
    }

    static float baseAp(float raw, float bonus) {
        return Math.clamp(raw + bonus, 0f, 1f);
    }

    static float botBaseAp(float raw, BotRole role) {
        if (role != null && role.fixedPenetration()) return Math.clamp(role.apBonus, 0f, 1f);
        return baseAp(raw, role == null ? 0f : role.apBonus);
    }

    static double pelletWeight(float spread, ResourceLocation gunId, float base) {
        if (spread > 0 && spread < 1) return spread;
        // Fallback for packs that spawn the raid shotgun's pellets without setting TaCZ spread.
        if (M1014.equals(gunId)) return Math.clamp(base / 6.0, 0, 1.0 / 8);
        if (AA12.equals(gunId)) return Math.clamp(base / 6.0, 0, 1.0 / 10);
        return 1;
    }

    // TaCZ makes two synchronous hurt calls. Track the actual sources as well as the
    // projectile so a concurrent hit or a secondary explosion cannot borrow this rule.
    private static final Map<Entity, Impact> ACTIVE = new IdentityHashMap<>();

    static final class Impact {
        final RaidBulletAccess bullet;
        final LivingEntity victim;
        final Entity shooter;
        final ResourceLocation gun;
        final DamageSource normal, piercing;
        final float raw, base;
        final boolean head;
        final double weight;
        boolean worn;

        Impact(EntityHurtByGunEvent.Pre hit, RaidBulletAccess bullet, float bonus, ItemStack covering) {
            this(hit, bullet, covering, bullet.cs2ai$penetration(), baseAp(bullet.cs2ai$penetration(), bonus));
        }

        Impact(EntityHurtByGunEvent.Pre hit, RaidBulletAccess bullet, BotRole role, ItemStack covering) {
            this(hit, bullet, covering, bullet.cs2ai$penetration(), botBaseAp(bullet.cs2ai$penetration(), role));
        }

        private Impact(EntityHurtByGunEvent.Pre hit, RaidBulletAccess bullet, ItemStack covering, float raw, float base) {
            victim = (LivingEntity) hit.getHurtEntity();
            shooter = hit.getAttacker();
            gun = hit.getGunId();
            this.bullet = bullet;
            piercing = hit.getDamageSource(GunDamageSourcePart.ARMOR_PIERCING);
            // Vanilla aggregates all armor slots. Without a helmet the chestplate
            // must not start protecting the head better than a nearly broken helmet.
            if (covering.isEmpty()) hit.setDamageSource(GunDamageSourcePart.NON_ARMOR_PIERCING, piercing);
            normal = hit.getDamageSource(GunDamageSourcePart.NON_ARMOR_PIERCING);
            this.raw = raw;
            this.base = base;
            head = hit.isHeadShot();
            weight = pelletWeight(bullet.cs2ai$pelletWeight(), hit.getGunId(), hit.getBaseAmount());
            bullet.cs2ai$setPenetration((float) RaidArmor.penetration(base, covering));
        }

        void restore() { bullet.cs2ai$setPenetration(raw); }
    }

    static void register(IEventBus bus) {
        bus.addListener(EventPriority.LOWEST, RaidDamage::onHit);
        bus.addListener(EventPriority.HIGHEST, (ArmorHurtEvent event) -> {
            if (resolving(event.getEntity(), event.getDamageSource())) event.setCanceled(true);
        });
        bus.addListener(EventPriority.HIGHEST, (LivingDamageEvent.Post event) -> {
            // After mitigation, before death loot. A cancelled hit never reaches this event.
            if (event.getOriginalDamage() <= 0 || !resolving(event.getEntity(), event.getSource())) return;
            var impact = ACTIVE.get(event.getSource().getDirectEntity());
            if (impact.worn) return;
            impact.worn = true;
            RaidArmor.apply(impact.victim, impact.head, impact.base, impact.weight);
        });
        bus.addListener(EventPriority.HIGHEST, true, EntityHurtByGunEvent.Post.class, event -> {
            if (event.getLogicalSide() == LogicalSide.SERVER) finish(event.getBullet());
        });
        // A lethal shot posts Kill instead of Hurt.Post in TaCZ 1.1.8.
        bus.addListener(EventPriority.HIGHEST, (EntityKillByGunEvent event) -> {
            if (event.getLogicalSide() == LogicalSide.SERVER) finish(event.getBullet());
        });
        bus.addListener((ServerTickEvent.Post event) -> {
            // A later Pre listener can cancel a hit and suppress both terminal events.
            if (ACTIVE.isEmpty()) return;
            ACTIVE.values().forEach(Impact::restore);
            ACTIVE.clear();
        });
    }

    static boolean resolving(LivingEntity victim, DamageSource source) {
        var impact = ACTIVE.get(source.getDirectEntity());
        return impact != null && impact.victim == victim && (source == impact.normal || source == impact.piercing);
    }

    // A bot may die or switch slots before its projectile lands. Only use the synchronous
    // impact matching this exact DamageSource, or the projectile itself, never its current gun.
    static Component cause(ServerPlayer victim, DamageSource source) {
        var direct = source.getDirectEntity();
        var hit = resolving(victim, source) ? ACTIVE.get(direct) : null;
        Entity owner = hit != null ? hit.shooter : source.getEntity();
        if (owner == null) owner = direct instanceof Projectile shot ? shot.getOwner() : direct;
        if (!(owner instanceof TrainingBot bot) || bot.raidMatch == null) return null;
        ResourceLocation gun = hit != null ? hit.gun
                : direct instanceof EntityKineticBullet bullet ? bullet.getGunId() : null;
        Component tool;
        if (gun != null) {
            String key = TimelessAPI.getCommonGunIndex(gun).map(idx -> idx.getPojo().getName()).orElse("");
            tool = key.isBlank() ? Component.literal("枪械")
                    : Component.translatableWithFallback(key, "枪械");
        } else if (source instanceof GrenadeExplosionDamageSource) tool = Component.literal("高爆手雷");
        else if (source.is(DamageTypeTags.IS_EXPLOSION)) tool = Component.literal("爆炸");
        else if (source.is(DamageTypeTags.IS_FIRE) || source.typeHolder().is(FIRE)) tool = Component.literal("燃烧弹");
        else if (direct instanceof Projectile) tool = Component.literal("投掷物");
        else tool = Component.literal("近战");
        return attacker(bot.getName(), tool, hit != null && hit.head);
    }

    private static final net.minecraft.resources.ResourceKey<net.minecraft.world.damagesource.DamageType> FIRE =
            net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DAMAGE_TYPE,
                    ResourceLocation.fromNamespaceAndPath("cs2", "fire"));

    static Component attacker(Component name, Component tool, boolean headshot) {
        return name.copy().append(" [").append(tool).append(headshot ? "] [爆头]" : "]");
    }

    private static void begin(EntityHurtByGunEvent.Pre hit, LivingEntity victim, BotRole role) {
        if (!(hit.getBullet() instanceof RaidBulletAccess bullet)) return;
        var covering = RaidArmor.covering(hit.isHeadShot(), victim::getItemBySlot);
        ACTIVE.put(hit.getBullet(), new Impact(hit, bullet, role, covering));
    }

    private static void finish(Entity bullet) {
        var previous = ACTIVE.remove(bullet);
        if (previous != null) previous.restore();
    }

    static void onHit(EntityHurtByGunEvent.Pre hit) {
        if (hit.getLogicalSide() != LogicalSide.SERVER || hit.isCanceled()) return;
        finish(hit.getBullet());
        if (hit.getAttacker() instanceof TrainingBot bot && bot.raid != null
                && hit.getHurtEntity() instanceof ServerPlayer player) {
            var raid = bot.raid;
            if (!raid.accepts(player) || hit.getBullet() == null
                    || hit.getBullet().getPersistentData().getBoolean("cs2ai_air")
                    || hit.getBullet().getPersistentData().getBoolean("cs2ai_duel")) {
                hit.setCanceled(true);
                return;
            }
            double total = botDamage(hit.getBaseAmount(), hit.isHeadShot());
            int shot = hit.getBullet().getPersistentData().getInt("cs2ai_tick");
            double bounded = raid.limit(player, shot, total);
            if (bounded <= 0) {
                hit.setCanceled(true);
                return;
            }
            if (bot.raidMatch != null || raid.standaloneBoss) begin(hit, player, raid.role);
            hit.setBaseAmount((float) bounded);
            hit.setHeadshotMultiplier(1);
        } else if (hit.getAttacker() instanceof ServerPlayer player
                && hit.getHurtEntity() instanceof TrainingBot bot && bot.raid != null) {
            if (!RaidHitEligibility.accepts(bot, player)) {
                hit.setCanceled(true);
                return;
            }
            var rules = bot.raid.damage;
            float ap = hit.getBullet() instanceof RaidBulletAccess b ? b.cs2ai$penetration() : 0;
            boolean high = hit.isHeadShot() && ap >= rules.highPen && hit.getBaseAmount() >= 4;
            if (high) hit.setDamageSource(GunDamageSourcePart.NON_ARMOR_PIERCING,
                    hit.getDamageSource(GunDamageSourcePart.ARMOR_PIERCING));
            if (bot.raidMatch != null || bot.raid.standaloneBoss) begin(hit, bot, null);
            hit.setBaseAmount((float) rules.playerDamage(hit.getBaseAmount(), ap, hit.isHeadShot(), hit.getGunId()));
            hit.setHeadshotMultiplier(1);
        }
    }
}
