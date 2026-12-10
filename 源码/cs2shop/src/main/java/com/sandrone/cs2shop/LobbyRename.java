package com.sandrone.cs2shop;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundContainerSetDataPacket;
import net.minecraft.network.protocol.game.ClientboundSetExperiencePacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.event.ServerChatEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

public final class LobbyRename {
    private static final List<String> METHODS = List.of("chat", "anvil", "book");
    private static final Map<UUID, Request> REQUESTS = new ConcurrentHashMap<>();

    private record Target(String title, Predicate<ServerPlayer> allowed, ToIntFunction<String> rename, Runnable reopen) {}
    private record Request(Target target, String method, int expires, UUID token) {}

    private LobbyRename() {}

    static int configure(CommandSourceStack source, String method) {
        if (!METHODS.contains(method) && !method.equals("default")) {
            return LobbyMaps.reply(source, "可选方式 · chat、anvil、book、default", 0);
        }
        var config = LobbyMenu.configuration(source.getServer()).copy();
        if (method.equals("default")) config.remove("rename_input");
        else config.putString("rename_input", method);
        LobbyMenu.save(source.getServer(), config);
        return LobbyMaps.reply(source, "预设改名方式 · " + method, 1);
    }

    static int open(ServerPlayer player, String preset, String currentName) {
        var mode = LobbyMenu.mode(player.server);
        return open(player, currentName, new Target("修改预设名称", LobbyRules::editable, name -> {
            if (LobbyMenu.mode(player.server) != mode) {
                return LobbyMaps.reply(player.createCommandSourceStack(), "模式已切换，请重新打开改名", 0);
            }
            return LobbyRules.rename(player, preset, name);
        },
                () -> LobbyMenu.show(player, "presets")));
    }

    static int openMap(ServerPlayer player, String map, String currentName, String returnTo) {
        return open(player, currentName, new Target("修改地图名称", LobbyMapEditor::canEdit,
                name -> LobbyMaps.rename(player, map, name),
                () -> LobbyMenu.show(player, "edit_map", returnTo)));
    }

    private static int open(ServerPlayer player, String currentName, Target target) {
        forget(player);
        String override = LobbyMenu.configuration(player.server).getString("rename_input");
        String method = METHODS.contains(override) ? override : Cs2Shop.RENAME_INPUT.get();
        if (method.equals("anvil")) {
            return player.openMenu(new SimpleMenuProvider((id, inventory, owner) -> new RenameAnvil(id, inventory, player, target, currentName),
                    Component.literal(target.title)))
                    .isPresent() ? 1 : 0;
        }
        player.closeContainer();
        if (method.equals("book")) {
            var token = UUID.randomUUID();
            REQUESTS.put(player.getUUID(), new Request(target, method, player.server.getTickCount() + 1200, token));
            var dispatcher = player.server.getCommands().getDispatcher();
            try {
                if (dispatcher.findNode(List.of("cs2lobbybook")) != null
                        && dispatcher.execute("cs2lobbybook " + token, player.createCommandSourceStack()) != 0) return 1;
            } catch (com.mojang.brigadier.exceptions.CommandSyntaxException ignored) {
                // A server without the compatible book command can still use the other inputs.
            }
            forget(player);
            return LobbyMaps.reply(player.createCommandSourceStack(), "书本改名需要新版公平模组", 0);
        }
        REQUESTS.put(player.getUUID(), new Request(target, "chat", player.server.getTickCount() + 1200, null));
        player.sendSystemMessage(Component.literal("请在聊天栏输入新名称，输入「取消」退出"));
        return 1;
    }

    static void chat(ServerChatEvent event) {
        var player = event.getPlayer();
        var request = REQUESTS.get(player.getUUID());
        if (request == null || !request.method.equals("chat") || request.expires <= player.server.getTickCount()) return;
        event.setCanceled(true);
        player.server.execute(() -> {
            if (active(player) != request) return;
            String text = event.getRawText();
            if (text.trim().equals("取消")) {
                forget(player);
                player.sendSystemMessage(Component.literal("已取消改名"));
            } else if (request.target.rename.applyAsInt(text) != 0) {
                forget(player);
                request.target.reopen.run();
            }
        });
    }

    static int book(ServerPlayer player, UUID token, String name) {
        var request = active(player);
        if (request == null || !request.method.equals("book") || !token.equals(request.token)) return 0;
        forget(player);
        int changed = name.isBlank() ? 0 : request.target.rename.applyAsInt(name);
        request.target.reopen.run();
        return changed;
    }

