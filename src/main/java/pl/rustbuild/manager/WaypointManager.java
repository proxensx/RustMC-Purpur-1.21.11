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
 * Rustowe waypointy bez klientowego moda.
 *
 * Waypoint jest prawdziwym TextDisplayem stojacym DOKLADNIE w miejscu celu.
 * Nie jedzie z graczem i nie korzysta z offsetu od kamery.
 *
 * Dla dalekich celow:
 * - target chunk jest trzymany przez plugin ticket,
 * - TextDisplay ma bardzo duzy view range,
 * - culling box jest wylaczony,
 * - skala rosnie wraz z dystansem, zeby napis nie znikal wizualnie.
 *
 * Kazdy gracz ma wlasne encje markerow, ukryte przed pozostalymi.
 */
public final class WaypointManager {

    private static final float VIEW_RANGE = 10000.0F;
    private static final float MIN_SCALE = 1.05F;
    private static final float MAX_SCALE = 512.0F;
    private static final double SCALE_DISTANCE = 30.0D;

    private final RustBuildPlugin plugin;

    private final Map<UUID, Location> cupboardTargets = new HashMap<UUID, Location>();
    private final Map<UUID, TextDisplay> safeDisplays = new HashMap<UUID, TextDisplay>();
    private final Map<UUID, TextDisplay> cupboardDisplays = new HashMap<UUID, TextDisplay>();

    /**
     * Bukkit ma tylko jeden plugin ticket na chunk dla danego pluginu.
     * Trzymamy ref-count, zeby jeden gracz nie zdjal ticketa potrzebnego innemu.
     */
    private final Map<String, Integer> chunkTicketRefs = new HashMap<String, Integer>();

    private BukkitTask task;

    public WaypointManager(RustBuildPlugin plugin) {
        this.plugin = plugin;
    }

