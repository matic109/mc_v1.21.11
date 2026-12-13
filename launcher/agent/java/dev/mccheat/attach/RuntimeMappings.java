package dev.mccheat.attach;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Type;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.ClassNode;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The payload is compiled once; member lookup also follows inherited game APIs. */
final class RuntimeMappings extends Remapper {
    record Member(String name, String descriptor, String mapped) { }
    private final Map<String, String> classes = new HashMap<>();
    private final Map<String, String> reverse = new HashMap<>();
    private final Map<String, Map<String, Member>> methods = new HashMap<>();
    private final Map<String, Map<String, Member>> fields = new HashMap<>();
    private final Map<String, List<String>> parents = new HashMap<>();
    private final java.util.Set<String> accessors = new java.util.HashSet<>();
    private final ClassLoader gameLoader;

    RuntimeMappings(InputStream stream, String namespace, ClassLoader gameLoader) throws IOException {
        super(org.objectweb.asm.Opcodes.ASM9);
        this.gameLoader = gameLoader;
        if (stream == null) throw new IOException("The executable has no runtime mappings");
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String header = reader.readLine();
            String[] columns = header == null ? new String[0] : header.split("\t");
            if (columns.length < 5 || !columns[0].equals("tiny") || !columns[3].equals("named")) {
                throw new IOException("Unsupported runtime mapping format");
            }
            int target = -1;
            for (int index = 3; index < columns.length; index++) if (columns[index].equals(namespace)) target = index - 3;
            if (target < 0) throw new IOException("Missing mappings for " + namespace);
            String owner = null;
            for (String line; (line = reader.readLine()) != null;) {
                String[] parts = line.split("\t", -1);
                if (parts[0].equals("c")) {
                    owner = parts[1];
                    classes.put(owner, parts[1 + target]);
                    reverse.put(parts[1 + target], owner);
                } else if (owner != null && parts.length > 3 + target && parts[0].isEmpty()
                        && (parts[1].equals("m") || parts[1].equals("f"))) {
                    Member member = new Member(parts[3], parts[2], parts[3 + target]);
                    (parts[1].equals("m") ? methods : fields).computeIfAbsent(owner, ignored -> new HashMap<>())
                            .put(member.name + member.descriptor, member);
                }
            }
        }
    }

    @Override public String map(String name) {
        if (name.equals("org/spongepowered/asm/mixin/injection/callback/CallbackInfo"))
            return "dev/mccheat/attach/HookCallback";
        if (name.equals("org/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable"))
            return "dev/mccheat/attach/HookReturn";
        return classes.getOrDefault(name, name);
    }

    @Override public String mapMethodName(String owner, String name, String descriptor) {
        if (name.startsWith("<") || (!classes.containsKey(owner) && !parents.containsKey(owner))) return name;
        Member member = lookup(methods, owner, name, descriptor, new java.util.HashSet<>());
        return member == null ? name : member.mapped;
    }

    @Override public String mapFieldName(String owner, String name, String descriptor) {
        if (!classes.containsKey(owner) && !parents.containsKey(owner)) return name;
        Member member = lookup(fields, owner, name, descriptor, new java.util.HashSet<>());
        return member == null ? name : member.mapped;
    }

    void registerPayload(ClassNode node) {
        List<String> inherited = new ArrayList<>(node.interfaces);
        if (node.superName != null) inherited.add(node.superName);
        parents.put(node.name, inherited);
        // Hidden fields keep their own name, while virtual overrides inherit the
        // game's name just as the normal release remapper would propagate it.
        Map<String, Member> declared = fields.computeIfAbsent(node.name, ignored -> new HashMap<>());
        for (var field : node.fields) declared.put(field.name + field.desc, new Member(field.name, field.desc, field.name));
    }

    void registerAccessor(String name) { accessors.add(name); }

    private String eraseAccessors(String descriptor) {
        for (String accessor : accessors) descriptor = descriptor.replace("L" + accessor + ";", "Ljava/lang/Object;");
        return descriptor;
    }

    @Override public String mapDesc(String descriptor) { return super.mapDesc(eraseAccessors(descriptor)); }
    @Override public String mapMethodDesc(String descriptor) { return super.mapMethodDesc(eraseAccessors(descriptor)); }

    @Override public String mapInvokeDynamicMethodName(String name, String descriptor, org.objectweb.asm.Handle bootstrap,
                                                       Object... arguments) {
        Type result = Type.getReturnType(descriptor);
        if (result.getSort() != Type.OBJECT || !classes.containsKey(result.getInternalName())) return name;
        Map<String, Member> matches = new HashMap<>();
        namedMethods(result.getInternalName(), name, matches, new java.util.HashSet<>());
        List<String> names = matches.values().stream().map(Member::mapped).distinct().toList();
        if (names.size() > 1) throw new IllegalStateException("Ambiguous runtime callback " + result + "." + name);
        return names.isEmpty() ? name : names.getFirst();
    }

    private Member lookup(Map<String, Map<String, Member>> source, String owner, String name,
                          String descriptor, java.util.Set<String> visited) {
        if (!visited.add(owner)) return null;
        Member member = source.getOrDefault(owner, Map.of()).get(name + descriptor);
        if (member != null) return member;
        for (String parent : parents.computeIfAbsent(owner, this::readParents)) {
            member = lookup(source, parent, name, descriptor, visited);
            if (member != null) return member;
        }
        return null;
    }

    private List<String> readParents(String owner) {
        if (!classes.containsKey(owner)) return List.of();
        try (InputStream stream = gameLoader.getResourceAsStream(map(owner) + ".class")) {
            if (stream == null) throw new IOException("Missing game class " + map(owner));
            ClassReader reader = new ClassReader(stream);
            List<String> result = new ArrayList<>();
            if (reader.getSuperName() != null) result.add(reverse.getOrDefault(reader.getSuperName(), reader.getSuperName()));
            for (String name : reader.getInterfaces()) result.add(reverse.getOrDefault(name, name));
            return result;
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot resolve the game API for " + owner, failure);
        }
    }

    Member method(String owner, String selector) {
        int descriptor = selector.indexOf('(');
        if (descriptor >= 0) {
            String name = selector.substring(0, descriptor);
            String signature = selector.substring(descriptor);
            Member result = lookup(methods, owner, name, signature, new java.util.HashSet<>());
            if (result == null) throw new IllegalStateException("Missing hook " + owner + "." + selector);
            return result;
        }
        Map<String, Member> matchesByDescriptor = new HashMap<>();
        namedMethods(owner, selector, matchesByDescriptor, new java.util.HashSet<>());
        List<Member> matches = List.copyOf(matchesByDescriptor.values());
        if (matches.size() != 1) throw new IllegalStateException("Ambiguous or missing hook " + owner + "." + selector);
        return matches.getFirst();
    }

    private void namedMethods(String owner, String name, Map<String, Member> matches, java.util.Set<String> visited) {
        if (!visited.add(owner)) return;
        for (Member member : methods.getOrDefault(owner, Map.of()).values())
            if (member.name.equals(name)) matches.putIfAbsent(member.descriptor, member);
        for (String parent : parents.computeIfAbsent(owner, this::readParents)) namedMethods(parent, name, matches, visited);
    }

    String mappedDescriptor(String descriptor) { return mapMethodDesc(descriptor); }
}
