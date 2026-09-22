package pl.rustbuild.manager;

import pl.rustbuild.RustBuildPlugin;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.projectiles.ProjectileSource;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * Rustowy combat-tag:
 * - PvP taguje obie strony,
 * - osobny czerwony BossBar moze byc widoczny jednoczesnie z BossBarem TC/SafeZone,
 * - wejscie w combat natychmiast anuluje crafting i zwraca niewykorzystane materialy.
 */
public final class CombatManager implements Listener {

    private final RustBuildPlugin plugin;
    private final long durationMillis;
    private final Map<UUID, Long> taggedUntil = new HashMap<UUID, Long>();
    private final Map<UUID, BossBar> bars = new HashMap<UUID, BossBar>();
    private final BukkitTask task;

    public CombatManager(RustBuildPlugin plugin) {
        this.plugin = plugin;
        long seconds = Math.max(
                3L,
                plugin.getConfig().getLong("combat-tag.seconds", 15L)
        );
        this.durationMillis = seconds * 1000L;

        this.task = Bukkit.getScheduler().runTaskTimer(
                plugin,
                this::tick,
                1L,
                5L
        );
    }

    public boolean isTagged(Player player) {
        if (player == null) return false;
        Long until = taggedUntil.get(player.getUniqueId());
        return until != null && until > System.currentTimeMillis();
    }

    public long remainingMillis(Player player) {
        if (player == null) return 0L;
        Long until = taggedUntil.get(player.getUniqueId());
        if (until == null) return 0L;
        return Math.max(0L, until - System.currentTimeMillis());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void damage(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) return;

        Player attacker = resolvePlayer(event.getDamager());
        if (attacker == null) return;
        if (attacker.getUniqueId().equals(victim.getUniqueId())) return;

        tag(attacker);
        tag(victim);
    }

    private Player resolvePlayer(Entity damager) {
        if (damager instanceof Player player) {
            return player;
        }

        if (damager instanceof Projectile projectile) {
            ProjectileSource shooter = projectile.getShooter();
            if (shooter instanceof Player player) {
                return player;
            }
        }

        return null;
    }

    private void tag(Player player) {
        UUID uuid = player.getUniqueId();
        long now = System.currentTimeMillis();
        boolean wasTagged = isTagged(player);

        taggedUntil.put(uuid, now + durationMillis);

        if (!wasTagged && plugin.crafting() != null) {
            plugin.crafting().cancelForCombat(player);
        }

        BossBar bar = bars.get(uuid);
        if (bar == null) {
            bar = Bukkit.createBossBar(
                    "",
                    BarColor.RED,
                    BarStyle.SOLID
            );
            bar.addPlayer(player);
            bars.put(uuid, bar);
        }

        bar.setVisible(true);
        updateBar(player, bar, durationMillis);
    }

    private void tick() {
        long now = System.currentTimeMillis();

        Iterator<Map.Entry<UUID, Long>> iterator =
                taggedUntil.entrySet().iterator();

        while (iterator.hasNext()) {
            Map.Entry<UUID, Long> entry = iterator.next();
            UUID uuid = entry.getKey();
            Player player = Bukkit.getPlayer(uuid);

            if (player == null || !player.isOnline()) {
                removeBar(uuid);
                iterator.remove();
                continue;
            }

            long remaining = entry.getValue() - now;

            if (remaining <= 0L) {
                iterator.remove();
                removeBar(uuid);
                player.sendMessage(ChatColor.GREEN + "Nie jestes juz podczas walki.");
                continue;
            }

            BossBar bar = bars.get(uuid);
            if (bar == null) {
                bar = Bukkit.createBossBar("", BarColor.RED, BarStyle.SOLID);
                bar.addPlayer(player);
                bars.put(uuid, bar);
            }

            updateBar(player, bar, remaining);
        }
    }

    private void updateBar(Player player, BossBar bar, long remaining) {
        int seconds = Math.max(
                1,
                (int) Math.ceil(remaining / 1000.0D)
        );

        bar.setTitle(
                ChatColor.RED + "Jestes podczas walki"
                        + ChatColor.DARK_GRAY + " | "
                        + ChatColor.WHITE + seconds + " s"
        );
        bar.setColor(BarColor.RED);
        bar.setStyle(BarStyle.SOLID);
        bar.setProgress(
                Math.max(
                        0.01D,
                        Math.min(1.0D, remaining / (double) durationMillis)
                )
        );
        bar.setVisible(true);

        if (!bar.getPlayers().contains(player)) {
            bar.addPlayer(player);
        }
    }

    @EventHandler
    public void death(PlayerDeathEvent event) {
        clear(event.getEntity());
    }

    @EventHandler
    public void quit(PlayerQuitEvent event) {
        clear(event.getPlayer());
    }

    private void clear(Player player) {
        if (player == null) return;
        UUID uuid = player.getUniqueId();
        taggedUntil.remove(uuid);
        removeBar(uuid);
    }

    private void removeBar(UUID uuid) {
        BossBar bar = bars.remove(uuid);
        if (bar != null) {
            bar.removeAll();
            bar.setVisible(false);
        }
    }

    public void close() {
        if (task != null) {
            task.cancel();
        }

        for (BossBar bar : bars.values()) {
            if (bar != null) bar.removeAll();
        }

        bars.clear();
        taggedUntil.clear();
    }
}
