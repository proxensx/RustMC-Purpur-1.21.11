package pl.rustbuild.manager;

import pl.rustbuild.RustBuildPlugin;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.block.Block;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Tameable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.projectiles.ProjectileSource;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Ochrona rustowego Safe Zone z generatora (Outpost przy 0/0).
 *
 * Zasady:
 * - Survival/Adventure nie moze stawiac ani niszczyc blokow w strefie.
 * - Creative moze edytowac zwykle bloki, ale system budowania RustMC jest
 *   blokowany osobno w Placerze dla kazdego trybu gry.
 * - PvP jest wylaczone, jezeli atakujacy lub ofiara znajduje sie w Safe Zone.
 * - Gracz wewnatrz strefy widzi zielony bossbar.
 */
public final class SafeZoneManager implements Listener {
    private final RustBuildPlugin plugin;
    private final String worldName;
    private final int centerX;
    private final int centerZ;
    private final int radius;
    private final long radiusSquared;
    private final int noBuildRadius;
    private final long noBuildRadiusSquared;
    private final boolean bossBarEnabled;
    private final boolean visualBorderEnabled;
    private final double borderPassDistance;
    private final double borderOutsideViewDistance;
    private final long borderContactHoldMillis;
    private final long borderPassWindowMillis;

    private final Map<UUID, BossBar> bars = new HashMap<UUID, BossBar>();
    private final Set<UUID> insidePlayers = new HashSet<UUID>();
    private final Set<UUID> playersWithVisualBorder = new HashSet<UUID>();
    private final Map<UUID, WorldBorder> outsideVisualBorders = new HashMap<UUID, WorldBorder>();
    private final Map<UUID, String> outsideBorderSides = new HashMap<UUID, String>();
    private final Map<UUID, String> appliedBorderKeys = new HashMap<UUID, String>();
    private final Map<UUID, Long> borderContactSince = new HashMap<UUID, Long>();
    private final Map<UUID, Long> borderPassUntil = new HashMap<UUID, Long>();
    private final Map<UUID, Long> combatEntryMessageAt = new HashMap<UUID, Long>();
    private WorldBorder visualBorder;
    private BukkitTask hudTask;

    public SafeZoneManager(RustBuildPlugin plugin) {
        this.plugin = plugin;
        this.worldName = plugin.getConfig().getString("safe-zone.world", "world");
        this.centerX = plugin.getConfig().getInt("safe-zone.center-x", 0);
        this.centerZ = plugin.getConfig().getInt("safe-zone.center-z", 0);
        this.radius = Math.max(76, plugin.getConfig().getInt("safe-zone.radius", 76));
        this.radiusSquared = (long) radius * (long) radius;
        this.noBuildRadius = Math.max(radius, plugin.getConfig().getInt("safe-zone.no-build-radius", 132));
        this.noBuildRadiusSquared = (long) noBuildRadius * (long) noBuildRadius;
        this.bossBarEnabled = plugin.getConfig().getBoolean("safe-zone.bossbar", true);
        this.visualBorderEnabled = plugin.getConfig().getBoolean("safe-zone.visual-border.enabled", true);
        this.borderPassDistance = Math.max(0.01D,
                plugin.getConfig().getDouble("safe-zone.visual-border.pass-distance", 0.05D));
        this.borderOutsideViewDistance = Math.max(8.0D,
                plugin.getConfig().getDouble("safe-zone.visual-border.outside-view-distance", 48.0D));
        this.borderContactHoldMillis = Math.max(0L,
                plugin.getConfig().getLong("safe-zone.visual-border.contact-hold-ms", 140L));
        this.borderPassWindowMillis = Math.max(150L,
                plugin.getConfig().getLong("safe-zone.visual-border.pass-window-ms", 450L));

        if (visualBorderEnabled) {
            visualBorder = Bukkit.createWorldBorder();
            visualBorder.setCenter(centerX, centerZ);
            visualBorder.setSize(radius * 2.0D);
            visualBorder.setWarningDistance(0);
            visualBorder.setWarningTime(0);
            visualBorder.setDamageAmount(0.0D);
            visualBorder.setDamageBuffer(1000000.0D);
        }
    }

