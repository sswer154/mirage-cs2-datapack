package com.sandrone.cs2taczcompat.network.adapter;

import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

/**
 * Tracks optional NotEnoughBandwidth (modId "nebw", version 0.3.18+prototype+teacon) adapter state (#603).
 */
public final class NebAdapter {
    public static final String MOD_ID = "nebw";
    public static final String TARGET_VERSION = "0.3.18";
    public static final String TARGET_CLASS = "cn.ussshenzhou.notenoughbandwidth.network.NetworkManager";
    public static final String TARGET_METHOD_NAME = "onSendPacket";
    public static final String TARGET_METHOD_DESC = "(Lnet/minecraft/network/Connection;Lnet/minecraft/network/protocol/Packet;)Z";
    public static final String MIXIN_CLASS = "com.sandrone.cs2taczcompat.mixin.NebNetworkManagerMixin";

    private static final Logger LOGGER = LogUtils.getLogger();

    public enum Status {
        NOT_INSTALLED,
        VERSION_MISMATCH,
        SIGNATURE_MISMATCH,
        INJECTION_SCHEDULED,
        INJECTED
    }

    private static volatile Status status = Status.NOT_INSTALLED;
    private static volatile String detectedVersion = "";
    private static volatile String detail = "NotEnoughBandwidth (nebw) not installed; adapter skipped.";

    private NebAdapter() {}

    public static void markNotInstalled() {
        status = Status.NOT_INSTALLED;
        detectedVersion = "";
        detail = "NotEnoughBandwidth (nebw) not installed; adapter skipped.";
    }

    public static void markVersionMismatch(String version) {
        status = Status.VERSION_MISMATCH;
        detectedVersion = version == null ? "" : version;
        detail = "NotEnoughBandwidth version mismatch (detected=" + detectedVersion
                + ", expected=" + TARGET_VERSION + "); adapter skipped safely without forcing injection.";
    }

    public static void markSignatureMismatch(String version, String reason) {
        status = Status.SIGNATURE_MISMATCH;
        detectedVersion = version == null ? "" : version;
        detail = "NotEnoughBandwidth " + detectedVersion + " target signature mismatch (" + reason
                + "); adapter skipped safely.";
    }

    public static void markScheduled(String version) {
        status = Status.INJECTION_SCHEDULED;
        detectedVersion = version == null ? "" : version;
        detail = "NotEnoughBandwidth " + detectedVersion + " matched; bypass mixin scheduled.";
    }

    public static void markInjected() {
        status = Status.INJECTED;
        detail = "NotEnoughBandwidth " + detectedVersion + " bypass adapter injected into " + TARGET_CLASS + "." + TARGET_METHOD_NAME + ".";
    }

    public static Status status() {
        return status;
    }

    public static String detectedVersion() {
        return detectedVersion;
    }

    public static String detail() {
        return detail;
    }

    public static void verifyAndLogAtStartup() {
        if (status == Status.INJECTION_SCHEDULED) {
            try {
                // Force-load target class before player login so mixin transformation runs and is verified.
                Class.forName(TARGET_CLASS, false, NebAdapter.class.getClassLoader());
            } catch (ClassNotFoundException | LinkageError error) {
                LOGGER.warn("[cs2taczcompat] Failed to load {} while verifying NEB adapter: {}", TARGET_CLASS, error.toString());
            }
        }
        switch (status) {
            case INJECTED -> LOGGER.info("[cs2taczcompat] {}", detail);
            case NOT_INSTALLED -> LOGGER.info("[cs2taczcompat] {}", detail);
            case VERSION_MISMATCH, SIGNATURE_MISMATCH -> LOGGER.warn("[cs2taczcompat] {}", detail);
            case INJECTION_SCHEDULED -> LOGGER.warn(
                    "[cs2taczcompat] NotEnoughBandwidth {} matched, but mixin postApply did not confirm injection into {}.",
                    detectedVersion, TARGET_CLASS);
        }
    }
}
