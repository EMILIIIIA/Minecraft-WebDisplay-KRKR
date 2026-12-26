// Modified by KrkrCraft on 2026-12-25 for JCEF 158 and NeoForge 1.21.1.
package org.lwjgl.sdl;

/**
 * Constant-only JNI contract for CCBlueX JCEF. Minecraft 1.21.1 ships GLFW.
 * No SDL window, library or additional process is created.
 */
public final class SDLMouse {
    private SDLMouse() {}
    public static final int SDL_BUTTON_LEFT = 1, SDL_BUTTON_MIDDLE = 2, SDL_BUTTON_RIGHT = 3;
}
