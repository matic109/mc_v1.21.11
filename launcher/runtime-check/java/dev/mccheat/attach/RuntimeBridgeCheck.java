package dev.mccheat.attach;

import java.lang.instrument.Instrumentation;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.security.CodeSource;
import java.util.List;
import java.util.jar.JarFile;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.MethodNode;

/** Reproduces Knot's parent isolation without a window or installed game instance. */
final class RuntimeBridgeCheck {
    static void run(Path agent, Instrumentation instrumentation) throws Exception {
        if (instrumentation == null) throw new AssertionError("The regression check requires its test agent");
        require(instrumentation.isRetransformClassesSupported(),
                "Test agent manifest enables retransformation for the attached tick observer");
        try (JarFile jar = new JarFile(agent.toFile())) {
            require(jar.getJarEntry("dev/mccheat/attach/HookDispatch.class") == null,
                    "Agent keeps dispatch classes outside the system-loader jar");
            require(jar.getJarEntry("matictf_runtime_bridge.jar") != null, "Agent embeds the bootstrap bridge");
        }
        Class<?> environment = Class.forName("net.fabricmc.api.EnvType");
        Object client = environment.getField("CLIENT").get(null);
        Class<?> provider = Class.forName("net.fabricmc.loader.impl.game.GameProvider");
        Object gameProvider = Proxy.newProxyInstance(provider.getClassLoader(), new Class<?>[]{provider},
                (proxy, method, arguments) -> { throw new UnsupportedOperationException(method.getName()); });
        Class<?> knot = Class.forName("net.fabricmc.loader.impl.launch.knot.KnotClassLoader");
        var constructor = knot.getDeclaredConstructor(boolean.class, environment, provider);
        constructor.setAccessible(true);
        ClassLoader game = (ClassLoader) constructor.newInstance(false, client, gameProvider);
        var delegateMethod = knot.getDeclaredMethod("getDelegate");
        delegateMethod.setAccessible(true);
        Object delegate = delegateMethod.invoke(game);
        var restrict = delegate.getClass().getDeclaredMethod("setValidParentClassPath", java.util.Collection.class);
        restrict.setAccessible(true);
        restrict.invoke(delegate, List.of());
        try {
            game.loadClass("dev.mccheat.attach.HookDispatch");
            throw new AssertionError("Bridge unexpectedly available before installation");
        } catch (ClassNotFoundException expected) {
            require(true, "Isolated Fabric loader cannot see the uninstalled dispatch boundary");
        }
        var install = RuntimeAgent.class.getDeclaredMethod("installBridge", Path.class, ClassLoader.class, Instrumentation.class);
        install.setAccessible(true);
        install.invoke(null, agent, game, instrumentation);
        install.invoke(null, agent, game, instrumentation);
        for (String name : new String[]{"HookCallback", "HookReturn", "HookDispatch", "HookDispatch$Handler"}) {
            Class<?> shared = Class.forName("dev.mccheat.attach." + name, false, null);
            require(game.loadClass(shared.getName()) == shared,
                    "Isolated Fabric resolves the single bootstrap class: " + name);
        }
        try (PayloadClassLoader payload = new PayloadClassLoader(agent.resolveSibling("matictf_runtime.jar"), "named", game)) {
            var writer = payload.writer();
            writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, "dev/mccheat/bridgecheck/FrameMerge", null, "java/lang/Object", null);
            var method = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "merge", "(Z)Ljava/lang/Object;", null, null);
            method.visitCode();
            var other = new org.objectweb.asm.Label();
            var join = new org.objectweb.asm.Label();
            method.visitVarInsn(Opcodes.ILOAD, 0);
            method.visitJumpInsn(Opcodes.IFEQ, other);
            method.visitTypeInsn(Opcodes.NEW, "dev/mccheat/attach/HookCallback");
            method.visitInsn(Opcodes.DUP);
            method.visitMethodInsn(Opcodes.INVOKESPECIAL, "dev/mccheat/attach/HookCallback", "<init>", "()V", false);
            method.visitJumpInsn(Opcodes.GOTO, join);
            method.visitLabel(other);
            method.visitTypeInsn(Opcodes.NEW, "dev/mccheat/attach/HookReturn");
            method.visitInsn(Opcodes.DUP);
            method.visitInsn(Opcodes.ACONST_NULL);
            method.visitMethodInsn(Opcodes.INVOKESPECIAL, "dev/mccheat/attach/HookReturn", "<init>", "(Ljava/lang/Object;)V", false);
            method.visitLabel(join);
            method.visitInsn(Opcodes.ARETURN);
            method.visitMaxs(0, 0);
            method.visitEnd();
            writer.visitEnd();
            var define = knot.getDeclaredMethod("defineClassFwd", String.class, byte[].class, int.class, int.class, CodeSource.class);
            define.setAccessible(true);
            byte[] bytes = writer.toByteArray();
            Class<?> merged = (Class<?>) define.invoke(game, "dev.mccheat.bridgecheck.FrameMerge", bytes, 0, bytes.length, null);
            require(merged.getMethod("merge", boolean.class).invoke(null, true).getClass() == HookCallback.class
                            && merged.getMethod("merge", boolean.class).invoke(null, false).getClass() == HookReturn.class,
                    "Frame computation reads embedded bridge bytecode under Fabric isolation");
        }
        exerciseHooks(knot, game);
    }

    private static void exerciseHooks(Class<?> knot, ClassLoader game) throws Exception {
        var handle = MethodHandles.lookup().findStatic(Callbacks.class, "replace",
                MethodType.methodType(void.class, HookCallback.class));
        int group = HookDispatch.register(List.of(new HookDispatch.Handler(handle, false, false)));
        try {
            ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
            writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, "dev/mccheat/bridgecheck/Target", null, "java/lang/Object", null);
            var snippet = RuntimeHooks.class.getDeclaredMethod("snippet", MethodNode.class, int.class, boolean.class);
            snippet.setAccessible(true);
            for (boolean head : new boolean[]{true, false}) {
                MethodNode method = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, head ? "head" : "tail", "()I", null, null);
                method.instructions.add(new IntInsnNode(Opcodes.BIPUSH, 11));
                var end = new InsnNode(Opcodes.IRETURN);
                method.instructions.add(end);
                var code = (org.objectweb.asm.tree.InsnList) snippet.invoke(null, method, group, head);
                if (head) method.instructions.insert(code); else method.instructions.insertBefore(end, code);
                method.accept(writer);
            }
            writer.visitEnd();
            byte[] bytes = writer.toByteArray();
            var define = knot.getDeclaredMethod("defineClassFwd", String.class, byte[].class, int.class, int.class, CodeSource.class);
            define.setAccessible(true);
            Class<?> target = (Class<?>) define.invoke(game, "dev.mccheat.bridgecheck.Target", bytes, 0, bytes.length, null);
            for (String site : new String[]{"head", "tail"}) {
                var method = target.getMethod(site);
                HookDispatch.enabled = false;
                require(method.invoke(null).equals(11), "Disabled " + site + " hook preserves the game result");
                HookDispatch.enabled = true;
                require(method.invoke(null).equals(27), "Enabled " + site + " hook crosses the isolated Fabric loader");
            }
            HookDispatch.unregister(group);
            require(target.getMethod("head").invoke(null).equals(11), "Removed callback preserves an in-flight game method");
            require(HookDispatch.enabled, "Removed callback does not disable other runtime modules");
        } finally {
            HookDispatch.enabled = false;
            HookDispatch.unregister(group);
        }
    }

    public static final class Callbacks {
        @SuppressWarnings("unchecked")
        public static void replace(HookCallback callback) { ((HookReturn<Integer>) callback).setReturnValue(27); }
    }

    private static void require(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
        System.out.println("PASS: " + label);
    }
}
