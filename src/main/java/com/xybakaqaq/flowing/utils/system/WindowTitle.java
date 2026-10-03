package com.xybakaqaq.flowing.utils.system;

import java.nio.ByteBuffer;

import org.lwjgl.glfw.GLFWNativeWin32;
import org.lwjgl.system.JNI;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.Platform;
import org.lwjgl.system.windows.User32;

/** Reads the actual Windows caption without requiring a newer GLFW or another native library. */
public final class WindowTitle {
    private static final int MAX_TITLE_LENGTH = 32767;

    private WindowTitle() {}

    /** Call on the game's thread while its GLFW window is alive; unavailable titles return null. */
    public static String get(long window) {
        if (window == 0 || Platform.get() != Platform.WINDOWS) {
            return null;
        }
        try {
            long handle = GLFWNativeWin32.glfwGetWin32Window(window);
            if (handle == 0) return null;
            long lengthFunction = Win32Functions.GET_WINDOW_TEXT_LENGTH;
            long textFunction = Win32Functions.GET_WINDOW_TEXT;
            if (lengthFunction == 0 || textFunction == 0) return null;
            int length = JNI.callPI(handle, lengthFunction);
            if (length <= 0 || length > MAX_TITLE_LENGTH) return null;
            int capacity = length + 1;
            try (MemoryStack stack = MemoryStack.stackPush()) {
                ByteBuffer text = stack.calloc(capacity * Character.BYTES);
                int copied = JNI.callPPI(handle, MemoryUtil.memAddress(text), capacity, textFunction);
                return copied > 0 ? MemoryUtil.memUTF16(MemoryUtil.memAddress(text), copied) : null;
            }
        } catch (Throwable failure) {
            FileLogger.INSTANCE.warn("Unable to read game window title", failure);
            return null;
        }
    }

    private static final class Win32Functions {
        private static final long GET_WINDOW_TEXT_LENGTH = User32.getLibrary().getFunctionAddress("GetWindowTextLengthW");
        private static final long GET_WINDOW_TEXT = User32.getLibrary().getFunctionAddress("GetWindowTextW");
    }
}
