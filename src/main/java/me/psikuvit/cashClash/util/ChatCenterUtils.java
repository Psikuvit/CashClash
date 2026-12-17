package me.psikuvit.cashClash.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.map.MinecraftFont;

/**
 * Centres a line in a chat window of the client's default width.
 */
public final class ChatCenterUtils {

    private static final int CHAT_WIDTH_PIXELS = 320;
    private static final int SPACE_PIXELS = 4;
    // Symbols like ⚔ and ★ come from the client's unicode font, roughly this wide with their gap
    private static final int SYMBOL_PIXELS = 9;

    private ChatCenterUtils() {
        throw new AssertionError("Nope.");
    }

    public static Component center(Component line) {
        int spaces = (CHAT_WIDTH_PIXELS - width(line, false)) / 2 / SPACE_PIXELS;
        return spaces <= 0 ? line : Component.text(" ".repeat(spaces)).append(line);
    }

    private static int width(Component component, boolean parentBold) {
        TextDecoration.State state = component.decoration(TextDecoration.BOLD);
        boolean bold = state == TextDecoration.State.NOT_SET ? parentBold : state == TextDecoration.State.TRUE;

        int width = 0;
        if (component instanceof TextComponent text) {
            for (char c : text.content().toCharArray()) {
                width += charWidth(c) + (bold ? 1 : 0);
            }
        }
        for (Component child : component.children()) {
            width += width(child, bold);
        }
        return width;
    }

    private static int charWidth(char c) {
        if (c == ' ') return SPACE_PIXELS;
        String character = String.valueOf(c);
        return c < 128 && MinecraftFont.Font.isValid(character) ? MinecraftFont.Font.getWidth(character) + 1 : SYMBOL_PIXELS;
    }
}
