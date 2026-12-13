package dev.mccheat.attach;

import com.sun.tools.attach.VirtualMachine;

import java.io.PrintWriter;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Runs in a short-lived JDK process so the native launcher never embeds a second JVM. */
public final class AttachmentWorker {
    private AttachmentWorker() { }

    private static void report(PrintWriter output, String kind, int progress, String message) {
        String line = message == null ? "Attachment failed" : message.replace('\n', ' ').replace('\r', ' ');
        output.println(kind + "\t" + progress + "\t" + line);
    }

    public static void main(String[] arguments) {
        PrintWriter output = new PrintWriter(new OutputStreamWriter(System.out, StandardCharsets.UTF_8), true);
        if ((arguments.length != 4 && arguments.length != 5) || !arguments[2].matches("[a-f0-9]{32}")
                || !arguments[3].matches("[a-f0-9]{64}|development")) {
            report(output, "E", 0, "Invalid attachment request");
            System.exit(2);
            return;
        }

        VirtualMachine target = null;
        int exitCode = 1;
        try {
            Path permit = arguments.length == 5 ? Path.of(arguments[4]) : null;
            if (permit != null && !Files.isRegularFile(permit)) throw new IllegalStateException("Client loading was cancelled");
            report(output, "P", 50, "Connecting to the selected game JVM");
            target = VirtualMachine.attach(arguments[0]);
            if (permit != null && !Files.isRegularFile(permit)) throw new IllegalStateException("Client loading was cancelled");
            report(output, "P", 70, "Loading the client, runtime hooks and embedded assets");
            target.loadAgent(arguments[1], arguments[2] + ":" + arguments[3] + (permit == null ? "" : ":" + permit));
            String key = "matictf.attach." + arguments[2];
            String result = target.getSystemProperties().getProperty(key);
            if (result == null) {
                report(output, "E", 0, "The target JVM did not report an attachment result");
            } else if (result.startsWith("OK|")) {
                report(output, "S", 100, result);
                exitCode = 0;
            } else {
                report(output, "E", 0, result.startsWith("ERROR|") ? result.substring(6) : result);
            }
        } catch (Throwable failure) {
            report(output, "E", 0, failure.toString());
        } finally {
            if (target != null) {
                try {
                    target.detach();
                } catch (Throwable failure) {
                    if (exitCode == 0) {
                        report(output, "E", 0, "Could not detach cleanly: " + failure);
                        exitCode = 1;
                    }
                }
            }
        }
        System.exit(exitCode);
    }
}
