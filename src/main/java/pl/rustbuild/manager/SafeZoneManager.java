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

    private final Map<UUID, BossBar> bars = new HashMap<UUID, BossBar>();
    private final Set<UUID> insidePlayers = new HashSet<UUID>();
    private final Set<UUID> playersWithVisualBorder = new HashSet<UUID>();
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
        this.borderPassDistance = Math.max(1.5D,
                plugin.getConfig().getDouble("safe-zone.visual-border.pass-distance", 2.75D));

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
     * Nie zmienia globalnego bordera swiata.
     *
     * Border jest pokazywany tylko wewnatrz Safe Zone i chowany tuz przed
     * sama krawedzia, dzieki czemu vanilla klient nie blokuje wyjscia.
     */
    private void syncVisualBorder(Player player) {
        if (!visualBorderEnabled || visualBorder == null || player == null || !player.isOnline()) {
            removeVisualBorder(player);
            return;
        }

        if (!player.getWorld().getName().equalsIgnoreCase(worldName)) {
            removeVisualBorder(player);
            return;
        }

        Location location = player.getLocation();
        if (!isInside(location)) {
            removeVisualBorder(player);
            return;
        }

        double edgeDistance = distanceToSafeZoneEdge(location);
        if (edgeDistance <= borderPassDistance) {
            removeVisualBorder(player);
            return;
        }

        if (playersWithVisualBorder.add(player.getUniqueId())) {
            player.setWorldBorder(visualBorder);
        }
    }

    private double distanceToSafeZoneEdge(Location location) {
        double localX = Math.abs(location.getX() - centerX);
        double localZ = Math.abs(location.getZ() - centerZ);
        return Math.max(0.0D, radius - Math.max(localX, localZ));
    }

    private void removeVisualBorder(Player player) {
        if (player == null) return;
        if (playersWithVisualBorder.remove(player.getUniqueId())) {
            player.setWorldBorder(null);
        }
    }

    /**
     * PlayerMoveEvent dziala szybciej niz HUD task. Gdy gracz dochodzi do
     * samej sciany, zdejmujemy virtual border zanim klient zdazy go zatrzymac.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        if (!visualBorderEnabled || visualBorder == null || event.getTo() == null) return;

        Player player = event.getPlayer();
        if (!player.getWorld().getName().equalsIgnoreCase(worldName)) {
            removeVisualBorder(player);
            return;
        }

        Location to = event.getTo();

        if (!isInside(to)) {
            removeVisualBorder(player);
            return;
        }

        if (distanceToSafeZoneEdge(to) <= borderPassDistance) {
            removeVisualBorder(player);
        } else if (!playersWithVisualBorder.contains(player.getUniqueId())) {
            player.setWorldBorder(visualBorder);
            playersWithVisualBorder.add(player.getUniqueId());
        }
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
        visualBorder = null;
    }
}
