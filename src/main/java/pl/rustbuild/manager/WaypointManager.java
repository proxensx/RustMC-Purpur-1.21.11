package pl.rustbuild.manager;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import pl.rustbuild.RustBuildPlugin;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Rustowe waypointy bez resource-packa/moda.
 *
 * Marker jest TextDisplayem trzymanym kilka blokow od gracza w kierunku celu,
 * dlatego pozostaje widoczny nawet wtedy, gdy prawdziwy cel jest tysiace blokow dalej.
 * Encje sa ukryte globalnie i pokazywane tylko konkretnemu graczowi.
 */
public final class WaypointManager {

    private static final double MARKER_DISTANCE = 11.0D;

    private final RustBuildPlugin plugin;
    private final Map<UUID, Location> cupboardTargets = new HashMap<UUID, Location>();
    private final Map<UUID, TextDisplay> safeDisplays = new HashMap<UUID, TextDisplay>();
    private final Map<UUID, TextDisplay> cupboardDisplays = new HashMap<UUID, TextDisplay>();

    private BukkitTask task;

    public WaypointManager(RustBuildPlugin plugin) {
        this.plugin = plugin;
    }

    public void start() {
        if (task != null) return;
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 5L);
    }

    public void setCupboardWaypoint(Player player, Location target) {
        if (player == null || target == null || target.getWorld() == null) return;

        Location centered = target.getBlock().getLocation().add(0.5D, 0.5D, 0.5D);
        cupboardTargets.put(player.getUniqueId(), centered);
        updateCupboard(player);
    }

    public void clearCupboardWaypoint(Player player) {
        if (player == null) return;
        UUID id = player.getUniqueId();
        cupboardTargets.remove(id);
        removeDisplay(cupboardDisplays.remove(id));
    }

    private void tick() {
        Set<UUID> online = new HashSet<UUID>();

        for (Player player : Bukkit.getOnlinePlayers()) {
            online.add(player.getUniqueId());
            updateSafeZone(player);
            updateCupboard(player);
        }

        cleanupOffline(safeDisplays, online);
        cleanupOffline(cupboardDisplays, online);
        cupboardTargets.keySet().removeIf(id -> !online.contains(id));
    }

    private void updateSafeZone(Player player) {
        String worldName = plugin.getConfig().getString("safe-zone.world", "world");
        World targetWorld = Bukkit.getWorld(worldName);

        if (targetWorld == null || player.getWorld() != targetWorld) {
            removeDisplay(safeDisplays.remove(player.getUniqueId()));
            return;
        }

        double targetX = plugin.getConfig().getInt("safe-zone.center-x", 0) + 0.5D;
        double targetZ = plugin.getConfig().getInt("safe-zone.center-z", 0) + 0.5D;
        int distance = horizontalDistance(player.getLocation(), targetX, targetZ);

        Component text = Component.text("◆ SAFE ZONE", NamedTextColor.GREEN)
                .decorate(TextDecoration.BOLD)
                .append(Component.newline())
                .append(Component.text(distance + " blokow", NamedTextColor.WHITE)
                        .decoration(TextDecoration.BOLD, false));

        TextDisplay display = ensureDisplay(player, safeDisplays, true);
        if (display == null) return;

        display.text(text);
        display.teleport(markerLocation(player, targetX, targetZ, 2.0D));
    }

    private void updateCupboard(Player player) {
        UUID id = player.getUniqueId();
        Location target = cupboardTargets.get(id);

        if (target == null) {
            removeDisplay(cupboardDisplays.remove(id));
            return;
        }

        if (!plugin.cupboards().isCupboard(target.getBlock())
                || !plugin.cupboards().isAuthorizedAtCupboard(player, target)) {
            cupboardTargets.remove(id);
            removeDisplay(cupboardDisplays.remove(id));
            player.sendMessage(org.bukkit.ChatColor.RED + "Waypoint Szafy usuniety - Szafa nie istnieje albo straciles autoryzacje.");
            return;
        }

        if (target.getWorld() != player.getWorld()) {
            removeDisplay(cupboardDisplays.remove(id));
            return;
        }

        double targetX = target.getX();
        double targetZ = target.getZ();
        int distance = horizontalDistance(player.getLocation(), targetX, targetZ);

        Component text = Component.text("◆ SZAFA", NamedTextColor.GOLD)
                .decorate(TextDecoration.BOLD)
                .append(Component.newline())
                .append(Component.text(distance + " blokow", NamedTextColor.WHITE)
                        .decoration(TextDecoration.BOLD, false));

        TextDisplay display = ensureDisplay(player, cupboardDisplays, false);
        if (display == null) return;

        display.text(text);
        display.teleport(markerLocation(player, targetX, targetZ, 0.65D));
    }

    private TextDisplay ensureDisplay(
            Player player,
            Map<UUID, TextDisplay> map,
            boolean safeZone) {

        UUID id = player.getUniqueId();
        TextDisplay current = map.get(id);

        if (current != null
                && current.isValid()
                && current.getWorld() == player.getWorld()) {
            return current;
        }

        removeDisplay(current);

        Location spawn = player.getEyeLocation().add(0.0D, safeZone ? 2.0D : 0.65D, 0.0D);
        TextDisplay created = player.getWorld().spawn(spawn, TextDisplay.class, display -> {
            display.setPersistent(false);
            display.setInvulnerable(true);
            display.setVisibleByDefault(false);
            display.setBillboard(Display.Billboard.CENTER);
            display.setBrightness(new Display.Brightness(15, 15));
            display.setSeeThrough(true);
            display.setShadowed(true);
            display.setDefaultBackground(false);
            display.setAlignment(TextDisplay.TextAlignment.CENTER);
        });

        player.showEntity(plugin, created);
        map.put(id, created);
        return created;
    }

    private Location markerLocation(
            Player player,
            double targetX,
            double targetZ,
            double yOffset) {

        Location eye = player.getEyeLocation();

        double dx = targetX - eye.getX();
        double dz = targetZ - eye.getZ();
        double length = Math.hypot(dx, dz);

        if (length < 0.001D) {
            return eye.clone().add(0.0D, yOffset, 0.0D);
        }

        double distance = Math.min(MARKER_DISTANCE, Math.max(2.0D, length));
        double nx = dx / length;
        double nz = dz / length;

        return new Location(
                player.getWorld(),
                eye.getX() + nx * distance,
                eye.getY() + yOffset,
                eye.getZ() + nz * distance
        );
    }

    private int horizontalDistance(Location from, double targetX, double targetZ) {
        return (int) Math.round(Math.hypot(targetX - from.getX(), targetZ - from.getZ()));
    }

    private void cleanupOffline(Map<UUID, TextDisplay> displays, Set<UUID> online) {
        Iterator<Map.Entry<UUID, TextDisplay>> iterator = displays.entrySet().iterator();

        while (iterator.hasNext()) {
            Map.Entry<UUID, TextDisplay> entry = iterator.next();
            if (online.contains(entry.getKey())) continue;

            removeDisplay(entry.getValue());
            iterator.remove();
        }
    }

    private void removeDisplay(TextDisplay display) {
        if (display != null && display.isValid()) {
            display.remove();
        }
    }

    public void close() {
        if (task != null) {
            task.cancel();
            task = null;
        }

        for (TextDisplay display : safeDisplays.values()) removeDisplay(display);
        for (TextDisplay display : cupboardDisplays.values()) removeDisplay(display);

        safeDisplays.clear();
        cupboardDisplays.clear();
        cupboardTargets.clear();
    }
}
