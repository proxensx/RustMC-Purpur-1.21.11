package pl.rustbuild.manager;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.scheduler.BukkitTask;
import pl.rustbuild.RustBuildPlugin;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Waypointy RustMC oparte o natywny Locator Bar Minecraft 1.21.11.
 *
 * Zamiast przesuwac TextDisplay razem z graczem tworzymy niewidzialny,
 * nieruchomy transmitter waypointu DOKLADNIE na koordynatach celu.
 * Minecraft sam pokazuje jego kierunek na locator barze nawet z bardzo daleka.
 *
 * Gdy gracz podejdzie blizej, dodatkowo dostaje zwykly nieruchomy hologram
 * TextDisplay nad prawdziwym celem. Zero transformacji kamery i zero "plywania".
 */
public final class WaypointManager {

    private static final double WAYPOINT_RANGE = 60_000_000.0D;
    private static final double HOLOGRAM_RANGE = 192.0D;
    private static final double HOLOGRAM_RANGE_SQ = HOLOGRAM_RANGE * HOLOGRAM_RANGE;

    private static final Color SAFE_COLOR = Color.fromRGB(0x55FF55);
    private static final Color CUPBOARD_COLOR = Color.fromRGB(0xFFAA00);

    private final RustBuildPlugin plugin;

    private final Map<UUID, Location> cupboardTargets = new HashMap<UUID, Location>();
    private final Map<UUID, ArmorStand> cupboardMarkers = new HashMap<UUID, ArmorStand>();

    private final Map<UUID, TextDisplay> safeHolograms = new HashMap<UUID, TextDisplay>();
    private final Map<UUID, TextDisplay> cupboardHolograms = new HashMap<UUID, TextDisplay>();

    private final Map<String, Integer> chunkTicketRefs = new HashMap<String, Integer>();

    private ArmorStand safeMarker;
    private Location safeTarget;
    private BukkitTask task;

    public WaypointManager(RustBuildPlugin plugin) {
        this.plugin = plugin;
    }

    public void start() {
        if (task != null) return;

        rebuildSafeTarget();

        task = Bukkit.getScheduler().runTaskTimer(
                plugin,
                this::tick,
                1L,
                10L
        );
    }

    public void setCupboardWaypoint(Player player, Location target) {
        if (player == null || target == null || target.getWorld() == null) return;

        UUID id = player.getUniqueId();
        Location centered = target.getBlock().getLocation().add(0.5D, 0.5D, 0.5D);

        cupboardTargets.put(id, centered);

        removeMarker(cupboardMarkers.remove(id));
        removeHologram(cupboardHolograms.remove(id));

        ensureCupboardMarker(player, centered);
        updateCupboardHologram(player, centered);
    }

    public void clearCupboardWaypoint(Player player) {
        if (player == null) return;

        UUID id = player.getUniqueId();
        cupboardTargets.remove(id);

        removeMarker(cupboardMarkers.remove(id));
        removeHologram(cupboardHolograms.remove(id));
    }

    private void tick() {
        ensureSafeMarker();

        Set<UUID> online = new HashSet<UUID>();

        for (Player player : Bukkit.getOnlinePlayers()) {
            online.add(player.getUniqueId());

            configureReceiver(player);
            updateSafeFor(player);
            updateCupboardFor(player);
        }

        cleanupOffline(cupboardMarkers, online, true);
        cleanupOffline(safeHolograms, online, false);
        cleanupOffline(cupboardHolograms, online, false);

        cupboardTargets.keySet().removeIf(id -> !online.contains(id));
    }

    /**
     * Locator bar i receive range musza byc wlaczone, zeby vanilla klient
     * mogl dostawac waypointy daleko poza render distance.
     */
    private void configureReceiver(Player player) {
        World world = player.getWorld();

        try {
            world.setGameRule(GameRule.LOCATOR_BAR, true);
        } catch (Throwable ignored) {
            // 1.21.11 ma ten gamerule; fallback tylko chroni przed forkiem z innym API.
        }

        AttributeInstance receive = player.getAttribute(Attribute.WAYPOINT_RECEIVE_RANGE);
        if (receive != null && receive.getBaseValue() < WAYPOINT_RANGE) {
            receive.setBaseValue(WAYPOINT_RANGE);
        }
    }

    private void rebuildSafeTarget() {
        String worldName = plugin.getConfig().getString("safe-zone.world", "world");
        World world = Bukkit.getWorld(worldName);

        if (world == null) {
            safeTarget = null;
            return;
        }

        int x = plugin.getConfig().getInt("safe-zone.center-x", 0);
        int z = plugin.getConfig().getInt("safe-zone.center-z", 0);

        double y = world.getHighestBlockYAt(x, z) + 1.0D;

        safeTarget = new Location(
                world,
                x + 0.5D,
                y,
                z + 0.5D
        );
    }