    public int radius() {
        return radius;
    }

    public int noBuildRadius() {
        return noBuildRadius;
    }

    public boolean isInside(Location location) {
        if (location == null || location.getWorld() == null) return false;
        if (!location.getWorld().getName().equalsIgnoreCase(worldName)) return false;
        double dx = Math.abs(location.getX() - centerX);
        double dz = Math.abs(location.getZ() - centerZ);
        return dx <= radius && dz <= radius;
    }

    public boolean isInside(Block block) {
        if (block == null) return false;
        return isInside(block.getWorld(), block.getX(), block.getZ());
    }

    public boolean isInside(World world, int x, int z) {
        if (world == null || !world.getName().equalsIgnoreCase(worldName)) return false;
        double dx = Math.abs((x + 0.5D) - centerX);
        double dz = Math.abs((z + 0.5D) - centerZ);
        return dx <= radius && dz <= radius;
    }

    /**
     * Szersza strefa techniczna dookoła Outpostu. Zwykle bloki poza
     * właściwym Safe Zone można edytować, ale Rustowe konstrukcje i TC
     * nie mogą podchodzić pod sam mur / wejścia Outpostu.
     */
    public boolean isInsideBuildBuffer(Location location) {
        if (location == null || location.getWorld() == null) return false;
        if (!location.getWorld().getName().equalsIgnoreCase(worldName)) return false;
        double dx = Math.abs(location.getX() - centerX);
        double dz = Math.abs(location.getZ() - centerZ);
        return dx <= noBuildRadius && dz <= noBuildRadius;
    }

    public boolean isInsideBuildBuffer(World world, int x, int z) {
        if (world == null || !world.getName().equalsIgnoreCase(worldName)) return false;
        double dx = Math.abs((x + 0.5D) - centerX);
        double dz = Math.abs((z + 0.5D) - centerZ);
        return dx <= noBuildRadius && dz <= noBuildRadius;
    }

    public void startHud() {
        if (hudTask != null) return;
        // Task odpowiada tez za jednorazowy title przy przekroczeniu granicy,
        // dlatego dziala nawet gdy bossbar jest wylaczony w configu.
        hudTask = Bukkit.getScheduler().runTaskTimer(plugin, this::updateHud, 10L, 10L);
    }

