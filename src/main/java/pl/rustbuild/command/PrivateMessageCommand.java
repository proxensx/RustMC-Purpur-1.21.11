package pl.rustbuild.command;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Proste prywatne wiadomosci gracz <-> gracz. */
public final class PrivateMessageCommand implements CommandExecutor, TabCompleter {

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(ChatColor.RED + "Tej komendy moze uzyc tylko gracz.");
            return true;
        }

        Player from = (Player) sender;

        if (args.length < 2) {
            from.sendMessage(ChatColor.RED + "Uzycie: /msg <gracz> <wiadomosc>");
            return true;
        }

        Player to = Bukkit.getPlayerExact(args[0]);
        if (to == null || !to.isOnline()) {
            from.sendMessage(ChatColor.RED + "Ten gracz nie jest online.");
            return true;
        }

        if (to.getUniqueId().equals(from.getUniqueId())) {
            from.sendMessage(ChatColor.RED + "Nie mozesz wyslac wiadomosci do siebie.");
            return true;
        }

        StringBuilder message = new StringBuilder();
        for (int i = 1; i < args.length; i++) {
            if (i > 1) message.append(' ');
            message.append(args[i]);
        }

        String text = message.toString();

        from.sendMessage(
                ChatColor.DARK_GRAY + "["
                        + ChatColor.GREEN + "Ja"
                        + ChatColor.GRAY + " -> "
                        + ChatColor.GREEN + to.getName()
                        + ChatColor.DARK_GRAY + "] "
                        + ChatColor.WHITE + text
        );

        to.sendMessage(
                ChatColor.DARK_GRAY + "["
                        + ChatColor.GREEN + from.getName()
                        + ChatColor.GRAY + " -> "
                        + ChatColor.GREEN + "Ja"
                        + ChatColor.DARK_GRAY + "] "
                        + ChatColor.WHITE + text
        );

        return true;
    }

    @Override
    public List<String> onTabComplete(
            CommandSender sender,
            Command command,
            String alias,
            String[] args) {

        if (!(sender instanceof Player) || args.length != 1) {
            return Collections.emptyList();
        }

        Player self = (Player) sender;
        String prefix = args[0] == null ? "" : args[0].toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<String>();

        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.getUniqueId().equals(self.getUniqueId())) continue;
            if (player.getName().toLowerCase(Locale.ROOT).startsWith(prefix)) {
                out.add(player.getName());
            }
        }

        Collections.sort(out, String.CASE_INSENSITIVE_ORDER);
        return out;
    }
}
