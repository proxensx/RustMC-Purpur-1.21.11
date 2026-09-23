package pl.rustbuild.manager;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Display;
import org.bukkit.NamespacedKey;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import pl.rustbuild.util.Text;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import pl.rustbuild.RustBuildPlugin;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * Four fixed loot barrels across the ONE generated petrol station.
 * The generator places the empty barrel blocks; RustMC owns the first-open
 * loot roll, separate 2h cooldowns, broadcast and persistent state.
 */
public final class GasStationManager implements Listener {
    public static final int CHEST_TOTAL = 4;
    // These four offsets MUST match RustWorldGen v2.7.0.
    private static final int[][] CHEST_OFFSETS = {
            {-19, -11}, {-7, -2}, {-21, -4}, {2, 6}
    };
    private static final int AREA_X = 44;
    private static final int AREA_Z = 36;

    private final RustBuildPlugin plugin;
    private final Random random = new Random();
    private final NamespacedKey barrelDisplayKey;
    private final Map<Integer, TextDisplay> barrelDisplays = new HashMap<>();
    private BukkitTask barrelDisplayTask;
    private final Map<Integer, Long> nextRefill = new HashMap<>();
    private UUID loadedWorld;
    private Location cachedTarget;
    private int cachedFloorY;

    public GasStationManager(RustBuildPlugin plugin) {
        this.plugin = plugin;
        this.barrelDisplayKey = new NamespacedKey(plugin, "station_barrel_display");
        load();
        startBarrelHolograms();
    }

    private World stationWorld() {
        return Bukkit.getWorld(plugin.getConfig().getString(
                "gas-station.world",
                plugin.getConfig().getString("safe-zone.world", "world")
        ));
    }

    public boolean isEnabled() {
        return stationWorld() != null
                && Bukkit.getPluginManager().isPluginEnabled("RustWorldGen");
    }

    public Location stationTarget() {
        if (!isEnabled()) return null;
        World world = stationWorld();
        if (world == null) return null;
        if (cachedTarget != null && cachedTarget.getWorld() == world) {
            return cachedTarget.clone();
        }

        GasStationLocator.Site site = GasStationLocator.locate(world.getSeed());
        int floor;
        try {
            // Centre of the generated forecourt has no roof or props.
            floor = world.getHighestBlockYAt(site.x(), site.z());
        } catch (RuntimeException ex) {
            floor = world.getSpawnLocation().getBlockY();
        }
        cachedFloorY = floor;
        cachedTarget = new Location(
                world,
                site.x() + 0.5D,
                floor + 10.0D,
                site.z() + 0.5D
        );
        return cachedTarget.clone();
    }

    private void startBarrelHolograms() {
        // A crash or reload may have left PDC-tagged displays in loaded chunks.
        for (World world : Bukkit.getWorlds()) {
            for (TextDisplay display : world.getEntitiesByClass(TextDisplay.class)) {
                if (display.getPersistentDataContainer().has(barrelDisplayKey,
                        PersistentDataType.INTEGER)) display.remove();
            }
        }
        barrelDisplayTask = Bukkit.getScheduler().runTaskTimer(
                plugin, this::refreshBarrelHolograms, 50L, 20L);
    }

