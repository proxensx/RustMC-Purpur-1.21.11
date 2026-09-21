package pl.rustbuild.manager;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.scheduler.BukkitTask;
import pl.rustbuild.RustBuildPlugin;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Waypointy RustMC.
 *
 * Daleki marker nie jest juz encja stojaca w chunku celu. Zamiast tego wysylamy
 * konkretnemu graczowi natywny packet ClientboundTrackedWaypointPacket z prawdziwa
 * pozycja celu. Klient 1.21.11 sam liczy kierunek waypointu niezaleznie od render
 * distance, wiec marker nie znika przy 200/500/2000 blokach i nie jest widoczny
 * dla innych graczy.
 *
 * Blisko celu nadal pokazujemy nieruchomy TextDisplay z nazwa i dystansem.
 */
public final class WaypointManager {

    private static final double HOLOGRAM_RANGE = 140.0D;
    private static final double HOLOGRAM_RANGE_SQ = HOLOGRAM_RANGE * HOLOGRAM_RANGE;

    /*
     * Vanilla locator bar rysuje waypoint tylko w zakresie +/-60 stopni kamery,
     * a dla dystansu >=332 blokow zmienia ikonke na malutki 3x3 sprite.
     *
     * Dlatego na sam HUD wysylamy "proxy" 48 blokow od gracza, ale zawsze
     * dokladnie w kierunku prawdziwego celu. Przy celu poza ekranem kat jest
     * dociskany do krawedzi +/-55 stopni, wiec znacznik nie znika.
     *
     * 48 blokow wymusza najwiekszy vanilla sprite waypointu (default_0).
     */
    private static final double LOCATOR_PROXY_DISTANCE = 48.0D;
    private static final double LOCATOR_EDGE_ANGLE = 55.0D;

    private static final int SAFE_COLOR = 0x55FF55;
    private static final int CUPBOARD_COLOR = 0xFFAA00;

    private static final UUID SAFE_WAYPOINT_ID =
            UUID.nameUUIDFromBytes("rustmc:safe-zone".getBytes(StandardCharsets.UTF_8));

    private final RustBuildPlugin plugin;

    private final Map<UUID, Location> cupboardTargets = new HashMap<UUID, Location>();

    private final Set<UUID> safeTracked = new HashSet<UUID>();
    private final Set<UUID> cupboardTracked = new HashSet<UUID>();

    private final Map<UUID, TextDisplay> safeHolograms = new HashMap<UUID, TextDisplay>();
    private final Map<UUID, TextDisplay> cupboardHolograms = new HashMap<UUID, TextDisplay>();

    private BukkitTask task;

    /*
     * NMS tylko przez reflection, wiec projekt nadal kompiluje sie na samym paper-api.
     * Plugin i tak jest targetowany konkretnie pod Purpur/Paper 1.21.11.
     */
    private boolean packetReflectionReady;
    private boolean packetReflectionFailed;
    private Constructor<?> iconConstructor;
    private Constructor<?> blockPosConstructor;
    private Field iconColorField;
    private Method addWaypointPositionMethod;
    private Method updateWaypointPositionMethod;
    private Method removeWaypointMethod;

    public WaypointManager(RustBuildPlugin plugin) {
        this.plugin = plugin;
        initPacketReflection();
    }

    public void start() {
        if (task != null) return;

        task = Bukkit.getScheduler().runTaskTimer(
                plugin,
                this::tick,
                1L,
                2L
        );
    }

    public void setCupboardWaypoint(Player player, Location target) {
        if (player == null || target == null || target.getWorld() == null) return;

        UUID playerId = player.getUniqueId();
        Location centered = target.getBlock().getLocation().add(0.5D, 0.5D, 0.5D);

        // Usuwamy poprzedni waypoint tego gracza zanim ustawimy nowy.
        if (cupboardTracked.remove(playerId)) {
            sendRemove(player, cupboardWaypointId(playerId));
        }

        removeHologram(cupboardHolograms.remove(playerId));

        cupboardTargets.put(playerId, centered);

        if (player.getWorld() == centered.getWorld()) {
            sendTrack(
                    player,
                    cupboardWaypointId(playerId),
                    locatorDisplayTarget(player, centered),
                    CUPBOARD_COLOR
            );
            cupboardTracked.add(playerId);
        }

        updateCupboardHologram(player, centered);
    }

