package pl.rustbuild.manager;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import pl.rustbuild.*;
import pl.rustbuild.listener.*;
import pl.rustbuild.manager.*;
import pl.rustbuild.model.*;
import pl.rustbuild.build.*;
import pl.rustbuild.util.*;
import pl.rustbuild.command.*;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.*;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.joml.Vector3f;

import java.io.File;
import java.io.IOException;
import java.util.*;

/** Gabka "Szafa" pelniaca role Tool Cupboard i chroniaca teren bazy. */
public final class ToolCupboardManager implements Listener, CommandExecutor {
    public static final String NAME = ChatColor.GOLD + "Szafa";
    private static final String MENU_TITLE = ChatColor.DARK_GRAY + "Szafa - autoryzowani";
    private static final String LIST_TITLE = ChatColor.DARK_GRAY + "Twoje szafy";
    private final RustBuildPlugin plugin;
    private static NamespacedKey cupboardKey;
    private final NamespacedKey authorizedPlayerKey;
    private final NamespacedKey waypointCupboardKey;
    private final Map<String, UUID> cupboards = new HashMap<String, UUID>();
    private final Map<String, Set<UUID>> authorized = new HashMap<String, Set<UUID>>();
    private final Map<String, String> cupboardNames = new HashMap<String, String>();

    /*
     * Upkeep jest bankiem CZASU, nie magazynem itemow:
     * 1 diament = 30 minut, 16 diamentow = 8 godzin.
     * Maksymalnie mozna nabic 40 godzin (1 dzien 16 godzin).
     */
    private static final long UPKEEP_PER_DIAMOND_MILLIS = 30L * 60L * 1000L;
    private static final long INITIAL_UPKEEP_MILLIS = 90L * 60L * 1000L;
    private static final long MAX_UPKEEP_MILLIS = 40L * 60L * 60L * 1000L;
    private static final int MAX_DEPOSIT_DIAMONDS = 16;

    /*
     * Decay:
     * - baza pod Szafa bez upkeep: 1% max HP co 10 minut,
     * - TWIG poza zasiegiem jakiejkolwiek Szafy: 5% max HP co 10 minut.
     */
    private static final long DECAY_PERIOD_TICKS = 20L * 60L * 10L;
    private static final double NO_UPKEEP_DECAY_PERCENT = 1.0D;
    private static final double OUTSIDE_TWIG_DECAY_PERCENT = 5.0D;

    private final Map<String, Long> upkeepUntil = new HashMap<String, Long>();

    /** Maly hologram nad kazda aktywna Szafa: nazwa + czas do wygasniecia. */
    private final Map<String, TextDisplay> activeHolograms = new HashMap<String, TextDisplay>();

    /** Miejsca po wygaslych Szafach. Sam blok znika, zostaje tylko hologram. */
    private final Set<String> expiredMarkers = new LinkedHashSet<String>();
    private final Map<String, TextDisplay> expiredHolograms = new HashMap<String, TextDisplay>();

    /** Chat input po kliknieciu "Zmien nazwe". AsyncChatEvent wymaga thread-safe mapy. */
    private final Map<UUID, String> pendingRename =
            new java.util.concurrent.ConcurrentHashMap<UUID, String>();

    private static final long RAID_MILLIS = 60_000L;
    private final Map<String, Long> raidUntil = new HashMap<String, Long>();
    private final Map<UUID, BossBar> territoryBars = new HashMap<UUID, BossBar>();

    /** Ostatnia Szafa, na ktorej terenie stal gracz - do jednorazowego title przy wejsciu. */
    private final Map<UUID, String> lastTerritory = new HashMap<UUID, String>();

    /**
     * Wrogie TC faktycznie przelacza zwyklego gracza w ADVENTURE.
     * Zapamietujemy poprzedni tryb i oddajemy go po wyjsciu z wrogiego terenu.
     */
    private final Map<UUID, GameMode> hostilePreviousGameModes = new HashMap<UUID, GameMode>();

    private BukkitTask territoryHudTask;
    private BukkitTask decayTask;

    public ToolCupboardManager(RustBuildPlugin plugin) {
        this.plugin = plugin;
        cupboardKey = new NamespacedKey(plugin, "tool_cupboard");
        authorizedPlayerKey = new NamespacedKey(plugin, "cupboard_authorized_player");
        waypointCupboardKey = new NamespacedKey(plugin, "cupboard_waypoint");
    }

