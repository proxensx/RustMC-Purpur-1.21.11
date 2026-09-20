package pl.rustbuild.listener;

import pl.rustbuild.RustBuildPlugin;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.Arrays;
import java.util.Comparator;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;

public final class ServerCommandListener implements Listener {
    private static final String PREFIX = ChatColor.DARK_GRAY + "[" + ChatColor.GOLD + "RustMC" + ChatColor.DARK_GRAY + "] " + ChatColor.RESET;
    private final RustBuildPlugin plugin;

    public ServerCommandListener(RustBuildPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onCommand(PlayerCommandPreprocessEvent event) {
        if (event.isCancelled()) return;
        String raw = event.getMessage();
        if (raw == null) return;
        String[] split = raw.trim().split("\\s+");
        String cmd = split[0].toLowerCase();
        Player p = event.getPlayer();

        if (cmd.equals("/pl") || cmd.equals("/plugins")) {
            event.setCancelled(true);
            if (!p.isOp() && !p.hasPermission("rustbuild.admin")) {
                p.sendMessage(PREFIX + ChatColor.RED + "Brak uprawnien.");
                return;
            }

            Plugin[] plugins = Bukkit.getPluginManager().getPlugins();
            Arrays.sort(plugins, Comparator.comparing(Plugin::getName, String.CASE_INSENSITIVE_ORDER));

            p.sendMessage(PREFIX + ChatColor.YELLOW + "Pluginy serwera " + ChatColor.DARK_GRAY + "("
                    + ChatColor.WHITE + plugins.length + ChatColor.DARK_GRAY + ")");

            StringBuilder line = new StringBuilder();
            for (Plugin loaded : plugins) {
                String entry = (loaded.isEnabled() ? ChatColor.GREEN + "● " : ChatColor.RED + "● ")
                        + ChatColor.WHITE + loaded.getName()
                        + ChatColor.DARK_GRAY + " v" + loaded.getDescription().getVersion();

                if (line.length() > 0) line.append(ChatColor.DARK_GRAY).append("  |  ");
                line.append(entry);

                if (line.length() > 115) {
                    p.sendMessage(line.toString());
                    line.setLength(0);
                }
            }
            if (line.length() > 0) p.sendMessage(line.toString());
            return;
        }

        if (cmd.equals("/list")) {
            event.setCancelled(true);
            int online = Bukkit.getOnlinePlayers().size();
            int max = Bukkit.getMaxPlayers();
            StringBuilder names = new StringBuilder();
            for (Player onlinePlayer : Bukkit.getOnlinePlayers()) {
                if (names.length() > 0) names.append(ChatColor.GRAY).append(", ");
                names.append(ChatColor.WHITE).append(onlinePlayer.getName());
            }
            p.sendMessage(PREFIX + ChatColor.YELLOW + "Gracze online: " + ChatColor.WHITE + online + ChatColor.GRAY + "/" + ChatColor.WHITE + max);
            if (online > 0) p.sendMessage(ChatColor.GRAY + "Online: " + names.toString());
            return;
        }

        if (cmd.equals("/reload") || cmd.equals("/rl")) {
            event.setCancelled(true);
            if (!p.hasPermission("rustbuild.admin")) {
                p.sendMessage(PREFIX + ChatColor.RED + "Brak uprawnien.");
                return;
            }
            p.sendMessage(PREFIX + ChatColor.YELLOW + "Przeladowywanie serwera...");
            Bukkit.reload();
            for (Player onlinePlayer : Bukkit.getOnlinePlayers()) {
                onlinePlayer.sendMessage(PREFIX + ChatColor.GREEN + "Serwer zostal przeladowany.");
            }
        }
    }
}
