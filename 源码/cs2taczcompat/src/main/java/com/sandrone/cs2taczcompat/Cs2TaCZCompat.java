package com.sandrone.cs2taczcompat;

import com.mojang.logging.LogUtils;
import com.sandrone.cs2taczcompat.network.ChannelExclusionConfig;
import com.sandrone.cs2taczcompat.network.NetworkBypassRegistry;
import com.sandrone.cs2taczcompat.network.adapter.NebAdapter;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import org.slf4j.Logger;

@Mod(value = "cs2taczcompat", dist = Dist.DEDICATED_SERVER)
public final class Cs2TaCZCompat {
    public static final String TACZ_GUN_SCRIPT = "com.tacz.guns.item.ModernKineticGunScriptAPI";
    private static final Logger LOGGER = LogUtils.getLogger();

    public Cs2TaCZCompat() {
        NeoForge.EVENT_BUS.addListener(Cs2TaCZCompat::verifyStartup);
    }

    private static void verifyStartup(ServerAboutToStartEvent event) {
        verifyFireNotificationPatch();
        ChannelExclusionConfig config = NetworkBypassRegistry.reload();
        LOGGER.info("[cs2taczcompat] Network channel exclusion config loaded from {} (enabled={}, entries={}).",
                config.sourcePath().getFileName(), config.enabled(), config.entries());
        NebAdapter.verifyAndLogAtStartup();
    }

    private static void verifyFireNotificationPatch() {
        try {
            // Resolve the target before logins so the required injection is checked at startup.
            Class.forName(TACZ_GUN_SCRIPT, false, Cs2TaCZCompat.class.getClassLoader());
        } catch (ClassNotFoundException exception) {
            throw new IllegalStateException("Cannot apply the TaCZ fire notification snapshot patch", exception);
        }
        var taczVersion = ModList.get().getModContainerById("tacz").orElseThrow().getModInfo().getVersion();
        LOGGER.info("TaCZ {} fire notification snapshot patch is active.", taczVersion);
    }
}
