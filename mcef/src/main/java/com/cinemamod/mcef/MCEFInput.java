// SPDX-License-Identifier: LGPL-2.1-or-later
// Added for the WebDisplay-KRKR MCEF library, 2026-12-26. See mcef/CHANGES.md.
// KrkrCraft MCEF, 2026-12-25. SPDX-License-Identifier: LGPL-2.1-or-later
package com.cinemamod.mcef;

import org.cef.event.CefKeyEvent;

import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** Translate GLFW key symbols to the USB HID scan codes used by JCEF 158. */
final class MCEFInput {
    private MCEFInput() {}

    static int modifiers(int glfw) {
        int result = 0;
        if ((glfw & GLFW_MOD_SHIFT) != 0) result |= SDL_KMOD_SHIFT;
        if ((glfw & GLFW_MOD_CONTROL) != 0) result |= SDL_KMOD_CTRL;
        if ((glfw & GLFW_MOD_ALT) != 0) result |= SDL_KMOD_ALT;
        if ((glfw & GLFW_MOD_SUPER) != 0) result |= SDL_KMOD_GUI;
        if ((glfw & GLFW_MOD_CAPS_LOCK) != 0) result |= SDL_KMOD_CAPS;
        if ((glfw & GLFW_MOD_NUM_LOCK) != 0) result |= SDL_KMOD_NUM;
        return result;
    }

    static CefKeyEvent key(int action, int glfw, int mods) {
        int scan = scanCode(glfw);
        int code = switch (glfw) {
            case GLFW_KEY_BACKSPACE -> SDLK_BACKSPACE;
            case GLFW_KEY_TAB -> SDLK_TAB;
            case GLFW_KEY_ENTER -> SDLK_RETURN;
            case GLFW_KEY_ESCAPE -> SDLK_ESCAPE;
            case GLFW_KEY_DELETE -> SDLK_DELETE;
            default -> glfw >= 32 && glfw < 127 ? Character.toLowerCase(glfw)
                    : scan == 0 ? 0 : 0x40000000 | scan;
        };
        CefKeyEvent event = new CefKeyEvent(action, code, (char) (code < 128 ? code : 0), modifiers(mods));
        event.scancode = scan;
        return event;
    }

    private static int scanCode(int key) {
        if (key >= GLFW_KEY_A && key <= GLFW_KEY_Z) return 4 + key - GLFW_KEY_A;
        if (key >= GLFW_KEY_1 && key <= GLFW_KEY_9) return 30 + key - GLFW_KEY_1;
        if (key >= GLFW_KEY_F1 && key <= GLFW_KEY_F12) return 58 + key - GLFW_KEY_F1;
        if (key >= GLFW_KEY_F13 && key <= GLFW_KEY_F24) return 104 + key - GLFW_KEY_F13;
        if (key >= GLFW_KEY_KP_1 && key <= GLFW_KEY_KP_9) return 89 + key - GLFW_KEY_KP_1;
        return switch (key) {
            case GLFW_KEY_0 -> 39;
            case GLFW_KEY_ENTER -> 40;
            case GLFW_KEY_ESCAPE -> 41;
            case GLFW_KEY_BACKSPACE -> 42;
            case GLFW_KEY_TAB -> 43;
            case GLFW_KEY_SPACE -> 44;
            case GLFW_KEY_MINUS -> 45;
            case GLFW_KEY_EQUAL -> 46;
            case GLFW_KEY_LEFT_BRACKET -> 47;
            case GLFW_KEY_RIGHT_BRACKET -> 48;
            case GLFW_KEY_BACKSLASH -> 49;
            case GLFW_KEY_SEMICOLON -> 51;
            case GLFW_KEY_APOSTROPHE -> 52;
            case GLFW_KEY_GRAVE_ACCENT -> 53;
            case GLFW_KEY_COMMA -> 54;
            case GLFW_KEY_PERIOD -> 55;
            case GLFW_KEY_SLASH -> 56;
            case GLFW_KEY_CAPS_LOCK -> 57;
            case GLFW_KEY_PRINT_SCREEN -> 70;
            case GLFW_KEY_SCROLL_LOCK -> 71;
            case GLFW_KEY_PAUSE -> 72;
            case GLFW_KEY_INSERT -> 73;
            case GLFW_KEY_HOME -> 74;
            case GLFW_KEY_PAGE_UP -> 75;
            case GLFW_KEY_DELETE -> 76;
            case GLFW_KEY_END -> 77;
            case GLFW_KEY_PAGE_DOWN -> 78;
            case GLFW_KEY_RIGHT -> 79;
            case GLFW_KEY_LEFT -> 80;
            case GLFW_KEY_DOWN -> 81;
            case GLFW_KEY_UP -> 82;
            case GLFW_KEY_NUM_LOCK -> 83;
            case GLFW_KEY_KP_DIVIDE -> 84;
            case GLFW_KEY_KP_MULTIPLY -> 85;
            case GLFW_KEY_KP_SUBTRACT -> 86;
            case GLFW_KEY_KP_ADD -> 87;
            case GLFW_KEY_KP_ENTER -> 88;
            case GLFW_KEY_KP_0 -> 98;
            case GLFW_KEY_KP_DECIMAL -> 99;
            case GLFW_KEY_MENU -> 101;
            case GLFW_KEY_KP_EQUAL -> 103;
            case GLFW_KEY_LEFT_CONTROL -> 224;
            case GLFW_KEY_LEFT_SHIFT -> 225;
            case GLFW_KEY_LEFT_ALT -> 226;
            case GLFW_KEY_LEFT_SUPER -> 227;
            case GLFW_KEY_RIGHT_CONTROL -> 228;
            case GLFW_KEY_RIGHT_SHIFT -> 229;
            case GLFW_KEY_RIGHT_ALT -> 230;
            case GLFW_KEY_RIGHT_SUPER -> 231;
            default -> 0;
        };
    }
}
