package dev.mccheat.attach;

import org.objectweb.asm.*;
import org.objectweb.asm.commons.GeneratorAdapter;
import org.objectweb.asm.commons.Method;
import org.objectweb.asm.tree.*;

import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Retransformation changes method bodies only, including on an unmodified JVM. */
final class RuntimeHooks implements ClassFileTransformer {
    private record Site(String target, String method, String descriptor, String at) { }
    private final PayloadClassLoader payload;
    private final Map<Site, List<HookDispatch.Handler>> pending = new LinkedHashMap<>();
    private final Map<Site, Integer> groups = new LinkedHashMap<>();
    private final List<Class<?>> targets = new ArrayList<>();
    private final Instrumentation instrumentation;
    private volatile Throwable failure;
    private boolean installed;

    RuntimeHooks(PayloadClassLoader payload, Instrumentation instrumentation) throws Exception {
        this.payload = payload;
        this.instrumentation = instrumentation;
        for (ClassNode mixin : payload.mixins.values()) {
            String owner = PayloadClassLoader.target(mixin);
            for (MethodNode method : mixin.methods) {
                AnnotationNode inject = PayloadClassLoader.annotation(method.visibleAnnotations,
                        "Lorg/spongepowered/asm/mixin/injection/Inject;");
                if (inject == null) continue;
                Object points = PayloadClassLoader.value(inject, "at");
                if (!(points instanceof List<?> list) || list.size() != 1 || !(list.getFirst() instanceof AnnotationNode point))
                    throw new IllegalStateException("Unsupported runtime injection point in " + mixin.name);
                String at = (String) PayloadClassLoader.value(point, "value");
                if (!List.of("HEAD", "TAIL", "RETURN").contains(at)) throw new IllegalStateException("Unsupported hook position " + at);
                Object selectors = PayloadClassLoader.value(inject, "method");
                if (!(selectors instanceof List<?> names)) throw new IllegalStateException("Missing hook selector");
                for (Object selector : names) {
                    RuntimeMappings.Member member = payload.mappings.method(owner, selector.toString());
                    boolean instance = (method.access & Opcodes.ACC_STATIC) == 0;
                    int count = Type.getArgumentTypes(method.desc).length - 1;
                    int targetCount = Type.getArgumentTypes(member.descriptor()).length;
                    if (count != 0 && count != targetCount) throw new IllegalStateException("Unsupported captured hook arguments");
                    String descriptor = instance ? PayloadClassLoader.withSelf(method.desc) : method.desc;
                    Class<?> helper = payload.loadClass(mixin.name.replace('/', '.'));
                    Class<?>[] types = MethodType.fromMethodDescriptorString(payload.mappings.mapMethodDesc(descriptor), payload).parameterArray();
                    var callback = helper.getDeclaredMethod(method.name, types);
                    var handle = MethodHandles.publicLookup().unreflect(callback);
                    Site site = new Site(payload.mappings.map(owner), member.mapped(),
                            payload.mappings.mapMethodDesc(member.descriptor()), at);
                    pending.computeIfAbsent(site, ignored -> new ArrayList<>()).add(new HookDispatch.Handler(handle, instance, count > 0));
                }
            }
        }
        // Assign local identifiers for preflight; publish handles only after all
        // target classes validate, so a rejected payload cannot retain its loader.
        int provisional = -1;
        for (Site site : pending.keySet()) groups.put(site, provisional--);
        for (String name : groups.keySet().stream().map(Site::target).distinct().toList()) {
            Class<?> target = Class.forName(name.replace('/', '.'), false, payload.getParent());
            if (!instrumentation.isModifiableClass(target)) throw new IllegalStateException("The JVM cannot update " + name);
            targets.add(target);
            try (var stream = payload.getParent().getResourceAsStream(name + ".class")) {
                if (stream == null) throw new IllegalStateException("Missing game bytecode for " + name);
                patch(name, stream.readAllBytes());
            }
        }
        if (groups.isEmpty()) throw new IllegalStateException("The payload contains no runtime hooks");
        for (var entry : pending.entrySet()) groups.put(entry.getKey(), HookDispatch.register(entry.getValue()));
    }

    void install() throws Exception {
        instrumentation.addTransformer(this, true);
        installed = true;
        instrumentation.retransformClasses(targets.toArray(Class<?>[]::new));
        if (failure != null) throw new IllegalStateException("The game's bytecode does not match this client", failure);
    }

    void rollback() throws Exception {
        HookDispatch.enabled = false;
        if (installed) {
            instrumentation.removeTransformer(this);
            instrumentation.retransformClasses(targets.toArray(Class<?>[]::new));
            installed = false;
        }
        for (int id : groups.values()) HookDispatch.unregister(id);
    }

    int count() { return groups.size(); }

