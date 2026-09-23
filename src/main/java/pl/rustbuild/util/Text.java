package pl.rustbuild.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

/** Wspolna warstwa tekstu Adventure dla calego pluginu. */
public final class Text {
    private static final MiniMessage MINI = MiniMessage.miniMessage();
    private static final LegacyComponentSerializer SECTION = LegacyComponentSerializer.legacySection();
    private static final LegacyComponentSerializer AMPERSAND = LegacyComponentSerializer.legacyAmpersand();

    private Text() {
    }

    public static Component mini(String input) {
        return MINI.deserialize(input == null ? "" : input);
    }

    /**
     * Minecraft renders custom item display names/lore italic by default.
     * Explicitly disabling italics at the Adventure root keeps all MiniMessage
     * colors/gradients while making trader and upgrader tooltips upright.
     */
    public static Component nonItalicMini(String input) {
        return mini(input).decoration(TextDecoration.ITALIC, false);
    }

    public static Component legacy(String input) {
        return SECTION.deserialize(input == null ? "" : input);
    }

    public static Component configured(String input) {
        String value = input == null ? "" : input;
        return value.indexOf('<') >= 0 ? MINI.deserialize(value) : AMPERSAND.deserialize(value);
    }

    public static Component chatFormat(String format, Component name, Component message) {
        String value = format == null ? "" : format;
        if (value.indexOf('<') >= 0) {
            return MINI.deserialize(value,
                    Placeholder.component("name", name),
                    Placeholder.component("message", message));
        }

        Component result = Component.empty();
        int cursor = 0;
        while (cursor < value.length()) {
            int nameAt = value.indexOf("{name}", cursor);
            int messageAt = value.indexOf("{message}", cursor);
            int next;
            boolean insertName;
            if (nameAt < 0) {
                next = messageAt;
                insertName = false;
            } else if (messageAt < 0 || nameAt < messageAt) {
                next = nameAt;
                insertName = true;
            } else {
                next = messageAt;
                insertName = false;
            }
            if (next < 0) return result.append(AMPERSAND.deserialize(value.substring(cursor)));
            result = result.append(AMPERSAND.deserialize(value.substring(cursor, next)))
                    .append(insertName ? name : message);
            cursor = next + (insertName ? 6 : 9);
        }
        return result;
    }
}