    public static ItemStack createItem() {
        ItemStack item = new ItemStack(Material.SPONGE);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Text.mini("<gradient:#f59e0b:#fde047><bold>Szafa</bold></gradient>"));
        meta.getPersistentDataContainer().set(cupboardKey, org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    public static boolean isItem(ItemStack item) {
        if (item == null || item.getType() != Material.SPONGE || !item.hasItemMeta()) return false;
        ItemMeta meta = item.getItemMeta();
        return meta.getPersistentDataContainer().has(cupboardKey, org.bukkit.persistence.PersistentDataType.BYTE)
                || java.util.Objects.equals(meta.displayName(), Text.legacy(NAME));
    }

    public boolean place(Player player, Block block) {
        int radius = Math.max(1, plugin.getConfig().getInt("tool-cupboard.radius", 30));
        int buffer = Math.max(0, plugin.getConfig().getInt("tool-cupboard.separation-buffer", 5));
        double minDistance = radius * 2.0D + buffer;
        for (Map.Entry<String, UUID> entry : cupboards.entrySet()) {
            Location other = parse(entry.getKey());
            if (other == null || !other.getWorld().equals(block.getWorld())) continue;
            // Dwie strefy Szaf nie moga na siebie nachodzic - nawet tego samego gracza.
            // Dodatkowy buffer zostawia mala przerwe miedzy granicami terenow.
            if (other.distanceSquared(block.getLocation()) < minDistance * minDistance) return false;
        }
        String k = key(block);
        cupboards.put(k, player.getUniqueId());
        Set<UUID> set = new LinkedHashSet<UUID>();
        set.add(player.getUniqueId());
        authorized.put(k, set);

        // Nowa Szafa zawsze dostaje 1h 30 min darmowego czasu startowego.
        upkeepUntil.put(k, System.currentTimeMillis() + INITIAL_UPKEEP_MILLIS);

        // Nowa Szafa przejmuje ten obreb - stare hologramy wygaslych TC znikaja.
        removeExpiredMarkersNear(block.getLocation());
        spawnActiveHologram(k);
        save();
        return true;
    }

    public boolean isCupboard(Block block) { return cupboards.containsKey(key(block)); }
    public UUID owner(Block block) { return cupboards.get(key(block)); }

    /**
     * Admin/test: ustawia pozostaly upkeep Szafy, na ktora patrzy gracz.
     * Zwraca faktycznie ustawiony czas w ms albo -1, gdy gracz nie patrzy
     * na aktywna Szafe w zasiegu 8 blokow.
     */
    public long setLookedAtUpkeep(Player player, long millis) {
        if (player == null) return -1L;

        Block target = player.getTargetBlockExact(8);
        if (target == null) return -1L;

        String k = key(target);
        if (!validCupboard(k)) return -1L;

        long clamped = Math.max(0L, Math.min(MAX_UPKEEP_MILLIS, millis));
        upkeepUntil.put(k, System.currentTimeMillis() + clamped);
        save();
        return clamped;
    }

    /** Czy gracz nadal ma autoryzacje dokladnie w tej Szafie. */
    public boolean isAuthorizedAtCupboard(Player player, Location location) {
        if (player == null || location == null || location.getWorld() == null) return false;
        String k = key(location.getBlock());
        if (!validCupboard(k)) return false;
        Set<UUID> set = authorized.get(k);
        return set != null && set.contains(player.getUniqueId());
    }

    /** Maksymalny dystans fizycznej obslugi Szafy (PPM / niszczenie). */
    public boolean canInteract(Player player, Block block) {
        if (player == null || block == null || block.getWorld() != player.getWorld()) return false;
        double max = Math.max(1.0D, plugin.getConfig().getDouble("tool-cupboard.interaction-distance", 2.0D));
        Location center = block.getLocation().add(0.5D, 0.5D, 0.5D);
        return player.getEyeLocation().distanceSquared(center) <= max * max;
    }

    public void remove(Block block) {
        String k = key(block);
        cupboards.remove(k);
        authorized.remove(k);
        cupboardNames.remove(k);
        upkeepUntil.remove(k);
        raidUntil.remove(k);
        pendingRename.values().removeIf(k::equals);
        removeActiveHologram(k);
        save();
    }

    public List<Location> locations() {
        List<Location> result = new ArrayList<Location>();
        for (String k : cupboards.keySet()) { Location l=parse(k); if(l!=null) result.add(l); }
        return result;
    }

    private boolean validCupboard(String k) {
        Location l = parse(k);
        return l != null && l.getBlock().getType() == Material.SPONGE && cupboards.containsKey(k);
    }

    /** Nazwa uzywana w GUI i waypointach. */
    public String cupboardDisplayName(Location location) {
        if (location == null || location.getWorld() == null) return "Szafa";
        return cupboardDisplayName(key(location.getBlock()));
    }

    private String cupboardDisplayName(String k) {
        String name = cupboardNames.get(k);
        return name == null || name.trim().isEmpty() ? "Szafa" : name;
    }

    public boolean hasTerritory(Location location) {
        double radius = Math.max(1, plugin.getConfig().getInt("tool-cupboard.radius", 30));
        for (String k : cupboards.keySet()) {
            if (!validCupboard(k)) continue;
            Location tc = parse(k);
            if (tc.getWorld().equals(location.getWorld()) && tc.distanceSquared(location) <= radius * radius) return true;
        }
        return false;
    }

    /**
     * Specjalny check 2D (X/Z) dla losowego spawnu. Teren TC jest traktowany
     * jak cylinder na calej wysokosci swiata, wiec roznica Y nigdy nie pozwoli
     * zrespic gracza wewnatrz bazy. extraBuffer dodaje zapas poza granica TC.
     */
    public boolean hasTerritory(Location location, double extraBuffer) {
        if (location == null || location.getWorld() == null) return false;

        double radius = Math.max(1, plugin.getConfig().getInt("tool-cupboard.radius", 30));
        double protectedRadius = radius + Math.max(0.0D, extraBuffer);
        double protectedRadiusSq = protectedRadius * protectedRadius;

        for (String k : cupboards.keySet()) {
            if (!validCupboard(k)) continue;
            Location tc = parse(k);
            if (tc == null || !tc.getWorld().equals(location.getWorld())) continue;

            double dx = tc.getX() - location.getX();
            double dz = tc.getZ() - location.getZ();
            if (dx * dx + dz * dz <= protectedRadiusSq) return true;
        }
        return false;
    }

    public boolean isAuthorized(Player player, Location location) {
        double radius = Math.max(1, plugin.getConfig().getInt("tool-cupboard.radius",30));
        boolean found=false;
        for (Map.Entry<String,UUID> entry:cupboards.entrySet()) {
            String k=entry.getKey(); if(!validCupboard(k)) continue;
            Location tc=parse(k);
            if (!tc.getWorld().equals(location.getWorld()) || tc.distanceSquared(location)>radius*radius) continue;
            found=true;
            Set<UUID> set=authorized.get(k);
            if (set!=null && set.contains(player.getUniqueId())) continue;
            return false;
        }
        return found;
    }

    /**
     * Zwraca srodek najblizszego WROGIEGO terytorium Szafy w danym miejscu.
     * Check jest 2D (X/Z), tak jak random-spawn, wiec wysokosc bazy nie pozwala
     * ominac ochrony nowego gracza.
     */
    public Location hostileTerritoryCenter(Player player, Location location) {
        if (player == null || location == null || location.getWorld() == null) return null;

        double radius = Math.max(1, plugin.getConfig().getInt("tool-cupboard.radius", 30));
        double radiusSq = radius * radius;
        Location bestLocation = null;
        double bestDistance = Double.MAX_VALUE;

        for (String k : cupboards.keySet()) {
            if (!validCupboard(k)) continue;

            Location tc = parse(k);
            if (tc == null || tc.getWorld() != location.getWorld()) continue;

            double dx = tc.getX() - location.getX();
            double dz = tc.getZ() - location.getZ();
            double distanceSq = dx * dx + dz * dz;

            if (distanceSq > radiusSq) continue;
            if (isAuthorizedForKey(player, k)) continue;

            if (distanceSq < bestDistance) {
                bestDistance = distanceSq;
                bestLocation = tc.clone().add(0.5D, 0.0D, 0.5D);
            }
        }

        return bestLocation;
    }

    /** Zachowane dla starego kodu: true tylko gdy jest TC i gracz ma autoryzacje. */
    public boolean ownsTerritory(Player player, Location location) { return isAuthorized(player, location); }

    public boolean canBuild(Player player, Location location) {
        if (!hasTerritory(location)) return true;
        return isAuthorized(player, location);
    }

    private String territoryKeyAt(Location location) {
        if (location == null || location.getWorld() == null) return null;

        double radius = Math.max(1, plugin.getConfig().getInt("tool-cupboard.radius", 30));
        double radiusSq = radius * radius;
        String found = null;
        double best = Double.MAX_VALUE;

        for (String k : cupboards.keySet()) {
            if (!validCupboard(k)) continue;
            Location tc = parse(k);
            if (tc == null || !tc.getWorld().equals(location.getWorld())) continue;

            double distance = tc.distanceSquared(location);
            if (distance <= radiusSq && distance < best) {
                best = distance;
                found = k;
            }
        }

        return found;
    }

    public void triggerRaid(Location location) {
        String k = territoryKeyAt(location);
        if (k == null) return;
        raidUntil.put(k, System.currentTimeMillis() + RAID_MILLIS);
    }

    public long raidRemainingMillis(Location location) {
        String k = territoryKeyAt(location);
        if (k == null) return 0L;

        Long until = raidUntil.get(k);
        if (until == null) return 0L;

        long remaining = until - System.currentTimeMillis();
        if (remaining <= 0L) {
            raidUntil.remove(k);
            return 0L;
        }
        return remaining;
    }

    public boolean isRaidActive(Location location) {
        return raidRemainingMillis(location) > 0L;
    }

    /** Pozostaly czas upkeep konkretnej Szafy. */
    public long upkeepRemainingMillis(Location location) {
        String k = territoryKeyAt(location);
        return k == null ? 0L : upkeepRemainingMillis(k);
    }

    private long upkeepRemainingMillis(String k) {
        Long until = upkeepUntil.get(k);
        if (until == null) return 0L;

        long remaining = until - System.currentTimeMillis();
        if (remaining <= 0L) {
            upkeepUntil.remove(k);
            return 0L;
        }
        return Math.min(MAX_UPKEEP_MILLIS, remaining);
    }

    private boolean isAuthorizedForKey(Player player, String k) {
        Set<UUID> set = authorized.get(k);
        return set != null && set.contains(player.getUniqueId());
    }

    private String ownerName(String k) {
        UUID owner = cupboards.get(k);
        if (owner == null) return "brak wlasciciela";

        String name = Bukkit.getOfflinePlayer(owner).getName();
        return name == null ? owner.toString().substring(0, 8) : name;
    }

    private boolean shouldForceHostileAdventure(Player player, Location location) {
        if (player == null || location == null || location.getWorld() == null) return false;
        if (player.getGameMode() == GameMode.CREATIVE
                || player.getGameMode() == GameMode.SPECTATOR) {
            return false;
        }
        if (plugin.safeZone() != null && plugin.safeZone().isInside(location)) return false;
        return hostileTerritoryCenter(player, location) != null;
    }

    private void syncHostileAdventure(Player player, Location location) {
        if (player == null || !player.isOnline()) return;

        UUID uuid = player.getUniqueId();
        boolean hostile = shouldForceHostileAdventure(player, location);

        if (hostile) {
            if (!hostilePreviousGameModes.containsKey(uuid)
                    && player.getGameMode() != GameMode.ADVENTURE) {
                hostilePreviousGameModes.put(uuid, player.getGameMode());
                player.setGameMode(GameMode.ADVENTURE);
            }
            return;
        }

        restoreHostileGameMode(player);
    }

    private void restoreHostileGameMode(Player player) {
        if (player == null) return;

        GameMode previous = hostilePreviousGameModes.remove(player.getUniqueId());
        if (previous == null) return;

        // Jesli admin recznie zmienil tryb podczas pobytu na wrogim TC,
        // nie nadpisujemy jego decyzji przy wyjsciu.
        if (player.getGameMode() == GameMode.ADVENTURE) {
            player.setGameMode(previous);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void hostileAdventureMove(PlayerMoveEvent event) {
        Location to = event.getTo();
        if (to == null) return;

        Location from = event.getFrom();
        if (from.getWorld() == to.getWorld()
                && from.getBlockX() == to.getBlockX()
                && from.getBlockY() == to.getBlockY()
                && from.getBlockZ() == to.getBlockZ()) {
            return;
        }

        syncHostileAdventure(event.getPlayer(), to);
    }

    public void startTerritoryHud() {
        if (territoryHudTask != null) return;

        territoryHudTask = Bukkit.getScheduler().runTaskTimer(plugin, new Runnable() {
            @Override
            public void run() {
                expireCupboards();
                updateActiveHolograms();
                updateTerritoryHud();
            }
        }, 10L, 10L);

        if (decayTask == null) {
            decayTask = Bukkit.getScheduler().runTaskTimer(
                    plugin,
                    new Runnable() {
                        @Override
                        public void run() {
                            runDecayPass();
                        }
                    },
                    DECAY_PERIOD_TICKS,
                    DECAY_PERIOD_TICKS
            );
        }
    }

    private void expireCupboards() {
        long now = System.currentTimeMillis();
        List<String> expired = new ArrayList<String>();

        for (String k : new ArrayList<String>(cupboards.keySet())) {
            if (!validCupboard(k)) continue;
            Long until = upkeepUntil.get(k);
            if (until == null || until <= now) expired.add(k);
        }

        if (expired.isEmpty()) return;

        for (String k : expired) expireCupboard(k);
        save();
    }

    private void expireCupboard(String k) {
        Location location = parse(k);
        if (location == null) return;

        Block block = location.getBlock();
        if (block.getType() == Material.SPONGE) {
            block.setType(Material.AIR, false);
        }

        cupboards.remove(k);
        authorized.remove(k);
        cupboardNames.remove(k);
        upkeepUntil.remove(k);
        raidUntil.remove(k);
        pendingRename.values().removeIf(k::equals);
        removeActiveHologram(k);

        expiredMarkers.add(k);
        spawnExpiredHologram(k);

        for (Player player : Bukkit.getOnlinePlayers()) {
            String last = lastTerritory.get(player.getUniqueId());
            if (k.equals(last)) lastTerritory.remove(player.getUniqueId());
        }
    }

    private void updateActiveHolograms() {
        // Sprzatanie hologramow, ktorych Szafa juz nie istnieje.
        Iterator<Map.Entry<String, TextDisplay>> iterator = activeHolograms.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<String, TextDisplay> entry = iterator.next();
            if (validCupboard(entry.getKey())) continue;

            TextDisplay display = entry.getValue();
            if (display != null && display.isValid()) display.remove();
            iterator.remove();
        }

        // Aktualizacja nazwy i czasu co 10 tickow razem z HUD-em terytorium.
        for (String k : new ArrayList<String>(cupboards.keySet())) {
            if (!validCupboard(k)) continue;

            TextDisplay display = activeHolograms.get(k);
            if (display == null || !display.isValid()) {
                spawnActiveHologram(k);
                display = activeHolograms.get(k);
            }

            if (display != null && display.isValid()) {
                display.text(activeHologramText(k));
            }
        }
    }

    private void spawnActiveHologram(String k) {
        Location base = parse(k);
        if (base == null || base.getWorld() == null || !validCupboard(k)) return;

        removeActiveHologram(k);

        /*
         * Waypoint Szafy z WaypointManagera siedzi przy Y + 1.35 gdy jest blisko.
         * Ten hologram dajemy wyzej (+1.92) i robimy mniejszy, zeby oba elementy
         * byly czytelne i nie nachodzily na siebie.
         */
        Location at = base.clone().add(0.5D, 1.92D, 0.5D);
        TextDisplay display = base.getWorld().spawn(at, TextDisplay.class, entity -> {
            entity.setPersistent(false);
            entity.setInvulnerable(true);
            entity.setBillboard(Display.Billboard.CENTER);
            entity.setSeeThrough(true);
            entity.setShadowed(true);
            entity.setDefaultBackground(false);
            entity.text(activeHologramText(k));

            Transformation transformation = entity.getTransformation();
            transformation.getScale().set(new Vector3f(0.72F, 0.72F, 0.72F));
            entity.setTransformation(transformation);
        });

        activeHolograms.put(k, display);
    }

    private net.kyori.adventure.text.Component activeHologramText(String k) {
        long remaining = upkeepRemainingMillis(k);
        String name = cupboardDisplayName(k);
        String title = "Szafa".equalsIgnoreCase(name)
                ? "Szafa"
                : "Szafa: " + name;
        String time = remaining > 0L ? formatDuration(remaining) : "TERAZ";

        return Text.mini(
                "<gold><bold>" + escapeMiniMessage(title) + "</bold></gold>\n"
                        + "<gray>Wygasa za: <yellow>" + escapeMiniMessage(time) + "</yellow></gray>"
        );
    }

    private String escapeMiniMessage(String value) {
        if (value == null) return "";
        // Nazwy Szaf sa zwyklym tekstem, nie MiniMessage.
        return value.replace("<", "").replace(">", "");
    }

    private void removeActiveHologram(String k) {
        TextDisplay display = activeHolograms.remove(k);
        if (display != null && display.isValid()) display.remove();
    }

    private void spawnExpiredHologram(String k) {
        Location base = parse(k);
        if (base == null || base.getWorld() == null) return;

        TextDisplay old = expiredHolograms.remove(k);
        if (old != null && old.isValid()) old.remove();

        Location at = base.clone().add(0.5D, 1.35D, 0.5D);
        TextDisplay display = base.getWorld().spawn(at, TextDisplay.class, entity -> {
            entity.setPersistent(false);
            entity.setInvulnerable(true);
            entity.setBillboard(Display.Billboard.CENTER);
            entity.setSeeThrough(true);
            entity.setShadowed(true);
            entity.setDefaultBackground(false);
            entity.text(Text.mini("<red><bold>SZAFA WYGASLA</bold></red>\n<gray>Postaw nowa Szafe w tym obrebie</gray>"));
        });
        expiredHolograms.put(k, display);
    }

    private void removeExpiredMarkersNear(Location location) {
        if (location == null || location.getWorld() == null) return;

        double radius = Math.max(1, plugin.getConfig().getInt("tool-cupboard.radius", 30));
        double radiusSq = radius * radius;
        List<String> remove = new ArrayList<String>();

        for (String k : expiredMarkers) {
            Location old = parse(k);
            if (old == null || old.getWorld() == null || !old.getWorld().equals(location.getWorld())) continue;

            double dx = old.getX() - location.getX();
            double dz = old.getZ() - location.getZ();
            if (dx * dx + dz * dz <= radiusSq) remove.add(k);
        }

        for (String k : remove) {
            expiredMarkers.remove(k);
            TextDisplay display = expiredHolograms.remove(k);
            if (display != null && display.isValid()) display.remove();
        }
    }

    private void runDecayPass() {
        boolean changed = false;

        for (Structure structure : plugin.manager().structuresSnapshot()) {
            World world = Bukkit.getWorld(structure.world);
            if (world == null) continue;

            Location center = new Location(
                    world,
                    structure.x + PieceType.SIZE / 2.0D,
                    structure.y + 1.0D,
                    structure.z + PieceType.SIZE / 2.0D
            );

            String territory = territoryKeyAt(center);
            double percent;

            if (territory != null) {
                // Aktywny upkeep chroni cala baze w promieniu tej Szafy.
                if (upkeepRemainingMillis(territory) > 0L) continue;
                percent = NO_UPKEEP_DECAY_PERCENT;
            } else {
                // Poza TC decayuje tylko twig.
                if (structure.tier != Tier.TWIG) continue;
                percent = OUTSIDE_TWIG_DECAY_PERCENT;
            }

            int damage = Math.max(
                    1,
                    (int) Math.ceil(structure.maxHp * (percent / 100.0D))
            );

            plugin.manager().decay(structure, damage);
            changed = true;
        }

        if (changed) {
            plugin.manager().save();
        }
    }

    private void updateTerritoryHud() {
        // Najpierw usuwamy bossbary graczy, ktorzy wyszli z serwera.
        Iterator<Map.Entry<UUID, BossBar>> iterator = territoryBars.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, BossBar> entry = iterator.next();
            Player online = Bukkit.getPlayer(entry.getKey());
            if (online == null || !online.isOnline()) {
                entry.getValue().removeAll();
                iterator.remove();
            }
        }

        for (Player player : Bukkit.getOnlinePlayers()) {
            // Co 0.5 s naprawiamy tez stan gamemode na wypadek teleportu,
            // respawnu albo innej zmiany, ktora ominela zwykly ruch gracza.
            syncHostileAdventure(player, player.getLocation());

            // Safe Zone ma wlasny bossbar i zawsze ma pierwszenstwo nad HUD-em TC.
            if (plugin.safeZone() != null && plugin.safeZone().isInside(player.getLocation())) {
                lastTerritory.remove(player.getUniqueId());
                hideTerritoryBar(player);
                continue;
            }

            String k = territoryKeyAt(player.getLocation());
            if (k == null) {
                lastTerritory.remove(player.getUniqueId());
                hideTerritoryBar(player);
                continue;
            }

            boolean friendly = isAuthorizedForKey(player, k);

            String previousTerritory = lastTerritory.put(player.getUniqueId(), k);
            if (!friendly && !k.equals(previousTerritory)) {
                long hostileUpkeep = upkeepRemainingMillis(k);
                player.sendTitle(
                        ChatColor.RED + "Wkroczyles na wrogi teren",
                        ChatColor.GOLD + "Wygasa za: "
                                + ChatColor.YELLOW
                                + (hostileUpkeep > 0L ? formatUpkeep(hostileUpkeep) : "TERAZ"),
                        8,
                        42,
                        8
                );
            }
            long remaining = 0L;
            Long until = raidUntil.get(k);
            if (until != null) {
                remaining = until - System.currentTimeMillis();
                if (remaining <= 0L) {
                    raidUntil.remove(k);
                    remaining = 0L;
                }
            }

            String title;
            if (friendly) {
                long upkeepLeft = upkeepRemainingMillis(k);

                /*
                 * Natywny BossBar ma tylko jedna linie tytulu. Bez drugiego
                 * bossbara nie da sie zrobic prawdziwej linijki pod spodem,
                 * wiec czas upkeep pokazujemy w tym samym pasku.
                 */
                title = ChatColor.GREEN + "Znajdujesz sie na przyjaznym terenie"
                        + ChatColor.DARK_GRAY + " | "
                        + ChatColor.GOLD + "Wygasa za: "
                        + ChatColor.YELLOW
                        + (upkeepLeft > 0L ? formatUpkeep(upkeepLeft) : "TERAZ");
            } else {
                title = ChatColor.RED + "Znajdujesz sie na terenie szafy: "
                        + ChatColor.WHITE + ownerName(k);
            }

            if (remaining > 0L) {
                int seconds = Math.max(1, (int) Math.ceil(remaining / 1000.0D));
                String time = seconds >= 60 ? "1 min" : seconds + " s";
                title += ChatColor.DARK_GRAY + " | "
                        + ChatColor.RED + "Raid: " + ChatColor.WHITE + time;
            }

            BossBar bar = territoryBars.get(player.getUniqueId());
            if (bar == null) {
                bar = Bukkit.createBossBar(title, friendly ? BarColor.GREEN : BarColor.RED, BarStyle.SOLID);
                bar.addPlayer(player);
                territoryBars.put(player.getUniqueId(), bar);
            }

            bar.setTitle(title);
            bar.setColor(friendly ? BarColor.GREEN : BarColor.RED);
            bar.setStyle(BarStyle.SOLID);
            bar.setVisible(true);
            if (remaining > 0L) {
                bar.setProgress(
                        Math.max(0.01D, Math.min(1.0D, remaining / (double) RAID_MILLIS))
                );
            } else if (friendly) {
                long upkeepLeft = upkeepRemainingMillis(k);
                bar.setProgress(
                        Math.max(0.01D, Math.min(1.0D, upkeepLeft / (double) MAX_UPKEEP_MILLIS))
                );
            } else {
                bar.setProgress(1.0D);
            }
        }
    }

    private void hideTerritoryBar(Player player) {
        BossBar bar = territoryBars.remove(player.getUniqueId());
        if (bar != null) bar.removeAll();
    }

    @EventHandler
    public void territoryQuit(PlayerQuitEvent event) {
        restoreHostileGameMode(event.getPlayer());
        hideTerritoryBar(event.getPlayer());
        lastTerritory.remove(event.getPlayer().getUniqueId());
        pendingRename.remove(event.getPlayer().getUniqueId());
    }

    public void close() {
        if (territoryHudTask != null) {
            territoryHudTask.cancel();
            territoryHudTask = null;
        }
        if (decayTask != null) {
            decayTask.cancel();
            decayTask = null;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            restoreHostileGameMode(player);
        }
        hostilePreviousGameModes.clear();

        for (BossBar bar : territoryBars.values()) bar.removeAll();
        territoryBars.clear();
        lastTerritory.clear();
        raidUntil.clear();
        for (TextDisplay display : activeHolograms.values()) {
            if (display != null && display.isValid()) display.remove();
        }
        activeHolograms.clear();

        for (TextDisplay display : expiredHolograms.values()) {
            if (display != null && display.isValid()) display.remove();
        }
        expiredHolograms.clear();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ChatColor.RED + "Tej komendy moze uzyc tylko gracz.");
            return true;
        }

