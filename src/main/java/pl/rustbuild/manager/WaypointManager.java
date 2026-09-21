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
import org.bukkit.util.Vector;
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
 * Czytelne waypointy RustMC bez moda klienta.
 *
 * Nie uzywamy juz vanilla locator bara - jego ikonka ma tylko 9x9 px i daleko
 * robi sie bardzo mala. Zamiast tego kazdy gracz dostaje prywatny TextDisplay,
 * ktory jest projektowany na linii wzroku do PRAWDZIWEGO celu.
 *
 * Przy dalekim celu marker siedzi stale ~24 bloki od kamery, ale dokladnie na
 * kierunku Szafy/Safe Zone. Daje to efekt normalnego HUD waypointu:
 * - zawsze czytelny niezaleznie czy cel jest 100 czy 10000 blokow dalej,
 * - nie pokazuje sie gdy gracz nie patrzy w jego strone,
 * - jest full-bright i widoczny przez teren,
 * - z bliska przechodzi na prawdziwa pozycje celu.
 */
public final class WaypointManager {

    /** Odleglosc renderowanego markera od oczu dla dalekich celow. */
    private static final double PROJECTION_DISTANCE = 24.0D;

    /** Od tej odleglosci marker zaczyna stac fizycznie nad prawdziwym celem. */
    private static final double REAL_TARGET_DISTANCE = 18.0D;

    /** Polowa kata widocznosci - waypoint pokazuje sie tylko gdy patrzymy w jego strone. */
    private static final double VISIBLE_HALF_ANGLE_DEGREES = 42.0D;
    private static final double VISIBLE_DOT =
            Math.cos(Math.toRadians(VISIBLE_HALF_ANGLE_DEGREES));

    /** Duzy, czytelny rozmiar HUD markera. */
    private static final float FAR_SCALE = 2.35F;
    private static final float NEAR_SCALE = 1.35F;

    private final RustBuildPlugin plugin;

    private final Map<UUID, Location> cupboardTargets =
            new HashMap<UUID, Location>();

    private final Map<UUID, TextDisplay> safeDisplays =
            new HashMap<UUID, TextDisplay>();

    private final Map<UUID, TextDisplay> cupboardDisplays =
            new HashMap<UUID, TextDisplay>();

    private BukkitTask task;
    private Location cachedSafeTarget;

    public WaypointManager(RustBuildPlugin plugin) {
        this.plugin = plugin;
    }

    public void start() {
        if (task != null) return;

        cachedSafeTarget = createSafeTarget();

        // Co 2 ticki = plynnie, ale bez spamowania 20 razy na sekunde.
        task = Bukkit.getScheduler().runTaskTimer(
                plugin,
                this::tick,
                1L,
                2L
        );
    }

    public void setCupboardWaypoint(Player player, Location target) {
        if (player == null || target == null || target.getWorld() == null) return;

        UUID id = player.getUniqueId();

        Location centered = target.getBlock().getLocation()
                .add(0.5D, 1.35D, 0.5D);

        cupboardTargets.put(id, centered);

        // Nowy cel = od razu przebuduj marker, zeby nie zostal w starej pozycji.
        removeDisplay(cupboardDisplays.remove(id));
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

        cupboardTargets.keySet().retainAll(online);
    }

    // ---------------------------------------------------------------- Safe Zone

    private void updateSafeZone(Player player) {
        Location target = safeTarget();

        if (target == null || player.getWorld() != target.getWorld()) {
            removeDisplay(safeDisplays.remove(player.getUniqueId()));
            return;
        }

        int distance = horizontalDistance(player.getLocation(), target);

        Component text = Component.text("◆ SAFE ZONE", NamedTextColor.GREEN)
                .decorate(TextDecoration.BOLD)
                .append(Component.newline())
                .append(
                        Component.text(
                                distance + " blokow",
                                NamedTextColor.WHITE
                        ).decoration(TextDecoration.BOLD, false)
                );

        updateProjectedDisplay(
                player,
                safeDisplays,
                target,
                text,
                0.45D
        );
    }