    private void updateHud() {
        Iterator<Map.Entry<UUID, BossBar>> it = bars.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, BossBar> entry = it.next();
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player == null || !player.isOnline()) {
                entry.getValue().removeAll();
                it.remove();
            }
        }

        for (Player player : Bukkit.getOnlinePlayers()) {
            UUID uuid = player.getUniqueId();

            syncVisualBorder(player);

            if (!isInside(player.getLocation())) {
                if (insidePlayers.remove(uuid)) {
                    player.sendTitle(
                            ChatColor.RED + "" + ChatColor.BOLD + "OPUSCILES TEREN SAFEZONE",
                            ChatColor.GREEN + "" + ChatColor.BOLD + "PVP ON",
                            8,
                            42,
                            10
                    );
                }
                hide(player);
                continue;
            }

            if (insidePlayers.add(uuid)) {
                player.sendTitle(
                        ChatColor.GREEN + "" + ChatColor.BOLD + "WKROCZYLES NA TEREN SAFEZONE",
                        ChatColor.RED + "" + ChatColor.BOLD + "PVP OFF",
                        8,
                        42,
                        10
                );

                player.sendMessage(
                        ChatColor.YELLOW + "Safe Zone: "
                                + ChatColor.GRAY
                                + "Po wylogowaniu na Safe Zone po "
                                + ChatColor.WHITE + "15 minutach"
                                + ChatColor.GRAY + " duszek umiera."
                );
            }

            if (!bossBarEnabled) {
                hide(player);
                continue;
            }

            BossBar bar = bars.get(uuid);
            String title = ChatColor.GREEN + "Jestes w Safe Zone" + ChatColor.DARK_GRAY + " | " + ChatColor.RED + "PVP OFF";
            if (bar == null) {
                bar = Bukkit.createBossBar(title, BarColor.GREEN, BarStyle.SOLID);
                bar.addPlayer(player);
                bars.put(uuid, bar);
            }
            bar.setTitle(title);
            bar.setColor(BarColor.GREEN);
            bar.setStyle(BarStyle.SOLID);
            bar.setProgress(1.0D);
            bar.setVisible(true);
        }
    }

    /**
     * Prawdziwy vanilla WorldBorder wysylany tylko temu graczowi.
     *
     * Wewnatrz Safe Zone gracz dostaje normalny border strefy.
     * Na zewnatrz, gdy jest blisko, dostaje ogromny "proxy border" przesuniety
     * tak, aby tylko jego najblizsza sciana pokrywala sie z krawedzia Safe Zone.
     * Gracz nadal znajduje sie WEWNATRZ proxy bordera, wiec klient nie naklada
     * czerwonego ekranu za przebywanie poza worldborderem.
     */
    private void syncVisualBorder(Player player) {
        if (!visualBorderEnabled || visualBorder == null || player == null || !player.isOnline()) {
            removeVisualBorder(player);
            return;
        }

        if (!player.getWorld().getName().equalsIgnoreCase(worldName)) {
            clearBorderTransitionState(player);
            removeVisualBorder(player);
            return;
        }

        UUID uuid = player.getUniqueId();
        long now = System.currentTimeMillis();

        Long passUntil = borderPassUntil.get(uuid);
        if (passUntil != null) {
            if (now < passUntil.longValue()) {
                // Krotkie "okno przejscia": border jest zdjety tylko po realnym
                // zetknieciu, zeby gracz mogl przekroczyc sciane.
                removeVisualBorder(player);
                return;
            }
            borderPassUntil.remove(uuid);
        }

        Location location = player.getLocation();

        if (isInside(location)) {
            outsideVisualBorders.remove(uuid);
            outsideBorderSides.remove(uuid);

            double edgeDistance = distanceHitboxToSafeZoneEdge(player);
            if (edgeDistance <= borderPassDistance) {
                if (contactHeldLongEnough(uuid, now)) {
                    openBorderPass(player, now);
                    return;
                }
                // Pierwszy kontakt: border ZOSTAJE. Gracz moze sie o niego
                // faktycznie oprzec/odbic zanim otworzymy przejscie.
                applyBorder(player, visualBorder, "INSIDE");
                return;
            }

            borderContactSince.remove(uuid);
            applyBorder(player, visualBorder, "INSIDE");
            return;
        }

        double outsideDistance = distanceHitboxOutsideSafeZone(player);
        if (outsideDistance > borderOutsideViewDistance) {
            borderContactSince.remove(uuid);
            removeVisualBorder(player);
            return;
        }

        String outsideSide = outsideBorderSide(location);
        WorldBorder proxy = getOrCreateOutsideProxyBorder(player, location, outsideSide);
        if (proxy == null || outsideSide == null) {
            borderContactSince.remove(uuid);
            removeVisualBorder(player);
            return;
        }

        if (outsideDistance <= borderPassDistance) {
            if (contactHeldLongEnough(uuid, now)) {
                openBorderPass(player, now);
                return;
            }
            // Analogicznie od zewnatrz: najpierw widoczny/fizyczny kontakt,
            // dopiero po chwili otwieramy przejscie do Safe Zone.
            applyBorder(player, proxy, "OUT:" + outsideSide);
            return;
        }

        borderContactSince.remove(uuid);
        applyBorder(player, proxy, "OUT:" + outsideSide);
    }

    private boolean contactHeldLongEnough(UUID uuid, long now) {
        Long since = borderContactSince.get(uuid);
        if (since == null) {
            borderContactSince.put(uuid, now);
            return borderContactHoldMillis <= 0L;
        }
        return now - since.longValue() >= borderContactHoldMillis;
    }

    private void openBorderPass(Player player, long now) {
        UUID uuid = player.getUniqueId();
        borderContactSince.remove(uuid);
        borderPassUntil.put(uuid, now + borderPassWindowMillis);
        removeVisualBorder(player);
    }

    private void clearBorderTransitionState(Player player) {
        if (player == null) return;
        UUID uuid = player.getUniqueId();
        borderContactSince.remove(uuid);
        borderPassUntil.remove(uuid);
    }

    private void applyBorder(Player player, WorldBorder border, String key) {
        if (player == null || border == null || key == null) return;

        UUID uuid = player.getUniqueId();
        String current = appliedBorderKeys.get(uuid);

        // Nie wysylamy tego samego border packetu przy kazdym PlayerMoveEvent.
        // To bylo glownym zrodlem migania/telepania sie sciany.
        if (key.equals(current) && playersWithVisualBorder.contains(uuid)) {
            return;
        }

        player.setWorldBorder(border);
        playersWithVisualBorder.add(uuid);
        appliedBorderKeys.put(uuid, key);
    }

    /**
     * Odleglosc liczymy od KRAWEDZI hitboxa gracza, nie od jego srodka.
     * Vanilla worldborder koliduje wlasnie z bounding boxem (~0.6 bloku
     * szerokosci), dlatego przy liczeniu od Location warunek 0.05 nigdy
     * nie byl osiagany - klient zatrzymywal gracza ok. 0.3 bloku wczesniej.
     */
    private double distanceHitboxToSafeZoneEdge(Player player) {
        org.bukkit.util.BoundingBox box = player.getBoundingBox();

        double minX = centerX - radius;
        double maxX = centerX + radius;
        double minZ = centerZ - radius;
        double maxZ = centerZ + radius;

        double west = box.getMinX() - minX;
        double east = maxX - box.getMaxX();
        double north = box.getMinZ() - minZ;
        double south = maxZ - box.getMaxZ();

        return Math.max(0.0D, Math.min(Math.min(west, east), Math.min(north, south)));
    }

    /**
     * Analogiczny pomiar po zewnetrznej stronie Safe Zone - od najblizszej
     * krawedzi hitboxa do sciany, a nie od srodka gracza.
     */
    private double distanceHitboxOutsideSafeZone(Player player) {
        org.bukkit.util.BoundingBox box = player.getBoundingBox();

        double minX = centerX - radius;
        double maxX = centerX + radius;
        double minZ = centerZ - radius;
        double maxZ = centerZ + radius;

        double gapX = 0.0D;
        double gapZ = 0.0D;

        if (box.getMinX() > maxX) {
            gapX = box.getMinX() - maxX;
        } else if (box.getMaxX() < minX) {
            gapX = minX - box.getMaxX();
        }

        if (box.getMinZ() > maxZ) {
            gapZ = box.getMinZ() - maxZ;
        } else if (box.getMaxZ() < minZ) {
            gapZ = minZ - box.getMaxZ();
        }

        if (gapX > 0.0D && gapZ > 0.0D) {
            return Math.sqrt(gapX * gapX + gapZ * gapZ);
        }
        return Math.max(gapX, gapZ);
    }

    private String outsideBorderSide(Location location) {
        if (location == null) return null;

        double dx = location.getX() - centerX;
        double dz = location.getZ() - centerZ;
        double overflowX = Math.max(0.0D, Math.abs(dx) - radius);
        double overflowZ = Math.max(0.0D, Math.abs(dz) - radius);

        if (overflowX <= 0.0D && overflowZ <= 0.0D) return null;

        if (overflowX >= overflowZ) {
            return dx >= 0.0D ? "EAST" : "WEST";
        }
        return dz >= 0.0D ? "SOUTH" : "NORTH";
    }

    private WorldBorder getOrCreateOutsideProxyBorder(Player player, Location location, String side) {
        if (player == null || location == null || side == null) return null;

        UUID uuid = player.getUniqueId();
        WorldBorder existing = outsideVisualBorders.get(uuid);
        String existingSide = outsideBorderSides.get(uuid);

        if (existing != null && side.equals(existingSide)) {
            return existing;
        }

        WorldBorder created = createOutsideProxyBorder(location);
        if (created == null) return null;

        outsideVisualBorders.put(uuid, created);
        outsideBorderSides.put(uuid, side);
        return created;
    }

    /**
     * Tworzy bardzo duzy border, ktorego JEDNA bliska sciana lezy dokladnie
     * na krawedzi Safe Zone, ale caly gracz pozostaje po jego "dozwolonej"
     * stronie. Pozostale 3 sciany sa tysiace blokow dalej i ich nie widac.
     */
    private WorldBorder createOutsideProxyBorder(Location location) {
        final double proxySize = 20000.0D;
        final double half = proxySize / 2.0D;

        double dx = location.getX() - centerX;
        double dz = location.getZ() - centerZ;
        double overflowX = Math.max(0.0D, Math.abs(dx) - radius);
        double overflowZ = Math.max(0.0D, Math.abs(dz) - radius);

        if (overflowX <= 0.0D && overflowZ <= 0.0D) return null;

        WorldBorder border = Bukkit.createWorldBorder();

        // W rogu wybieramy blizsza/dominujaca krawedz Safe Zone.
        if (overflowX >= overflowZ) {
            double boundaryX = centerX + (dx >= 0.0D ? radius : -radius);
            double proxyCenterX = dx >= 0.0D
                    ? boundaryX + half   // zachodnia sciana proxy = wschodnia sciana Safe Zone
                    : boundaryX - half;  // wschodnia sciana proxy = zachodnia sciana Safe Zone

            border.setCenter(proxyCenterX, centerZ);
        } else {
            double boundaryZ = centerZ + (dz >= 0.0D ? radius : -radius);
            double proxyCenterZ = dz >= 0.0D
                    ? boundaryZ + half
                    : boundaryZ - half;

            border.setCenter(centerX, proxyCenterZ);
        }

        border.setSize(proxySize);
        border.setWarningDistance(0);
        border.setWarningTime(0);
        border.setDamageAmount(0.0D);
        border.setDamageBuffer(1000000.0D);
        return border;
    }

    private void removeVisualBorder(Player player) {
        if (player == null) return;
        UUID uuid = player.getUniqueId();
        outsideVisualBorders.remove(uuid);
        outsideBorderSides.remove(uuid);
        appliedBorderKeys.remove(uuid);
        if (playersWithVisualBorder.remove(uuid)) {
            player.setWorldBorder(null);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void blockCombatEntry(PlayerMoveEvent event) {
        if (event.getTo() == null) return;

        Player player = event.getPlayer();
        if (plugin.combat() == null || !plugin.combat().isTagged(player)) return;

        Location from = event.getFrom();
        Location to = event.getTo();

        // Interesuje nas tylko realne przekroczenie granicy z zewnatrz do srodka.
        if (isInside(from) || !isInside(to)) return;

        event.setTo(from);

        // Zamykamy ewentualne chwilowe okno przejscia worldbordera.
        clearBorderTransitionState(player);

        org.bukkit.util.Vector push =
                from.toVector().subtract(
                        new org.bukkit.util.Vector(centerX, from.getY(), centerZ)
                );
        push.setY(0.0D);

        if (push.lengthSquared() < 0.0001D) {
            push = player.getLocation().getDirection().multiply(-1.0D);
            push.setY(0.0D);
        }

        if (push.lengthSquared() > 0.0001D) {
            push.normalize().multiply(0.65D);
            push.setY(0.12D);
            player.setVelocity(push);
        }

        long now = System.currentTimeMillis();
        Long next = combatEntryMessageAt.get(player.getUniqueId());
        if (next == null || next.longValue() <= now) {
            combatEntryMessageAt.put(player.getUniqueId(), now + 1200L);

            long remaining = plugin.combat().remainingMillis(player);
            int seconds = Math.max(
                    1,
                    (int) Math.ceil(remaining / 1000.0D)
            );

            player.sendMessage(
                    ChatColor.RED + "Nie mozesz wejsc do Safe Zone podczas walki. "
                            + ChatColor.GRAY + "Pozostalo: "
                            + ChatColor.WHITE + seconds + " s"
            );
        }

        Bukkit.getScheduler().runTask(
                plugin,
                () -> {
                    if (player.isOnline()) syncVisualBorder(player);
                }
        );
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void blockCombatTeleport(PlayerTeleportEvent event) {
        if (event.getTo() == null) return;

        Player player = event.getPlayer();
        if (plugin.combat() == null || !plugin.combat().isTagged(player)) return;
        if (isInside(event.getFrom()) || !isInside(event.getTo())) return;

        event.setCancelled(true);
        clearBorderTransitionState(player);

        long remaining = plugin.combat().remainingMillis(player);
        int seconds = Math.max(
                1,
                (int) Math.ceil(remaining / 1000.0D)
        );

        player.sendMessage(
                ChatColor.RED + "Nie mozesz teleportowac sie do Safe Zone podczas walki. "
                        + ChatColor.GRAY + "Pozostalo: "
                        + ChatColor.WHITE + seconds + " s"
        );
    }

    /**
     * PlayerMoveEvent przelicza border od razu przy ruchu. Domyslne 0.05
     * jest liczone od KRAWEDZI hitboxa, wiec border znika praktycznie dopiero
     * przy fizycznym kontakcie gracza ze sciana.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        if (!visualBorderEnabled || visualBorder == null || event.getTo() == null) return;
        syncVisualBorder(event.getPlayer());
    }

    @EventHandler
    public void onChangedWorld(PlayerChangedWorldEvent event) {
        removeVisualBorder(event.getPlayer());
        Bukkit.getScheduler().runTask(plugin, () -> syncVisualBorder(event.getPlayer()));
    }

    private void hide(Player player) {
        BossBar bar = bars.remove(player.getUniqueId());
        if (bar != null) bar.removeAll();
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        insidePlayers.remove(event.getPlayer().getUniqueId());
        combatEntryMessageAt.remove(event.getPlayer().getUniqueId());
        clearBorderTransitionState(event.getPlayer());
        removeVisualBorder(event.getPlayer());
        hide(event.getPlayer());
    }

    // =========================================================
    // BLOKI
    // =========================================================

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onBreak(BlockBreakEvent event) {
        if (!isInside(event.getBlock())) return;
        if (event.getPlayer().getGameMode() == GameMode.CREATIVE) return;
        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onPlace(BlockPlaceEvent event) {
        // TC ma ten sam większy bufor co Rustowe konstrukcje. Dzięki temu
        // nie da się postawić szafy tuż za murem Safe Zone i zacząć bazy
        // praktycznie w Outpoście. Obowiązuje także creative/admina.
        if (ToolCupboardManager.isItem(event.getItemInHand())
                && isInsideBuildBuffer(event.getBlockPlaced().getLocation())) {
            event.setCancelled(true);
            return;
        }

        if (!isInside(event.getBlockPlaced())) return;
        if (event.getPlayer().getGameMode() == GameMode.CREATIVE) return;
        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getClickedBlock() == null) return;
        if (!isInside(event.getClickedBlock())) return;

        Block block = event.getClickedBlock();
        Material type = block.getType();

        // Kontenery (chest/barrel/furnace/hopper itd.) oraz wszystkie glowne
        // stanowiska pracy sa w Safe Zone tylko dekoracja. Handel odbywa sie
        // przez dedykowanych NPC, a nie przez vanilla bloki.
        boolean inventoryBlock = block.getState() instanceof org.bukkit.inventory.InventoryHolder;
        boolean workstation = switch (type) {
            case CRAFTING_TABLE,
                 ANVIL, CHIPPED_ANVIL, DAMAGED_ANVIL,
                 ENCHANTING_TABLE,
                 SMITHING_TABLE,
                 STONECUTTER,
                 GRINDSTONE,
                 LOOM,
                 CARTOGRAPHY_TABLE,
                 FLETCHING_TABLE,
                 BELL,
                 LECTERN,
                 BEACON,
                 BREWING_STAND,
                 COMPOSTER -> true;
            default -> false;
        };

        if (!inventoryBlock && !workstation) return;

        event.setCancelled(true);
        event.getPlayer().sendMessage(
                ChatColor.RED + "Nie mozesz korzystac z tego bloku na terenie Safe Zone."
        );
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        if (!isInside(event.getBlockClicked().getRelative(event.getBlockFace()))) return;
        if (event.getPlayer().getGameMode() == GameMode.CREATIVE) return;
        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onBucketFill(PlayerBucketFillEvent event) {
        if (!isInside(event.getBlockClicked())) return;
        if (event.getPlayer().getGameMode() == GameMode.CREATIVE) return;
        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onEntityExplode(EntityExplodeEvent event) {
        event.blockList().removeIf(this::isInside);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onBlockExplode(BlockExplodeEvent event) {
        event.blockList().removeIf(this::isInside);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onBurn(BlockBurnEvent event) {
        if (isInside(event.getBlock())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onIgnite(BlockIgniteEvent event) {
        if (isInside(event.getBlock())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onFlow(BlockFromToEvent event) {
        if (isInside(event.getToBlock())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onEntityChangeBlock(EntityChangeBlockEvent event) {
        if (isInside(event.getBlock())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        if (isInside(event.getBlock())) {
            event.setCancelled(true);
            return;
        }
        for (Block block : event.getBlocks()) {
            if (isInside(block) || isInside(block.getRelative(event.getDirection()))) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        if (isInside(event.getBlock())) {
            event.setCancelled(true);
            return;
        }
        for (Block block : event.getBlocks()) {
            if (isInside(block) || isInside(block.getRelative(event.getDirection()))) {
                event.setCancelled(true);
                return;
            }
        }
    }

    // =========================================================
    // PVP
    // =========================================================

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onPvp(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) return;

        Player attacker = attackingPlayer(event.getDamager());
        if (attacker == null) return;

        if (isInside(victim.getLocation()) || isInside(attacker.getLocation())) {
            event.setCancelled(true);
        }
    }

    private Player attackingPlayer(Entity damager) {
        if (damager instanceof Player player) return player;

        if (damager instanceof Projectile projectile) {
            ProjectileSource source = projectile.getShooter();
            if (source instanceof Player player) return player;
        }

        if (damager instanceof Tameable tameable && tameable.getOwner() instanceof Player player) {
            return player;
        }

        return null;
    }

    public void close() {
        if (hudTask != null) {
            hudTask.cancel();
            hudTask = null;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            removeVisualBorder(player);
        }
        for (BossBar bar : bars.values()) bar.removeAll();
        bars.clear();
        insidePlayers.clear();
        playersWithVisualBorder.clear();
        outsideVisualBorders.clear();
        outsideBorderSides.clear();
        appliedBorderKeys.clear();
        borderContactSince.clear();
        borderPassUntil.clear();
        combatEntryMessageAt.clear();
        visualBorder = null;
    }
}
