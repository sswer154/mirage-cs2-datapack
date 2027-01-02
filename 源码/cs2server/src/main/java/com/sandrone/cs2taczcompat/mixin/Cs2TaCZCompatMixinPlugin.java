package com.sandrone.cs2taczcompat.mixin;

import com.mojang.logging.LogUtils;
import com.sandrone.cs2taczcompat.network.adapter.NebAdapter;
import java.util.List;
import java.util.Set;
import net.neoforged.fml.loading.FMLLoader;
import net.neoforged.fml.loading.moddiscovery.ModFileInfo;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;
import org.slf4j.Logger;
import com.sandrone.cs2grenade.OptionalMixinPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import org.spongepowered.asm.service.MixinService;

/**
 * Gates optional third-party network adapter mixins on mod presence, version match, and target bytecode signature (#603).
 */
public final class Cs2TaCZCompatMixinPlugin extends OptionalMixinPlugin {
    private static final Logger LOGGER = LogUtils.getLogger();

    @Override
    public void onLoad(String mixinPackage) {}

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (!NebAdapter.MIXIN_CLASS.equals(mixinClassName)) {
            return super.shouldApplyMixin(targetClassName, mixinClassName);
        }
        return checkNebTarget();
    }

    private boolean checkNebTarget() {
        var modList = FMLLoader.getLoadingModList();
        if (modList == null) {
            NebAdapter.markNotInstalled();
            return false;
        }
        ModFileInfo fileInfo = modList.getModFileById(NebAdapter.MOD_ID);
        if (fileInfo == null) {
            NebAdapter.markNotInstalled();
            return false;
        }
        String version = fileInfo.getMods().stream()
                .filter(mod -> NebAdapter.MOD_ID.equals(mod.getModId()))
                .map(mod -> mod.getVersion().toString())
                .findFirst()
                .orElse("");
        if (!isSupportedNebVersion(version)) {
            NebAdapter.markVersionMismatch(version);
            LOGGER.warn("[cs2taczcompat] {}", NebAdapter.detail());
            return false;
        }
        try {
            ClassNode node = MixinService.getService().getBytecodeProvider().getClassNode(NebAdapter.TARGET_CLASS);
            boolean hasMethod = false;
            if (node != null && node.methods != null) {
                for (MethodNode method : node.methods) {
                    if (NebAdapter.TARGET_METHOD_NAME.equals(method.name)
                            && NebAdapter.TARGET_METHOD_DESC.equals(method.desc)) {
                        hasMethod = true;
                        break;
                    }
                }
            }
            if (!hasMethod) {
                NebAdapter.markSignatureMismatch(version,
                        "missing " + NebAdapter.TARGET_METHOD_NAME + NebAdapter.TARGET_METHOD_DESC);
                LOGGER.warn("[cs2taczcompat] {}", NebAdapter.detail());
                return false;
            }
        } catch (Throwable error) {
            NebAdapter.markSignatureMismatch(version, error.getClass().getSimpleName());
            LOGGER.warn("[cs2taczcompat] {}", NebAdapter.detail());
            return false;
        }
        NebAdapter.markScheduled(version);
        return true;
    }

    private static boolean isSupportedNebVersion(String version) {
        return version != null && (version.equals(NebAdapter.TARGET_VERSION)
                || version.startsWith(NebAdapter.TARGET_VERSION + "+")
                || version.startsWith(NebAdapter.TARGET_VERSION + "-"));
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
        if (NebAdapter.MIXIN_CLASS.equals(mixinClassName) && NebAdapter.TARGET_CLASS.equals(targetClassName)) {
            NebAdapter.markInjected();
        }
    }
}
