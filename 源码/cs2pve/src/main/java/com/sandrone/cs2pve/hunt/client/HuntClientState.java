package com.sandrone.cs2pve.hunt.client;

import com.sandrone.cs2pve.hunt.HuntTelegraph;
import com.sandrone.cs2pve.hunt.HuntWire;
import java.util.List;

/** Client-side state mirror for Hunt HUD & ground telegraphs. */
public final class HuntClientState {
    private static volatile HuntWire.HudPayload hud = HuntWire.HudPayload.CLEAR;
    private static volatile List<HuntTelegraph> telegraphs = List.of();

    public static HuntWire.HudPayload hud() { return hud; }
    public static List<HuntTelegraph> telegraphs() { return telegraphs; }

    public static void updateHud(HuntWire.HudPayload next) {
        hud = next == null ? HuntWire.HudPayload.CLEAR : next;
        if (!hud.active()) HuntHudClient.clearHit();
    }

    public static void updateTelegraphs(List<HuntTelegraph> next) {
        telegraphs = next == null ? List.of() : List.copyOf(next);
    }

    public static void clear() {
        updateHud(HuntWire.HudPayload.CLEAR);
        telegraphs = List.of();
    }

    private HuntClientState() {}
}
