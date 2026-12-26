// Modified by KrkrCraft on 2026-12-25 for JCEF 158 and NeoForge 1.21.1.
package org.cef.misc;

/**
 * Maps CEF's {@code cef_cursor_type_t} to SDL system cursors
 * ({@code SDL_SystemCursor}, see {@code org.lwjgl.sdl.SDLMouse}).
 * <p>
 * The declaration order must match {@code cef_cursor_type_t} exactly,
 * because {@link #fromId(int)} resolves by ordinal.
 */
public enum CefCursorType {
	POINTER(0, 0), // SDL_SYSTEM_CURSOR_DEFAULT
	CROSS(3, 0x36003), // SDL_SYSTEM_CURSOR_CROSSHAIR
	HAND(11, 0x36004), // SDL_SYSTEM_CURSOR_POINTER
	IBEAM(1, 0x36002), // SDL_SYSTEM_CURSOR_TEXT
	WAIT(2, 0), // SDL_SYSTEM_CURSOR_WAIT
	HELP(-1, 0),
	EAST_RESIZE(15, 0x36005), // SDL_SYSTEM_CURSOR_E_RESIZE
	NORTH_RESIZE(13, 0x36006), // SDL_SYSTEM_CURSOR_N_RESIZE
	NORTH_EAST_RESIZE(14, 0x36008), // SDL_SYSTEM_CURSOR_NE_RESIZE
	NORTH_WEST_RESIZE(12, 0x36007), // SDL_SYSTEM_CURSOR_NW_RESIZE
	SOUTH_RESIZE(17, 0x36006), // SDL_SYSTEM_CURSOR_S_RESIZE
	SOUTH_EAST_RESIZE(16, 0x36007), // SDL_SYSTEM_CURSOR_SE_RESIZE
	SOUTH_WEST_RESIZE(18, 0x36008), // SDL_SYSTEM_CURSOR_SW_RESIZE
	WEST_RESIZE(19, 0x36005), // SDL_SYSTEM_CURSOR_W_RESIZE
	NORTH_SOUTH_RESIZE(8, 0x36006), // SDL_SYSTEM_CURSOR_NS_RESIZE
	EAST_WEST_RESIZE(7, 0x36005), // SDL_SYSTEM_CURSOR_EW_RESIZE
	NORTH_EAST_SOUTH_WEST_RESIZE(6, 0x36008), // SDL_SYSTEM_CURSOR_NESW_RESIZE
	NORTH_WEST_SOUTH_EAST_RESIZE(5, 0x36007), // SDL_SYSTEM_CURSOR_NWSE_RESIZE
	COLUMN_RESIZE(7, 0), // SDL_SYSTEM_CURSOR_EW_RESIZE
	ROW_RESIZE(8, 0), // SDL_SYSTEM_CURSOR_NS_RESIZE
	MIDDLE_PANNING(-1, 0),
	EAST_PANNING(-1, 0),
	NORTH_PANNING(-1, 0),
	NORTH_EAST_PANNING(-1, 0),
	NORTH_WEST_PANNING(-1, 0),
	SOUTH_PANNING(-1, 0),
	SOUTH_EAST_PANNING(-1, 0),
	SOUTH_WEST_PANNING(-1, 0),
	WEST_PANNING(-1, 0),
	MOVE(9, 0x36009), // SDL_SYSTEM_CURSOR_MOVE
	VERTICAL_IBEAM(-1, 0), // VERTICAL_TEXT
	CELL(-1, 0),
	CONTEXT_MENU(-1, 0),
	ALIAS(-1, 0),
	PROGRESS(4, 0), // SDL_SYSTEM_CURSOR_PROGRESS
	NO_DROP(10, 0x3600A), // SDL_SYSTEM_CURSOR_NOT_ALLOWED
	COPY(-1, 0),
	NONE(-1, 0),
	NOT_ALLOWED(10, 0x3600A), // SDL_SYSTEM_CURSOR_NOT_ALLOWED
	ZOOM_IN(-1, 0),
	ZOOM_OUT(-1, 0),
	GRAB(-1, 0),
	GRABBING(-1, 0),
	CUSTOM(-1, 0),
	;

	/**
	 * The {@code SDL_SystemCursor} id, or {@code -1} if this CEF cursor type
	 * has no SDL system cursor counterpart.
	 */
	public final int sdlCursorId;

	// WebDisplays 2.1.0 reads the public field directly.
	public final int glfwId;

	CefCursorType(int sdlCursorId, int glfwId) {
		this.glfwId = glfwId;
		this.sdlCursorId = sdlCursorId;
	}

	public static CefCursorType fromId(int id) {
		return id >= 0 && id < values().length ? values()[id] : POINTER;
	}
}
