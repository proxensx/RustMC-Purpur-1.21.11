package pl.rustbuild.manager;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import pl.rustbuild.RustBuildPlugin;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Prywatne waypointy RustMC bez moda klienta.
 *
 * Marker jest TextDisplayem projektowanym na linii wzroku do prawdziwego celu.
 * Dzieki temu pozostaje duzy i czytelny przy dowolnym dystansie, ale pojawia
 * sie tylko wtedy, gdy gracz rzeczywiscie patrzy w strone celu.
 */
public final class WaypointManager implements Listener, CommandExecutor {

    private static final String MENU_TITLE = ChatColor.DARK_GRAY + "Waypointy";

    /** Daleki marker jest renderowany blisko kamery, ale na dokladnym kierunku celu. */
    private static final double PROJECTION_DISTANCE = 28.0D;

    /** Z bardzo bliska hologram przechodzi na prawdziwe koordynaty celu. */
    private static final double REAL_TARGET_DISTANCE = 16.0D;

    /** Waypoint jest widoczny tylko w centralnym polu patrzenia. */
    private static final double VISIBLE_HALF_ANGLE_DEGREES = 38.0D;
    private static final double VISIBLE_DOT =
            Math.cos(Math.toRadians(VISIBLE_HALF_ANGLE_DEGREES));

    private static final float FAR_SCALE = 2.05F;
    private static final float NEAR_SCALE = 1.30F;

    private final RustBuildPlugin plugin;
    private final NamespacedKey waypointMarkerKey;
    private final NamespacedKey waypointTypeKey;
    private final NamespacedKey waypointOwnerKey;

    private final Map<UUID, Location> cupboardTargets =
            new HashMap<UUID, Location>();

    private final Map<UUID, TextDisplay> safeDisplays =
            new HashMap<UUID, TextDisplay>();

    private final Map<UUID, TextDisplay> cupboardDisplays =
            new HashMap<UUID, TextDisplay>();

    private final Map<UUID, TextDisplay> gasStationDisplays =
            new HashMap<UUID, TextDisplay>();

    private final Map<UUID, Preferences> preferences =
            new HashMap<UUID, Preferences>();

    private BukkitTask task;
    private int sweepTicks;
    private Location cachedSafeTarget;

    public WaypointManager(RustBuildPlugin plugin) {
        this.plugin = plugin;
        this.waypointMarkerKey = new NamespacedKey(plugin, "waypoint_display");
        this.waypointTypeKey = new NamespacedKey(plugin, "waypoint_type");
        this.waypointOwnerKey = new NamespacedKey(plugin, "waypoint_owner");
        loadPreferences();
    }

    public void start() {
        if (task != null) return;

        // Po /reload / crashu stary TextDisplay mogl zostac w swiecie,
        // podczas gdy mapa safeDisplays byla juz pusta. Efekt: dwa waypointy
        // Safe Zone jednoczesnie. Sprzatamy tagowane displaye oraz legacy
        // waypointy z poprzedniej wersji zanim utworzymy nowe.
        purgeStaleWaypointEntities();

        cachedSafeTarget = createSafeTarget();

        // 2 ticki daja plynny HUD bez niepotrzebnego update'u co tick.
        task = Bukkit.getScheduler().runTaskTimer(
                plugin,
                this::tick,
                1L,
                2L
        );
    }

    // ---------------------------------------------------------------- public API

    public boolean isSafeZoneEnabled(Player player) {
        return prefs(player).safeZone;
    }

    public boolean isCupboardsEnabled(Player player) {
        return prefs(player).cupboards;
    }

    public boolean isGasStationEnabled(Player player) {
        return prefs(player).gasStation;
    }

    public void setCupboardWaypoint(Player player, Location target) {
        if (player == null || target == null || target.getWorld() == null) return;

        UUID id = player.getUniqueId();

        Location centered = target.getBlock().getLocation()
                .add(0.5D, 1.35D, 0.5D);

        cupboardTargets.put(id, centered);

        removeDisplay(cupboardDisplays.remove(id));

        if (isCupboardsEnabled(player)) {
            updateCupboard(player);
        }
    }

