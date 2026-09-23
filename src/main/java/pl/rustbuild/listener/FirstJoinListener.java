package pl.rustbuild.listener;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import pl.rustbuild.RustBuildPlugin;
import pl.rustbuild.util.Text;

/** Pierwsze wejscie: starter + losowy Rustowy spawn + brak vanilla join message. */
public final class FirstJoinListener implements Listener {
    private final RustBuildPlugin plugin;

    public FirstJoinListener(RustBuildPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        event.setJoinMessage(null);

        Player player = event.getPlayer();
        if (!player.hasPlayedBefore()) {
            player.getInventory().addItem(new ItemStack(Material.WOODEN_AXE, 1));
            player.getInventory().addItem(new ItemStack(Material.PUMPKIN_PIE, 64));
            player.addPotionEffect(
                    new PotionEffect(
                            PotionEffectType.SPEED,
                            20 * 60 * 5,
                            1,
                            false,
                            false,
                            true
                    ),
                    true
            );

            if (plugin.newPlayerProtection() != null) {
                plugin.newPlayerProtection().activate(player);
            }

            player.sendMessage(Text.mini(
                    "<gradient:#f97316:#facc15><bold>Witamy na RustMC!</bold></gradient> "
                            + "<yellow>Otrzymales itemy startowe, <gold>Speed II</gold> na 5 minut "
                            + "i <green>30 minut ochrony nowego gracza</green>.</yellow>"));

            // Vanilla przy pierwszym wejściu wrzuciloby gracza przy world spawn,
            // czyli w okolice 0/0. My losujemy bezpieczny punkt poza Outpostem.
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (!player.isOnline()) return;
                Location spawn = plugin.spawns() == null ? null : plugin.spawns().randomSpawn();
                if (spawn != null) player.teleport(spawn);
            });
        }
    }
}