    private void refreshBarrelHolograms() {
        if (!plugin.getConfig().getBoolean("gas-station.barrel-holograms", true)
                || !isEnabled()) {
            for (TextDisplay display : barrelDisplays.values()) {
                if (display != null && display.isValid()) display.remove();
            }
            barrelDisplays.clear();
            return;
        }
        World world = stationWorld();
        if (world == null) return;
        GasStationLocator.Site site = GasStationLocator.locate(world.getSeed());
        Location target = stationTarget();
        if (target == null) return;

        long now = System.currentTimeMillis();
        for (int i = 0; i < CHEST_OFFSETS.length; i++) {
            int bx = site.x() + CHEST_OFFSETS[i][0];
            int bz = site.z() + CHEST_OFFSETS[i][1];
            if (!world.isChunkLoaded(bx >> 4, bz >> 4)
                    || world.getBlockAt(bx, cachedFloorY + 1, bz).getType() != Material.BARREL) {
                TextDisplay old = barrelDisplays.remove(i);
                if (old != null && old.isValid()) old.remove();
                continue;
            }
            TextDisplay display = barrelDisplays.get(i);
            if (display == null || !display.isValid()) {
                final int slot = i;
                Location where = new Location(world, bx + 0.5D,
                        cachedFloorY + 2.25D, bz + 0.5D);
                display = world.spawn(where, TextDisplay.class, entity -> {
                    entity.getPersistentDataContainer().set(barrelDisplayKey,
                            PersistentDataType.INTEGER, slot);
                    entity.setPersistent(false);
                    entity.setInvulnerable(true);
                    entity.setBillboard(Display.Billboard.CENTER);
                    entity.setSeeThrough(true);
                    entity.setShadowed(true);
                    entity.setDefaultBackground(false);
                    entity.setBrightness(new Display.Brightness(15, 15));
                    entity.setViewRange(0.65F);
                });
                barrelDisplays.put(i, display);
            }

            long left = Math.max(0L, nextRefill.getOrDefault(i, 0L) - now);
            String detail;
            if (left <= 0L) {
                detail = "<green><bold>DOSTEPNE</bold></green>";
            } else {
                long seconds = (left + 999L) / 1000L;
                detail = "<yellow>" + (seconds / 3600L) + "h "
                        + String.format(java.util.Locale.US, "%02d:%02d",
                        (seconds % 3600L) / 60L, seconds % 60L) + "</yellow>";
            }
            display.text(Text.nonItalicMini(
                    "<gold><bold>BECZKA</bold></gold>\\n" + detail));
        }
    }

    public void close() {
        if (barrelDisplayTask != null) barrelDisplayTask.cancel();
        barrelDisplayTask = null;
        for (TextDisplay display : barrelDisplays.values()) {
            if (display != null && display.isValid()) display.remove();
        }
        barrelDisplays.clear();
        save();
    }

    public int availableChests() {
        long now = System.currentTimeMillis();
        int count = 0;
        for (int i = 0; i < CHEST_TOTAL; i++) {
            if (nextRefill.getOrDefault(i, 0L) <= now) count++;
        }
        return count;
    }

