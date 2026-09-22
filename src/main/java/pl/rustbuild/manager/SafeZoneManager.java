package pl.rustbuild.manager;

import pl.rustbuild.RustBuildPlugin;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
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
import org.bukkit.event.player.PlayerInteractEvent;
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
    private final double visualBorderViewDistance;
    private final double visualBorderHeight;

    private final Map<UUID, BossBar> bars = new HashMap<UUID, BossBar>();
    private final Set<UUID> insidePlayers = new HashSet<UUID>();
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
        this.visualBorderViewDistance = Math.max(8.0D,
                plugin.getConfig().getDouble("safe-zone.visual-border.view-distance", 32.0D));
        this.visualBorderHeight = Math.max(4.0D,
                plugin.getConfig().getDouble("safe-zone.visual-border.height", 12.0D));
    }

    public int radius() {
        return radius;
    }

    public int noBuildRadius() {
        return noBuildRadius;
    }

    public boolean isInside(Location location) {
        if (location == null || location.getWorld() == null) return false;
        return isInside(location.getWorld(), location.getBlockX(), location.getBlockZ());
    }

    public boolean isInside(Block block) {
        return block != null && isInside(block.getWorld(), block.getX(), block.getZ());
    }

    public boolean isInside(World world, int x, int z) {
        if (world == null || !world.getName().equalsIgnoreCase(worldName)) return false;
        long dx = (long) x - centerX;
        long dz = (long) z - centerZ;
        return dx * dx + dz * dz <= radiusSquared;
    }

    /**
     * Szersza strefa techniczna dookoła Outpostu. Zwykle bloki poza
     * właściwym Safe Zone można edytować, ale Rustowe konstrukcje i TC
     * nie mogą podchodzić pod sam mur / wejścia Outpostu.
     */
    public boolean isInsideBuildBuffer(Location location) {
        if (location == null || location.getWorld() == null) return false;
        return isInsideBuildBuffer(location.getWorld(), location.getBlockX(), location.getBlockZ());
    }

    public boolean isInsideBuildBuffer(World world, int x, int z) {
        if (world == null || !world.getName().equalsIgnoreCase(worldName)) return false;
        long dx = (long) x - centerX;
        long dz = (long) z - centerZ;
        return dx * dx + dz * dz <= noBuildRadiusSquared;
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

            renderVisualBorder(player);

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
     * Wizualna, przepuszczalna granica Safe Zone.
     *
     * Nie korzystamy z vanilla WorldBorder, bo ten blokowalby fizycznie wyjscie.
     * Zamiast tego renderujemy graczowi tylko pobliski fragment pionowej sciany
     * z czasteczek dokladnie na promieniu Safe Zone.
     */
    private void renderVisualBorder(Player player) {
        if (!visualBorderEnabled || player == null || !player.isOnline()) return;
        World world = player.getWorld();
        if (!world.getName().equalsIgnoreCase(worldName)) return;

        Location loc = player.getLocation();
        double dx = loc.getX() - centerX;
        double dz = loc.getZ() - centerZ;
        double distance = Math.sqrt(dx * dx + dz * dz);

        if (Math.abs(distance - radius) > visualBorderViewDistance) return;

        double playerAngle = Math.atan2(dz, dx);
        double angularHalfWidth = Math.toRadians(48.0D);
        double angularStep = Math.toRadians(4.0D);

        double baseY = Math.max(
                world.getMinHeight() + 1.0D,
                loc.getY() - 4.0D
        );
        double topY = Math.min(
                world.getMaxHeight() - 1.0D,
                baseY + visualBorderHeight
        );

        Particle.DustOptions dust = new Particle.DustOptions(
                Color.fromRGB(70, 220, 255),
                1.05F
        );

        for (double angle = playerAngle - angularHalfWidth;
             angle <= playerAngle + angularHalfWidth;
             angle += angularStep) {

            double x = centerX + Math.cos(angle) * radius;
            double z = centerZ + Math.sin(angle) * radius;

            for (double y = baseY; y <= topY; y += 1.35D) {
                player.spawnParticle(
                        Particle.DUST,
                        x,
                        y,
                        z,
                        1,
                        0.0D,
                        0.0D,
                        0.0D,
                        0.0D,
                        dust
                );
            }
        }
    }

    private void hide(Player player) {
        BossBar bar = bars.remove(player.getUniqueId());
        if (bar != null) bar.removeAll();
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        insidePlayers.remove(event.getPlayer().getUniqueId());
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
        for (BossBar bar : bars.values()) bar.removeAll();
        bars.clear();
        insidePlayers.clear();
    }
}
