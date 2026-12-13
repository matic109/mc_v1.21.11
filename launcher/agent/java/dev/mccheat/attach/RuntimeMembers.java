package dev.mccheat.attach;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/** Accessor calls use cached handles; loaded game classes gain no new interfaces. */
public final class RuntimeMembers {
    private record Key(String owner, String name, String descriptor, int kind) { }
    private static final ConcurrentHashMap<Key, MethodHandle> CACHE = new ConcurrentHashMap<>();
    static ClassLoader gameLoader;
    private RuntimeMembers() { }

    public static Object access(String owner, String name, String descriptor, int kind,
                                Object self, Object[] arguments) throws Throwable {
        Key key = new Key(owner, name, descriptor, kind);
        MethodHandle handle = CACHE.get(key);
        if (handle == null) {
            Class<?> target = Class.forName(owner.replace('/', '.'), false, gameLoader);
            if (kind == 0) {
                MethodType type = MethodType.fromMethodDescriptorString(descriptor, gameLoader);
                Method method = target.getDeclaredMethod(name, type.parameterArray());
                method.setAccessible(true);
                handle = MethodHandles.lookup().unreflect(method);
            } else {
                Field field = target.getDeclaredField(name);
                field.setAccessible(true);
                handle = kind == 1 ? MethodHandles.lookup().unreflectGetter(field)
                        : MethodHandles.lookup().unreflectSetter(field);
            }
            CACHE.put(key, handle);
        }
        List<Object> values = new ArrayList<>();
        values.add(self);
        java.util.Collections.addAll(values, arguments);
        return handle.invokeWithArguments(values);
    }
}
