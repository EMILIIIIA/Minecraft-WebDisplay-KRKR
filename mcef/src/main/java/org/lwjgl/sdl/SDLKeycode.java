// Modified by KrkrCraft on 2026-12-25 for JCEF 158 and NeoForge 1.21.1.
package org.lwjgl.sdl;

/**
 * The native JCEF input bridge looks these integer fields up by name.
 * Only for Minecraft versions using GLFW, never ship alongside lwjgl-sdl.
 * Key codes follow SDL3. Use only the right-control bit for either Ctrl key
 * because this JCEF fork also uses bit 0x0040 for mouse button 3.
 */
public final class SDLKeycode {
    private SDLKeycode() {}
    public static final int SDL_KMOD_SHIFT = 0x0003, SDL_KMOD_CTRL = 0x0080,
            SDL_KMOD_ALT = 0x0300, SDL_KMOD_GUI = 0x0c00,
            SDL_KMOD_NUM = 0x1000, SDL_KMOD_CAPS = 0x2000;
    public static final int SDLK_BACKSPACE = 8, SDLK_TAB = 9, SDLK_RETURN = 13,
            SDLK_ESCAPE = 27, SDLK_DELETE = 127, SDLK_RIGHT = 0x4000004f,
            SDLK_LEFT = 0x40000050, SDLK_DOWN = 0x40000051, SDLK_UP = 0x40000052;
}
