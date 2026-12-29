package com.sandrone.cs2footsteps;

import com.sandrone.cs2footsteps.GrenadeThrowPayload.Action;
import com.sandrone.cs2footsteps.GrenadeThrowPayload.ThrowStrength;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.phys.HitResult;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

/**
 * 客户端三键拉环投掷控制器：拦截主手原版挥手/雪球预测，并渲染极简力度提示。
 */
final class GrenadeThrowClient {
    private static final int COLOR_HIGH = 0xFFF2D08A;
    private static final int COLOR_MID = 0xFF7CE8FF;
    private static final int COLOR_LOW = 0xFF9BE89B;
    private static final int BACKDROP = 0x8810141A;

    private static final GrenadeThrowInput INPUT = new GrenadeThrowInput();
    private static boolean rmbAuthorized;

    private GrenadeThrowClient() {
    }

    static void register() {
        var bus = NeoForge.EVENT_BUS;
        bus.addListener(GrenadeThrowClient::onInteraction);
        bus.addListener(GrenadeThrowClient::onRightClickItem);
        bus.addListener(GrenadeThrowClient::onClientTick);
        bus.addListener(GrenadeThrowClient::onRenderGui);
        bus.addListener((ClientPlayerNetworkEvent.LoggingOut e) -> reset());
        bus.addListener((LevelEvent.Unload e) -> {
            if (e.getLevel().isClientSide()) {
                reset();
            }
        });
    }

    private static void reset() {
        INPUT.reset();
        rmbAuthorized = false;
    }

    static boolean isThrowableGrenade(ItemStack stack) {
        return itemKey(stack) != null;
    }

    static String itemKey(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !stack.is(Items.SNOWBALL)) {
            return null;
        }
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) {
            return null;
        }
        CompoundTag tag = data.copyTag();
        if (tag.contains("cs2_bomb") || "medical".equals(tag.getString("cs2_type"))) {
            return null;
        }
        String util = tag.getString("cs2_util");
        if (!GrenadeThrowInput.grenadeUtil(util)) {
            return null;
        }
        return util + "|" + (tag.getBoolean("cs2_raid") ? "1" : "0");
    }

    private static boolean channelReady(Minecraft mc) {
        return mc.getConnection() != null
                && NetworkRegistry.hasChannel(mc.getConnection(), GrenadeThrowPayload.TYPE.id());
    }

    static void onServerPayload(GrenadeThrowPayload payload) {
        if (payload.action() != Action.CANCEL) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        boolean leftDown = mc.options.keyAttack.isDown();
        boolean rightDown = mc.options.keyUse.isDown();
        INPUT.onServerCancel(payload.seq(), leftDown || rightDown);
        if (!rightDown) {
            rmbAuthorized = false;
        }
    }

    private static void onInteraction(InputEvent.InteractionKeyMappingTriggered event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.screen != null || mc.getOverlay() != null
                || mc.player.isSpectator() || !mc.player.isAlive()
                || !channelReady(mc) || !isThrowableGrenade(mc.player.getMainHandItem())) {
            return;
        }
        if (event.isAttack()) {
            INPUT.press(mc.player.getInventory().selected, itemKey(mc.player.getMainHandItem()), true);
            event.setSwingHand(false);
            event.setCanceled(true);
            return;
        }
        if (event.isUseItem()) {
            boolean worldTarget = mc.hitResult != null && mc.hitResult.getType() != HitResult.Type.MISS;
            if (event.getHand() == InteractionHand.OFF_HAND
                    || INPUT.isPinned()
                    || mc.options.keyAttack.isDown()
                    || !worldTarget) {
                if (event.getHand() == InteractionHand.MAIN_HAND) {
                    INPUT.press(mc.player.getInventory().selected, itemKey(mc.player.getMainHandItem()), false);
                }
                event.setSwingHand(false);
                event.setCanceled(true);
            }
        }
    }

    private static void onRightClickItem(PlayerInteractEvent.RightClickItem event) {
        Minecraft mc = Minecraft.getInstance();
        if (!event.getLevel().isClientSide() || event.getEntity() != mc.player
                || event.getHand() != InteractionHand.MAIN_HAND
                || !channelReady(mc) || !isThrowableGrenade(event.getItemStack())) {
            return;
        }
        event.setCanceled(true);
        INPUT.press(mc.player.getInventory().selected, itemKey(event.getItemStack()), false);
        event.setCancellationResult(InteractionResult.FAIL);
        rmbAuthorized = true;
    }

    private static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || !channelReady(mc)) {
            reset();
            return;
        }
        boolean screenFree = mc.screen == null && mc.getOverlay() == null && mc.mouseHandler.isMouseGrabbed();
        boolean leftDown = mc.options.keyAttack.isDown();
        boolean rightDown = mc.options.keyUse.isDown();
        if (!screenFree || !rightDown) {
            rmbAuthorized = false;
        } else if (mc.hitResult == null || mc.hitResult.getType() == HitResult.Type.MISS) {
            rmbAuthorized = true;
        }
        ItemStack held = mc.player.getMainHandItem();
        String key = itemKey(held);
        boolean eligible = screenFree && !mc.player.isSpectator() && mc.player.isAlive() && key != null;
        boolean onCooldown = eligible && mc.player.getCooldowns().isOnCooldown(held.getItem());
        int slot = mc.player.getInventory().selected;
        INPUT.sample(eligible, onCooldown, slot, key, leftDown, rightDown, rmbAuthorized,
                decision -> PacketDistributor.sendToServer(new GrenadeThrowPayload(
                        decision.action(), decision.seq(), decision.slot(), decision.strength())));
    }

    private static void onRenderGui(RenderGuiEvent.Post event) {
        if (!INPUT.isPinned()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.screen != null || mc.options.hideGui || !channelReady(mc)) {
            return;
        }
        ThrowStrength strength = INPUT.currentStrength();
        String label = GrenadeThrowInput.hudLabel(strength);
        int color = switch (strength) {
            case HIGH -> COLOR_HIGH;
            case MID -> COLOR_MID;
            case LOW -> COLOR_LOW;
        };
        var gui = event.getGuiGraphics();
        int width = mc.font.width(label);
        int x = (gui.guiWidth() - width) / 2;
        int y = gui.guiHeight() / 2 + 14;
        gui.fill(x - 4, y - 2, x + width + 4, y + 10, BACKDROP);
        gui.drawString(mc.font, label, x, y, color, true);
    }
}
