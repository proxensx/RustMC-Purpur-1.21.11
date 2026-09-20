package pl.rustbuild.listener;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChatTabCompleteEvent;

/**
 * Ukrywa liste komend wysylana graczowi po uzyciu TAB-a po znaku '/'.
 * Nie ma wplywu na zwykly player-list TAB ani system rankingu w tablisie.
 */
public final class CommandTabBlockListener implements Listener {

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onCommandTab(PlayerChatTabCompleteEvent event) {
        String message = event.getChatMessage();
        if (message != null && message.startsWith("/")) {
            event.getTabCompletions().clear();
        }
    }
}