    public void clearCupboardWaypoint(Player player) {
        if (player == null) return;

        UUID id = player.getUniqueId();
        cupboardTargets.remove(id);

        if (cupboardTracked.remove(id)) {
            sendRemove(player, cupboardWaypointId(id));
        }

        removeHologram(cupboardHolograms.remove(id));
    }

    private void tick() {
        Set<UUID> online = new HashSet<UUID>();

        for (Player player : Bukkit.getOnlinePlayers()) {
            UUID id = player.getUniqueId();
            online.add(id);

            enableLocatorBar(player);

            updateSafe(player);
            updateCupboard(player);
        }

        cleanupOffline(safeHolograms, online);
        cleanupOffline(cupboardHolograms, online);

        safeTracked.retainAll(online);
        cupboardTracked.retainAll(online);
        cupboardTargets.keySet().retainAll(online);
    }

    private void enableLocatorBar(Player player) {
        try {
            player.getWorld().setGameRule(GameRule.LOCATOR_BAR, true);
        } catch (Throwable ignored) {
        }
    }

    private void updateSafe(Player player) {
        Location target = safeTarget();

        if (target == null || player.getWorld() != target.getWorld()) {
            if (safeTracked.remove(player.getUniqueId())) {
                sendRemove(player, SAFE_WAYPOINT_ID);
            }

            removeHologram(safeHolograms.remove(player.getUniqueId()));
            return;
        }

        UUID id = player.getUniqueId();

        Location hudTarget = locatorDisplayTarget(player, target);

        if (!safeTracked.contains(id)) {
            sendTrack(player, SAFE_WAYPOINT_ID, hudTarget, SAFE_COLOR);
            safeTracked.add(id);
        } else {
            // Odswiezamy co 2 ticki, bo proxy marker zalezy od pozycji i kamery gracza.
            sendUpdate(player, SAFE_WAYPOINT_ID, hudTarget, SAFE_COLOR);
        }

        updateSafeHologram(player, target);
    }

    private void updateCupboard(Player player) {
        UUID id = player.getUniqueId();
        Location target = cupboardTargets.get(id);

        if (target == null) {
            if (cupboardTracked.remove(id)) {
                sendRemove(player, cupboardWaypointId(id));
            }

            removeHologram(cupboardHolograms.remove(id));
            return;
        }

        if (!plugin.cupboards().isCupboard(target.getBlock())
                || !plugin.cupboards().isAuthorizedAtCupboard(player, target)) {

            cupboardTargets.remove(id);

            if (cupboardTracked.remove(id)) {
                sendRemove(player, cupboardWaypointId(id));
            }

            removeHologram(cupboardHolograms.remove(id));

            player.sendMessage(org.bukkit.ChatColor.RED
                    + "Waypoint Szafy usuniety - Szafa nie istnieje albo straciles autoryzacje.");
            return;
        }

        if (player.getWorld() != target.getWorld()) {
            if (cupboardTracked.remove(id)) {
                sendRemove(player, cupboardWaypointId(id));
            }

            removeHologram(cupboardHolograms.remove(id));
            return;
        }

        UUID waypointId = cupboardWaypointId(id);

        Location hudTarget = locatorDisplayTarget(player, target);

        if (!cupboardTracked.contains(id)) {
            sendTrack(player, waypointId, hudTarget, CUPBOARD_COLOR);
            cupboardTracked.add(id);
        } else {
            sendUpdate(player, waypointId, hudTarget, CUPBOARD_COLOR);
        }

        updateCupboardHologram(player, target);
    }

    private Location safeTarget() {
        String worldName = plugin.getConfig().getString("safe-zone.world", "world");
        World world = Bukkit.getWorld(worldName);
        if (world == null) return null;

        int x = plugin.getConfig().getInt("safe-zone.center-x", 0);
        int z = plugin.getConfig().getInt("safe-zone.center-z", 0);

        int y;
        try {
            y = world.getHighestBlockYAt(x, z) + 1;
        } catch (Throwable ignored) {
            y = world.getSpawnLocation().getBlockY();
        }

        return new Location(
                world,
                x + 0.5D,
                y + 0.5D,
                z + 0.5D
        );
    }

    private UUID cupboardWaypointId(UUID playerId) {
        return UUID.nameUUIDFromBytes(
                ("rustmc:cupboard:" + playerId).getBytes(StandardCharsets.UTF_8)
        );
    }

