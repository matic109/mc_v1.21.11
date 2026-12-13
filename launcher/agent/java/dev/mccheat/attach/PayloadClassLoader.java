package dev.mccheat.attach;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.GeneratorAdapter;
import org.objectweb.asm.commons.Method;
import org.objectweb.asm.tree.*;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.security.CodeSource;
import java.security.SecureClassLoader;
import java.security.cert.Certificate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarFile;
import java.util.jar.JarInputStream;

/** Converts only this client's bytecode. It never changes a game class's shape. */
final class PayloadClassLoader extends SecureClassLoader implements AutoCloseable {
    static final String MIXIN = "Lorg/spongepowered/asm/mixin/Mixin;";
    private static final String SHADOW = "Lorg/spongepowered/asm/mixin/Shadow;";
    private static final String ACCESSOR = "Lorg/spongepowered/asm/mixin/gen/Accessor;";
    private static final String INVOKER = "Lorg/spongepowered/asm/mixin/gen/Invoker;";
    private static final Type OBJECT = Type.getType(Object.class);
    final RuntimeMappings mappings;
    final Map<String, ClassNode> mixins = new java.util.LinkedHashMap<>();
    private final JarFile jar;
    private final CodeSource source;
    private final Map<String, ClassReader> headers = new HashMap<>();

    PayloadClassLoader(Path payload, String namespace, ClassLoader parent) throws IOException {
        super(parent);
        jar = new JarFile(payload.toFile());
        source = new CodeSource(payload.toUri().toURL(), (Certificate[]) null);
        mappings = new RuntimeMappings(resource("matictf-runtime.tiny"), namespace, parent);
        // Dynamically appended bootstrap classes resolve by name, but their
        // resources are not necessarily exported by a game's parent loader.
        try (InputStream embedded = RuntimeAgent.class.getResourceAsStream("/matictf_runtime_bridge.jar")) {
            if (embedded == null) throw new IOException("Missing embedded runtime bridge bytecode");
            try (JarInputStream bridge = new JarInputStream(embedded)) {
                for (var entry = bridge.getNextJarEntry(); entry != null; entry = bridge.getNextJarEntry()) {
                    if (entry.getName().endsWith(".class")) {
                        ClassReader header = new ClassReader(bridge.readAllBytes());
                        headers.put(header.getClassName(), header);
                    }
                }
            }
        }
        for (var entry : java.util.Collections.list(jar.entries())) {
            if (!entry.getName().startsWith("dev/mccheat/") || !entry.getName().endsWith(".class")) continue;
            ClassNode node = node(entry.getName());
            mappings.registerPayload(node);
            if (annotation(node.invisibleAnnotations, MIXIN) != null
                    || annotation(node.visibleAnnotations, MIXIN) != null) {
                mixins.put(node.name, node);
                if ((node.access & Opcodes.ACC_INTERFACE) != 0) mappings.registerAccessor(node.name);
            }
        }
    }

    InputStream resource(String name) throws IOException {
        var entry = jar.getJarEntry(name);
        return entry == null ? null : jar.getInputStream(entry);
    }

    private ClassNode node(String name) throws IOException {
        try (InputStream stream = resource(name)) {
            if (stream == null) throw new IOException("Missing embedded class " + name);
            ClassNode node = new ClassNode();
            new ClassReader(stream).accept(node, ClassReader.SKIP_FRAMES);
            return node;
        }
    }