    private void ensureSafeMarker() {
        if (safeTarget == null || safeTarget.getWorld() == null) {
            rebuildSafeTarget();
            if (safeTarget == null) return;
        }

        if (safeMarker != null
                && safeMarker.isValid()
                && safeMarker.getWorld() == safeTarget.getWorld()
                && safeMarker.getLocation().distanceSquared(safeTarget) < 0.01D) {
            return;
        }

        removeMarker(safeMarker);
        safeMarker = spawnWaypointMarker(safeTarget, SAFE_COLOR);

        if (safeMarker != null) {
            for (Player player : Bukkit.getOnlinePlayers()) {
                player.showEntity(plugin, safeMarker);
            }
        }
    }

    private void updateSafeFor(Player player) {
        if (safeTarget == null
                || safeMarker == null
                || !safeMarker.isValid()
                || player.getWorld() != safeTarget.getWorld()) {

            removeHologram(safeHolograms.remove(player.getUniqueId()));
            return;
        }

        player.showEntity(plugin, safeMarker);

        double distanceSq = horizontalDistanceSquared(player.getLocation(), safeTarget);

        if (distanceSq <= HOLOGRAM_RANGE_SQ) {
            int distance = (int) Math.round(Math.sqrt(distanceSq));

            Component text = Component.text("◆ SAFE ZONE", NamedTextColor.GREEN)
                    .decorate(TextDecoration.BOLD)
                    .append(Component.newline())
                    .append(Component.text(distance + " blokow", NamedTextColor.WHITE)
                            .decoration(TextDecoration.BOLD, false));

            Location hologramLocation = safeTarget.clone().add(0.0D, 3.2D, 0.0D);
            TextDisplay hologram = ensureHologram(
                    player,
                    safeHolograms,
                    hologramLocation
            );

            if (hologram != null) hologram.text(text);
        } else {
            removeHologram(safeHolograms.remove(player.getUniqueId()));
        }
    }

    private void updateCupboardFor(Player player) {
        UUID id = player.getUniqueId();
        Location target = cupboardTargets.get(id);

        if (target == null) {
            removeMarker(cupboardMarkers.remove(id));
            removeHologram(cupboardHolograms.remove(id));
            return;
        }

        if (!plugin.cupboards().isCupboard(target.getBlock())
                || !plugin.cupboards().isAuthorizedAtCupboard(player, target)) {

            cupboardTargets.remove(id);
            removeMarker(cupboardMarkers.remove(id));
            removeHologram(cupboardHolograms.remove(id));

            player.sendMessage(org.bukkit.ChatColor.RED
                    + "Waypoint Szafy usuniety - Szafa nie istnieje albo straciles autoryzacje.");
            return;
        }

        if (player.getWorld() != target.getWorld()) {
            removeHologram(cupboardHolograms.remove(id));
            return;
        }

        ArmorStand marker = ensureCupboardMarker(player, target);
        if (marker != null) {
            enforcePrivateVisibility(player, marker);
        }

        updateCupboardHologram(player, target);
    }

    private ArmorStand ensureCupboardMarker(Player owner, Location target) {
        UUID id = owner.getUniqueId();
        ArmorStand current = cupboardMarkers.get(id);

        if (current != null
                && current.isValid()
                && current.getWorld() == target.getWorld()
                && current.getLocation().distanceSquared(target) < 0.01D) {
            return current;
        }

        removeMarker(current);

        ArmorStand created = spawnWaypointMarker(target, CUPBOARD_COLOR);
        if (created == null) return null;

        cupboardMarkers.put(id, created);
        enforcePrivateVisibility(owner, created);
        return created;
    }