        openAuthorizedCupboards(player);
        return true;
    }

    /** Otwiera liste wszystkich aktywnych Szaf, w ktorych gracz ma autoryzacje. */
    public void openAuthorizedCupboards(Player player) {
        AuthorizedCupboardsHolder holder = new AuthorizedCupboardsHolder();
        Inventory inv = holder.getInventory();

        ItemStack filler = new ItemStack(Material.BLACK_STAINED_GLASS_PANE);
        ItemMeta fillerMeta = filler.getItemMeta();
        fillerMeta.setDisplayName(" ");
        filler.setItemMeta(fillerMeta);
        for (int i = 0; i < inv.getSize(); i++) inv.setItem(i, filler);

        int[] contentSlots = {
                10,11,12,13,14,15,16,
                19,20,21,22,23,24,25,
                28,29,30,31,32,33,34,
                37,38,39,40,41,42,43
        };

        List<String> keys = new ArrayList<String>();
        for (String k : cupboards.keySet()) {
            if (!validCupboard(k)) continue;
            Set<UUID> set = authorized.get(k);
            if (set != null && set.contains(player.getUniqueId())) keys.add(k);
        }

        keys.sort(new Comparator<String>() {
            @Override
            public int compare(String a, String b) {
                Location la = parse(a);
                Location lb = parse(b);
                if (la == null && lb == null) return 0;
                if (la == null) return 1;
                if (lb == null) return -1;

                boolean aSame = la.getWorld().equals(player.getWorld());
                boolean bSame = lb.getWorld().equals(player.getWorld());
                if (aSame != bSame) return aSame ? -1 : 1;
                if (aSame) return Double.compare(la.distanceSquared(player.getLocation()), lb.distanceSquared(player.getLocation()));
                return a.compareToIgnoreCase(b);
            }
        });

        int shown = 0;
        for (String k : keys) {
            if (shown >= contentSlots.length) break;
            Location location = parse(k);
            if (location == null) continue;

            ItemStack item = new ItemStack(Material.SPONGE);
            ItemMeta meta = item.getItemMeta();
            String customName = cupboardDisplayName(k);
            boolean named = !"Szafa".equals(customName);
            meta.setDisplayName(ChatColor.GOLD + (named ? customName : "Szafa #" + (shown + 1)));

            List<String> lore = new ArrayList<String>();
            if (named) lore.add(ChatColor.DARK_GRAY + "Szafa");
            lore.add(ChatColor.GRAY + "Wlasciciel: " + ChatColor.WHITE + ownerName(k));
            lore.add(ChatColor.GRAY + "Koordynaty: " + ChatColor.WHITE
                    + location.getBlockX() + ", " + location.getBlockY() + ", " + location.getBlockZ());
            if (location.getWorld().equals(player.getWorld())) {
                int distance = (int) Math.round(Math.sqrt(location.distanceSquared(player.getLocation())));
                lore.add(ChatColor.GRAY + "Odleglosc: " + ChatColor.WHITE + distance + " blokow");
            }
            lore.add(ChatColor.AQUA + "Kliknij, aby ustawic waypoint");
            if (isRaidActive(location)) {
                int seconds = Math.max(1, (int) Math.ceil(raidRemainingMillis(location) / 1000.0D));
                int minutes = seconds / 60;
                int rest = seconds % 60;
                String time = minutes > 0
                        ? String.format(java.util.Locale.US, "%d:%02d", minutes, rest)
                        : rest + " s";
                lore.add(ChatColor.RED + "Raid: " + ChatColor.WHITE + time);
            } else {
                lore.add(ChatColor.GRAY + "Raid: " + ChatColor.GREEN + "Brak");
            }
            meta.setLore(lore);
            meta.getPersistentDataContainer().set(waypointCupboardKey, PersistentDataType.STRING, k);
            item.setItemMeta(meta);
            inv.setItem(contentSlots[shown], item);
            shown++;
        }

        if (shown == 0) {
            ItemStack none = new ItemStack(Material.BARRIER);
            ItemMeta meta = none.getItemMeta();
            meta.setDisplayName(ChatColor.RED + "Brak autoryzowanych Szaf");
            meta.setLore(Arrays.asList(ChatColor.GRAY + "Nie masz aktualnie autoryzacji w zadnej Szafie."));
            none.setItemMeta(meta);
            inv.setItem(22, none);
        }

        ItemStack info = new ItemStack(Material.MAP);
        ItemMeta infoMeta = info.getItemMeta();
        infoMeta.setDisplayName(ChatColor.YELLOW + "Twoje Szafy");
        infoMeta.setLore(Arrays.asList(
                ChatColor.GRAY + "Pokazano: " + ChatColor.WHITE + shown + ChatColor.GRAY + "/" + keys.size(),
                ChatColor.DARK_GRAY + "Lista obejmuje tylko aktywne Szafy z Twoja autoryzacja."
        ));
        info.setItemMeta(infoMeta);
        inv.setItem(49, info);

        player.openInventory(inv);
    }

    public void openMenu(Player player, Block block) {
        if (!isCupboard(block)) return;
        String k=key(block);
        CupboardMenuHolder holder = new CupboardMenuHolder(k, cupboardDisplayName(k));
        Inventory inv=holder.getInventory();
        ItemStack filler=new ItemStack(Material.BLACK_STAINED_GLASS_PANE); ItemMeta fm=filler.getItemMeta(); fm.setDisplayName(" "); filler.setItemMeta(fm);
        for(int i=0;i<54;i++) inv.setItem(i,filler);

        Set<UUID> set=authorized.get(k); if(set==null){set=new LinkedHashSet<UUID>(); authorized.put(k,set);}
        int slot=0;
        for(UUID id:new LinkedHashSet<UUID>(set)) {
            if(slot>=36) break;
            String n=Bukkit.getOfflinePlayer(id).getName(); if(n==null) n=id.toString().substring(0,8);
            ItemStack skull=new ItemStack(Material.PLAYER_HEAD);
            SkullMeta sm=(SkullMeta)skull.getItemMeta(); sm.setOwner(n); sm.setDisplayName(ChatColor.GREEN+n);
            sm.setLore(Arrays.asList(ChatColor.GRAY+"Autoryzowany", ChatColor.YELLOW+"Kliknij, aby usunac"));
            sm.getPersistentDataContainer().set(authorizedPlayerKey, PersistentDataType.STRING, id.toString());
            skull.setItemMeta(sm);
            inv.setItem(slot++,skull);
        }
        ItemStack add=new ItemStack(Material.EMERALD); ItemMeta am=add.getItemMeta(); am.setDisplayName(ChatColor.GREEN+"Autoryzuj siebie"); am.setLore(Arrays.asList(ChatColor.GRAY+"Dodaje Cie do tej Szafy")); add.setItemMeta(am); inv.setItem(45,add);

        ItemStack removeSelf = new ItemStack(Material.RED_DYE);
        ItemMeta removeSelfMeta = removeSelf.getItemMeta();
        removeSelfMeta.setDisplayName(ChatColor.RED + "Deautoryzuj siebie");
        removeSelfMeta.setLore(Arrays.asList(
                ChatColor.GRAY + "Usuwa Twoja autoryzacje z tej Szafy",
                ChatColor.DARK_GRAY + "Wlasciciel musi uzyc: Wyczysc autoryzowanych"
        ));
        removeSelf.setItemMeta(removeSelfMeta);
        inv.setItem(46, removeSelf);

        ItemStack upkeep = new ItemStack(Material.DIAMOND);
        ItemMeta upkeepMeta = upkeep.getItemMeta();
        long upkeepLeft = upkeepRemainingMillis(k);
        upkeepMeta.setDisplayName(ChatColor.AQUA + "Upkeep");
        upkeepMeta.setLore(Arrays.asList(
                ChatColor.GRAY + "Pozostalo: " + upkeepColor(upkeepLeft) + formatUpkeep(upkeepLeft),
                ChatColor.GRAY + "1 diament = " + ChatColor.WHITE + "30 min",
                "",
                upkeepLeft >= MAX_UPKEEP_MILLIS - 60_000L
                        ? ChatColor.GREEN + "Szafa nie wymaga odnowienia"
                        : ChatColor.YELLOW + "Kliknij, aby odnowic szafe"
        ));
        upkeep.setItemMeta(upkeepMeta);
        inv.setItem(47, upkeep);

        ItemStack rename = new ItemStack(Material.NAME_TAG);
        ItemMeta renameMeta = rename.getItemMeta();
        renameMeta.setDisplayName(ChatColor.AQUA + "Zmien nazwe");
        renameMeta.setLore(Arrays.asList(
                ChatColor.GRAY + "Aktualna: " + ChatColor.WHITE + cupboardDisplayName(k),
                ChatColor.YELLOW + "Kliknij i wpisz nowa nazwe na chacie",
                ChatColor.DARK_GRAY + "Tylko wlasciciel Szafy"
        ));
        rename.setItemMeta(renameMeta);
        inv.setItem(49, rename);

        ItemStack clear=new ItemStack(Material.REDSTONE_BLOCK); ItemMeta cm=clear.getItemMeta(); cm.setDisplayName(ChatColor.RED+"Wyczysc autoryzowanych"); cm.setLore(Arrays.asList(ChatColor.GRAY+"Usuwa wszystkich, takze wlasciciela")); clear.setItemMeta(cm); inv.setItem(53,clear);
        player.openInventory(inv);
    }

    @EventHandler(priority=EventPriority.HIGHEST)
    public void menuClick(InventoryClickEvent e) {
        if(!(e.getWhoClicked() instanceof Player)) return;
        Inventory top = e.getView().getTopInventory();
        if (top.getHolder() instanceof AuthorizedCupboardsHolder) {
            e.setCancelled(true);

            int raw = e.getRawSlot();
            if (raw < 0 || raw >= top.getSize()) return;

            ItemStack clicked = e.getCurrentItem();
            if (clicked == null || !clicked.hasItemMeta()) return;

            String k = clicked.getItemMeta().getPersistentDataContainer()
                    .get(waypointCupboardKey, PersistentDataType.STRING);
            if (k == null || !validCupboard(k)) return;

            Player p = (Player) e.getWhoClicked();
            Set<UUID> set = authorized.get(k);
            if (set == null || !set.contains(p.getUniqueId())) {
                p.sendMessage(ChatColor.RED + "Nie masz juz autoryzacji w tej Szafie.");
                openAuthorizedCupboards(p);
                return;
            }

            Location target = parse(k);
            if (target == null) return;

            plugin.waypoints().setCupboardWaypoint(p, target);
            p.closeInventory();
            p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.8F, 1.35F);

            String selectedName = cupboardDisplayName(k);
            p.sendMessage(ChatColor.GOLD + "Waypoint: " + ChatColor.YELLOW + selectedName
                    + ChatColor.GRAY + " ustawiony."
                    + (plugin.waypoints().isCupboardsEnabled(p)
                    ? ""
                    : ChatColor.DARK_GRAY + " Waypointy Szaf sa wylaczone w /waypoint."));
            return;
        }
        if (!(top.getHolder() instanceof CupboardMenuHolder holder)) return;
        e.setCancelled(true); Player p=(Player)e.getWhoClicked(); String k=holder.cupboardKey;
        if(k==null || !validCupboard(k)){p.closeInventory(); return;}
        UUID owner=cupboards.get(k); Set<UUID> set=authorized.get(k); if(set==null){set=new LinkedHashSet<UUID>(); authorized.put(k,set);}
        int raw=e.getRawSlot(); if(raw<0 || raw>=top.getSize()) return;
        if(raw==45){
            // Gdy Szafa nie ma wlasciciela, pierwsza osoba ktora sie autoryzuje przejmuje Szafe.
            if(owner==null){
                cupboards.put(k,p.getUniqueId());
                owner=p.getUniqueId();
                p.sendMessage(ChatColor.GOLD+"Przejales te Szafe.");
            }
            if (set.add(p.getUniqueId())) p.sendMessage(ChatColor.GREEN+"Zostales autoryzowany w tej Szafie.");
            else p.sendMessage(ChatColor.YELLOW+"Juz jestes autoryzowany w tej Szafie.");
            save(); refreshMenu(p,k); return; }
        if(raw==46){
            if(owner!=null && p.getUniqueId().equals(owner)){
                p.sendMessage(ChatColor.RED+"Jestes wlascicielem tej Szafy. Aby usunac wlasciciela, uzyj Wyczysc autoryzowanych.");
                return;
            }
            if(!set.remove(p.getUniqueId())){
                p.sendMessage(ChatColor.YELLOW+"Nie jestes autoryzowany w tej Szafie.");
                return;
            }
            save();
            p.closeInventory();
            p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.8F, 0.85F);
            p.sendMessage(ChatColor.YELLOW+"Usunales swoja autoryzacje z tej Szafy.");
            return;
        }
        if(raw==47){
            if(!set.contains(p.getUniqueId())){
                p.sendMessage(ChatColor.RED+"Musisz byc autoryzowany w tej Szafie, aby dodac upkeep.");
                return;
            }

            long current = upkeepRemainingMillis(k);
            long freeMillis = MAX_UPKEEP_MILLIS - current;
            if(freeMillis < UPKEEP_PER_DIAMOND_MILLIS){
                p.sendMessage(ChatColor.GREEN+"Szafa nie wymaga odnowienia.");
                return;
            }

            int inventoryDiamonds = countMaterial(p, Material.DIAMOND);
            if(inventoryDiamonds <= 0){
                p.sendMessage(ChatColor.RED+"Potrzebujesz diamentow na upkeep.");
                return;
            }

            int capDiamonds = (int)Math.min(
                    Integer.MAX_VALUE,
                    freeMillis / UPKEEP_PER_DIAMOND_MILLIS
            );
            int deposit = Math.min(
                    MAX_DEPOSIT_DIAMONDS,
                    Math.min(inventoryDiamonds, capDiamonds)
            );

            if(deposit <= 0){
                p.sendMessage(ChatColor.GREEN+"Szafa nie wymaga odnowienia.");
                return;
            }

            removeMaterial(p, Material.DIAMOND, deposit);

            long now = System.currentTimeMillis();
            long base = Math.max(now, upkeepUntil.getOrDefault(k, now));
            long newUntil = Math.min(
                    now + MAX_UPKEEP_MILLIS,
                    base + deposit * UPKEEP_PER_DIAMOND_MILLIS
            );
            upkeepUntil.put(k, newUntil);

            save();
            p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.9F, 1.3F);
            long addedMillis = deposit * UPKEEP_PER_DIAMOND_MILLIS;
            p.sendMessage(
                    ChatColor.GREEN + "Odnowiles szafe o "
                            + ChatColor.WHITE + formatDuration(addedMillis)
                            + ChatColor.GRAY + " (" + deposit + " diamentow)"
            );
            refreshMenu(p,k);
            return;
        }
        if(raw==49){
            if(owner==null || !p.getUniqueId().equals(owner)){
                p.sendMessage(ChatColor.RED+"Tylko wlasciciel Szafy moze zmienic jej nazwe.");
                return;
            }
            pendingRename.put(p.getUniqueId(), k);
            p.closeInventory();
            p.sendMessage(ChatColor.AQUA+"Wpisz na chacie nowa nazwe Szafy "
                    +ChatColor.GRAY+"(1-24 znaki). "
                    +ChatColor.YELLOW+"Wpisz 'anuluj', aby przerwac.");
            return;
        }
        if(raw==53){
            if(owner!=null && !p.getUniqueId().equals(owner)){p.sendMessage(ChatColor.RED+"Tylko wlasciciel Szafy moze wyczyscic liste."); return;}
            set.clear();
            // Wyczyszczenie autoryzowanych porzuca Szafe: od tej chwili nie ma wlasciciela.
            cupboards.put(k,null);
            save(); p.sendMessage(ChatColor.YELLOW+"Wyczyszczono autoryzowanych. Szafa nie ma teraz wlasciciela i moze zostac przejeta."); refreshMenu(p,k); return; }
        ItemStack it=e.getCurrentItem(); if(it==null || it.getType()!=Material.PLAYER_HEAD || !(it.getItemMeta() instanceof SkullMeta)) return;
        SkullMeta sm=(SkullMeta)it.getItemMeta(); String name=ChatColor.stripColor(sm.getDisplayName()); UUID target=null;
        String targetRaw=sm.getPersistentDataContainer().get(authorizedPlayerKey, PersistentDataType.STRING);
        if(targetRaw!=null){try{target=UUID.fromString(targetRaw);}catch(IllegalArgumentException ignored){}}
        if(target==null) for(UUID id:set){String n=Bukkit.getOfflinePlayer(id).getName(); if(n!=null && n.equalsIgnoreCase(name)){target=id;break;}}
        if(target==null) return;
        if(owner!=null && !p.getUniqueId().equals(owner)){p.sendMessage(ChatColor.RED+"Tylko wlasciciel Szafy moze usuwac osoby."); return;}
        if(owner!=null && target.equals(owner)){p.sendMessage(ChatColor.RED+"Aby usunac wlasciciela, uzyj Wyczysc autoryzowanych."); return;}
        set.remove(target); save(); p.sendMessage(ChatColor.YELLOW+"Usunieto "+name+" z autoryzowanych."); refreshMenu(p,k);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void renameChat(AsyncChatEvent event) {
        Player player = event.getPlayer();
        String k = pendingRename.get(player.getUniqueId());
        if (k == null) return;

        // Ta wiadomosc jest formularzem nazwy, nie normalnym chatem.
        event.setCancelled(true);

        String raw = PlainTextComponentSerializer.plainText()
                .serialize(event.message())
                .trim();

        Bukkit.getScheduler().runTask(plugin, () -> finishRename(player, k, raw));
    }

    private void finishRename(Player player, String k, String raw) {
        if (!player.isOnline()) {
            pendingRename.remove(player.getUniqueId());
            return;
        }

        String pending = pendingRename.get(player.getUniqueId());
        if (pending == null || !pending.equals(k)) return;
        pendingRename.remove(player.getUniqueId());

        if ("anuluj".equalsIgnoreCase(raw) || "cancel".equalsIgnoreCase(raw)) {
            player.sendMessage(ChatColor.YELLOW + "Zmiana nazwy Szafy anulowana.");
            return;
        }

        if (!validCupboard(k)) {
            player.sendMessage(ChatColor.RED + "Ta Szafa juz nie istnieje.");
            return;
        }

        UUID owner = cupboards.get(k);
        if (owner == null || !owner.equals(player.getUniqueId())) {
            player.sendMessage(ChatColor.RED + "Nie jestes juz wlascicielem tej Szafy.");
            return;
        }

        String name = sanitizeCupboardName(raw);
        if (name.isEmpty()) {
            player.sendMessage(ChatColor.RED + "Nazwa nie moze byc pusta.");
            return;
        }
        if (name.length() > 24) {
            player.sendMessage(ChatColor.RED + "Nazwa moze miec maksymalnie 24 znaki.");
            return;
        }

        cupboardNames.put(k, name);
        save();

        player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.8F, 1.45F);
        player.sendMessage(ChatColor.GREEN + "Nazwa Szafy ustawiona na: "
                + ChatColor.GOLD + name);
    }

    private String sanitizeCupboardName(String input) {
        if (input == null) return "";
        return input.replace("§", "")
                .replaceAll("[\\p{Cntrl}]", "")
                .trim()
                .replaceAll("\\s{2,}", " ");
    }

    private int countMaterial(Player player, Material material) {
        int total = 0;
        for (ItemStack item : player.getInventory().getContents()) {
            if (item != null && item.getType() == material) total += item.getAmount();
        }
        return total;
    }

    private void removeMaterial(Player player, Material material, int amount) {
        ItemStack[] contents = player.getInventory().getContents();

        for (int i = 0; i < contents.length && amount > 0; i++) {
            ItemStack item = contents[i];
            if (item == null || item.getType() != material) continue;

            int take = Math.min(amount, item.getAmount());
            int left = item.getAmount() - take;
            amount -= take;

            if (left <= 0) contents[i] = null;
            else item.setAmount(left);
        }

        player.getInventory().setContents(contents);
        player.updateInventory();
    }

    private ChatColor upkeepColor(long millis) {
        if (millis <= 0L) return ChatColor.RED;
        if (millis < 4L * 60L * 60L * 1000L) return ChatColor.YELLOW;
        return ChatColor.GREEN;
    }

    private String formatUpkeep(long millis) {
        if (millis <= 0L) return "BRAK - baza decayuje";
        return formatDuration(millis);
    }

    private String formatDuration(long millis) {
        long totalMinutes = Math.max(1L, (millis + 59_999L) / 60_000L);

        long days = totalMinutes / (24L * 60L);
        long hours = (totalMinutes / 60L) % 24L;
        long minutes = totalMinutes % 60L;

        StringBuilder out = new StringBuilder();

        if (days > 0L) out.append(days).append(" d");
        if (hours > 0L) {
            if (out.length() > 0) out.append(" ");
            out.append(hours).append(" h");
        }
        if (minutes > 0L || out.length() == 0) {
            if (out.length() > 0) out.append(" ");
            out.append(minutes).append(" min");
        }

        return out.toString();
    }

    @EventHandler(priority=EventPriority.HIGHEST)
    public void menuDrag(InventoryDragEvent e) {
        InventoryHolder holder = e.getView().getTopInventory().getHolder();
        if (holder instanceof CupboardMenuHolder || holder instanceof AuthorizedCupboardsHolder) {
            e.setCancelled(true);
        }
    }

    private void refreshMenu(Player player, String k) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline() || !validCupboard(k)) {
                player.closeInventory();
                return;
            }
            Location location = parse(k);
            if (location != null) openMenu(player, location.getBlock());
        });
    }

    private static final class AuthorizedCupboardsHolder implements InventoryHolder {
        private final Inventory inventory;

        private AuthorizedCupboardsHolder() {
            this.inventory = Bukkit.createInventory(this, 54, LIST_TITLE);
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private static final class CupboardMenuHolder implements InventoryHolder {
        private final String cupboardKey;
        private final Inventory inventory;

        private CupboardMenuHolder(String cupboardKey, String displayName) {
            this.cupboardKey = cupboardKey;
            this.inventory = Bukkit.createInventory(
                    this,
                    54,
                    ChatColor.DARK_GRAY + "Szafa - " + ChatColor.GOLD + displayName
            );
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private String key(Block block) { return block.getWorld().getName()+":"+block.getX()+":"+block.getY()+":"+block.getZ(); }
    private Location parse(String value) {
        String[] parts=value.split(":"); if(parts.length!=4)return null; World world=Bukkit.getWorld(parts[0]); if(world==null)return null;
        try{return new Location(world,Integer.parseInt(parts[1]),Integer.parseInt(parts[2]),Integer.parseInt(parts[3]));}catch(NumberFormatException ignored){return null;}
    }
    private File file(){return new File(plugin.getDataFolder(),"cupboards.yml");}

    public void save() {
        YamlConfiguration yaml=new YamlConfiguration();
        for(Map.Entry<String,UUID> entry:cupboards.entrySet()) {
            String k=entry.getKey(); yaml.set("cupboards."+k, entry.getValue()==null ? "NONE" : entry.getValue().toString());
            Set<UUID> set=authorized.get(k); if(set!=null){List<String> ids=new ArrayList<String>(); for(UUID id:set)ids.add(id.toString()); yaml.set("authorized."+k,ids);}
            String customName = cupboardNames.get(k);
            if (customName != null && !customName.trim().isEmpty()) yaml.set("names."+k, customName);
            Long upkeep = upkeepUntil.get(k);
            if (upkeep != null && upkeep > System.currentTimeMillis()) yaml.set("upkeep."+k, upkeep);
        }
        yaml.set("expired-holograms", new ArrayList<String>(expiredMarkers));
        try{plugin.getDataFolder().mkdirs();yaml.save(file());}catch(IOException ex){plugin.getLogger().warning("Nie udalo sie zapisac cupboards.yml: "+ex.getMessage());}
    }

    public void load() {
        File f = file();
        if (!f.exists()) return;

        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(f);
        ConfigurationSection section = yaml.getConfigurationSection("cupboards");
        long now = System.currentTimeMillis();

        if (section != null) {
            for (String k : section.getKeys(false)) {
                try {
                    Location location = parse(k);
                    if (location == null || location.getBlock().getType() != Material.SPONGE) continue;

                    String ownerRaw = section.getString(k);
                    UUID owner = (ownerRaw == null || "NONE".equalsIgnoreCase(ownerRaw))
                            ? null
                            : UUID.fromString(ownerRaw);
                    cupboards.put(k, owner);

                    Set<UUID> set = new LinkedHashSet<UUID>();
                    for (String raw : yaml.getStringList("authorized." + k)) {
                        try { set.add(UUID.fromString(raw)); } catch (Exception ignored) {}
                    }
                    authorized.put(k, set);

                    String customName = yaml.getString("names." + k);
                    if (customName != null && !customName.trim().isEmpty()) {
                        cupboardNames.put(k, customName.trim());
                    }

                    /*
                     * Migracja starych Szaf: jesli zapis powstal zanim istnial
                     * startowy upkeep, nie kasujemy jej natychmiast po aktualizacji.
                     * Dostaje od momentu startu serwera pelne 1h30.
                     */
                    long upkeep = yaml.getLong("upkeep." + k, 0L);
                    if (upkeep <= 0L) upkeep = now + INITIAL_UPKEEP_MILLIS;
                    upkeepUntil.put(k, Math.min(upkeep, now + MAX_UPKEEP_MILLIS));
                    spawnActiveHologram(k);
                } catch (Exception ignored) {
                    plugin.getLogger().warning("Pominieto uszkodzona Szafe: " + k);
                }
            }
        }

        for (String k : yaml.getStringList("expired-holograms")) {
            Location location = parse(k);
            if (location == null || location.getWorld() == null) continue;
            expiredMarkers.add(k);
            spawnExpiredHologram(k);
        }
    }
}