    private Location safeTarget() {
        if (cachedSafeTarget != null
                && cachedSafeTarget.getWorld() != null
                && Bukkit.getWorld(cachedSafeTarget.getWorld().getName()) != null) {
            return cachedSafeTarget;
        }

        cachedSafeTarget = createSafeTarget();
        return cachedSafeTarget;
    }

    private Location createSafeTarget() {
        String worldName = plugin.getConfig().getString(
                "safe-zone.world",
                "world"
        );

        World world = Bukkit.getWorld(worldName);
        if (world == null) return null;

        int x = plugin.getConfig().getInt("safe-zone.center-x", 0);
        int z = plugin.getConfig().getInt("safe-zone.center-z", 0);

        int y;

        try {
            y = world.getHighestBlockYAt(x, z) + 4;
        } catch (Throwable ignored) {
            y = world.getSpawnLocation().getBlockY() + 4;
        }

        return new Location(
                world,
                x + 0.5D,
                y,
                z + 0.5D
        );
    }

    // ---------------------------------------------------------------- Szafa

    private void updateCupboard(Player player) {
        UUID id = player.getUniqueId();
        Location target = cupboardTargets.get(id);

        if (target == null) {
            removeDisplay(cupboardDisplays.remove(id));
            return;
        }

        // Target waypointu jest 1.35 bloku nad Szafa, wiec do walidacji schodzimy w dol.
        Location cupboardBlock = target.clone()
                .subtract(0.0D, 1.35D, 0.0D);

        if (!plugin.cupboards().isCupboard(cupboardBlock.getBlock())
                || !plugin.cupboards().isAuthorizedAtCupboard(player, cupboardBlock)) {

            cupboardTargets.remove(id);
            removeDisplay(cupboardDisplays.remove(id));

            player.sendMessage(
                    org.bukkit.ChatColor.RED
                            + "Waypoint Szafy usuniety - Szafa nie istnieje albo straciles autoryzacje."
            );

            return;
        }

        if (target.getWorld() != player.getWorld()) {
            removeDisplay(cupboardDisplays.remove(id));
            return;
        }

        int distance = horizontalDistance(
                player.getLocation(),
                target
        );

        Component text = Component.text("◆ SZAFA", NamedTextColor.GOLD)
                .decorate(TextDecoration.BOLD)
                .append(Component.newline())
                .append(
                        Component.text(
                                distance + " blokow",
                                NamedTextColor.WHITE
                        ).decoration(TextDecoration.BOLD, false)
                );

        updateProjectedDisplay(
                player,
                cupboardDisplays,
                target,
                text,
                -0.35D
        );
    }

    // ---------------------------------------------------------------- rendering

    /**
     * Renderuje waypoint jako duzy prywatny hologram na kierunku celu.
     *
     * Dla dalekiego celu fizyczny TextDisplay jest tylko 24 bloki od gracza,
     * dlatego tracking/render distance nigdy go nie wycina. Mimo tego jego kat
     * na ekranie jest identyczny jak prawdziwego celu.
     */
    private void updateProjectedDisplay(
            Player player,
            Map<UUID, TextDisplay> displays,
            Location target,
            Component text,
            double verticalScreenOffset) {

        Location eye = player.getEyeLocation();

        Vector toTarget = target.toVector()
                .subtract(eye.toVector());

        double realDistance = toTarget.length();

        if (realDistance < 0.001D) {
            removeDisplay(displays.remove(player.getUniqueId()));
            return;
        }

        Vector direction = toTarget.clone()
                .multiply(1.0D / realDistance);

        Vector look = eye.getDirection().normalize();

        // Jak nie patrzysz w strone waypointu - nie zasypujemy ekranu markerami.
        if (look.dot(direction) < VISIBLE_DOT) {
            removeDisplay(displays.remove(player.getUniqueId()));
            return;
        }

        boolean near = realDistance <= REAL_TARGET_DISTANCE;

        Location renderLocation;

        if (near) {
            // Z bliska waypoint stoi naprawde nad celem.
            renderLocation = target.clone();
        } else {
            // Z daleka siedzi blisko gracza, ale na dokladnie tej samej linii do celu.
            renderLocation = eye.clone()
                    .add(direction.multiply(PROJECTION_DISTANCE));

            renderLocation.add(
                    0.0D,
                    verticalScreenOffset,
                    0.0D
            );
        }

        TextDisplay display = ensureDisplay(
                player,
                displays,
                renderLocation
        );

        if (display == null) return;

        display.text(text);

        float scale = near
                ? NEAR_SCALE
                : FAR_SCALE;

        applyScale(display, scale);

        /*
         * TeleportDuration robi plynne przesuwanie miedzy kolejnymi punktami
         * projekcji. Nie ma juz skakania co kilka tickow.
         */
        display.teleport(renderLocation);

        player.showEntity(plugin, display);
    }

