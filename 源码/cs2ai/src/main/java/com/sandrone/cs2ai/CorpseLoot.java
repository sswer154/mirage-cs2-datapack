package com.sandrone.cs2ai;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.sandrone.cs2grenade.GrenadeManager;
import com.sandrone.cs2grenade.SurgeryKit;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.commands.Commands;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Interaction;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.CustomModelData;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;

/** One server inventory per casualty. Both the hitbox and its model are vanilla, transient entities. */
final class CorpseLoot {
    static final int SIZE = 27;
    private static final TicketType<UUID> TICKET = TicketType.create("cs2ai_corpse", UUID::compareTo);

    private CorpseLoot() {}

    static void register() {
        NeoForge.EVENT_BUS.addListener((ServerStoppingEvent event) -> clear(event.getServer()));
        NeoForge.EVENT_BUS.addListener((RegisterCommandsEvent event) -> {
            event.getDispatcher().register(Commands.literal("cs2ai").requires(source -> source.hasPermission(2))
                    .then(Commands.literal("corpses").then(Commands.literal("clear")
                            .executes(ctx -> clear(ctx.getSource().getServer()))
                            .then(Commands.argument("zone", StringArgumentType.string())
                                    .executes(ctx -> clear(ctx.getSource().getLevel(),
                                            StringArgumentType.getString(ctx, "zone")))))));
        });
    }

    /** This is the spawn loadout, never a death loot roll. Reserve caps apply only to loose ammo. */
    record Kit(int he, int flash, int gas, int charges, int ammoCap) {
        static Kit forRole(BotRole role) {
            return switch (role) {
                case BLACK_DIV -> new Kit(1, 1, 0, 1, 8);
                case BLACK_DIV_ELITE -> new Kit(1, 1, 1, 2, 12);
                case WEDGE -> new Kit(1, 1, 2, 3, 16);
                case BOSS_KILLA -> new Kit(2, 1, 0, 2, 24);
                case BOSS_TAGILLA -> new Kit(2, 1, 0, 3, 20);
                case BOSS_RESHALA -> new Kit(1, 1, 0, 2, 16);
                case GUARD_RESHALA -> new Kit(3, 1, 0, 1, 16);
                case BOSS_SANITAR -> new Kit(1, 1, 0, 5, 16);
                case GUARD_SANITAR -> new Kit(1, 1, 0, 4, 16);
                case BOSS_GLUHAR -> new Kit(2, 1, 0, 2, 24);
                case GUARD_GLUHAR_ASSAULT -> new Kit(2, 1, 0, 2, 20);
                case GUARD_GLUHAR_SCOUT -> new Kit(1, 1, 0, 1, 16);
                case GUARD_GLUHAR_SECURITY -> new Kit(2, 1, 0, 2, 20);
                case ROGUE, KNIGHT -> new Kit(0, 0, 0, 0, 0);
            };
        }

        int looseAmmo(int reserve) {
            return reserve == Integer.MAX_VALUE ? 0 : Math.clamp(reserve, 0, ammoCap);
        }
    }

    static void equipDefaults(TrainingBot bot, BotRole role) {
        if (!role.blackFox() && !role.terminalUnit()) return;
        var kit = Kit.forRole(role);
        var items = new ArrayList<ItemStack>();
        items.add(GrenadeManager.raidItem("he", kit.he()));
        items.add(GrenadeManager.raidItem("flash", kit.flash()));
        if (kit.gas() > 0) items.add(GrenadeManager.raidItem("teargas", kit.gas()));
        items.add(medicine(kit.charges()));
        bot.utilities(items);
    }

    private static ItemStack medicine(int charges) {
        var stack = new ItemStack(Items.PAPER);
        var tag = new CompoundTag();
        tag.putString("cs2_util", "surgery_kit");
        tag.putString("cs2_type", "medical");
        tag.putInt("cs2_uses", charges);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        stack.set(DataComponents.CUSTOM_MODEL_DATA, new CustomModelData(724001));
        stack.set(DataComponents.ITEM_NAME, Component.literal("野战手术包"));
        stack.set(DataComponents.MAX_STACK_SIZE, 1);
        stack.set(DataComponents.MAX_DAMAGE, 15);
        stack.setDamageValue(15 - charges);
        return stack;
    }

    static void packArmor(ItemStack piece, ArrayDeque<ItemStack> stock) {
        if (!piece.isEmpty() && RaidArmor.tier(piece) > 0 && piece.getDamageValue() < piece.getMaxDamage()) {
            stock.add(piece.copyAndClear());
        }
    }

    // Roll each existing drop separately. A reserve stack is one drop, not a roll per round.
    static void rollDrops(ArrayDeque<ItemStack> stock, BotRole role, boolean icebreaker,
                          java.util.function.BooleanSupplier keep) {
        if (icebreaker && role == BotRole.BLACK_DIV) stock.removeIf(item -> !keep.getAsBoolean());
    }

