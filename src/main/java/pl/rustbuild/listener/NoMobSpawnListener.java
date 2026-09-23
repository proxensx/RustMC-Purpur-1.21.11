package pl.rustbuild.listener;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Animals;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import pl.rustbuild.RustBuildPlugin;

/** Blokuje wszystkie naturalne i sztuczne spawny mobow na mapie RustMC. */
public final class NoMobSpawnListener implements Listener {
    private final RustBuildPlugin plugin;

    public NoMobSpawnListener(RustBuildPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onCreatureSpawn(CreatureSpawnEvent event) {
        // Mannequiny (i legacy ArmorStandy) sa uzywane przez RustMC jako offline body/sleepers.
        // Paper potrafi przepuscic ich spawn przez CreatureSpawnEvent, wiec
        // nie mozemy ich lapac razem z normalnymi mobami.
        if (event.getEntity() instanceof ArmorStand || event.getEntity() instanceof Mannequin) return;
        if (plugin.safeZoneTrader() != null
                && (plugin.safeZoneTrader().isVendor(event.getEntity())
                || plugin.safeZoneTrader().isVendorSpawn(event.getEntity()))) return;
        if (plugin.pickaxeUpgrader() != null
                && (plugin.pickaxeUpgrader().isVendor(event.getEntity())
                || plugin.pickaxeUpgrader().isVendorSpawn(event.getEntity()))) return;
        if (plugin.gasStationGuards() != null
                && (plugin.gasStationGuards().isGuard(event.getEntity())
                || plugin.gasStationGuards().isSpawningGuard(event.getEntity()))) return;
        if (event.getEntity() instanceof Animals
                && plugin.getConfig().getBoolean("world-spawns.animals", false)) return;
        event.setCancelled(true);
    }

    /** Czyści moby, ktore byly juz zaladowane przed uruchomieniem pluginu. */
    public void purgeExisting() {
        for (World world : Bukkit.getWorlds()) {
            for (LivingEntity entity : world.getLivingEntities()) {
                if (entity instanceof Player) continue;
                if (entity instanceof ArmorStand || entity instanceof Mannequin) continue;
                if (plugin.safeZoneTrader() != null && plugin.safeZoneTrader().isVendor(entity)) continue;
                if (plugin.pickaxeUpgrader() != null && plugin.pickaxeUpgrader().isVendor(entity)) continue;
                if (plugin.gasStationGuards() != null && plugin.gasStationGuards().isGuard(entity)) continue;
                if (entity instanceof Animals && plugin.getConfig().getBoolean(
                        "world-spawns.animals", false)) continue;
                entity.remove();
            }
        }
    }
}
