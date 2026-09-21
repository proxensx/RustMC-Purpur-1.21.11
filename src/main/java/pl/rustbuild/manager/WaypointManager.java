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
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;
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
 * Encja TextDisplay pozostaje technicznie blisko gracza, zeby klient zawsze ja
 * trackowal, ale jej transformacja przesuwa sam render dokladnie na wspolrzedne
 * celu. Dzieki temu waypoint wizualnie stoi w miejscu Szafy / Safe Zone zamiast
 * jechac razem z graczem.
 */
public final class WaypointManager {

    private static final float MIN_SCALE = 0.85F;
    private static final float MAX_SCALE = 140.0F;
    private static final double SCALE_DISTANCE = 16.0D;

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

        Location centered = target.getBlock().getLocation().add(0.5D, 2.35D, 0.5D);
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

        int centerX = plugin.getConfig().getInt("safe-zone.center-x", 0);
        int centerZ = plugin.getConfig().getInt("safe-zone.center-z", 0);

        double targetX = centerX + 0.5D;
        double targetZ = centerZ + 0.5D;
        // Marker stoi realnie nad srodkiem Outpostu, a nie na wysokosci gracza.
        double targetY = targetWorld.getHighestBlockYAt(centerX, centerZ) + 5.0D;

        Location target = new Location(targetWorld, targetX, targetY, targetZ);
        int distance = horizontalDistance(player.getLocation(), targetX, targetZ);

        Component text = Component.text("◆ SAFE ZONE", NamedTextColor.GREEN)
                .decorate(TextDecoration.BOLD)
                .append(Component.newline())
                .append(Component.text(distance + " blokow", NamedTextColor.WHITE)
                        .decoration(TextDecoration.BOLD, false));

        TextDisplay display = ensureDisplay(player, safeDisplays);
        if (display == null) return;

        display.text(text);
        anchorVisualAt(player, display, target);
    }

    private void updateCupboard(Player player) {
        UUID id = player.getUniqueId();
        Location target = cupboardTargets.get(id);

        if (target == null) {
            removeDisplay(cupboardDisplays.remove(id));
            return;
        }

        // Sprawdzamy blok Szafy ponizej hologramu (target jest +2.35 Y).
        Location cupboardBlock = target.clone().subtract(0.0D, 2.35D, 0.0D);

        if (!plugin.cupboards().isCupboard(cupboardBlock.getBlock())
                || !plugin.cupboards().isAuthorizedAtCupboard(player, cupboardBlock)) {
            cupboardTargets.remove(id);
            removeDisplay(cupboardDisplays.remove(id));
            player.sendMessage(org.bukkit.ChatColor.RED
                    + "Waypoint Szafy usuniety - Szafa nie istnieje albo straciles autoryzacje.");
            return;
        }

        if (target.getWorld() != player.getWorld()) {
            removeDisplay(cupboardDisplays.remove(id));
            return;
        }

        int distance = horizontalDistance(player.getLocation(), target.getX(), target.getZ());

        Component text = Component.text("◆ SZAFA", NamedTextColor.GOLD)
                .decorate(TextDecoration.BOLD)
                .append(Component.newline())
                .append(Component.text(distance + " blokow", NamedTextColor.WHITE)
                        .decoration(TextDecoration.BOLD, false));

        TextDisplay display = ensureDisplay(player, cupboardDisplays);
        if (display == null) return;

        display.text(text);
        anchorVisualAt(player, display, target);
    }

    /**
     * Sama encja siedzi przy graczu (wiec jest zawsze trackowana), ale render
     * przesuwamy transformacja na prawdziwe wspolrzedne celu.
     *
     * Skala rosnie z odlegloscia, zeby napis nie robil sie mikroskopijny przy
     * dalekim waypointcie. Wizualny punkt nadal pozostaje caly czas w tym samym
     * miejscu swiata.
     */
    private void anchorVisualAt(Player player, TextDisplay display, Location target) {
        Location base = player.getEyeLocation();

        // Encja bazowa jedzie z graczem tylko technicznie. Jej render nie jedzie,
        // bo ponizszy translation kompensuje caly ruch do stalego targetu.
        display.teleport(base);

        double dx = target.getX() - base.getX();
        double dy = target.getY() - base.getY();
        double dz = target.getZ() - base.getZ();
        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);

        float scale = (float) Math.max(
                MIN_SCALE,
                Math.min(MAX_SCALE, distance / SCALE_DISTANCE)
        );

        /*
         * Billboard zostawiamy FIXED, bo billboard CENTER obrocilby rowniez
         * ogromny offset translacji i waypoint zaczalby plywac przy obracaniu kamery.
         * Zamiast tego obracamy tylko sama geometrie tekstu w Transformation:
         * translacja zostaje w osiach swiata, a napis nadal patrzy na gracza.
         */
        Location facing = target.clone();
        facing.setDirection(player.getEyeLocation().toVector().subtract(target.toVector()));
        float yaw = facing.getYaw();

        Quaternionf facePlayer = new Quaternionf()
                .rotateY((float) Math.toRadians(-yaw));

        display.setTransformation(new Transformation(
                new Vector3f((float) dx, (float) dy, (float) dz),
                facePlayer,
                new Vector3f(scale, scale, scale),
                new Quaternionf()
        ));
    }

    private TextDisplay ensureDisplay(
            Player player,
            Map<UUID, TextDisplay> map) {

        UUID id = player.getUniqueId();
        TextDisplay current = map.get(id);

        if (current != null
                && current.isValid()
                && current.getWorld() == player.getWorld()) {
            return current;
        }

        removeDisplay(current);

        TextDisplay created = player.getWorld().spawn(
                player.getEyeLocation(),
                TextDisplay.class,
                display -> {
                    display.setPersistent(false);
                    display.setInvulnerable(true);
                    display.setVisibleByDefault(false);
                    display.setBillboard(Display.Billboard.FIXED);
                    display.setBrightness(new Display.Brightness(15, 15));
                    display.setSeeThrough(true);
                    display.setShadowed(true);
                    display.setDefaultBackground(false);
                    display.setAlignment(TextDisplay.TextAlignment.CENTER);

                    // Base entity jest zawsze przy graczu, wiec ten range jest
                    // tylko zapasem i nie zalezy od dystansu do faktycznego celu.
                    display.setViewRange(16.0F);
                    display.setDisplayWidth(0.0F);
                    display.setDisplayHeight(0.0F);
                    display.setTeleportDuration(0);
                    display.setInterpolationDuration(0);
                }
        );

        player.showEntity(plugin, created);
        map.put(id, created);
        return created;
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
