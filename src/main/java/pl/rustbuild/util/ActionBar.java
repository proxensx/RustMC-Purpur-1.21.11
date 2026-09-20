package pl.rustbuild.util;

import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;

/** Natywny actionbar Adventure dostarczany przez Paper/Purpur. */
public final class ActionBar {
    private ActionBar() {
    }

    /** Zgodnosc ze starymi wywolaniami opartymi o kody sekcji. */
    public static void send(Player player, String legacyText) {
        player.sendActionBar(Text.legacy(legacyText));
    }

    public static void send(Player player, Component component) {
        player.sendActionBar(component);
    }

    public static void mini(Player player, String miniMessage) {
        player.sendActionBar(Text.mini(miniMessage));
    }
}