    /** Called inside TrainingBot.dropAllDeathLoot, after NeoForge's cancellable death event. */
    static void onDeath(TrainingBot bot, BotRole role, String zoneId, List<ItemStack> utilities,
                        ResourceLocation ammoId, int reserve, net.minecraft.world.entity.Entity attacker) {
        if (bot.raid == null || !(bot.level() instanceof ServerLevel level)) return;
        BotVoice.emit(bot, zoneId, BotVoice.deathCue(role));
        if (bot.raid.bossSquad() != null && bot.getUUID().equals(bot.raid.bossSquad().bossId())) {
            bot.raid.bossSquad().onBossDeath();
        }
        if (!role.blackFox() && !role.terminalUnit()) return;
        var stock = new ArrayDeque<ItemStack>();
        for (var slot : RaidArmor.SLOTS) {
            packArmor(bot.getItemBySlot(slot), stock);
            bot.setItemSlot(slot, ItemStack.EMPTY);
        }
        for (var item : utilities) {
            if (item.isEmpty() || SurgeryKit.profileOf(item) != null && SurgeryKit.remainingUses(item) <= 0) continue;
            var id = GrenadeManager.utilityGrenadeId(item);
            if (id != null && (id.getPath().equals("impact") || id.getPath().equals("he_impact"))) continue;
            // Also transfers authored quest items and preserves all data components.
            stock.add(item.copyAndClear());
        }
        int rounds = Kit.forRole(role).looseAmmo(reserve);
        if (ammoId != null && rounds > 0) {
            var ammo = AmmoItemBuilder.create().setId(ammoId).build();
            if (!ammo.isEmpty()) stock.add(ammo.copyWithCount(rounds));
        }
        rollDrops(stock, role, bot.raidMatch != null, bot.getRandom()::nextBoolean);
        if (bot.raidMatch != null && role == BotRole.BLACK_DIV && bot.raidMatch.beforeWedge(zoneId)) {
            bot.raidMatch.throwables.limitDrops(stock);
        }
        // Cargo is not a rolled weapon drop. Keep its original per-raid serial and extraction checks.
        var cargo = bot.raidMatch == null ? ItemStack.EMPTY
                : bot.raidMatch.events.cargo(bot, attacker, RaidWorld.get(level).lootRun());
        if (!cargo.isEmpty()) stock.addFirst(cargo);
        if (stock.isEmpty()) return;
        var bag = new Bag(null, stock, cargo.isEmpty() ? null : bot.raidMatch);
        new Marker(level, bot.position(), bot.getDisplayName(), zoneId, bag).show(level);
    }

    /** The raid owns the contents, even if the dead player leaves or a display cannot spawn. */
    static final class PlayerBox {
        final String name;
        final Vec3 position;
        private final Bag bag;

        PlayerBox(RaidRules raid, String name, Vec3 position, List<ItemStack> gear) {
            this.name = name;
            this.position = position;
            // Put mission items on the first page regardless of their original inventory slot.
            var stock = new ArrayDeque<ItemStack>();
            for (var item : gear) if (!RaidLoop.token(item).isEmpty() || TerminalItems.isTerminalMissionItem(item)) stock.add(item);
            for (var item : gear) if (!item.isEmpty() && RaidLoop.token(item).isEmpty() && !TerminalItems.isTerminalMissionItem(item)) stock.add(item);
            bag = new Bag(raid, stock);
        }

        void show(ServerLevel level) {
            if (bag.isEmpty()) return;
            if (bag.owner != null) {
                if (bag.owner.isAlive() && bag.owner.model.isAlive()) return;
                bag.owner.discard();
            }
            new Marker(level, position, Component.literal(name + " 的遗物箱"), null, bag).show(level);
        }

        void forEach(Consumer<ItemStack> visit) {
            for (int i = 0; i < SIZE; i++) if (!bag.getItem(i).isEmpty()) visit.accept(bag.getItem(i));
            bag.stock.forEach(visit);
        }

        void clear() {
            if (bag.owner != null) bag.owner.discard();
            bag.clearContent();
        }
    }

    static int clear(MinecraftServer server) {
        int count = 0;
        for (var level : server.getAllLevels()) count += removeMarkers(level, null);
        BotVoice.clear();
        return count;
    }

    static int clear(ServerLevel level, String zoneId) {
        BotVoice.clear(level, zoneId);
        return removeMarkers(level, zoneId);
    }

    private static int removeMarkers(ServerLevel level, String zoneId) {
        var victims = new ArrayList<Marker>();
        for (var entity : level.getAllEntities()) {
            // Bot administration and unrelated expedition cleanup must not delete a squad's C4.
            if (entity instanceof Marker marker && marker.bag.raid == null
                    && (zoneId == null || zoneId.equals(marker.zoneId))) {
                victims.add(marker);
            }
        }
        victims.forEach(Marker::discard);
        return victims.size();
    }

    private static final class Marker extends Interaction {
        private final String zoneId;
        private final Component title;
        private final Bag bag;
        private final Display.ItemDisplay model;
        private ChunkPos ticket;