    private TextDisplay ensureDisplay(
            Player player,
            Map<UUID, TextDisplay> displays,
            Location spawn) {

        UUID id = player.getUniqueId();
        TextDisplay current = displays.get(id);

        if (current != null
                && current.isValid()
                && current.getWorld() == player.getWorld()) {
            return current;
        }

        removeDisplay(current);

        TextDisplay created = player.getWorld().spawn(
                spawn,
                TextDisplay.class,
                display -> {
                    display.setPersistent(false);
                    display.setInvulnerable(true);

                    // Marker jest absolutnie prywatny dla tego gracza.
                    display.setVisibleByDefault(false);

                    // Zawsze przodem do kamery.
                    display.setBillboard(Display.Billboard.CENTER);

                    // Czytelny w dzien/nocy i przez skaly/sciany.
                    display.setBrightness(
                            new Display.Brightness(15, 15)
                    );
                    display.setSeeThrough(true);

                    // Cien + vanilla ciemne tlo daje czytelny napis na niebie i terenie.
                    display.setShadowed(true);
                    display.setDefaultBackground(true);

                    display.setAlignment(
                            TextDisplay.TextAlignment.CENTER
                    );

                    display.setLineWidth(200);

                    // Marker jest tylko 24 bloki od gracza, ale dajemy spory zapas.
                    display.setViewRange(8.0F);
                    display.setDisplayWidth(0.0F);
                    display.setDisplayHeight(0.0F);

                    // Plynny ruch HUD waypointu.
                    display.setTeleportDuration(2);
                    display.setInterpolationDuration(2);
                }
        );

        player.showEntity(plugin, created);
        displays.put(id, created);

        return created;
    }

    private void applyScale(TextDisplay display, float scale) {
        display.setTransformation(
                new Transformation(
                        new Vector3f(0.0F, 0.0F, 0.0F),
                        new Quaternionf(),
                        new Vector3f(scale, scale, scale),
                        new Quaternionf()
                )
        );
    }

    // ---------------------------------------------------------------- util

    private int horizontalDistance(Location a, Location b) {
        return (int) Math.round(
                Math.hypot(
                        b.getX() - a.getX(),
                        b.getZ() - a.getZ()
                )
        );
    }

    private void cleanupOffline(
            Map<UUID, TextDisplay> displays,
            Set<UUID> online) {

        Iterator<Map.Entry<UUID, TextDisplay>> iterator =
                displays.entrySet().iterator();

        while (iterator.hasNext()) {
            Map.Entry<UUID, TextDisplay> entry =
                    iterator.next();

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

        for (TextDisplay display : safeDisplays.values()) {
            removeDisplay(display);
        }

        for (TextDisplay display : cupboardDisplays.values()) {
            removeDisplay(display);
        }

        safeDisplays.clear();
        cupboardDisplays.clear();
        cupboardTargets.clear();

        cachedSafeTarget = null;
    }
}
