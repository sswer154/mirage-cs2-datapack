package com.sandrone.cs2shop;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.server.level.ServerPlayer;

public final class LobbyPickerAccess {
    record Option(String name, String action, boolean selected, String status, List<String> detail) {
        Option(String name, String action, boolean selected) { this(name, action, selected, "", List.of()); }
    }
    private record Session(int token, WeakReference<ShopMenu> menu, String title, List<Option> options) {}
    private static final Map<ServerPlayer, Session> SESSIONS = new WeakHashMap<>();

    private LobbyPickerAccess() {}

    static boolean supported(ServerPlayer player) {
        try {
            return (boolean) Class.forName("com.sandrone.cs2ai.LobbyPickerWire")
                    .getMethod("supported", ServerPlayer.class).invoke(null, player);
        } catch (ReflectiveOperationException | LinkageError unavailable) {
            return false;
        }
    }

    static void forget(ServerPlayer player) {
        SESSIONS.remove(player);
    }

    static int open(ServerPlayer player, String title, List<Option> options) {
        if (!(player.containerMenu instanceof ShopMenu menu) || options.isEmpty() || !supported(player)) return 0;
        int token = player.getRandom().nextInt(1, Integer.MAX_VALUE);
        return send(player, menu, title, options, token, false);
    }

    static void refreshCatalog(ServerPlayer player, List<ShopDefinition.ShopEntry> modes) {
        var session = SESSIONS.get(player);
        if (session == null || session.menu().get() != player.containerMenu
                || !(player.containerMenu instanceof ShopMenu menu)) return;
        boolean top = session.title().equals("选择模式");
        if (top && modes.isEmpty() || !top && !session.title().equals("合作 PvE")) return;
        var options = new java.util.ArrayList<Option>();
        if (top) options.addAll(LobbyMenu.modeOptions(LobbyMenu.displayedMode(player), modes));
        options.addAll(PveCatalog.search(player));
        // An update under the same token may change labels, never the meaning
        // of an index already sent to the client. Map changes require a reopen.
        if (options.size() != session.options().size()) return;
        for (int i = 0; i < options.size(); i++)
            if (!options.get(i).action().equals(session.options().get(i).action())) return;
        if (!session.options().equals(options)) send(player, menu, session.title(), options, session.token(), true);
    }

    private static int send(ServerPlayer player, ShopMenu menu, String title, List<Option> options, int token, boolean update) {
        var data = new CompoundTag();
        data.putBoolean("update", update);
        data.putInt("token", token);
        data.putInt("container", menu.containerId);
        data.putString("title", title);
        var rows = new ListTag();
        var details = new ListTag();
        for (int index = 0; index < options.size(); index++) {
            var option = options.get(index);
            rows.add(StringTag.valueOf(option.name() + (option.status().isBlank() ? "" : " · " + option.status())));
            details.add(StringTag.valueOf(String.join("\n", option.detail())));
            if (option.selected()) data.putString("current", Integer.toString(index));
        }
        data.put("choices", rows);
        data.put("details", details);
        try {
            Class.forName("com.sandrone.cs2ai.LobbyPickerWire").getMethod("open", ServerPlayer.class, CompoundTag.class)
                    .invoke(null, player, data);
            SESSIONS.put(player, new Session(token, new WeakReference<>(menu), title, List.copyOf(options)));
            return 1;
        } catch (ReflectiveOperationException | LinkageError unavailable) {
            return 0;
        }
    }

    public static void select(ServerPlayer player, int token, int index) {
        var session = SESSIONS.get(player);
        if (session == null || session.token() != token || session.menu().get() != player.containerMenu
                || index < 0 || index >= session.options().size()) return;
        forget(player);
        LobbyMenu.click(player, session.options().get(index).action());
    }
}