        Marker(ServerLevel level, Vec3 position, Component name, String zoneId, Bag bag) {
            super(EntityType.INTERACTION, level);
            this.zoneId = zoneId;
            title = Component.literal("搜刮 · ").append(name);
            addTag("cs2_raid_corpse");
            setPos(position);
            setInvulnerable(true);
            this.bag = bag;
            bag.owner = this;
            model = new Display.ItemDisplay(EntityType.ITEM_DISPLAY, level) {
                @Override public boolean shouldBeSaved() { return false; }
            };
            model.setPos(getX(), getY() + .45, getZ());
            model.getSlot(0).set(new ItemStack(Items.CHEST));
            model.setCustomName(bag.raid == null ? Component.literal("右键搜刮")
                    : Component.literal("右键搜刮 · ").append(name));
            model.setCustomNameVisible(true);
            model.setInvulnerable(true);
            model.addTag("cs2_raid_loot_display");
        }

        void show(ServerLevel level) {
            if (!level.addFreshEntity(this) || !level.addFreshEntity(model)) {
                discard();
                return;
            }
            // Keep only the containing chunk at FULL, without forcing entity or block ticks.
            ticket = chunkPosition();
            level.getChunkSource().addRegionTicket(TICKET, ticket, 0, getUUID());
        }

        @Override public boolean shouldBeSaved() { return false; }

        @Override public InteractionResult interact(Player player, InteractionHand hand) {
            if (hand == InteractionHand.MAIN_HAND && player instanceof ServerPlayer viewer && bag.stillValid(viewer)) {
                viewer.openMenu(new SimpleMenuProvider((id, inventory, ignored) ->
                        new LootMenu(id, inventory, bag), title));
            }
            return InteractionResult.CONSUME;
        }

        @Override public void remove(RemovalReason reason) {
            super.remove(reason);
            if (ticket != null) {
                ((ServerLevel) level()).getChunkSource().removeRegionTicket(TICKET, ticket, 0, getUUID());
                ticket = null;
            }
            if (!model.isRemoved()) model.discard();
            if (bag.owner == this) bag.owner = null;
            if (bag.raid == null) bag.clearContent();
        }
    }

    private static final class Bag extends SimpleContainer {
        private final RaidRules raid;
        // Cargo stays a disposable bot crate, but cannot be opened by another expedition.
        private final RaidZones cargoSquad;
        private Marker owner;
        private final ArrayDeque<ItemStack> stock;
        private boolean filling;

        Bag(RaidRules raid, ArrayDeque<ItemStack> stock) {
            this(raid, stock, null);
        }

        Bag(RaidRules raid, ArrayDeque<ItemStack> stock, RaidZones cargoSquad) {
            super(SIZE);
            this.raid = raid;
            this.cargoSquad = cargoSquad;
            this.stock = stock;
            fill();
            addListener(container -> {
                if (filling || owner == null || owner.isRemoved()) return;
                fill();
                if (isEmpty()) owner.discard();
            });
        }

        // An authored backpack can have 36 slots. Refill vacated slots without dropping excess.
        private void fill() {
            filling = true;
            try {
                for (int i = 0; i < SIZE && !stock.isEmpty(); i++) {
                    if (!getItem(i).isEmpty()) continue;
                    var item = stock.getFirst();
                    setItem(i, item.split(getMaxStackSize(item)));
                    if (item.isEmpty()) stock.removeFirst();
                }
            } finally {
                filling = false;
            }
        }

        @Override public boolean stillValid(Player player) {
            if (owner == null || !owner.isAlive() || isEmpty() || !player.isAlive() || player.isSpectator()
                    || player.level() != owner.level() || player.distanceToSqr(owner) > 36) return false;
            if (raid != null) return player instanceof ServerPlayer p && RaidLoop.canLoot(p, raid);
            if (cargoSquad != null) return player instanceof ServerPlayer p && cargoSquad.participating(p);
            return player.getTags().contains("cs2_icebreaker") || player.getTags().contains("cs2_exploration");
        }

        @Override public void clearContent() {
            stock.clear();
            super.clearContent();
        }
    }

    private static final class LootMenu extends ChestMenu {
        LootMenu(int id, Inventory inventory, Bag bag) {
            super(MenuType.GENERIC_9x3, id, inventory, bag, 3);
        }

        @Override protected Slot addSlot(Slot slot) {
            if (!(slot.container instanceof Bag)) return super.addSlot(slot);
            return super.addSlot(new Slot(slot.container, slot.getContainerSlot(), slot.x, slot.y) {
                @Override public boolean mayPlace(ItemStack stack) { return false; }
            });
        }

        // Vanilla also merges matching stacks without consulting Slot.mayPlace on shift-click.
        @Override public ItemStack quickMoveStack(Player player, int index) {
            if (index < 0 || index >= SIZE || !stillValid(player)) return ItemStack.EMPTY;
            return super.quickMoveStack(player, index);
        }
    }
}