    public void clearCupboardWaypoint(Player player) {
        if (player == null) return;

        UUID id = player.getUniqueId();
        cupboardTargets.remove(id);
        removeDisplay(cupboardDisplays.remove(id));
    }

    // ---------------------------------------------------------------- command / GUI

    @Override
    public boolean onCommand(
            CommandSender sender,
            Command command,
            String label,
            String[] args) {

        if (!(sender instanceof Player player)) {
            sender.sendMessage(ChatColor.RED + "Tej komendy moze uzyc tylko gracz.");
            return true;
        }

        openSettings(player);
        return true;
    }

    public void openSettings(Player player) {
        WaypointMenuHolder holder = new WaypointMenuHolder();
        Inventory inv = holder.getInventory();

        ItemStack filler = new ItemStack(Material.BLACK_STAINED_GLASS_PANE);
        ItemMeta fillerMeta = filler.getItemMeta();
        fillerMeta.setDisplayName(" ");
        filler.setItemMeta(fillerMeta);

        for (int i = 0; i < inv.getSize(); i++) {
            inv.setItem(i, filler);
        }

        boolean safe = isSafeZoneEnabled(player);
        boolean cupboards = isCupboardsEnabled(player);
        boolean gas = isGasStationEnabled(player);

        inv.setItem(
                11,
                toggleItem(
                        Material.LODESTONE,
                        ChatColor.GREEN + "Safe Zone",
                        safe,
                        ChatColor.GRAY + "Waypoint do centrum Safe Zone"
                )
        );

        inv.setItem(
                13,
                toggleItem(
                        Material.RED_CONCRETE,
                        ChatColor.RED + "Stacja Benzynowa",
                        gas,
                        ChatColor.GRAY + "JEDYNA stacja na mapie | Beczki: "
                                + (plugin.gasStation() == null
                                ? "0/4" : plugin.gasStation().availableChests() + "/4")
                )
        );

        String selected = selectedCupboardName(player);
        inv.setItem(
                15,
                toggleItem(
                        Material.SPONGE,
                        ChatColor.GOLD + "Szafy",
                        cupboards,
                        selected == null
                                ? ChatColor.GRAY + "Brak wybranej Szafy"
                                : ChatColor.GRAY + "Wybrana: " + ChatColor.WHITE + selected
                )
        );

        ItemStack info = new ItemStack(Material.COMPASS);
        ItemMeta infoMeta = info.getItemMeta();
        infoMeta.setDisplayName(ChatColor.AQUA + "Ustawienia waypointow");
        infoMeta.setLore(Arrays.asList(
                ChatColor.GRAY + "Kliknij ikone, aby przelaczyc widocznosc.",
                ChatColor.DARK_GRAY + "Cel Szafy wybierasz przez /szafy."
        ));
        info.setItemMeta(infoMeta);
        inv.setItem(22, info);

        player.openInventory(inv);
    }

