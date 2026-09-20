package pl.rustbuild.listener;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandSendEvent;
import org.bukkit.event.server.TabCompleteEvent;

/**
 * Ukrywa liste komend bez wstrzykiwania sie w Netty/NMS.
 * Korzysta wylacznie z API Paper/Purpur, wiec nie rozpada sie po aktualizacji.
 */
public final class CommandTabBlocker implements Listener {

    public CommandTabBlocker(org.bukkit.plugin.Plugin ignored) {
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onCommandList(PlayerCommandSendEvent event) {
        if (!event.getPlayer().isOp()) {
            event.getCommands().clear();
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onTabComplete(TabCompleteEvent event) {
        if (event.getSender() instanceof org.bukkit.entity.Player player
                && !player.isOp()
                && event.getBuffer().startsWith("/")) {
            event.setCancelled(true);
            event.getCompletions().clear();
        }
    }

    public void injectOnlinePlayers() {
        // Zachowane jako no-op dla zgodnosci ze starym cyklem startowym.
    }

    public void removeOnlinePlayers() {
        // Brak recznie wstrzykiwanych handlerow do usuniecia.
    }
}