    @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        synchronized (getClassLoadingLock(name)) {
            Class<?> result = findLoadedClass(name);
            if (result == null) {
                if (name.startsWith("dev.mccheat.attach.")) result = RuntimeAgent.class.getClassLoader().loadClass(name);
                else if (name.startsWith("dev.mccheat.")) result = findClass(name);
                else result = super.loadClass(name, false);
            }
            if (resolve) resolveClass(result);
            return result;
        }
    }

    @Override protected Class<?> findClass(String name) throws ClassNotFoundException {
        String internal = name.replace('.', '/');
        try {
            ClassNode node = node(internal + ".class");
            if (internal.equals("dev/mccheat/AnticheatTestMod")) {
                node.interfaces.clear();
                node.methods.removeIf(method -> method.name.equals("onInitializeClient") || method.name.equals("initializeFeatures")
                        || method.desc.contains("Lnet/fabricmc/"));
            }
            if (internal.equals("dev/mccheat/InjectionBridge")) node.methods.removeIf(method -> method.name.equals("attach"));
            if (mixins.containsKey(internal)) convertMixin(node);
            rewriteAccessors(node);
            ClassWriter writer = writer();
            node.accept(new ClassRemapper(writer, mappings));
            byte[] bytes = writer.toByteArray();
            return defineClass(name, bytes, 0, bytes.length, source);
        } catch (Throwable failure) {
            throw new ClassNotFoundException("Cannot load client class " + name, failure);
        }
    }

    @Override public InputStream getResourceAsStream(String name) {
        try {
            InputStream own = resource(name);
            return own == null ? super.getResourceAsStream(name) : own;
        } catch (IOException failure) { return null; }
    }

    static AnnotationNode annotation(List<AnnotationNode> annotations, String descriptor) {
        if (annotations != null) for (AnnotationNode value : annotations) if (value.desc.equals(descriptor)) return value;
        return null;
    }

    static Object value(AnnotationNode annotation, String name) {
        if (annotation != null && annotation.values != null) {
            for (int index = 0; index < annotation.values.size(); index += 2)
                if (annotation.values.get(index).equals(name)) return annotation.values.get(index + 1);
        }
        return null;
    }

    static String target(ClassNode node) {
        AnnotationNode annotation = annotation(node.invisibleAnnotations, MIXIN);
        if (annotation == null) annotation = annotation(node.visibleAnnotations, MIXIN);
        Object types = value(annotation, "value");
        if (!(types instanceof List<?> list) || list.size() != 1 || !(list.getFirst() instanceof Type type))
            throw new IllegalStateException("Runtime hooks require exactly one target: " + node.name);
        return type.getInternalName();
    }

    static String withSelf(String descriptor) { return "(Ljava/lang/Object;" + descriptor.substring(1); }

    private void convertMixin(ClassNode node) {
        String target = target(node);
        boolean accessor = (node.access & Opcodes.ACC_INTERFACE) != 0;
        node.access = Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER;
        node.superName = "java/lang/Object";
        node.interfaces.clear();
        Set<String> instanceMethods = new HashSet<>();
        List<MethodNode> original = new ArrayList<>(node.methods);
        for (MethodNode method : original) if ((method.access & Opcodes.ACC_STATIC) == 0)
            instanceMethods.add(method.name + method.desc);
        List<MethodNode> wrappers = new ArrayList<>();
        for (FieldNode field : node.fields) {
            if (annotation(field.visibleAnnotations, SHADOW) == null) throw new IllegalStateException("Unsupported runtime field " + node.name);
            wrappers.add(wrapper("runtime$get$" + field.name, "()" + field.desc, target, field.name, field.desc, 1));
            wrappers.add(wrapper("runtime$set$" + field.name, "(" + field.desc + ")V", target, field.name, field.desc, 2));
        }
        node.fields.clear();
        node.methods.clear();
        for (MethodNode method : original) {
            if (method.name.startsWith("<")) continue;
            AnnotationNode getter = annotation(method.visibleAnnotations, ACCESSOR);
            AnnotationNode invoker = annotation(method.visibleAnnotations, INVOKER);
            if (accessor || annotation(method.visibleAnnotations, SHADOW) != null) {
                String name = (String) value(getter != null ? getter : invoker, "value");
                if (name == null) name = method.name;
                int kind = getter == null ? 0 : Type.getArgumentTypes(method.desc).length == 0 ? 1 : 2;
                String descriptor = kind == 0 ? method.desc : kind == 1 ? Type.getReturnType(method.desc).getDescriptor()
                        : Type.getArgumentTypes(method.desc)[0].getDescriptor();
                node.methods.add(wrapper(method.name, method.desc, target, name, descriptor, kind));
                continue;
            }
            for (AbstractInsnNode instruction : method.instructions.toArray()) {
                if (instruction instanceof FieldInsnNode field && field.owner.equals(node.name)) {
                    boolean read = field.getOpcode() == Opcodes.GETFIELD;
                    if (!read && field.getOpcode() != Opcodes.PUTFIELD) throw new IllegalStateException("Unsupported shadow field access");
                    method.instructions.set(field, new MethodInsnNode(Opcodes.INVOKESTATIC, node.name,
                            "runtime$" + (read ? "get$" : "set$") + field.name,
                            read ? "(Ljava/lang/Object;)" + field.desc : "(Ljava/lang/Object;" + field.desc + ")V", false));
                } else if (instruction instanceof MethodInsnNode call && call.owner.equals(node.name)
                        && instanceMethods.contains(call.name + call.desc)) {
                    call.setOpcode(Opcodes.INVOKESTATIC);
                    call.desc = withSelf(call.desc);
                    call.itf = false;
                }
            }
            if ((method.access & Opcodes.ACC_STATIC) == 0) method.desc = withSelf(method.desc);
            method.access = Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC;
            method.signature = null;
            method.visibleAnnotations = null;
            method.invisibleAnnotations = null;
            method.localVariables = null;
            method.visibleLocalVariableAnnotations = null;
            method.invisibleLocalVariableAnnotations = null;
            node.methods.add(method);
        }
        node.methods.addAll(wrappers);
        node.visibleAnnotations = null;
        node.invisibleAnnotations = null;
    }

    private MethodNode wrapper(String methodName, String descriptor, String owner, String member, String memberDescriptor, int kind) {
        MethodNode node = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, methodName, withSelf(descriptor), null, null);
        GeneratorAdapter generator = new GeneratorAdapter(node, node.access, node.name, node.desc);
        generator.push(mappings.map(owner));
        generator.push(kind == 0 ? mappings.mapMethodName(owner, member, memberDescriptor)
                : mappings.mapFieldName(owner, member, memberDescriptor));
        generator.push(kind == 0 ? mappings.mapMethodDesc(memberDescriptor) : mappings.mapDesc(memberDescriptor));
        generator.push(kind);
        generator.loadArg(0);
        Type[] arguments = Type.getArgumentTypes(descriptor);
        generator.push(arguments.length);
        generator.newArray(OBJECT);
        for (int index = 0; index < arguments.length; index++) {
            generator.dup(); generator.push(index); generator.loadArg(index + 1); generator.box(arguments[index]); generator.arrayStore(OBJECT);
        }
        generator.invokeStatic(Type.getType(RuntimeMembers.class), new Method("access",
                "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;ILjava/lang/Object;[Ljava/lang/Object;)Ljava/lang/Object;"));
        Type returns = Type.getReturnType(descriptor);
        if (returns.equals(Type.VOID_TYPE)) generator.pop(); else generator.unbox(returns);
        generator.returnValue();
        generator.endMethod();
        return node;
    }

    private void rewriteAccessors(ClassNode node) {
        Set<String> accessors = new HashSet<>();
        for (ClassNode mixin : mixins.values()) if ((mixin.access & Opcodes.ACC_INTERFACE) != 0) accessors.add(mixin.name);
        for (MethodNode method : node.methods) for (AbstractInsnNode instruction : method.instructions.toArray()) {
            if (instruction instanceof TypeInsnNode cast && cast.getOpcode() == Opcodes.CHECKCAST && accessors.contains(cast.desc))
                method.instructions.remove(cast);
            else if (instruction instanceof MethodInsnNode call && accessors.contains(call.owner)) {
                call.setOpcode(Opcodes.INVOKESTATIC);
                call.itf = false;
                call.desc = withSelf(call.desc);
            }
        }
    }

    ClassWriter writer() {
        return new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS) {
            @Override protected String getCommonSuperClass(String first, String second) {
                if (assignable(first, second, new HashSet<>())) return first;
                if (assignable(second, first, new HashSet<>())) return second;
                if (first.startsWith("[") || second.startsWith("[")) return "java/lang/Object";
                ClassReader header = header(first);
                if ((header.getAccess() & Opcodes.ACC_INTERFACE) != 0) return "java/lang/Object";
                String parent = header.getSuperName();
                while (parent != null && !assignable(parent, second, new HashSet<>())) parent = header(parent).getSuperName();
                return parent == null ? "java/lang/Object" : parent;
            }
        };
    }

    private boolean assignable(String target, String candidate, Set<String> visited) {
        if (target.equals(candidate) || target.equals("java/lang/Object")) return true;
        if (!visited.add(candidate) || candidate.startsWith("[")) return false;
        ClassReader header = header(candidate);
        if (header.getSuperName() != null && assignable(target, header.getSuperName(), visited)) return true;
        for (String parent : header.getInterfaces()) if (assignable(target, parent, visited)) return true;
        return false;
    }

    private ClassReader header(String name) {
        return headers.computeIfAbsent(name, key -> {
            try (InputStream stream = name.startsWith("dev/mccheat/attach/")
                    ? RuntimeAgent.class.getClassLoader().getResourceAsStream(name + ".class")
                    : name.startsWith("dev/mccheat/") ? resource(name + ".class")
                    : getParent().getResourceAsStream(name + ".class")) {
                if (stream == null) throw new IOException("Missing class hierarchy for " + name);
                ClassWriter writer = new ClassWriter(0);
                ClassReader raw = new ClassReader(stream);
                if (name.startsWith("dev/mccheat/") && !name.startsWith("dev/mccheat/attach/")) {
                    raw.accept(new ClassRemapper(writer, mappings), ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
                    return new ClassReader(writer.toByteArray());
                }
                return raw;
            } catch (IOException failure) { throw new IllegalStateException(failure); }
        });
    }

    @Override public void close() throws IOException { jar.close(); }
}