    private ItemStack toggleItem(
            Material material,
            String title,
            boolean enabled,
            String extraLine) {

        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();

        meta.setDisplayName(title);
        meta.setLore(Arrays.asList(
                extraLine,
                "",
                ChatColor.GRAY + "Status: "
                        + (enabled
                        ? ChatColor.GREEN + "WLACZONY"
                        : ChatColor.RED + "WYLACZONY"),
                enabled
                        ? ChatColor.YELLOW + "Kliknij, aby wylaczyc"
                        : ChatColor.YELLOW + "Kliknij, aby wlaczyc"
        ));

        item.setItemMeta(meta);
        return item;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void settingsClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;

        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder() instanceof WaypointMenuHolder)) return;

        event.setCancelled(true);

        int raw = event.getRawSlot();
        if (raw < 0 || raw >= top.getSize()) return;

        Preferences pref = prefs(player);

        if (raw == 11) {
            pref.safeZone = !pref.safeZone;

            if (!pref.safeZone) {
                removeDisplay(safeDisplays.remove(player.getUniqueId()));
            } else {
                updateSafeZone(player);
            }

            savePreferences();
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.7F, pref.safeZone ? 1.35F : 0.9F);
            openSettings(player);
            return;
        }

        if (raw == 13) {
            pref.gasStation = !pref.gasStation;

            if (!pref.gasStation) {
                removeDisplay(gasStationDisplays.remove(player.getUniqueId()));
            } else {
                updateGasStation(player);
            }

            savePreferences();
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.7F, pref.gasStation ? 1.35F : 0.9F);
            openSettings(player);
            return;
        }

        if (raw == 15) {
            pref.cupboards = !pref.cupboards;

            if (!pref.cupboards) {
                removeDisplay(cupboardDisplays.remove(player.getUniqueId()));
            } else {
                updateCupboard(player);
            }

            savePreferences();
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.7F, pref.cupboards ? 1.35F : 0.9F);
            openSettings(player);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void settingsDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof WaypointMenuHolder) {
            event.setCancelled(true);
        }
    }

    private String selectedCupboardName(Player player) {
        Location target = cupboardTargets.get(player.getUniqueId());
        if (target == null) return null;

        Location block = target.clone().subtract(0.0D, 1.35D, 0.0D);
        if (!plugin.cupboards().isCupboard(block.getBlock())) return null;

        return plugin.cupboards().cupboardDisplayName(block);
    }

    // ---------------------------------------------------------------- tick

    private void tick() {
        Set<UUID> online = new HashSet<UUID>();

        for (Player player : Bukkit.getOnlinePlayers()) {
            online.add(player.getUniqueId());

            updateSafeZone(player);
            updateCupboard(player);
            updateGasStation(player);
        }

        cleanupOffline(safeDisplays, online);
        cleanupOffline(cupboardDisplays, online);
        cleanupOffline(gasStationDisplays, online);

        cupboardTargets.keySet().retainAll(online);

        // Cleanup runs only every ~10 seconds, not on every waypoint tick.
        // Remove old/duplicated displays that are not the one tracked for
        // their owner and type (e.g. from chunk unload or a /reload race).
        if (++sweepTicks >= 100) {
            sweepTicks = 0;
            purgeUntrackedWaypointDisplays();
        }
    }

    // ---------------------------------------------------------------- Safe Zone

    private void updateSafeZone(Player player) {
        UUID id = player.getUniqueId();

        if (!isSafeZoneEnabled(player)) {
            removeDisplay(safeDisplays.remove(id));
            return;
        }

        Location target = safeTarget();

        if (target == null || player.getWorld() != target.getWorld()) {
            removeDisplay(safeDisplays.remove(id));
            return;
        }

        int distance = horizontalDistance(player.getLocation(), target);

        Component text = Component.text("⌖ ", NamedTextColor.GOLD)
                .append(
                        Component.text("SAFE ZONE", NamedTextColor.GREEN)
                                .decorate(TextDecoration.BOLD)
                )
                .append(Component.newline())
                .append(
                        Component.text(
                                "↳ " + distance + " m",
                                NamedTextColor.GRAY
                        )
                );

        updateProjectedDisplay(
                player,
                safeDisplays,
                target,
                text,
                0.62D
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

    // ---------------------------------------------------------------- JEDYNA Stacja Benzynowa

    private void updateGasStation(Player player) {
        UUID id = player.getUniqueId();

        if (!isGasStationEnabled(player) || plugin.gasStation() == null) {
            removeDisplay(gasStationDisplays.remove(id));
            return;
        }

        Location target = plugin.gasStation().stationTarget();
        if (target == null || target.getWorld() != player.getWorld()) {
            removeDisplay(gasStationDisplays.remove(id));
            return;
        }

        int distance = horizontalDistance(player.getLocation(), target);
        int ready = plugin.gasStation().availableChests();
        int guards = plugin.gasStationGuards() == null
                ? 0 : plugin.gasStationGuards().activeGuards();

        Component text = Component.text("◆ ", NamedTextColor.GOLD)
                .append(Component.text("STACJA BENZYNOWA", NamedTextColor.RED)
                        .decorate(TextDecoration.BOLD))
                .append(Component.newline())
                .append(Component.text("↳ " + distance + " m", NamedTextColor.GRAY))
                .append(Component.newline())
                .append(Component.text("▣ BECZKI " + ready + "/4",
                        ready == 0 ? NamedTextColor.DARK_RED : NamedTextColor.YELLOW)
                        .decorate(TextDecoration.BOLD))
                .append(Component.newline())
                .append(Component.text("♟ STRAŻNICY " + guards + "/4",
                        guards == 0 ? NamedTextColor.GREEN : NamedTextColor.RED)
                        .decorate(TextDecoration.BOLD));

        updateProjectedDisplay(player, gasStationDisplays, target, text, 0.12D);
    }

    // ---------------------------------------------------------------- Szafa

    private void updateCupboard(Player player) {
        UUID id = player.getUniqueId();
        Location target = cupboardTargets.get(id);

        // Po wejsciu na teren dowolnej Szafy waypoint Szafy automatycznie
        // wraca na "zadna". Robimy to nawet gdy waypointy sa chwilowo wylaczone,
        // zeby stary cel nie wrocil po ponownym wlaczeniu /waypoint.
        // Check jest 2D (X/Z), wiec dziala rowniez na wyzszych pietrach bazy.
        if (target != null && plugin.cupboards().hasTerritory(player.getLocation(), 0.0D)) {
            cupboardTargets.remove(id);
            removeDisplay(cupboardDisplays.remove(id));
            return;
        }

        if (!isCupboardsEnabled(player)) {
            removeDisplay(cupboardDisplays.remove(id));
            return;
        }

        if (target == null) {
            removeDisplay(cupboardDisplays.remove(id));
            return;
        }

        Location cupboardBlock = target.clone()
                .subtract(0.0D, 1.35D, 0.0D);

        if (!plugin.cupboards().isCupboard(cupboardBlock.getBlock())
                || !plugin.cupboards().isAuthorizedAtCupboard(player, cupboardBlock)) {

            cupboardTargets.remove(id);
            removeDisplay(cupboardDisplays.remove(id));

            player.sendMessage(
                    ChatColor.RED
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

        String cupboardName =
                plugin.cupboards().cupboardDisplayName(cupboardBlock);

        boolean defaultName = "Szafa".equalsIgnoreCase(cupboardName);
        String mainTitle = defaultName ? "SZAFA" : cupboardName;
        String subTitle = defaultName
                ? "↳ " + distance + " m"
                : "SZAFA  •  " + distance + " m";

        Component text = Component.text("◆ ", NamedTextColor.GOLD)
                .append(
                        Component.text(mainTitle, NamedTextColor.YELLOW)
                                .decorate(TextDecoration.BOLD)
                )
                .append(Component.newline())
                .append(
                        Component.text(
                                subTitle,
                                NamedTextColor.GRAY
                        )
                );

        updateProjectedDisplay(
                player,
                cupboardDisplays,
                target,
                text,
                -0.52D
        );
    }

    // ---------------------------------------------------------------- rendering

    private void updateProjectedDisplay(
            Player player,
            Map<UUID, TextDisplay> displays,
            Location target,
            Component text,
            double verticalScreenOffset) {

        UUID id = player.getUniqueId();
        Location eye = player.getEyeLocation();

        Vector toTarget = target.toVector()
                .subtract(eye.toVector());

        double realDistance = toTarget.length();

        if (realDistance < 0.001D) {
            removeDisplay(displays.remove(id));
            return;
        }

        Vector direction = toTarget.clone()
                .multiply(1.0D / realDistance);

        Vector look = eye.getDirection().normalize();

        // Nie patrzysz w strone celu = waypoint znika, zamiast wisiec po bokach ekranu.
        if (look.dot(direction) < VISIBLE_DOT) {
            removeDisplay(displays.remove(id));
            return;
        }

        boolean near = realDistance <= REAL_TARGET_DISTANCE;

        Location renderLocation;

        if (near) {
            renderLocation = target.clone();
        } else {
            renderLocation = eye.clone()
                    .add(direction.multiply(PROJECTION_DISTANCE))
                    .add(0.0D, verticalScreenOffset, 0.0D);
        }

        TextDisplay display = ensureDisplay(
                player,
                displays,
                renderLocation
        );

        if (display == null) return;

        display.text(text);
        applyScale(display, near ? NEAR_SCALE : FAR_SCALE);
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
                && current.getWorld() == player.getWorld()
                && current.getLocation().distanceSquared(spawn) <= 48.0D * 48.0D) {
            return current;
        }

        removeDisplay(current);

        String waypointType = displays == safeDisplays ? "safe"
                : displays == gasStationDisplays ? "gas-station" : "cupboard";

        // Przy tworzeniu nowego markera dodatkowo usuwamy ewentualny drugi
        // tagowany marker TEGO SAMEGO gracza/typu. To gwarantuje 1 display
        // per gracz nawet po dziwnym world-change/reload edge case.
        purgeTaggedDuplicates(player, waypointType);

        TextDisplay created = player.getWorld().spawn(
                spawn,
                TextDisplay.class,
                display -> {
                    display.getPersistentDataContainer().set(
                            waypointMarkerKey,
                            PersistentDataType.BYTE,
                            (byte) 1
                    );
                    display.getPersistentDataContainer().set(
                            waypointTypeKey,
                            PersistentDataType.STRING,
                            waypointType
                    );
                    display.getPersistentDataContainer().set(
                            waypointOwnerKey,
                            PersistentDataType.STRING,
                            player.getUniqueId().toString()
                    );

                    display.setPersistent(false);
                    display.setInvulnerable(true);
                    display.setVisibleByDefault(false);
                    display.setBillboard(Display.Billboard.CENTER);
                    display.setBrightness(
                            new Display.Brightness(15, 15)
                    );
                    display.setSeeThrough(true);

                    // Czystszy wyglad niz duzy czarny prostokat pod tekstem.
                    display.setDefaultBackground(false);
                    display.setShadowed(true);

                    display.setAlignment(
                            TextDisplay.TextAlignment.CENTER
                    );

                    display.setLineWidth(240);
                    display.setViewRange(8.0F);
                    display.setDisplayWidth(0.0F);
                    display.setDisplayHeight(0.0F);

                    // Interpolated entity teleports used to leave ghost markers
                    // on the old position while the next display was spawning.
                    display.setTeleportDuration(0);
                    display.setInterpolationDuration(0);
                }
        );

        player.showEntity(plugin, created);
        displays.put(id, created);

        return created;
    }

    private void purgeUntrackedWaypointDisplays() {
        for (World world : Bukkit.getWorlds()) {
            for (TextDisplay display : world.getEntitiesByClass(TextDisplay.class)) {
                if (!isTaggedWaypoint(display)) continue;

                String rawOwner = display.getPersistentDataContainer().get(
                        waypointOwnerKey, PersistentDataType.STRING);
                String type = display.getPersistentDataContainer().get(
                        waypointTypeKey, PersistentDataType.STRING);

                UUID owner;
                try {
                    owner = UUID.fromString(rawOwner);
                } catch (Exception ignored) {
                    display.remove();
                    continue;
                }

                Map<UUID, TextDisplay> expectedMap =
                        "safe".equals(type) ? safeDisplays
                                : "cupboard".equals(type) ? cupboardDisplays
                                : "gas-station".equals(type) ? gasStationDisplays : null;

                TextDisplay tracked = expectedMap == null ? null : expectedMap.get(owner);
                if (tracked == null || !tracked.getUniqueId().equals(display.getUniqueId())) {
                    display.remove();
                }
            }
        }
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

    // ---------------------------------------------------------------- preferences

    private Preferences prefs(Player player) {
        return preferences.computeIfAbsent(
                player.getUniqueId(),
                id -> new Preferences()
        );
    }

    private File preferencesFile() {
        return new File(
                plugin.getDataFolder(),
                "waypoints.yml"
        );
    }

    private void loadPreferences() {
        File file = preferencesFile();
        if (!file.exists()) return;

        YamlConfiguration yaml =
                YamlConfiguration.loadConfiguration(file);

        org.bukkit.configuration.ConfigurationSection section =
                yaml.getConfigurationSection("players");

        if (section == null) return;

        for (String rawId : section.getKeys(false)) {
            try {
                UUID id = UUID.fromString(rawId);

                Preferences pref = new Preferences();
                pref.safeZone = yaml.getBoolean(
                        "players." + rawId + ".safe-zone",
                        true
                );
                pref.cupboards = yaml.getBoolean(
                        "players." + rawId + ".cupboards",
                        true
                );
                pref.gasStation = yaml.getBoolean(
                        "players." + rawId + ".gas-station",
                        true
                );

                preferences.put(id, pref);
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    private void savePreferences() {
        YamlConfiguration yaml = new YamlConfiguration();

        for (Map.Entry<UUID, Preferences> entry : preferences.entrySet()) {
            String base = "players." + entry.getKey();
            yaml.set(base + ".safe-zone", entry.getValue().safeZone);
            yaml.set(base + ".cupboards", entry.getValue().cupboards);
            yaml.set(base + ".gas-station", entry.getValue().gasStation);
        }

        try {
            plugin.getDataFolder().mkdirs();
            yaml.save(preferencesFile());
        } catch (IOException ex) {
            plugin.getLogger().warning(
                    "Nie udalo sie zapisac waypoints.yml: "
                            + ex.getMessage()
            );
        }
    }

    private void purgeStaleWaypointEntities() {
        for (World world : Bukkit.getWorlds()) {
            for (TextDisplay display : world.getEntitiesByClass(TextDisplay.class)) {
                if (isTaggedWaypoint(display)) {
                    display.remove();
                    continue;
                }

                // Jednorazowa migracja legacy waypointu Safe Zone, ktory nie
                // mial jeszcze PDC. Nie ruszamy hologramow Szaf/Research/Table.
                String plain = PlainTextComponentSerializer.plainText()
                        .serialize(display.text());
                if (plain.contains("SAFE ZONE")) {
                    display.remove();
                }
            }
        }
    }

    private boolean isTaggedWaypoint(TextDisplay display) {
        if (display == null) return false;
        Byte marker = display.getPersistentDataContainer().get(
                waypointMarkerKey,
                PersistentDataType.BYTE
        );
        return marker != null && marker == (byte) 1;
    }

    private void purgeTaggedDuplicates(Player player, String type) {
        if (player == null || type == null) return;

        String owner = player.getUniqueId().toString();

        for (TextDisplay display : player.getWorld().getEntitiesByClass(TextDisplay.class)) {
            if (!isTaggedWaypoint(display)) continue;

            String displayType = display.getPersistentDataContainer().get(
                    waypointTypeKey,
                    PersistentDataType.STRING
            );
            String displayOwner = display.getPersistentDataContainer().get(
                    waypointOwnerKey,
                    PersistentDataType.STRING
            );

            if (type.equals(displayType) && owner.equals(displayOwner)) {
                display.remove();
            }
        }
    }

    // ---------------------------------------------------------------- util / close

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
        for (TextDisplay display : gasStationDisplays.values()) {
            removeDisplay(display);
        }

        savePreferences();

        safeDisplays.clear();
        cupboardDisplays.clear();
        gasStationDisplays.clear();
        cupboardTargets.clear();

        cachedSafeTarget = null;
    }

    private static final class Preferences {
        private boolean safeZone = true;
        private boolean cupboards = true;
        private boolean gasStation = true;
    }

    private static final class WaypointMenuHolder implements InventoryHolder {
        private final Inventory inventory;

        private WaypointMenuHolder() {
            this.inventory = Bukkit.createInventory(
                    this,
                    27,
                    MENU_TITLE
            );
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
}
