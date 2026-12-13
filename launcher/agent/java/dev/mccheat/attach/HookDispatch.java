package dev.mccheat.attach;

import java.lang.invoke.MethodHandle;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/** Only the selected game's transformed methods call this boundary. */
public final class HookDispatch {
    public record Handler(MethodHandle method, boolean instance, boolean arguments) { }
    private static final ConcurrentHashMap<Integer, List<Handler>> HANDLERS = new ConcurrentHashMap<>();
    private static final AtomicInteger NEXT = new AtomicInteger();
    public static volatile boolean enabled;
    private static final HookCallback INACTIVE = new HookCallback();
    private HookDispatch() { }

    public static int register(List<Handler> handlers) {
        int id = NEXT.incrementAndGet();
        HANDLERS.put(id, List.copyOf(handlers));
        return id;
    }

    public static void unregister(int id) { HANDLERS.remove(id); }

    public static HookCallback head(int id, Object self, Object[] arguments, Object initial, boolean returns) {
        if (!enabled) return INACTIVE;
        HookCallback callback = returns ? new HookReturn<>(initial) : new HookCallback();
        invoke(id, self, arguments, callback);
        return callback;
    }

    public static Object finish(int id, Object self, Object[] arguments, Object initial, boolean returns) {
        if (!enabled) return initial;
        HookCallback callback = returns ? new HookReturn<>(initial) : new HookCallback();
        invoke(id, self, arguments, callback);
        return callback instanceof HookReturn<?> result ? result.getReturnValue() : null;
    }

    private static void invoke(int id, Object self, Object[] arguments, HookCallback callback) {
        List<Handler> handlers = HANDLERS.get(id);
        // A thread can finish an old method body while a failed install rolls back.
        if (handlers == null) return;
        try {
            for (Handler handler : handlers) {
                List<Object> values = new ArrayList<>();
                if (handler.instance) values.add(self);
                if (handler.arguments) java.util.Collections.addAll(values, arguments);
                values.add(callback);
                handler.method.invokeWithArguments(values);
                if (callback.isCancelled()) break;
            }
        } catch (Throwable failure) {
            enabled = false;
            System.setProperty("matictf.runtime.failure", "Hook " + id + ": " + failure);
            System.err.println("[Matictf] Runtime callbacks stopped after an error. Restart the game before retrying.");
            failure.printStackTrace();
        }
    }
}
