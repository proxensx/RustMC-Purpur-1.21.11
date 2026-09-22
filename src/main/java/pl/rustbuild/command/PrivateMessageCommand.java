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
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Proste prywatne wiadomosci gracz <-> gracz. */
public final class PrivateMessageCommand implements CommandExecutor, TabCompleter {
    private final Map<UUID, UUID> lastConversation =
            new HashMap<UUID, UUID>();

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(ChatColor.RED + "Tej komendy moze uzyc tylko gracz.");
            return true;
        }

        Player from = (Player) sender;
        boolean reply = command.getName().equalsIgnoreCase("r")
                || label.equalsIgnoreCase("r");

        Player to;
        int messageStart;

        if (reply) {
            if (args.length < 1) {
                from.sendMessage(ChatColor.RED + "Uzycie: /r <wiadomosc>");
                return true;
            }

            UUID targetId = lastConversation.get(from.getUniqueId());
            if (targetId == null) {
                from.sendMessage(ChatColor.RED + "Nie masz jeszcze komu odpowiedziec.");
                return true;
            }

            to = Bukkit.getPlayer(targetId);
            if (to == null || !to.isOnline()) {
                from.sendMessage(ChatColor.RED + "Gracz, z ktorym ostatnio pisales, nie jest online.");
                return true;
            }

            messageStart = 0;
        } else {
            if (args.length < 2) {
                from.sendMessage(ChatColor.RED + "Uzycie: /msg <gracz> <wiadomosc>");
                return true;
            }

            to = Bukkit.getPlayerExact(args[0]);
            if (to == null || !to.isOnline()) {
                from.sendMessage(ChatColor.RED + "Ten gracz nie jest online.");
                return true;
            }

            if (to.getUniqueId().equals(from.getUniqueId())) {
                from.sendMessage(ChatColor.RED + "Nie mozesz wyslac wiadomosci do siebie.");
                return true;
            }

            messageStart = 1;
        }

        StringBuilder message = new StringBuilder();
        for (int i = messageStart; i < args.length; i++) {
            if (i > messageStart) message.append(' ');
            message.append(args[i]);
        }

        String text = message.toString().trim();
        if (text.isEmpty()) {
            from.sendMessage(ChatColor.RED + (reply
                    ? "Uzycie: /r <wiadomosc>"
                    : "Uzycie: /msg <gracz> <wiadomosc>"));
            return true;
        }

        sendPrivateMessage(from, to, text);
        return true;
    }

    private void sendPrivateMessage(Player from, Player to, String text) {
        lastConversation.put(from.getUniqueId(), to.getUniqueId());
        lastConversation.put(to.getUniqueId(), from.getUniqueId());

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

        if (command.getName().equalsIgnoreCase("r")
                || alias.equalsIgnoreCase("r")) {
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