    /**
     * Robi punkt HUD blisko gracza, ale na tym samym kierunku co prawdziwy cel.
     *
     * Dzięki temu:
     * - daleki waypoint nie zmniejsza sie do niemal niewidocznego 3x3,
     * - marker jest widoczny nawet gdy prawdziwy cel jest tysiace blokow dalej,
     * - gdy cel jest poza +/-60 stopni vanilla locator bara, marker zostaje
     *   przypiety do lewej/prawej krawedzi zamiast znikac.
     */
    private Location locatorDisplayTarget(Player player, Location realTarget) {
        Location from = player.getLocation();

        double dx = realTarget.getX() - from.getX();
        double dz = realTarget.getZ() - from.getZ();

        double targetYaw = Math.toDegrees(Math.atan2(-dx, dz));
        double relative = wrapDegrees(targetYaw - from.getYaw());
        double clampedRelative = Math.max(
                -LOCATOR_EDGE_ANGLE,
                Math.min(LOCATOR_EDGE_ANGLE, relative)
        );

        double displayYaw = from.getYaw() + clampedRelative;
        double radians = Math.toRadians(displayYaw);

        double px = from.getX() - Math.sin(radians) * LOCATOR_PROXY_DISTANCE;
        double pz = from.getZ() + Math.cos(radians) * LOCATOR_PROXY_DISTANCE;

        return new Location(
                player.getWorld(),
                px,
                from.getY() + 1.0D,
                pz
        );
    }

    private double wrapDegrees(double angle) {
        angle %= 360.0D;
        if (angle >= 180.0D) angle -= 360.0D;
        if (angle < -180.0D) angle += 360.0D;
        return angle;
    }

    // ---------------------------------------------------------------- packets

    private void initPacketReflection() {
        try {
            Class<?> iconClass =
                    Class.forName("net.minecraft.world.waypoints.Waypoint$Icon");

            Class<?> blockPosClass =
                    Class.forName("net.minecraft.core.BlockPos");

            Class<?> packetClass =
                    Class.forName("net.minecraft.network.protocol.game.ClientboundTrackedWaypointPacket");

            iconConstructor = iconClass.getConstructor();
            blockPosConstructor = blockPosClass.getConstructor(
                    int.class,
                    int.class,
                    int.class
            );

            iconColorField = iconClass.getField("color");

            for (Method method : packetClass.getMethods()) {
                if (method.getParameterCount() == 3
                        && method.getName().equals("addWaypointPosition")) {
                    addWaypointPositionMethod = method;
                } else if (method.getParameterCount() == 3
                        && method.getName().equals("updateWaypointPosition")) {
                    updateWaypointPositionMethod = method;
                } else if (method.getParameterCount() == 1
                        && method.getName().equals("removeWaypoint")) {
                    removeWaypointMethod = method;
                }
            }

            packetReflectionReady =
                    addWaypointPositionMethod != null
                            && updateWaypointPositionMethod != null
                            && removeWaypointMethod != null;

            if (!packetReflectionReady) {
                throw new IllegalStateException("Brakuje metod waypoint packet 1.21.11");
            }

        } catch (Throwable ex) {
            packetReflectionReady = false;
            packetReflectionFailed = true;
            plugin.getLogger().warning(
                    "Nie udalo sie uruchomic natywnych waypoint packetow 1.21.11: "
                            + ex.getMessage()
            );
        }
    }

    private void sendTrack(
            Player player,
            UUID waypointId,
            Location target,
            int rgb) {

        sendPositionPacket(
                player,
                waypointId,
                target,
                rgb,
                false
        );
    }

    private void sendUpdate(
            Player player,
            UUID waypointId,
            Location target,
            int rgb) {

        sendPositionPacket(
                player,
                waypointId,
                target,
                rgb,
                true
        );
    }

    private void sendPositionPacket(
            Player player,
            UUID waypointId,
            Location target,
            int rgb,
            boolean update) {

        if (!packetReflectionReady
                || player == null
                || !player.isOnline()
                || target == null) {
            return;
        }

        try {
            Object icon = iconConstructor.newInstance();

            // Waypoint.Icon#color jest publicznym Optional<Integer> w 1.21.11.
            iconColorField.set(icon, Optional.of(rgb));

            Object blockPos = blockPosConstructor.newInstance(
                    target.getBlockX(),
                    target.getBlockY(),
                    target.getBlockZ()
            );

            Object packet = (update
                    ? updateWaypointPositionMethod
                    : addWaypointPositionMethod)
                    .invoke(
                            null,
                            waypointId,
                            icon,
                            blockPos
                    );

            sendPacket(player, packet);

        } catch (Throwable ex) {
            packetError(ex);
        }
    }