    public void start() {
        if (task != null) return;
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 10L);
    }

    public void setCupboardWaypoint(Player player, Location target) {
        if (player == null || target == null || target.getWorld() == null) return;

        Location centered = target.getBlock().getLocation().add(0.5D, 2.6D, 0.5D);
        cupboardTargets.put(player.getUniqueId(), centered);

        // Zmiana celu = stary marker musi zniknac z prawdziwej pozycji starej Szafy.
        removeDisplay(cupboardDisplays.remove(player.getUniqueId()));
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

        // getHighestBlockYAt laduje target chunk; marker ma stac nad Outpostem.
        double targetY = targetWorld.getHighestBlockYAt(centerX, centerZ) + 5.0D;
        Location target = new Location(
                targetWorld,
                centerX + 0.5D,
                targetY,
                centerZ + 0.5D
        );

        int distance = horizontalDistance(
                player.getLocation(),
                target.getX(),
                target.getZ()
        );

        Component text = Component.text("◆ SAFE ZONE", NamedTextColor.GREEN)
                .decorate(TextDecoration.BOLD)
                .append(Component.newline())
                .append(Component.text(distance + " blokow", NamedTextColor.WHITE)
                        .decoration(TextDecoration.BOLD, false));

        TextDisplay display = ensureAtTarget(
                player,
                safeDisplays,
                target
        );

        if (display == null) return;

        display.text(text);
        updateScale(display, player.getLocation().distance(target));

        // Idempotentne. Pomaga po zmianach trackingu/chunkow po stronie klienta.
        player.showEntity(plugin, display);
    }

    private void updateCupboard(Player player) {
        UUID id = player.getUniqueId();
        Location target = cupboardTargets.get(id);

        if (target == null) {
            removeDisplay(cupboardDisplays.remove(id));
            return;
        }

        Location cupboardBlock = target.clone().subtract(0.0D, 2.6D, 0.0D);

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

        int distance = horizontalDistance(
                player.getLocation(),
                target.getX(),
                target.getZ()
        );

        Component text = Component.text("◆ SZAFA", NamedTextColor.GOLD)
                .decorate(TextDecoration.BOLD)
                .append(Component.newline())
                .append(Component.text(distance + " blokow", NamedTextColor.WHITE)
                        .decoration(TextDecoration.BOLD, false));

        TextDisplay display = ensureAtTarget(
                player,
                cupboardDisplays,
                target
        );

        if (display == null) return;

        display.text(text);
        updateScale(display, player.getLocation().distance(target));
        player.showEntity(plugin, display);
    }

    /**
     * Tworzy marker bezposrednio na koordynatach celu.
     * Jesli juz istnieje na tym samym celu, nie teleportujemy go w ogole.
     */
    private TextDisplay ensureAtTarget(
            Player player,
            Map<UUID, TextDisplay> map,
            Location target) {

        UUID id = player.getUniqueId();
        TextDisplay current = map.get(id);

        if (current != null
                && current.isValid()
                && current.getWorld() == target.getWorld()
                && current.getLocation().distanceSquared(target) < 0.01D) {
            return current;
        }

        removeDisplay(current);

        acquireChunkTicket(target);

        TextDisplay created = target.getWorld().spawn(
                target,
                TextDisplay.class,
                display -> {
                    display.setPersistent(false);
                    display.setInvulnerable(true);
                    display.setVisibleByDefault(false);

                    // Normalny hologram stojacy w miejscu celu i zawsze zwrocony do gracza.
                    display.setBillboard(Display.Billboard.CENTER);

                    display.setBrightness(new Display.Brightness(15, 15));
                    display.setSeeThrough(true);
                    display.setShadowed(true);
                    display.setDefaultBackground(false);
                    display.setAlignment(TextDisplay.TextAlignment.CENTER);

                    // Bardzo duzy client-side render range.
                    display.setViewRange(VIEW_RANGE);

                    // 0/0 wylacza zwykle ograniczenie culling-boxa Display entity.
                    display.setDisplayWidth(0.0F);
                    display.setDisplayHeight(0.0F);

                    display.setTeleportDuration(0);
                    display.setInterpolationDuration(0);
                    display.setInterpolationDelay(0);
                }
        );

        player.showEntity(plugin, created);
        map.put(id, created);
        return created;
    }

    private void updateScale(TextDisplay display, double distance) {
        float scale = (float) Math.max(
                MIN_SCALE,
                Math.min(MAX_SCALE, distance / SCALE_DISTANCE)
        );

        display.setTransformation(new Transformation(
                new Vector3f(0.0F, 0.0F, 0.0F),
                new Quaternionf(),
                new Vector3f(scale, scale, scale),
                new Quaternionf()
        ));
    }

    private int horizontalDistance(Location from, double targetX, double targetZ) {
        return (int) Math.round(
                Math.hypot(
                        targetX - from.getX(),
                        targetZ - from.getZ()
                )
        );
    }

    private void acquireChunkTicket(Location location) {
        if (location == null || location.getWorld() == null) return;

        World world = location.getWorld();
        int chunkX = location.getBlockX() >> 4;
        int chunkZ = location.getBlockZ() >> 4;
        String key = chunkKey(world, chunkX, chunkZ);

        int refs = chunkTicketRefs.getOrDefault(key, 0);
        if (refs == 0) {
            world.addPluginChunkTicket(chunkX, chunkZ, plugin);
        }

        chunkTicketRefs.put(key, refs + 1);
    }

    private void releaseChunkTicket(Location location) {
        if (location == null || location.getWorld() == null) return;

        World world = location.getWorld();
        int chunkX = location.getBlockX() >> 4;
        int chunkZ = location.getBlockZ() >> 4;
        String key = chunkKey(world, chunkX, chunkZ);

        Integer refs = chunkTicketRefs.get(key);
        if (refs == null) return;

        if (refs <= 1) {
            chunkTicketRefs.remove(key);
            world.removePluginChunkTicket(chunkX, chunkZ, plugin);
        } else {
            chunkTicketRefs.put(key, refs - 1);
        }
    }

    private String chunkKey(World world, int chunkX, int chunkZ) {
        return world.getUID() + ":" + chunkX + ":" + chunkZ;
    }

    private void cleanupOffline(
            Map<UUID, TextDisplay> displays,
            Set<UUID> online) {

        Iterator<Map.Entry<UUID, TextDisplay>> iterator = displays.entrySet().iterator();

        while (iterator.hasNext()) {
            Map.Entry<UUID, TextDisplay> entry = iterator.next();
            if (online.contains(entry.getKey())) continue;

            removeDisplay(entry.getValue());
            iterator.remove();
        }
    }

    private void removeDisplay(TextDisplay display) {
        if (display == null) return;

        Location location = display.getLocation();

        if (display.isValid()) {
            display.remove();
        }

        releaseChunkTicket(location);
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

        // Zabezpieczenie na wypadek przerwania/usuniecia encji przez inny plugin.
        for (World world : Bukkit.getWorlds()) {
            world.removePluginChunkTickets(plugin);
        }
        chunkTicketRefs.clear();
    }
}