    /**
     * Wybrana Szafa jest waypointem tylko wlasciciela wyboru.
     * Paper 1.21.11 respektuje hideEntity/showEntity rowniez dla locator bara.
     */
    private void enforcePrivateVisibility(Player owner, ArmorStand marker) {
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            if (viewer.getUniqueId().equals(owner.getUniqueId())) {
                viewer.showEntity(plugin, marker);
            } else {
                viewer.hideEntity(plugin, marker);
            }
        }
    }

    private ArmorStand spawnWaypointMarker(Location target, Color color) {
        if (target == null || target.getWorld() == null) return null;

        acquireChunkTicket(target);

        ArmorStand stand = target.getWorld().spawn(
                target,
                ArmorStand.class,
                entity -> {
                    entity.setPersistent(false);
                    entity.setInvisible(true);
                    entity.setMarker(true);
                    entity.setGravity(false);
                    entity.setInvulnerable(true);
                    entity.setSilent(true);
                    entity.setCollidable(false);
                    entity.setCanPickupItems(false);
                    entity.setCustomNameVisible(false);

                    AttributeInstance transmit =
                            entity.getAttribute(Attribute.WAYPOINT_TRANSMIT_RANGE);

                    if (transmit != null) {
                        transmit.setBaseValue(WAYPOINT_RANGE);
                    }

                    entity.setWaypointColor(color);
                }
        );

        return stand;
    }

    private void updateCupboardHologram(Player player, Location target) {
        UUID id = player.getUniqueId();

        if (player.getWorld() != target.getWorld()) {
            removeHologram(cupboardHolograms.remove(id));
            return;
        }

        double distanceSq = horizontalDistanceSquared(player.getLocation(), target);

        if (distanceSq > HOLOGRAM_RANGE_SQ) {
            removeHologram(cupboardHolograms.remove(id));
            return;
        }

        int distance = (int) Math.round(Math.sqrt(distanceSq));

        Component text = Component.text("◆ SZAFA", NamedTextColor.GOLD)
                .decorate(TextDecoration.BOLD)
                .append(Component.newline())
                .append(Component.text(distance + " blokow", NamedTextColor.WHITE)
                        .decoration(TextDecoration.BOLD, false));

        Location hologramLocation = target.clone().add(0.0D, 2.2D, 0.0D);

        TextDisplay hologram = ensureHologram(
                player,
                cupboardHolograms,
                hologramLocation
        );

        if (hologram != null) hologram.text(text);
    }

    /**
     * Zwykly, nieruchomy hologram uzywany tylko blisko celu.
     * Nie ma zadnej translacji zależnej od gracza.
     */
    private TextDisplay ensureHologram(
            Player player,
            Map<UUID, TextDisplay> map,
            Location target) {

        UUID id = player.getUniqueId();
        TextDisplay current = map.get(id);

        if (current != null
                && current.isValid()
                && current.getWorld() == target.getWorld()
                && current.getLocation().distanceSquared(target) < 0.01D) {
            player.showEntity(plugin, current);
            return current;
        }

        removeHologram(current);

        TextDisplay created = target.getWorld().spawn(
                target,
                TextDisplay.class,
                display -> {
                    display.setPersistent(false);
                    display.setInvulnerable(true);
                    display.setVisibleByDefault(false);
                    display.setBillboard(Display.Billboard.CENTER);
                    display.setBrightness(new Display.Brightness(15, 15));
                    display.setSeeThrough(true);
                    display.setShadowed(true);
                    display.setDefaultBackground(false);
                    display.setAlignment(TextDisplay.TextAlignment.CENTER);
                    display.setViewRange(4.0F);
                    display.setDisplayWidth(0.0F);
                    display.setDisplayHeight(0.0F);
                }
        );

        player.showEntity(plugin, created);
        map.put(id, created);
        return created;
    }

    private double horizontalDistanceSquared(Location a, Location b) {
        double dx = a.getX() - b.getX();
        double dz = a.getZ() - b.getZ();
        return dx * dx + dz * dz;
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

    private <T> void cleanupOffline(
            Map<UUID, T> map,
            Set<UUID> online,
            boolean marker) {

        Iterator<Map.Entry<UUID, T>> iterator = map.entrySet().iterator();

        while (iterator.hasNext()) {
            Map.Entry<UUID, T> entry = iterator.next();
            if (online.contains(entry.getKey())) continue;

            Object value = entry.getValue();

            if (marker && value instanceof ArmorStand) {
                removeMarker((ArmorStand) value);
            } else if (value instanceof TextDisplay) {
                removeHologram((TextDisplay) value);
            }

            iterator.remove();
        }
    }

    private void removeMarker(ArmorStand marker) {
        if (marker == null) return;

        Location location = marker.getLocation();

        if (marker.isValid()) {
            marker.remove();
        }

        releaseChunkTicket(location);
    }

    private void removeHologram(TextDisplay hologram) {
        if (hologram != null && hologram.isValid()) {
            hologram.remove();
        }
    }

    public void close() {
        if (task != null) {
            task.cancel();
            task = null;
        }

        removeMarker(safeMarker);
        safeMarker = null;

        for (ArmorStand marker : cupboardMarkers.values()) {
            removeMarker(marker);
        }

        for (TextDisplay hologram : safeHolograms.values()) {
            removeHologram(hologram);
        }

        for (TextDisplay hologram : cupboardHolograms.values()) {
            removeHologram(hologram);
        }

        cupboardMarkers.clear();
        safeHolograms.clear();
        cupboardHolograms.clear();
        cupboardTargets.clear();

        for (World world : Bukkit.getWorlds()) {
            world.removePluginChunkTickets(plugin);
        }

        chunkTicketRefs.clear();
    }
}