    private void sendRemove(Player player, UUID waypointId) {
        if (!packetReflectionReady
                || player == null
                || !player.isOnline()) {
            return;
        }

        try {
            Object packet = removeWaypointMethod.invoke(
                    null,
                    waypointId
            );

            sendPacket(player, packet);

        } catch (Throwable ex) {
            packetError(ex);
        }
    }

    private void sendPacket(Player player, Object packet) throws Exception {
        Object handle = player.getClass()
                .getMethod("getHandle")
                .invoke(player);

        Field connectionField = handle.getClass()
                .getField("connection");

        Object connection = connectionField.get(handle);

        Method sendMethod = null;

        for (Method method : connection.getClass().getMethods()) {
            if (!method.getName().equals("send")
                    || method.getParameterCount() != 1) {
                continue;
            }

            if (method.getParameterTypes()[0].isAssignableFrom(packet.getClass())) {
                sendMethod = method;
                break;
            }
        }

        if (sendMethod == null) {
            throw new NoSuchMethodException(
                    "Nie znaleziono ServerGamePacketListenerImpl#send(Packet)"
            );
        }

        sendMethod.invoke(connection, packet);
    }

    private void packetError(Throwable ex) {
        if (packetReflectionFailed) return;

        packetReflectionFailed = true;

        plugin.getLogger().warning(
                "Blad podczas wysylania natywnego waypointu 1.21.11: "
                        + ex.getClass().getSimpleName()
                        + ": "
                        + ex.getMessage()
        );
    }

    // ---------------------------------------------------------------- close holograms

    private void updateSafeHologram(Player player, Location target) {
        UUID id = player.getUniqueId();

        double distanceSq = horizontalDistanceSquared(
                player.getLocation(),
                target
        );

        if (distanceSq > HOLOGRAM_RANGE_SQ) {
            removeHologram(safeHolograms.remove(id));
            return;
        }

        int distance = (int) Math.round(Math.sqrt(distanceSq));

        Component text = Component.text("◆ SAFE ZONE", NamedTextColor.GREEN)
                .decorate(TextDecoration.BOLD)
                .append(Component.newline())
                .append(Component.text(distance + " blokow", NamedTextColor.WHITE)
                        .decoration(TextDecoration.BOLD, false));

        TextDisplay display = ensureHologram(
                player,
                safeHolograms,
                target.clone().add(0.0D, 3.2D, 0.0D)
        );

        if (display != null) {
            display.text(text);
        }
    }

    private void updateCupboardHologram(Player player, Location target) {
        UUID id = player.getUniqueId();

        double distanceSq = horizontalDistanceSquared(
                player.getLocation(),
                target
        );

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

        TextDisplay display = ensureHologram(
                player,
                cupboardHolograms,
                target.clone().add(0.0D, 2.2D, 0.0D)
        );

        if (display != null) {
            display.text(text);
        }
    }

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
                    display.setViewRange(10.0F);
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

    private void cleanupOffline(
            Map<UUID, TextDisplay> displays,
            Set<UUID> online) {

        Iterator<Map.Entry<UUID, TextDisplay>> iterator =
                displays.entrySet().iterator();

        while (iterator.hasNext()) {
            Map.Entry<UUID, TextDisplay> entry = iterator.next();

            if (online.contains(entry.getKey())) {
                continue;
            }

            removeHologram(entry.getValue());
            iterator.remove();
        }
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

        for (Player player : Bukkit.getOnlinePlayers()) {
            UUID id = player.getUniqueId();

            if (safeTracked.contains(id)) {
                sendRemove(player, SAFE_WAYPOINT_ID);
            }

            if (cupboardTracked.contains(id)) {
                sendRemove(player, cupboardWaypointId(id));
            }
        }

        for (TextDisplay hologram : safeHolograms.values()) {
            removeHologram(hologram);
        }

        for (TextDisplay hologram : cupboardHolograms.values()) {
            removeHologram(hologram);
        }

        safeHolograms.clear();
        cupboardHolograms.clear();
        safeTracked.clear();
        cupboardTracked.clear();
        cupboardTargets.clear();
    }
}