    private int chestIndex(Location loc) {
        if (loc == null || !isEnabled()) return -1;
        World world = stationWorld();
        if (world == null || loc.getWorld() != world) return -1;
        if (loc.getBlock().getType() != Material.BARREL) return -1;

        GasStationLocator.Site site = GasStationLocator.locate(world.getSeed());
        // Nie uznajemy przypadkowej skrzynki w tej samej kolumnie X/Z:
        // skrzynki monumentu stoja dokladnie jeden blok nad posadzka.
        if (cachedTarget == null || cachedTarget.getWorld() != world) stationTarget();
        if (loc.getBlockY() != cachedFloorY + 1) return -1;
        for (int i = 0; i < CHEST_OFFSETS.length; i++) {
            if (loc.getBlockX() == site.x() + CHEST_OFFSETS[i][0]
                    && loc.getBlockZ() == site.z() + CHEST_OFFSETS[i][1]) return i;
        }
        return -1;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void openChest(InventoryOpenEvent event) {
        if (!(event.getPlayer() instanceof Player player)) return;
        Inventory inventory = event.getInventory();
        int chest = chestIndex(inventory.getLocation());
        if (chest < 0) return;

        long now = System.currentTimeMillis();
        long next = nextRefill.getOrDefault(chest, 0L);
        if (now < next) {
            event.setCancelled(true);
            long remainingMinutes = (next - now + 59999L) / 60000L;
            long hours = remainingMinutes / 60L;
            long minutes = remainingMinutes % 60L;
            player.sendMessage(ChatColor.RED + "Ta beczka Stacji Benzynowej odnawia sie za "
                    + ChatColor.YELLOW + (hours > 0 ? hours + "h " : "") + minutes + "min"
                    + ChatColor.RED + ".");
            return;
        }

        // The provisional loot table lives in config.yml; it is intentionally
        // easy to replace once the final RustMC economy is agreed.
        inventory.clear();
        rollLoot(inventory);
        long seconds = Math.max(1L, Math.min(30L * 86400L,
                plugin.getConfig().getLong("gas-station.chest-cooldown-seconds", 7200L)));
        nextRefill.put(chest, now + seconds * 1000L);
        save();

        Bukkit.broadcastMessage(
                ChatColor.DARK_GRAY + "["
                        + ChatColor.GOLD + "STACJA BENZYNOWA"
                        + ChatColor.DARK_GRAY + "] "
                        + ChatColor.YELLOW + player.getName()
                        + ChatColor.GRAY + " otworzyl beczke ze Stacji Benzynowej!"
        );
    }

    private void rollLoot(Inventory inventory) {
        List<Map<?, ?>> entries = plugin.getConfig().getMapList("gas-station.temporary-loot");
        int minRolls = Math.max(1, plugin.getConfig().getInt("gas-station.loot-rolls-min", 2));
        int maxRolls = Math.max(minRolls,
                plugin.getConfig().getInt("gas-station.loot-rolls-max", 4));
        int rolls = minRolls + random.nextInt(Math.min(24, maxRolls - minRolls + 1));

        for (int i = 0; i < rolls && !entries.isEmpty(); i++) {
            Map<?, ?> entry = entries.get(random.nextInt(entries.size()));
            Object rawMaterial = entry.get("material");
            if (rawMaterial == null) continue;
            Material material = Material.matchMaterial(String.valueOf(rawMaterial));
            if (material == null || material.isAir() || !material.isItem()) continue;

            double chance = number(entry.get("chance"), 1.0D);
            if (random.nextDouble() > Math.max(0.0D, Math.min(1.0D, chance))) continue;

            int min = Math.max(1, (int) number(entry.get("min"), 1.0D));
            int max = Math.max(min, (int) number(entry.get("max"), min));
            int amount = min + random.nextInt(Math.min(64, max - min + 1));

            for (int attempt = 0; attempt < 18; attempt++) {
                int slot = random.nextInt(inventory.getSize());
                if (inventory.getItem(slot) == null || inventory.getItem(slot).getType().isAir()) {
                    inventory.setItem(slot, new ItemStack(material, Math.min(material.getMaxStackSize(), amount)));
                    break;
                }
            }
        }

        // Niezalezne bonusowe losowanie: 4x ma pierwszenstwo, potem 2x.
        // Odlamek musi byc tagowany PDC, zeby ulepszacz przyjal walute.
        double chance4 = Math.max(0.0D, Math.min(1.0D,
                plugin.getConfig().getDouble("gas-station.shards-four-chance", 0.06D)));
        double chance2 = Math.max(0.0D, Math.min(1.0D - chance4,
                plugin.getConfig().getDouble("gas-station.shards-two-chance", 0.20D)));
        double shardRoll = random.nextDouble();
        int shards = shardRoll < chance4 ? 4
                : (shardRoll < chance4 + chance2 ? 2 : 0);
        if (shards > 0 && plugin.pickaxeUpgrader() != null) {
            ItemStack bonus = plugin.pickaxeUpgrader().createShardItem(shards);
            for (int i = 0; i < inventory.getSize(); i++) {
                if (inventory.getItem(i) == null || inventory.getItem(i).getType().isAir()) {
                    inventory.setItem(i, bonus);
                    break;
                }
            }
        }

        // Even a series of failed chance rolls must not create an empty barrel.
        boolean empty = true;
        for (ItemStack stack : inventory.getContents()) {
            if (stack != null && !stack.getType().isAir()) {
                empty = false;
                break;
            }
        }
        if (empty) inventory.setItem(13, new ItemStack(Material.IRON_NUGGET, 2 + random.nextInt(5)));
    }

    private static double number(Object value, double fallback) {
        return value instanceof Number n ? n.doubleValue() : fallback;
    }

    // Loot can be withdrawn, but not deposited, swapped in with hotbar keys,
    // or moved into the chest with shift-click. Deposits would disappear on refill.
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void chestClick(InventoryClickEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (chestIndex(top.getLocation()) < 0) return;
        if (event.getClick() == ClickType.NUMBER_KEY
                || event.getClick() == ClickType.SWAP_OFFHAND
                || (event.getRawSlot() >= top.getSize() && event.isShiftClick())
                || (event.getRawSlot() >= 0 && event.getRawSlot() < top.getSize()
                    && event.getCursor() != null && !event.getCursor().getType().isAir())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void chestDrag(InventoryDragEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (chestIndex(top.getLocation()) < 0) return;
        for (int rawSlot : event.getRawSlots()) {
            if (rawSlot < top.getSize()) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void hopperTransfer(InventoryMoveItemEvent event) {
        if (chestIndex(event.getSource().getLocation()) >= 0
                || chestIndex(event.getDestination().getLocation()) >= 0) {
            event.setCancelled(true);
        }
    }

    public boolean isNearMonument(Location location) {
        if (location == null || location.getWorld() == null) return false;
        return isNearMonument(location.getWorld(), location.getBlockX(), location.getBlockZ());
    }

    public boolean isNearMonument(World world, int x, int z) {
        if (world == null || !isEnabled() || stationWorld() != world) return false;
        GasStationLocator.Site site = GasStationLocator.locate(world.getSeed());
        int buffer = Math.max(0, Math.min(100, plugin.getConfig().getInt(
                "gas-station.no-build-buffer", 12)));
        return Math.abs(x - site.x()) <= AREA_X + buffer
                && Math.abs(z - site.z()) <= AREA_Z + buffer;
    }

    private boolean isStationBlock(Block block) {
        if (block == null || !isEnabled()) return false;
        World world = stationWorld();
        if (world == null || block.getWorld() != world) return false;
        GasStationLocator.Site site = GasStationLocator.locate(world.getSeed());
        if (Math.abs(block.getX() - site.x()) > AREA_X
                || Math.abs(block.getZ() - site.z()) > AREA_Z) return false;

        if (cachedTarget == null || cachedTarget.getWorld() != world) stationTarget();
        return block.getY() >= cachedFloorY - 8 && block.getY() <= cachedFloorY + 16;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void stationBreak(BlockBreakEvent event) {
        if (!isStationBlock(event.getBlock())) return;
        event.setCancelled(true);
        event.getPlayer().sendMessage(ChatColor.RED + "Nie mozesz niszczyc Stacji Benzynowej.");
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void stationPlace(BlockPlaceEvent event) {
        if (!isStationBlock(event.getBlockPlaced())) return;
        event.setCancelled(true);
        event.getPlayer().sendMessage(ChatColor.RED
                + "Nie mozesz stawiac struktur blisko monumentu.");
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void stationExplosion(EntityExplodeEvent event) {
        event.blockList().removeIf(this::isStationBlock);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void stationBlockExplosion(BlockExplodeEvent event) {
        event.blockList().removeIf(this::isStationBlock);
    }

    private File stateFile() {
        return new File(plugin.getDataFolder(), "gas-station-chests.yml");
    }

    private void load() {
        World world = stationWorld();
        if (world == null) return;
        loadedWorld = world.getUID();
        File file = stateFile();
        if (!file.exists()) return;

        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        if (!world.getUID().toString().equals(yaml.getString("world-uid"))) return;
        for (int i = 0; i < CHEST_TOTAL; i++) {
            nextRefill.put(i, Math.max(0L, yaml.getLong("chests." + i + ".next-refill", 0L)));
        }
    }

    public void save() {
        World world = stationWorld();
        if (world == null) return;
        if (loadedWorld != null && !world.getUID().equals(loadedWorld)) {
            nextRefill.clear();
            loadedWorld = world.getUID();
        }
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("world-uid", world.getUID().toString());
        GasStationLocator.Site site = GasStationLocator.locate(world.getSeed());
        yaml.set("station.x", site.x());
        yaml.set("station.z", site.z());
        for (int i = 0; i < CHEST_TOTAL; i++) {
            yaml.set("chests." + i + ".next-refill", nextRefill.getOrDefault(i, 0L));
        }
        try {
            plugin.getDataFolder().mkdirs();
            yaml.save(stateFile());
        } catch (IOException e) {
            plugin.getLogger().warning("Nie mozna zapisac gas-station-chests.yml: " + e.getMessage());
        }
    }
}
