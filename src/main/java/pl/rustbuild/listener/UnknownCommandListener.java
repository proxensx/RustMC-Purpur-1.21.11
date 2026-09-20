package pl.rustbuild.listener;

import pl.rustbuild.RustBuildPlugin;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.help.HelpTopic;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

public final class UnknownCommandListener implements Listener {
    private final RustBuildPlugin plugin;

    public UnknownCommandListener(RustBuildPlugin plugin) {
        this.plugin = plugin;
    }

    // Te komendy sa calkowicie wylaczone - rowniez ich namespaced warianty.
    private static final Set<String> DISABLED = new HashSet<String>(Arrays.asList(
            "me", "minecraft:me", "bukkit:me",
            "icanhasbukkit", "bukkit:icanhasbukkit", "minecraft:icanhasbukkit",
            "ver", "version", "bukkit:ver", "bukkit:version", "minecraft:ver", "minecraft:version",
            "bukkit:pl", "bukkit:plugins", "minecraft:pl", "minecraft:plugins",
            "?", "help", "bukkit:?", "bukkit:help", "minecraft:help",
            "about", "bukkit:about", "minecraft:about"
    ));

    // Te komendy dzialaja tylko dla OP.
    private static final Set<String> OP_ONLY = new HashSet<String>(Arrays.asList(
            "pl", "plugins"
    ));

    @EventHandler(priority = EventPriority.LOWEST)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        if (e.isCancelled()) return;
        String message = e.getMessage();
        if (message == null || message.length() <= 1) return;

        String raw = message.substring(1).trim();
        if (raw.isEmpty()) return;
        String label = raw.split("\\s+", 2)[0].toLowerCase();

        // /rl i /reload obsluguje ServerCommandListener. Alias /rl nie zawsze ma HelpTopic.
        if (label.equals("rl") || label.equals("reload")) return;

        if (DISABLED.contains(label)) {
            deny(e);
            return;
        }

        if (OP_ONLY.contains(label)) {
            if (!e.getPlayer().isOp()) deny(e);
            return;
        }

        // Komendy RustMC sa rejestrowane runtime, wiec nie musza miec HelpTopic
        // z plugin.yml. Sprawdzamy nasz rejestr zanim uznamy komende za nieznana.
        if (plugin.runtimeCommands() != null && plugin.runtimeCommands().isRegistered(label)) return;

        HelpTopic topic = Bukkit.getHelpMap().getHelpTopic("/" + label);
        if (topic != null) return;

        deny(e);
    }

    private void deny(PlayerCommandPreprocessEvent e) {
        e.setCancelled(true);
        e.getPlayer().sendMessage(ChatColor.RED + "Komenda nieznana");
    }
}
