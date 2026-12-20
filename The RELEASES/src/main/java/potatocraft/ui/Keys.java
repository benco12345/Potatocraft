package potatocraft.ui;

import static org.lwjgl.glfw.GLFW.*;

/** The rebindable controls: ids (used in potatocraft.properties), labels and default keys. */
public final class Keys {
    private Keys() { }

    public static final int FORWARD = 0, BACK = 1, LEFT = 2, RIGHT = 3, JUMP = 4, SNEAK = 5, SPRINT = 6,
            INVENTORY = 7, DROP = 8, CHAT = 9, COMMAND = 10, FLY = 11, INFO = 12, SWAP_OFFHAND = 13;

    public static final String[] ID = {
            "forward", "back", "left", "right", "jump", "sneak", "sprint",
            "inventory", "drop", "chat", "command", "fly", "info", "swapOffhand"};

    public static final String[] LABEL = {
            "Walk forward", "Walk backward", "Strafe left", "Strafe right", "Jump / fly up", "Sneak / fly down", "Sprint",
            "Inventory", "Drop item", "Open chat", "Open command", "Toggle flying", "Info text", "Offhand swap (inv.)"};

    /** Vanilla Minecraft defaults. */
    public static final int[] DEFAULT = {
            GLFW_KEY_W, GLFW_KEY_S, GLFW_KEY_A, GLFW_KEY_D, GLFW_KEY_SPACE, GLFW_KEY_LEFT_SHIFT, GLFW_KEY_LEFT_CONTROL,
            GLFW_KEY_E, GLFW_KEY_Q, GLFW_KEY_T, GLFW_KEY_SLASH, GLFW_KEY_F, GLFW_KEY_F3, GLFW_KEY_F};

    public static int count() { return ID.length; }

    public static int[] defaults() { return DEFAULT.clone(); }

    /** Readable key name, e.g. "Left Shift", "W", "F3". Works without a window. */
    public static String name(int key) {
        if (key == GLFW_KEY_UNKNOWN || key <= 0) return "(none)";
        if (key >= GLFW_KEY_A && key <= GLFW_KEY_Z) return String.valueOf((char) ('A' + key - GLFW_KEY_A));
        if (key >= GLFW_KEY_0 && key <= GLFW_KEY_9) return String.valueOf((char) ('0' + key - GLFW_KEY_0));
        if (key >= GLFW_KEY_F1 && key <= GLFW_KEY_F25) return "F" + (key - GLFW_KEY_F1 + 1);
        if (key >= GLFW_KEY_KP_0 && key <= GLFW_KEY_KP_9) return "Numpad " + (key - GLFW_KEY_KP_0);
        switch (key) {
            case GLFW_KEY_SPACE: return "Space";
            case GLFW_KEY_LEFT_SHIFT: return "Left Shift";
            case GLFW_KEY_RIGHT_SHIFT: return "Right Shift";
            case GLFW_KEY_LEFT_CONTROL: return "Left Ctrl";
            case GLFW_KEY_RIGHT_CONTROL: return "Right Ctrl";
            case GLFW_KEY_LEFT_ALT: return "Left Alt";
            case GLFW_KEY_RIGHT_ALT: return "Right Alt";
            case GLFW_KEY_TAB: return "Tab";
            case GLFW_KEY_CAPS_LOCK: return "Caps Lock";
            case GLFW_KEY_ENTER: return "Enter";
            case GLFW_KEY_BACKSPACE: return "Backspace";
            case GLFW_KEY_INSERT: return "Insert";
            case GLFW_KEY_DELETE: return "Delete";
            case GLFW_KEY_HOME: return "Home";
            case GLFW_KEY_END: return "End";
            case GLFW_KEY_PAGE_UP: return "Page Up";
            case GLFW_KEY_PAGE_DOWN: return "Page Down";
            case GLFW_KEY_UP: return "Up";
            case GLFW_KEY_DOWN: return "Down";
            case GLFW_KEY_LEFT: return "Left";
            case GLFW_KEY_RIGHT: return "Right";
            case GLFW_KEY_SLASH: return "/";
            case GLFW_KEY_BACKSLASH: return "\\";
            case GLFW_KEY_COMMA: return ",";
            case GLFW_KEY_PERIOD: return ".";
            case GLFW_KEY_SEMICOLON: return ";";
            case GLFW_KEY_APOSTROPHE: return "'";
            case GLFW_KEY_LEFT_BRACKET: return "[";
            case GLFW_KEY_RIGHT_BRACKET: return "]";
            case GLFW_KEY_GRAVE_ACCENT: return "`";
            case GLFW_KEY_MINUS: return "-";
            case GLFW_KEY_EQUAL: return "=";
            case GLFW_KEY_KP_ENTER: return "Numpad Enter";
            case GLFW_KEY_KP_ADD: return "Numpad +";
            case GLFW_KEY_KP_SUBTRACT: return "Numpad -";
            case GLFW_KEY_KP_MULTIPLY: return "Numpad *";
            case GLFW_KEY_KP_DIVIDE: return "Numpad /";
            case GLFW_KEY_KP_DECIMAL: return "Numpad .";
            case GLFW_KEY_LEFT_SUPER: return "Left Win";
            case GLFW_KEY_RIGHT_SUPER: return "Right Win";
            case GLFW_KEY_MENU: return "Menu";
            default: return "Key " + key;
        }
    }
}
