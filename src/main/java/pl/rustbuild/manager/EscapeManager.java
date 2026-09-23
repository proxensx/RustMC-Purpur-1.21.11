package pl.rustbuild.manager;

import pl.rustbuild.RustBuildPlugin;
import pl.rustbuild.util.ActionBar;

import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * /escape:
 * - 30 s stania w miejscu,
 * - po udanej ucieczce 60 s cooldownu na kolejne /escape,
 * - bardzo widoczny particle-ring widoczny dla wszystkich,
 * - ruch po XYZ anuluje odliczanie (obracanie kamera nie),
 * - po zakonczeniu: aktywne lozko, a gdy go brak - losowy Rustowy spawn.
 */
public final class EscapeManager implements Listener, CommandExecutor {

    private final RustBuildPlugin plugin;
    private final long durationMillis;
    private final double radius;
    private final long cooldownMillis;
    private final Map<UUID, EscapeState> active = new HashMap<UUID, EscapeState>();
    private final Map<UUID, Long> cooldownUntil = new HashMap<UUID, Long>();
    private final BukkitTask task;

    public EscapeManager(RustBuildPlugin plugin) {
        this.plugin = plugin;
        long seconds = Math.max(5L, plugin.getConfig().getLong("escape.seconds", 30L));
        this.durationMillis = seconds * 1000L;
        this.radius = Math.max(1.25D, plugin.getConfig().getDouble("escape.particle-radius", 2.4D));
        this.cooldownMillis = Math.max(
                0L,
                plugin.getConfig().getLong("escape.cooldown-seconds", 60L)
        ) * 1000L;

        this.task = plugin.getServer().getScheduler().runTaskTimer(
                plugin,
                this::tick,
                1L,
                2L
        );
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(ChatColor.RED + "Ta komenda jest tylko dla graczy.");
            return true;
        }

        Player player = (Player) sender;
        UUID uuid = player.getUniqueId();

        if (active.containsKey(uuid)) {
            player.sendMessage(ChatColor.YELLOW + "Ucieczka juz trwa. Nie ruszaj sie.");
            return true;
        }

        Long until = cooldownUntil.get(uuid);
        long now = System.currentTimeMillis();
        if (until != null && until.longValue() > now) {
            long secondsLeft = Math.max(1L, (until.longValue() - now + 999L) / 1000L);
            player.sendMessage(
                    ChatColor.RED + "/escape bedzie dostepne za "
                            + ChatColor.WHITE + secondsLeft
                            + ChatColor.RED + " s."
            );
            return true;
        }
        if (until != null) cooldownUntil.remove(uuid);

        if (player.isDead() || player.getHealth() <= 0.0D) {
            return true;
        }

        Location origin = player.getLocation().clone();
        active.put(uuid, new EscapeState(origin, System.currentTimeMillis() + durationMillis));

