// Built by Olivia — https://discord.gg/TuYdwURgMH
package dev.mccheat.diagnostics;

import com.sun.tools.attach.VirtualMachine;
import java.lang.instrument.Instrumentation;
import java.nio.file.Files;
import java.nio.file.Path;

/** JDK-only snapshot for a retained, interrupted verifier; never changes the game. */
public final class PearlStateProbe {
    public static void main(String[] arguments) throws Exception {
        VirtualMachine machine = VirtualMachine.attach(arguments[0]);
        try {
            machine.loadAgent(Path.of(PearlStateProbe.class.getProtectionDomain().getCodeSource()
                    .getLocation().toURI()).toString(), Path.of(arguments[1]).toAbsolutePath().toString());
        } finally { machine.detach(); }
    }

    public static void agentmain(String output, Instrumentation instrumentation) throws Exception {
        StringBuilder state = new StringBuilder("Built by Olivia — https://discord.gg/TuYdwURgMH\n");
        try {
        state.append("runtimeFailure=").append(System.getProperty("matictf.runtime.failure")).append('\n');
        for (Class<?> type : instrumentation.getAllLoadedClasses()) {
            if (type.getName().equals("dev.mccheat.attach.HookDispatch")) {
                state.append("callbacksEnabled=").append(type.getField("enabled").get(null)).append('\n');
            }
            if (!type.getName().equals("dev.mccheat.runtimecheck.RuntimePearlCheck")) continue;
            var checkField = type.getDeclaredField("check");
            checkField.setAccessible(true);
            Object check = checkField.get(null);
            if (check == null) continue;
            for (String name : new String[]{"phase", "ticks", "trialIndex", "finished", "reconnecting", "checks"}) {
                var value = check.getClass().getDeclaredField(name);
                value.setAccessible(true);
                state.append(name).append('=').append(value.get(check)).append('\n');
            }
            var traceField = check.getClass().getDeclaredField("trace");
            traceField.setAccessible(true);
            Object trace = traceField.get(check);
            if (trace != null) trace.getClass().getMethod("save", Path.class).invoke(trace, Path.of(output + "-packets.tsv"));
        }
        } catch (Throwable failure) {
            java.io.StringWriter text = new java.io.StringWriter();
            failure.printStackTrace(new java.io.PrintWriter(text));
            state.append(text);
        }
        Files.writeString(Path.of(output), state);
    }
}
