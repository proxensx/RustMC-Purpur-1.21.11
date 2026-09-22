package pl.rustbuild.command;

import pl.rustbuild.RustBuildPlugin;

import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** Wlasne /kill bez vanilla command-feedback, z kara rankingowa. */
public final class KillCommand implements CommandExecutor {

    private final RustBuildPlugin plugin;

    public KillCommand(RustBuildPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(ChatColor.RED + "Ta komenda jest tylko dla graczy.");
            return true;
        }

        Player player = (Player) sender;
        if (player.isDead() || player.getHealth() <= 0.0D) {
            return true;
        }

        if (plugin.escape() != null) {
            plugin.escape().cancelSilently(player);
        }

        if (plugin.ranking() != null) {
            plugin.ranking().markSelfKill(player);
        }

        // Zadnego dispatchowania minecraft:kill -> brak vanilla command feedback.
        // Sama smierc przechodzi normalnie przez PlayerDeathEvent i nasz ranking.
        player.setHealth(0.0D);
        return true;
    }
}
