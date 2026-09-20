package pl.rustbuild.listener;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import pl.rustbuild.RustBuildPlugin;
import pl.rustbuild.util.Text;

/** Adventure chat renderer bez przestarzalego AsyncPlayerChatEvent. */
public final class ChatListener implements Listener {
    private static final LegacyComponentSerializer AMPERSAND = LegacyComponentSerializer.legacyAmpersand();
    private final RustBuildPlugin plugin;

    public ChatListener(RustBuildPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        Player player = event.getPlayer();
        String path = player.isOp() ? "chat.op-format" : "chat.player-format";
        String format = plugin.getConfig().getString(path,
                player.isOp()
                        ? "<dark_gray>[<red>ADMIN</red>]</dark_gray> <red><name></red><dark_gray>: </dark_gray><white><message>"
                        : "<dark_gray>[<gray>GRACZ</gray>]</dark_gray> <aqua><name></aqua><dark_gray>: </dark_gray><white><message>");

        Component message = event.message();
        if (player.hasPermission("rustbuild.chat.color")) {
            String plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
                    .plainText().serialize(message);
            message = AMPERSAND.deserialize(plain);
        }
        Component finalMessage = message;
        event.renderer((source, sourceDisplayName, ignoredMessage, viewer) ->
                Text.chatFormat(format, sourceDisplayName, finalMessage));
    }
}
