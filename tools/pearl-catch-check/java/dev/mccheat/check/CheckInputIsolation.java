package dev.mccheat.check;

import net.minecraft.client.MinecraftClient;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWCursorPosCallback;
import org.lwjgl.glfw.GLFWKeyCallback;
import org.lwjgl.glfw.GLFWMouseButtonCallback;
import org.lwjgl.glfw.GLFWScrollCallback;

/** Keeps desktop input out of the disposable game while preserving scripted KeyBinding input. */
final class CheckInputIsolation implements AutoCloseable {
    private final long window;
    private final GLFWCursorPosCallback cursor;
    private final GLFWMouseButtonCallback buttons;
    private final GLFWScrollCallback scroll;
    private final GLFWKeyCallback keys;

    CheckInputIsolation(MinecraftClient client) {
        window = client.getWindow().getHandle();
        if (client.mouse.isCursorLocked()) client.mouse.unlockCursor();
        cursor = GLFW.glfwSetCursorPosCallback(window, null);
        buttons = GLFW.glfwSetMouseButtonCallback(window, null);
        scroll = GLFW.glfwSetScrollCallback(window, null);
        keys = GLFW.glfwSetKeyCallback(window, null);
    }

    @Override public void close() {
        // Minecraft owns these callbacks; restore them without freeing them.
        GLFW.glfwSetCursorPosCallback(window, cursor);
        GLFW.glfwSetMouseButtonCallback(window, buttons);
        GLFW.glfwSetScrollCallback(window, scroll);
        GLFW.glfwSetKeyCallback(window, keys);
    }
}
