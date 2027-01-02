package cs2_inventory_package;

import com.mojang.logging.LogUtils;
import java.util.List;
import java.util.Set;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import org.spongepowered.asm.service.MixinService;

/** Inspects optional targets without initializing game classes. Compiled separately into
 * each mod, outside the Mixin package so the plugin itself is safe to load at bootstrap. */
public class OptionalMixinPlugin implements IMixinConfigPlugin {
    private static final String SHADOW = "Lorg/spongepowered/asm/mixin/Shadow;";
    private static final String ACCESSOR = "Lorg/spongepowered/asm/mixin/gen/Accessor;";

    @Override public boolean shouldApplyMixin(String targetName, String mixinName) {
        if (targetName.startsWith("net.minecraft.")) return true;
        try {
            var provider = MixinService.getService().getBytecodeProvider();
            String reason = mismatch(provider.getClassNode(targetName), provider.getClassNode(mixinName));
            if (reason == null) return true;
            LogUtils.getLogger().warn("Skipping optional mixin {} for {}: {}", mixinName, targetName, reason);
        } catch (Exception | LinkageError failure) {
            LogUtils.getLogger().warn("Skipping optional mixin {} for {}: {}", mixinName, targetName, failure.toString());
        }
        return false;
    }

    static String mismatch(ClassNode target, ClassNode mixin) {
        if (target == null || mixin == null) return "class unavailable";
        for (var field : mixin.fields) {
            if (has(field.visibleAnnotations, SHADOW) || has(field.invisibleAnnotations, SHADOW)) {
                if (!field(target, field.name, field.desc, field.access)) return "missing shadow " + field.name;
            }
        }
        for (var method : mixin.methods) {
            if (has(method.visibleAnnotations, SHADOW) || has(method.invisibleAnnotations, SHADOW)) {
                if (target.methods.stream().noneMatch(m -> m.name.equals(method.name) && m.desc.equals(method.desc)))
                    return "missing shadow " + method.name;
            }
            if (method.visibleAnnotations == null) continue;
            for (var annotation : method.visibleAnnotations) {
                if (annotation.desc.equals(ACCESSOR)) {
                    // Accessors have no require option, so reject incompatible fields before apply.
                    var name = (String) value(annotation, "value");
                    var args = Type.getArgumentTypes(method.desc);
                    var type = args.length == 0 ? Type.getReturnType(method.desc) : args[0];
                    if (!field(target, name, type.getDescriptor(), method.access)) return "missing accessor " + name;
                }
                if (!(value(annotation, "method") instanceof List<?> selectors)) continue;
                if (selectors.contains("*")) {
                    if (!uniqueCall(target, method, value(annotation, "at")))
                        return "missing, ambiguous or incompatible invocation in " + method.name;
                } else if (selectors.stream().noneMatch(selector -> target.methods.stream()
                        .anyMatch(m -> selector.equals(m.name) || selector.equals(m.name + m.desc)))) {
                    // Optional callbacks on another supported API version may still be applicable.
                    LogUtils.getLogger().warn("Optional {} has no matching method {} on {}", mixin.name, selectors, target.name);
                }
            }
        }
        return null;
    }

    private static boolean field(ClassNode target, String name, String desc, int access) {
        return target.fields.stream().anyMatch(f -> f.name.equals(name) && f.desc.equals(desc)
                && ((f.access ^ access) & Opcodes.ACC_STATIC) == 0);
    }

    // A compiler may move the shot handler between synthetic methods. The invocation must
    // be unique, and the enclosing method must remain compatible with the callback.
    private static boolean uniqueCall(ClassNode target, MethodNode handler, Object at) {
        if (at instanceof List<?> points && points.size() == 1) at = points.getFirst();
        if (!(at instanceof AnnotationNode point) || !(value(point, "target") instanceof String expected)) return false;
        int matches = 0;
        for (var method : target.methods) {
            for (var instruction : method.instructions) {
                if (!(instruction instanceof MethodInsnNode call)
                        || !expected.equals("L" + call.owner + ";" + call.name + call.desc)) continue;
                if (++matches > 1 || (method.access & Opcodes.ACC_STATIC) != 0) return false;
                var returned = Type.getReturnType(method.desc);
                if (handler.desc.contains("/CallbackInfoReturnable;") && !returned.equals(Type.BOOLEAN_TYPE)) return false;
                if (handler.desc.contains("/CallbackInfo;") && !returned.equals(Type.VOID_TYPE)) return false;
            }
        }
        return matches == 1;
    }

    private static boolean has(List<AnnotationNode> annotations, String descriptor) {
        return annotations != null && annotations.stream().anyMatch(a -> a.desc.equals(descriptor));
    }

    private static Object value(AnnotationNode annotation, String key) {
        if (annotation.values != null) {
            for (int i = 0; i < annotation.values.size(); i += 2) {
                if (key.equals(annotation.values.get(i))) return annotation.values.get(i + 1);
            }
        }
        return null;
    }

    @Override public void onLoad(String mixinPackage) {}
    @Override public String getRefMapperConfig() { return null; }
    @Override public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}
    @Override public List<String> getMixins() { return null; }
    @Override public void preApply(String name, ClassNode target, String mixin, IMixinInfo info) {}
    @Override public void postApply(String name, ClassNode target, String mixin, IMixinInfo info) {}
}
