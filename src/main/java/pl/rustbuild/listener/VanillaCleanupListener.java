package pl.rustbuild.listener;

import org.bukkit.Bukkit;
import org.bukkit.GameRule;
import org.bukkit.World;
import org.bukkit.event.EventHandler;
import org.bukkit.GameRules;
import org.bukkit.event.Listener;
import org.bukkit.event.world.WorldLoadEvent;

/** Wyłącza vanilla komunikaty achievementów/advancementów. */
public final class VanillaCleanupListener implements Listener {
    public VanillaCleanupListener() {
        for (World world : Bukkit.getWorlds()) apply(world);
    }

    @EventHandler
    public void onWorldLoad(WorldLoadEvent event) {
        apply(event.getWorld());
    }

    private void apply(World world) {
        world.setGameRule(GameRules.SHOW_ADVANCEMENT_MESSAGES, false);
    }
}