        player.sendMessage(
                ChatColor.GOLD + "Rozpoczeto ucieczke. "
                        + ChatColor.GRAY + "Nie ruszaj sie przez "
                        + ChatColor.WHITE + (durationMillis / 1000L)
                        + ChatColor.GRAY + " sekund."
        );
        player.playSound(player.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 0.85F, 1.25F);
        renderBoundary(origin);
        updateActionBar(player, durationMillis);
        return true;
    }

    private void tick() {
        long now = System.currentTimeMillis();

        Iterator<Map.Entry<UUID, EscapeState>> iterator = active.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, EscapeState> entry = iterator.next();
            UUID uuid = entry.getKey();
            EscapeState state = entry.getValue();
            Player player = plugin.getServer().getPlayer(uuid);

            if (player == null || !player.isOnline() || player.isDead()) {
                iterator.remove();
                continue;
            }

            long remaining = state.endsAt - now;

            if (remaining <= 0L) {
                iterator.remove();
                finish(player);
                continue;
            }

            updateActionBar(player, remaining);
            renderBoundary(state.origin);
        }
    }

    private void finish(Player player) {
        Location destination = null;
        boolean bed = false;

        if (plugin.beds() != null) {
            destination = plugin.beds().activeBedSpawn(player);
            bed = destination != null;
        }

        if (destination == null && plugin.spawns() != null) {
            destination = plugin.spawns().randomSpawn();
        }

        if (destination == null) {
            player.sendMessage(ChatColor.RED + "Nie znaleziono bezpiecznego miejsca do ucieczki.");
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.8F, 0.7F);
            return;
        }

        player.teleport(destination);
        if (cooldownMillis > 0L) {
            cooldownUntil.put(
                    player.getUniqueId(),
                    System.currentTimeMillis() + cooldownMillis
            );
        }
        player.playSound(destination, Sound.ENTITY_ENDERMAN_TELEPORT, 1.0F, 1.15F);
        ActionBar.send(
                player,
                ChatColor.GREEN + "UCIECZKA UDANA"
                        + ChatColor.DARK_GRAY + " | "
                        + ChatColor.WHITE + (bed ? "Lozko" : "Losowy spawn")
        );
    }

    private void updateActionBar(Player player, long remainingMillis) {
        long seconds = Math.max(1L, (remainingMillis + 999L) / 1000L);
        ActionBar.send(
                player,
                ChatColor.GOLD + "Ucieczka za: "
                        + ChatColor.WHITE + seconds
                        + ChatColor.YELLOW + " s"
                        + ChatColor.DARK_GRAY + " | "
                        + ChatColor.RED + "NIE RUSZAJ SIE"
        );
    }

    private void renderBoundary(Location origin) {
        if (origin == null) return;
        World world = origin.getWorld();
        if (world == null) return;

        double bottomY = origin.getY() + 0.08D;
        double topY = origin.getY() + 1.55D;

        // Nizszy, ciaśniejszy obreb - blisko gracza zamiast wielkiej klatki.
        // World#spawnParticle wysyla efekt wszystkim graczom, ktorzy maja
        // ten fragment swiata w zasiegu renderowania.
        int points = 48;
        for (int i = 0; i < points; i++) {
            double angle = (Math.PI * 2.0D * i) / points;
            double x = origin.getX() + Math.cos(angle) * radius;
            double z = origin.getZ() + Math.sin(angle) * radius;

            world.spawnParticle(Particle.END_ROD, x, bottomY, z, 1, 0.0D, 0.0D, 0.0D, 0.0D);

            if ((i & 1) == 0) {
                world.spawnParticle(Particle.FLAME, x, topY, z, 1, 0.0D, 0.0D, 0.0D, 0.0D);
            }

            if (i % 6 == 0) {
                for (double y = bottomY + 0.35D; y < topY; y += 0.35D) {
                    world.spawnParticle(Particle.END_ROD, x, y, z, 1, 0.0D, 0.0D, 0.0D, 0.0D);
                }
            }
        }
    }

    @EventHandler
    public void move(PlayerMoveEvent event) {
        EscapeState state = active.get(event.getPlayer().getUniqueId());
        if (state == null || event.getTo() == null) return;

        Location to = event.getTo();
        Location from = state.origin;

        if (to.getWorld() == null || from.getWorld() == null
                || !to.getWorld().equals(from.getWorld())) {
            cancel(event.getPlayer(), true);
            return;
        }

        double dx = to.getX() - from.getX();
        double dy = to.getY() - from.getY();
        double dz = to.getZ() - from.getZ();

        // 5 cm tolerancji chroni przed mikroroznicami pozycji, ale normalny
        // krok, skok, spadek albo knockback natychmiast przerywa escape.
        if (dx * dx + dy * dy + dz * dz > 0.0025D) {
            cancel(event.getPlayer(), true);
        }
    }

    private void cancel(Player player, boolean message) {
        if (player == null) return;
        EscapeState removed = active.remove(player.getUniqueId());
        if (removed == null) return;

        if (message) {
            ActionBar.send(player, ChatColor.RED + "UCIECZKA ANULOWANA - poruszyles sie");
            player.playSound(player.getLocation(), Sound.BLOCK_BEACON_DEACTIVATE, 0.8F, 0.85F);
        }
    }

    public void cancelSilently(Player player) {
        cancel(player, false);
    }

    @EventHandler
    public void death(PlayerDeathEvent event) {
        cancelSilently(event.getEntity());
    }

    @EventHandler
    public void quit(PlayerQuitEvent event) {
        cancelSilently(event.getPlayer());
    }

    public void close() {
        if (task != null) task.cancel();
        active.clear();
        cooldownUntil.clear();
    }

    private static final class EscapeState {
        final Location origin;
        final long endsAt;

        EscapeState(Location origin, long endsAt) {
            this.origin = origin;
            this.endsAt = endsAt;
        }
    }
}
