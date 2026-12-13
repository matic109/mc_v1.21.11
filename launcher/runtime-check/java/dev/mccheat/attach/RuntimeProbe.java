package dev.mccheat.attach;

import java.lang.instrument.Instrumentation;
import java.nio.file.Path;
import java.util.jar.JarFile;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.commons.ClassRemapper;

/** Test-only agent; excluded from both embedded executable resources. */
public final class RuntimeProbe {
    private static Instrumentation testInstrumentation;

    public static void premain(String options, Instrumentation instrumentation) {
        testInstrumentation = instrumentation;
    }

    public static void main(String[] arguments) throws Exception {
        if (arguments.length != 2) throw new IllegalArgumentException("Expected process ID and output directory");
        if (arguments[0].equals("--inactive")) {
            var target = com.sun.tools.attach.VirtualMachine.attach(arguments[1]);
            try {
                var properties = target.getSystemProperties();
                if (properties.containsKey("matictf.runtime.hooks") || properties.containsKey("matictf.runtime.namespace"))
                    throw new AssertionError("Cancelled loading installed an active runtime");
                for (String name : properties.stringPropertyNames()) {
                    if (name.startsWith("matictf.attach.") && properties.getProperty(name).startsWith("OK|"))
                        throw new AssertionError("Cancelled loading activated the client");
                }
                System.out.println("PASS: cancelled loading left the game inactive and responsive");
            } finally { target.detach(); }
            return;
        }
        if (arguments[0].equals("--isolation")) {
            RuntimeBridgeCheck.run(Path.of(arguments[1]), testInstrumentation);
            return;
        }
        if (arguments[0].equals("--preflight")) {
            Instrumentation verifier = (Instrumentation) java.lang.reflect.Proxy.newProxyInstance(
                    RuntimeProbe.class.getClassLoader(), new Class<?>[]{Instrumentation.class},
                    (proxy, method, values) -> {
                        if (method.getName().equals("isModifiableClass")) return true;
                        throw new UnsupportedOperationException(method.getName());
                    });
            try (PayloadClassLoader payload = new PayloadClassLoader(Path.of(arguments[1]), "official", RuntimeProbe.class.getClassLoader());
                 JarFile jar = new JarFile(arguments[1])) {
                RuntimeHooks hooks = new RuntimeHooks(payload, verifier);
                int count = 0;
                for (var entry : java.util.Collections.list(jar.entries())) {
                    if (!entry.getName().startsWith("dev/mccheat/") || !entry.getName().endsWith(".class")) continue;
                    String name = entry.getName().substring(0, entry.getName().length() - 6).replace('/', '.');
                    payload.loadClass(name).getDeclaredMethods();
                    count++;
                }
                System.out.println("PASS: verified " + count + " payload classes and " + hooks.count() + " vanilla runtime hooks");
            }
            return;
        }
        var target = com.sun.tools.attach.VirtualMachine.attach(arguments[0]);
        try {
            Path agent = Path.of(RuntimeProbe.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            target.loadAgent(agent.toString(), arguments[1]);
        } finally { target.detach(); }
    }

    public static void agentmain(String output, Instrumentation instrumentation) throws Exception {
        var field = RuntimeAgent.class.getDeclaredField("payload");
        field.setAccessible(true);
        PayloadClassLoader payload = (PayloadClassLoader) field.get(null);
        if (payload == null || !HookDispatch.enabled) throw new IllegalStateException("No runtime client is active");
        boolean vanilla = System.getProperty("matictf.runtime.namespace", "").equals("official");
        for (Class<?> type : instrumentation.getAllLoadedClasses()) {
            if (vanilla && (type.getName().startsWith("net.fabricmc.loader.") || type.getName().startsWith("net.fabricmc.fabric.")))
                throw new AssertionError("Vanilla verification loaded Fabric: " + type.getName());
        }
        for (String name : new String[]{"HookDispatch", "HookCallback", "HookReturn", "HookDispatch$Handler"}) {
            Class<?> shared = Class.forName("dev.mccheat.attach." + name, false, null);
            if (payload.getParent().loadClass(shared.getName()) != shared || payload.loadClass(shared.getName()) != shared)
                throw new AssertionError("Game and payload do not share the bootstrap bridge: " + name);
        }
        if (output.startsWith("snapshot|")) {
            var activation = payload.loadClass("dev.mccheat.InjectionBridge").getDeclaredField("activationCount");
            activation.setAccessible(true);
            var handlers = HookDispatch.class.getDeclaredField("HANDLERS");
            handlers.setAccessible(true);
            var groups = (java.util.Map<?, ?>) handlers.get(null);
            int hooks = Integer.parseInt(System.getProperty("matictf.runtime.hooks"));
            if (activation.getInt(null) != 1 || groups.size() != hooks
                    || System.getProperty("matictf.runtime.failure") != null) {
                throw new AssertionError("Runtime activation/hook state is not healthy");
            }
            java.nio.file.Files.writeString(Path.of(output.substring("snapshot|".length())),
                    "activationCount=" + activation.getInt(null) + "\nnamespace="
                            + System.getProperty("matictf.runtime.namespace") + "\nhooks=" + hooks
                            + "\ngroups=" + groups.keySet().stream().map(Object::toString).sorted().toList() + "\n");
            return;
        }
        Path self = Path.of(RuntimeProbe.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        ClassLoader testLoader = new ClassLoader(payload) {
            @Override protected Class<?> findClass(String name) throws ClassNotFoundException {
                try (JarFile jar = new JarFile(self.toFile())) {
                    var entry = jar.getJarEntry(name.replace('.', '/') + ".class");
                    if (entry == null) throw new ClassNotFoundException(name);
                    try (var stream = jar.getInputStream(entry)) {
                        var writer = payload.writer();
                        new ClassReader(stream).accept(new ClassRemapper(writer, payload.mappings), ClassReader.SKIP_FRAMES);
                        byte[] bytes = writer.toByteArray();
                        return defineClass(name, bytes, 0, bytes.length);
                    }
                } catch (Exception failure) { throw new ClassNotFoundException(name, failure); }
            }
        };
        if (output.startsWith("pearl|") || output.startsWith("mace|")) {
            if (!instrumentation.isRetransformClassesSupported()) {
                throw new IllegalStateException("Runtime probe requires Can-Retransform-Classes: true in its agent manifest");
            }
            String[] paths = output.split("\\|", -1);
            if (paths.length != 3) throw new IllegalArgumentException("Expected mode|root|output");
            Class<?> check = testLoader.loadClass(output.startsWith("mace|")
                    ? "dev.mccheat.check.LiveMaceClient" : "dev.mccheat.runtimecheck.RuntimePearlCheck");
            check.getMethod("start", String.class, String.class).invoke(null, paths[1], paths[2]);
            var handle = java.lang.invoke.MethodHandles.publicLookup().unreflect(check.getMethod("endTick", HookCallback.class));
            int group = HookDispatch.register(java.util.List.of(new HookDispatch.Handler(handle, false, false)));
            boolean mace = output.startsWith("mace|");
            int opportunityGroup = mace ? HookDispatch.register(java.util.List.of(new HookDispatch.Handler(
                    java.lang.invoke.MethodHandles.publicLookup().unreflect(check.getMethod("opportunity", HookCallback.class)),
                    false, false))) : -1;
            int beforeActionsGroup = mace ? HookDispatch.register(java.util.List.of(new HookDispatch.Handler(
                    java.lang.invoke.MethodHandles.publicLookup().unreflect(check.getMethod("beforeActions", HookCallback.class)),
                    false, false))) : -1;
            String owner = payload.mappings.map("net/minecraft/client/MinecraftClient");
            var method = payload.mappings.method("net/minecraft/client/MinecraftClient", "tick");
            java.lang.instrument.ClassFileTransformer observer = new java.lang.instrument.ClassFileTransformer() {
                @Override public byte[] transform(ClassLoader loader, String name, Class<?> type,
                                                   java.security.ProtectionDomain domain, byte[] bytes) {
                    boolean opportunity = mace && loader == payload && name.equals("dev/mccheat/AutoMaceModule");
                    boolean beforeActions = mace && loader == payload && name.equals("dev/mccheat/ClientFeatures");
                    if (!opportunity && !beforeActions && (loader != payload.getParent() || !owner.equals(name))) return null;
                    var node = new org.objectweb.asm.tree.ClassNode();
                    new ClassReader(bytes).accept(node, 0);
                    int patched = 0;
                    for (var target : node.methods) {
                        if (beforeActions) {
                            if (!target.name.equals("tick")) continue;
                            var code = new org.objectweb.asm.tree.InsnList();
                            code.add(new org.objectweb.asm.tree.LdcInsnNode(beforeActionsGroup));
                            code.add(new org.objectweb.asm.tree.InsnNode(org.objectweb.asm.Opcodes.ACONST_NULL));
                            code.add(new org.objectweb.asm.tree.InsnNode(org.objectweb.asm.Opcodes.ACONST_NULL));
                            code.add(new org.objectweb.asm.tree.InsnNode(org.objectweb.asm.Opcodes.ACONST_NULL));
                            code.add(new org.objectweb.asm.tree.InsnNode(org.objectweb.asm.Opcodes.ICONST_0));
                            code.add(new org.objectweb.asm.tree.MethodInsnNode(org.objectweb.asm.Opcodes.INVOKESTATIC,
                                    "dev/mccheat/attach/HookDispatch", "finish",
                                    "(ILjava/lang/Object;[Ljava/lang/Object;Ljava/lang/Object;Z)Ljava/lang/Object;", false));
                            code.add(new org.objectweb.asm.tree.InsnNode(org.objectweb.asm.Opcodes.POP));
                            target.instructions.insert(code);
                            patched++;
                            continue;
                        }
                        if (opportunity) {
                            if (!target.name.equals("tick")) continue;
                            for (var instruction : target.instructions.toArray()) {
                                if (!(instruction instanceof org.objectweb.asm.tree.MethodInsnNode call)
                                        || !call.owner.equals("dev/mccheat/AutoMaceModule")
                                        || !call.name.equals("tickPendingStunSlam")) continue;
                                var code = new org.objectweb.asm.tree.InsnList();
                                code.add(new org.objectweb.asm.tree.LdcInsnNode(opportunityGroup));
                                code.add(new org.objectweb.asm.tree.InsnNode(org.objectweb.asm.Opcodes.ACONST_NULL));
                                code.add(new org.objectweb.asm.tree.InsnNode(org.objectweb.asm.Opcodes.ACONST_NULL));
                                code.add(new org.objectweb.asm.tree.InsnNode(org.objectweb.asm.Opcodes.ACONST_NULL));
                                code.add(new org.objectweb.asm.tree.InsnNode(org.objectweb.asm.Opcodes.ICONST_0));
                                code.add(new org.objectweb.asm.tree.MethodInsnNode(org.objectweb.asm.Opcodes.INVOKESTATIC,
                                        "dev/mccheat/attach/HookDispatch", "finish",
                                        "(ILjava/lang/Object;[Ljava/lang/Object;Ljava/lang/Object;Z)Ljava/lang/Object;", false));
                                code.add(new org.objectweb.asm.tree.InsnNode(org.objectweb.asm.Opcodes.POP));
                                target.instructions.insertBefore(instruction, code);
                                patched++;
                            }
                            continue;
                        }
                        if (!target.name.equals(method.mapped()) || !target.desc.equals("()V")) continue;
                        for (var instruction : target.instructions.toArray()) {
                            if (instruction.getOpcode() != org.objectweb.asm.Opcodes.RETURN) continue;
                            var code = new org.objectweb.asm.tree.InsnList();
                            code.add(new org.objectweb.asm.tree.LdcInsnNode(group));
                            code.add(new org.objectweb.asm.tree.InsnNode(org.objectweb.asm.Opcodes.ACONST_NULL));
                            code.add(new org.objectweb.asm.tree.InsnNode(org.objectweb.asm.Opcodes.ACONST_NULL));
                            code.add(new org.objectweb.asm.tree.InsnNode(org.objectweb.asm.Opcodes.ACONST_NULL));
                            code.add(new org.objectweb.asm.tree.InsnNode(org.objectweb.asm.Opcodes.ICONST_0));
                            code.add(new org.objectweb.asm.tree.MethodInsnNode(org.objectweb.asm.Opcodes.INVOKESTATIC,
                                    "dev/mccheat/attach/HookDispatch", "finish",
                                    "(ILjava/lang/Object;[Ljava/lang/Object;Ljava/lang/Object;Z)Ljava/lang/Object;", false));
                            code.add(new org.objectweb.asm.tree.InsnNode(org.objectweb.asm.Opcodes.POP));
                            target.instructions.insertBefore(instruction, code);
                            patched++;
                        }
                    }
                    if (patched == 0) throw new AssertionError("Test tick observer was not installed");
                    var writer = payload.writer();
                    node.accept(writer);
                    return writer.toByteArray();
                }
            };
            instrumentation.addTransformer(observer, true);
            instrumentation.retransformClasses(Class.forName(owner.replace('/', '.'), false, payload.getParent()));
            if (mace) instrumentation.retransformClasses(payload.loadClass("dev.mccheat.AutoMaceModule"),
                    payload.loadClass("dev.mccheat.ClientFeatures"));
        } else {
            Class<?> check = testLoader.loadClass("dev.mccheat.runtimecheck.RuntimeGameCheck");
            check.getMethod("start", String.class).invoke(null, output);
        }
    }
}