    @Override public byte[] transform(ClassLoader loader, String name, Class<?> redefined,
                                     ProtectionDomain domain, byte[] bytes) {
        if (loader != payload.getParent() || groups.keySet().stream().noneMatch(site -> site.target.equals(name))) return null;
        try { return patch(name, bytes); }
        catch (Throwable problem) { failure = problem; return null; }
    }

    private byte[] patch(String name, byte[] bytes) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, ClassReader.SKIP_FRAMES);
        int found = 0;
        for (MethodNode method : node.methods) {
            List<Map.Entry<Site, Integer>> hooks = groups.entrySet().stream()
                    .filter(entry -> entry.getKey().target.equals(name) && entry.getKey().method.equals(method.name)
                            && entry.getKey().descriptor.equals(method.desc)).toList();
            if (hooks.isEmpty()) continue;
            if ((method.access & (Opcodes.ACC_NATIVE | Opcodes.ACC_ABSTRACT)) != 0)
                throw new IllegalStateException("Cannot hook native or abstract method " + name + "." + method.name);
            AbstractInsnNode[] original = method.instructions.toArray();
            AbstractInsnNode lastReturn = null;
            for (AbstractInsnNode instruction : original) if (returns(instruction)) lastReturn = instruction;
            for (var entry : hooks) {
                Site site = entry.getKey();
                if (site.at.equals("HEAD")) method.instructions.insert(snippet(method, entry.getValue(), true));
                else {
                    boolean matched = false;
                    for (AbstractInsnNode instruction : original) {
                        if (returns(instruction) && (site.at.equals("RETURN") || instruction == lastReturn)) {
                            method.instructions.insertBefore(instruction, snippet(method, entry.getValue(), false));
                            matched = true;
                        }
                    }
                    if (!matched) throw new IllegalStateException("Missing return instruction for " + name + "." + method.name);
                }
                found++;
            }
        }
        long expected = groups.keySet().stream().filter(site -> site.target.equals(name)).count();
        if (found != expected) throw new IllegalStateException("Runtime hook mismatch for " + name + ": " + found + "/" + expected);
        ClassWriter writer = payload.writer();
        node.accept(writer);
        return writer.toByteArray();
    }

    private static boolean returns(AbstractInsnNode instruction) {
        return instruction.getOpcode() >= Opcodes.IRETURN && instruction.getOpcode() <= Opcodes.RETURN;
    }

    private static InsnList snippet(MethodNode target, int group, boolean head) {
        MethodNode code = new MethodNode();
        GeneratorAdapter generator = new GeneratorAdapter(code, target.access, target.name, target.desc);
        Type result = Type.getReturnType(target.desc);
        boolean returns = !result.equals(Type.VOID_TYPE);
        int valueSlot = target.maxLocals;
        int callbackSlot = valueSlot + 2;
        target.maxLocals = callbackSlot + 1;
        if (!head && returns) generator.visitVarInsn(result.getOpcode(Opcodes.ISTORE), valueSlot);
        generator.push(group);
        if ((target.access & Opcodes.ACC_STATIC) == 0) generator.loadThis(); else generator.visitInsn(Opcodes.ACONST_NULL);
        generator.loadArgArray();
        if (!head && returns) {
            generator.visitVarInsn(result.getOpcode(Opcodes.ILOAD), valueSlot);
            generator.box(result);
        } else if (returns && result.getSort() <= Type.DOUBLE) {
            switch (result.getSort()) {
                case Type.LONG -> generator.push(0L);
                case Type.DOUBLE -> generator.push(0D);
                case Type.FLOAT -> generator.push(0F);
                default -> generator.push(0);
            }
            generator.box(result);
        } else generator.visitInsn(Opcodes.ACONST_NULL);
        generator.push(returns);
        if (head) {
            generator.invokeStatic(Type.getType(HookDispatch.class), new Method("head",
                    "(ILjava/lang/Object;[Ljava/lang/Object;Ljava/lang/Object;Z)Ldev/mccheat/attach/HookCallback;"));
            generator.visitVarInsn(Opcodes.ASTORE, callbackSlot);
            generator.visitVarInsn(Opcodes.ALOAD, callbackSlot);
            generator.invokeVirtual(Type.getType(HookCallback.class), new Method("isCancelled", "()Z"));
            Label proceed = generator.newLabel();
            generator.ifZCmp(GeneratorAdapter.EQ, proceed);
            if (returns) {
                generator.visitVarInsn(Opcodes.ALOAD, callbackSlot);
                generator.checkCast(Type.getType(HookReturn.class));
                generator.invokeVirtual(Type.getType(HookReturn.class), new Method("getReturnValue", "()Ljava/lang/Object;"));
                generator.unbox(result);
            }
            generator.returnValue();
            generator.mark(proceed);
        } else {
            generator.invokeStatic(Type.getType(HookDispatch.class), new Method("finish",
                    "(ILjava/lang/Object;[Ljava/lang/Object;Ljava/lang/Object;Z)Ljava/lang/Object;"));
            if (returns) generator.unbox(result); else generator.pop();
        }
        return code.instructions;
    }
}