    public static boolean clickSpectator(ServerPlayer player, net.minecraft.network.protocol.game.ServerboundContainerClickPacket packet) {
        if (!player.isSpectator() || packet.getContainerId() != player.containerMenu.containerId) return false;
        var menu = player.containerMenu;
        var click = packet.getClickType();
        int slot = packet.getSlotNum();
        if (menu instanceof ShopMenu shop && click == ClickType.PICKUP && shop.displays(LobbyMaps.id("lobby/menu")) && slot >= 0 && slot < 54
                || menu instanceof RenameAnvil && slot == 2 && RenameAnvil.isConfirmClick(click)) {
            menu.clicked(slot, packet.getButtonNum(), click, player);
            return true;
        }
        return false;
    }

    private static Request active(ServerPlayer player) {
        var request = REQUESTS.get(player.getUUID());
        if (request != null && (request.expires <= player.server.getTickCount() || !request.target.allowed.test(player))) {
            forget(player);
            return null;
        }
        return request;
    }

    static void tick(PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player && REQUESTS.containsKey(player.getUUID())) active(player);
    }

    static void forget(ServerPlayer player) {
        REQUESTS.remove(player.getUUID());
    }

    private static final class RenameAnvil extends AnvilMenu {
        private final ServerPlayer owner;
        private final Target target;
        private String title;

        private RenameAnvil(int id, Inventory inventory, ServerPlayer owner, Target target, String title) {
            super(id, inventory);
            this.owner = owner;
            this.target = target;
            var input = new ItemStack(Items.NAME_TAG);
            input.set(DataComponents.CUSTOM_NAME, Component.literal(title));
            setItemName(title);
            getSlot(0).set(input);
            createResult();
        }

        private static boolean isConfirmClick(ClickType click) {
            return click == ClickType.PICKUP || click == ClickType.QUICK_MOVE || click == ClickType.SWAP;
        }

        private void syncZeroCost() {
            if (owner.connection != null) {
                owner.connection.send(new ClientboundContainerSetDataPacket(containerId, 0, 0));
            }
        }

        private void syncExperience() {
            if (owner.connection != null) {
                owner.connection.send(new ClientboundSetExperiencePacket(
                        owner.experienceProgress, owner.totalExperience, owner.experienceLevel));
            }
        }

        private void clearSlots() {
            getSlot(0).set(ItemStack.EMPTY);
            resultSlots.setItem(0, ItemStack.EMPTY);
        }

        private void confirmRename() {
            if (target.rename.applyAsInt(title) != 0) {
                clearSlots();
                syncExperience();
                target.reopen.run();
            } else {
                sendAllDataToRemote();
                syncZeroCost();
                syncExperience();
            }
        }

        @Override
        public int getCost() {
            return 0;
        }

        @Override
        public boolean setItemName(String name) {
            title = name;
            return super.setItemName(name);
        }

        @Override
        public void createResult() {
            ItemStack output = getSlot(0).getItem().copy();
            if (!output.isEmpty() && title != null && !title.isBlank()) {
                output.set(DataComponents.CUSTOM_NAME, Component.literal(title));
            } else {
                output = ItemStack.EMPTY;
            }
            resultSlots.setItem(0, output);
            setMaximumCost(0);
            broadcastChanges();
            syncZeroCost();
        }

        @Override
        public void broadcastFullState() {
            setMaximumCost(0);
            super.broadcastFullState();
            syncZeroCost();
        }

        @Override
        protected boolean mayPickup(Player player, boolean hasStack) {
            return player == owner && hasStack;
        }

        @Override
        protected void onTake(Player player, ItemStack stack) {
            // Never delegate to vanilla AnvilMenu.onTake, which deducts experience levels.
            setMaximumCost(0);
            if (player == owner) {
                confirmRename();
            } else {
                clearSlots();
            }
        }

        @Override
        public void clicked(int slot, int button, ClickType click, Player player) {
            if (player != owner) return;
            if (slot == 2 && isConfirmClick(click) && getSlot(2).hasItem()) {
                confirmRename();
                return;
            }
            sendAllDataToRemote();
            syncZeroCost();
            syncExperience();
        }

        @Override
        public ItemStack quickMoveStack(Player player, int slot) {
            return ItemStack.EMPTY;
        }

        @Override
        public void removed(Player player) {
            clearSlots();
            super.removed(player);
            if (player == owner) syncExperience();
        }
    }
}
