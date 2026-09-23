package pl.rustbuild.manager;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import pl.rustbuild.RustBuildPlugin;
import pl.rustbuild.util.Text;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Drugi NPC Safe Zone odpowiedzialny za progresje Magicznego Kilofa.
 *
 * Waluta: ODLAMEK (tagowany ECHO_SHARD).
 * Upgrade: domyslnie 20 odlamkow, 16% szansy.
 * Fail zabiera tylko odlamki. Kilof nigdy nie znika.
 */
public final class PickaxeUpgradeManager implements Listener {

    private static final String TITLE =
            ChatColor.DARK_GRAY + "Safe Zone " + ChatColor.GOLD + "» "
                    + ChatColor.LIGHT_PURPLE + "Ulepszacz Kilofow";

    private static final int INFO_SLOT = 11;
    private static final int PICKAXE_SLOT = 13;
    private static final int UPGRADE_SLOT = 15;
    private static final int SMELT_SLOT = 17;
    private static final int SHARD_SLOT = 22;

    private final RustBuildPlugin plugin;
    private final NamespacedKey vendorKey;
    private final NamespacedKey hologramKey;
    private final NamespacedKey shardKey;

    private Villager vendor;
    private TextDisplay hologram;

    public PickaxeUpgradeManager(RustBuildPlugin plugin) {
        this.plugin = plugin;
        this.vendorKey = new NamespacedKey(plugin, "pickaxe_upgrader_vendor");
        this.hologramKey = new NamespacedKey(plugin, "pickaxe_upgrader_hologram");
        this.shardKey = new NamespacedKey(plugin, "upgrade_shard");
    }

    public void start() {
        Bukkit.getScheduler().runTaskLater(plugin, this::spawnOrRefresh, 45L);
    }

    public boolean isVendor(Entity entity) {
        if (entity == null) return false;
        Byte value = entity.getPersistentDataContainer().get(
                vendorKey,
                PersistentDataType.BYTE
        );
        return value != null && value == (byte) 1;
    }

    public boolean isVendorSpawn(Entity entity) {
        if (!(entity instanceof Villager) || entity.getWorld() == null) return false;

        String worldName = plugin.getConfig().getString(
                "safe-zone-upgrader.world",
                plugin.getConfig().getString("safe-zone.world", "world")
        );

        if (!entity.getWorld().getName().equalsIgnoreCase(worldName)) return false;

        double x = plugin.getConfig().getInt("safe-zone-upgrader.x", -24) + 0.5D;
        double z = plugin.getConfig().getInt("safe-zone-upgrader.z", -8) + 0.5D;
        double dx = entity.getLocation().getX() - x;
        double dz = entity.getLocation().getZ() - z;
        return dx * dx + dz * dz <= 2.25D;
    }

    public ItemStack createShardItem(int amount) {
        ItemStack item = new ItemStack(
                Material.ECHO_SHARD,
                Math.max(1, Math.min(64, amount))
        );

        ItemMeta meta = item.getItemMeta();
        meta.displayName(
                Text.nonItalicMini("<gradient:#c084fc:#22d3ee><bold>ODLAMEK</bold></gradient>")
        );

        List<Component> lore = new ArrayList<Component>();
        lore.add(Text.nonItalicMini("<gray>Waluta ulepszania Magicznego Kilofa.</gray>"));
        lore.add(Text.nonItalicMini("<dark_gray>Uzywany u Ulepszacza Kilofow w Safe Zone.</dark_gray>"));
        meta.lore(lore);

        meta.getPersistentDataContainer().set(
                shardKey,
                PersistentDataType.BYTE,
                (byte) 1
        );

        item.setItemMeta(meta);
        return item;
    }

    /**
     * Old tagged Nether Star currency becomes the new Echo Shard when the
     * player opens the upgrader. Preserve the same amount and PDC tag.
     */
    private void migrateLegacyShards(Player player) {
        ItemStack[] contents = player.getInventory().getContents();
        boolean changed = false;
        for (int i = 0; i < contents.length; i++) {
            ItemStack stack = contents[i];
            if (stack == null || stack.getType() != Material.NETHER_STAR || !isShard(stack)) continue;
            contents[i] = createShardItem(stack.getAmount());
            changed = true;
        }
        if (changed) {
            player.getInventory().setContents(contents);
            player.updateInventory();
        }
    }

    public boolean isShard(ItemStack item) {
        // Stare oznaczone Nether Stary z poprzednich wersji nadal sa uznawane
        // do czasu migracji, zeby gracze nie stracili zgromadzonych odlamkow.
        if (item == null || (item.getType() != Material.ECHO_SHARD
                && item.getType() != Material.NETHER_STAR) || !item.hasItemMeta()) {
            return false;
        }

        Byte value = item.getItemMeta().getPersistentDataContainer().get(
                shardKey,
                PersistentDataType.BYTE
        );

        return value != null && value == (byte) 1;
    }

    private void spawnOrRefresh() {
        World world = Bukkit.getWorld(
                plugin.getConfig().getString(
                        "safe-zone-upgrader.world",
                        plugin.getConfig().getString("safe-zone.world", "world")
                )
        );

        if (world == null) {
            plugin.getLogger().warning("Nie znaleziono swiata dla Ulepszacza Kilofow.");
            return;
        }

        int x = plugin.getConfig().getInt("safe-zone-upgrader.x", -24);
        int z = plugin.getConfig().getInt("safe-zone-upgrader.z", -8);

        world.getChunkAt(x >> 4, z >> 4).load();

        for (Entity entity : world.getChunkAt(x >> 4, z >> 4).getEntities()) {
            if (isVendor(entity) || isHologram(entity)) entity.remove();
        }

        int configuredY = plugin.getConfig().getInt("safe-zone-upgrader.y", -1);
        int groundY = configuredY == -1
                ? findGroundY(world, x, z)
                : Math.max(
                        world.getMinHeight(),
                        Math.min(world.getMaxHeight() - 2, configuredY - 1)
                );

        Location spawn = new Location(
                world,
                x + 0.5D,
                groundY + 1.0D,
                z + 0.5D,
                180.0F,
                0.0F
        );

        vendor = world.spawn(spawn, Villager.class, villager -> {
            villager.getPersistentDataContainer().set(
                    vendorKey,
                    PersistentDataType.BYTE,
                    (byte) 1
            );
            villager.setProfession(Villager.Profession.WEAPONSMITH);
            villager.setVillagerLevel(5);
            villager.setAI(false);
            villager.setInvulnerable(true);
            villager.setSilent(true);
            villager.setCollidable(false);
            villager.setCanPickupItems(false);
            villager.setRemoveWhenFarAway(false);
            villager.setPersistent(true);
            villager.customName(
                    Text.nonItalicMini("<gradient:#c084fc:#22d3ee><bold>ULEPSZACZ KILOFOW</bold></gradient>")
            );
            villager.setCustomNameVisible(false);
        });

        hologram = world.spawn(
                spawn.clone().add(0.0D, 2.45D, 0.0D),
                TextDisplay.class,
                display -> {
                    display.getPersistentDataContainer().set(
                            hologramKey,
                            PersistentDataType.BYTE,
                            (byte) 1
                    );
                    display.setPersistent(false);
                    display.setInvulnerable(true);
                    display.setBillboard(Display.Billboard.CENTER);
                    display.setSeeThrough(false);
                    display.setShadowed(true);
                    display.setDefaultBackground(false);
                    display.text(
                            Text.nonItalicMini(
                                    "<gradient:#c084fc:#22d3ee><bold>ULEPSZACZ KILOFOW</bold></gradient>\n"
                                            + "<light_purple>ODLAMKI</light_purple> <dark_gray>•</dark_gray> "
                                            + "<aqua>MAGICZNY KILOF</aqua>\n"
                                            + "<gray>PPM - ulepsz kilof</gray>"
                            )
                    );
                }
        );
    }

    private boolean isHologram(Entity entity) {
        if (entity == null) return false;
        Byte value = entity.getPersistentDataContainer().get(
                hologramKey,
                PersistentDataType.BYTE
        );
        return value != null && value == (byte) 1;
    }

    private int findGroundY(World world, int x, int z) {
        int top = world.getHighestBlockYAt(
                x,
                z,
                HeightMap.MOTION_BLOCKING_NO_LEAVES
        );

        for (int y = top; y >= world.getMinHeight() + 1; y--) {
            Block ground = world.getBlockAt(x, y, z);
            if (!ground.getType().isSolid()) continue;

            Block feet = world.getBlockAt(x, y + 1, z);
            Block head = world.getBlockAt(x, y + 2, z);

            if (feet.isPassable() && head.isPassable()) return y;
        }

        return Math.max(world.getMinHeight() + 1, top);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void interact(PlayerInteractEntityEvent event) {
        if (!isVendor(event.getRightClicked())) return;

        event.setCancelled(true);
        open(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void protect(EntityDamageEvent event) {
        if (isVendor(event.getEntity())) event.setCancelled(true);
    }

    private void open(Player player) {
        migrateLegacyShards(player);
        UpgradeHolder holder = new UpgradeHolder();
        Inventory inv = holder.getInventory();

        ItemStack filler = item(
                Material.BLACK_STAINED_GLASS_PANE,
                "<dark_gray> </dark_gray>"
        );

        for (int i = 0; i < inv.getSize(); i++) inv.setItem(i, filler);
        inv.setItem(PICKAXE_SLOT, null);

        refresh(player, inv);
        player.openInventory(inv);
        player.playSound(
                player.getLocation(),
                Sound.UI_BUTTON_CLICK,
                0.8F,
                1.15F
        );
    }

    private void refresh(Player player, Inventory inv) {
        ItemStack pickaxe = inv.getItem(PICKAXE_SLOT);
        int cost = shardCost();
        int shards = countShards(player);

        inv.setItem(
                INFO_SLOT,
                item(
                        Material.ANVIL,
                        "<light_purple><bold>ULEPSZ MAGICZNY KILOF</bold></light_purple>",
                        "<gray>Wloz kilof do srodkowego slotu.</gray>",
                        "<gray>Fail <red>NIE NISZCZY</red> kilofu.</gray>",
                        "<gray>Przepadaja tylko odlamki.</gray>"
                )
        );

        inv.setItem(
                SHARD_SLOT,
                item(
                        Material.ECHO_SHARD,
                        "<gradient:#c084fc:#22d3ee><bold>ODLAMEK</bold></gradient>",
                        "<gray>Masz: <white>" + shards + "</white></gray>",
                        "<gray>Koszt proby: <white>" + cost + "</white></gray>"
                )
        );

        if (pickaxe == null || pickaxe.getType().isAir()) {
            inv.setItem(
                    UPGRADE_SLOT,
                    item(
                            Material.GRAY_DYE,
                            "<gray>WLOZ MAGICZNY KILOF</gray>",
                            "<dark_gray>Slot na kilof jest na srodku.</dark_gray>"
                    )
            );
            inv.setItem(SMELT_SLOT, item(Material.GRAY_DYE, "<gray>PRZETAPIANIE NIEDOSTEPNE</gray>"));
            return;
        }

        if (plugin.safeZoneTrader() == null
                || !plugin.safeZoneTrader().isMagicPickaxe(pickaxe)) {
            inv.setItem(
                    UPGRADE_SLOT,
                    item(
                            Material.BARRIER,
                            "<red>TO NIE JEST MAGICZNY KILOF</red>"
                    )
            );
            inv.setItem(SMELT_SLOT, item(Material.BARRIER, "<red>NIE MOZNA PRZETOPIC</red>"));
            return;
        }

        int level = plugin.safeZoneTrader().getMagicPickaxeLevel(pickaxe);

        if (plugin.safeZoneTrader().isBrokenMagicPickaxe(pickaxe)) {
            inv.setItem(
                    UPGRADE_SLOT,
                    item(
                            Material.BARRIER,
                            "<red>KILOF JEST ZNISZCZONY</red>",
                            "<yellow>Najpierw uzyj /naprawkilof.</yellow>"
                    )
            );
            inv.setItem(
                    SMELT_SLOT,
                    item(
                            Material.BLAST_FURNACE,
                            "<gold><bold>PRZETOP ZNISZCZONY KILOF</bold></gold>",
                            "<gray>Otrzymasz: <light_purple>" + smeltReward(level) + "x ODLAMEK</light_purple></gray>",
                            "<red>Kilof zostanie zniszczony.</red>",
                            "<yellow>SHIFT + KLIK, aby przetopic.</yellow>"
                    )
            );
            return;
        }

        if (level >= 6) {
            inv.setItem(
                    UPGRADE_SLOT,
                    item(
                            Material.ECHO_SHARD,
                            "<gradient:#fde047:#22d3ee><bold>LEVEL MAKSYMALNY</bold></gradient>",
                            "<gray>MAGICZNY KILOF | LVL: 6</gray>",
                            "<aqua>Fortune III</aqua> <dark_gray>•</dark_gray> <white>Unbreaking III</white>"
                    )
            );
            inv.setItem(
                    SMELT_SLOT,
                    item(
                            Material.BLAST_FURNACE,
                            "<gold><bold>PRZETOP MAGICZNY KILOF</bold></gold>",
                            "<gray>Otrzymasz: <light_purple>" + smeltReward(level) + "x ODLAMEK</light_purple></gray>",
                            "<red>Kilof zostanie zniszczony.</red>",
                            "<yellow>SHIFT + KLIK, aby przetopic.</yellow>"
                    )
            );
            return;
        }

        inv.setItem(
                UPGRADE_SLOT,
                item(
                        Material.EXPERIENCE_BOTTLE,
                        "<green><bold>ULEPSZ DO LVL: " + (level + 1) + "</bold></green>",
                        "<gray>Szansa: <yellow>" + chancePercent() + "%</yellow></gray>",
                        "<gray>Koszt: <light_purple>" + cost + "x ODLAMEK</light_purple></gray>",
                        "<dark_gray>Kilof zostaje nawet przy niepowodzeniu.</dark_gray>",
                        "",
                        "<yellow>Kliknij, aby sprobowac.</yellow>"
                )
        );

        inv.setItem(
                SMELT_SLOT,
                item(
                        Material.BLAST_FURNACE,
                        "<gold><bold>PRZETOP MAGICZNY KILOF</bold></gold>",
                        "<gray>Otrzymasz: <light_purple>" + smeltReward(level) + "x ODLAMEK</light_purple></gray>",
                        "<red>Kilof zostanie zniszczony.</red>",
                        "<yellow>SHIFT + KLIK, aby przetopic.</yellow>"
                )
        );
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void click(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof UpgradeHolder)) {
            return;
        }

        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;

        Inventory top = event.getView().getTopInventory();
        int raw = event.getRawSlot();

        if (raw == PICKAXE_SLOT) {
            ItemStack inSlot = top.getItem(PICKAXE_SLOT);
            ItemStack cursor = player.getItemOnCursor();

            if (inSlot != null && !inSlot.getType().isAir()) {
                if (cursor != null && !cursor.getType().isAir()) {
                    player.sendMessage(ChatColor.RED + "Najpierw wyjmij kilof ze slotu.");
                    return;
                }

                player.setItemOnCursor(inSlot.clone());
                top.setItem(PICKAXE_SLOT, null);
                refresh(player, top);
                return;
            }

            if (cursor == null || cursor.getType().isAir()) return;

            if (plugin.safeZoneTrader() == null
                    || !plugin.safeZoneTrader().isMagicPickaxe(cursor)) {
                player.sendMessage(ChatColor.RED + "Mozesz tu wlozyc tylko MAGICZNY KILOF.");
                return;
            }

            top.setItem(PICKAXE_SLOT, cursor.clone());
            player.setItemOnCursor(new ItemStack(Material.AIR));
            refresh(player, top);
            return;
        }

        if (raw >= top.getSize()) {
            ItemStack clicked = event.getCurrentItem();

            if (clicked == null || clicked.getType().isAir()) return;
            if (top.getItem(PICKAXE_SLOT) != null) return;

            if (plugin.safeZoneTrader() != null
                    && plugin.safeZoneTrader().isMagicPickaxe(clicked)) {
                top.setItem(PICKAXE_SLOT, clicked.clone());
                event.setCurrentItem(null);
                refresh(player, top);
            }
            return;
        }

        if (raw == SMELT_SLOT) {
            ItemStack pickaxe = top.getItem(PICKAXE_SLOT);

            if (pickaxe == null
                    || plugin.safeZoneTrader() == null
                    || !plugin.safeZoneTrader().isMagicPickaxe(pickaxe)) {
                player.sendMessage(ChatColor.RED + "Wloz MAGICZNY KILOF do srodkowego slotu.");
                return;
            }

            if (!event.isShiftClick()) {
                player.sendMessage(
                        ChatColor.YELLOW + "Przetapianie niszczy kilof. Uzyj SHIFT + KLIK, aby potwierdzic."
                );
                return;
            }

            int level = plugin.safeZoneTrader().getMagicPickaxeLevel(pickaxe);
            int reward = smeltReward(level);

            top.setItem(PICKAXE_SLOT, null);
            giveShards(player, reward);

            player.sendTitle(
                    ChatColor.GOLD + "" + ChatColor.BOLD + "KILOF PRZETOPIONY",
                    ChatColor.LIGHT_PURPLE + "+" + reward + " ODLAMKOW",
                    5,
                    35,
                    10
            );
            player.playSound(
                    player.getLocation(),
                    Sound.BLOCK_BLASTFURNACE_FIRE_CRACKLE,
                    1.0F,
                    0.9F
            );

            refresh(player, top);
            return;
        }

        if (raw != UPGRADE_SLOT) return;

        ItemStack pickaxe = top.getItem(PICKAXE_SLOT);
        if (pickaxe == null
                || plugin.safeZoneTrader() == null
                || !plugin.safeZoneTrader().isMagicPickaxe(pickaxe)) {
            player.sendMessage(ChatColor.RED + "Wloz MAGICZNY KILOF do srodkowego slotu.");
            return;
        }

        if (plugin.safeZoneTrader().isBrokenMagicPickaxe(pickaxe)) {
            player.sendMessage(ChatColor.RED + "Najpierw napraw kilof komenda /naprawkilof.");
            return;
        }

        int level = plugin.safeZoneTrader().getMagicPickaxeLevel(pickaxe);
        if (level >= 6) {
            player.sendMessage(ChatColor.YELLOW + "Ten kilof ma juz LEVEL MAKSYMALNY.");
            refresh(player, top);
            return;
        }

        int cost = shardCost();
        if (countShards(player) < cost) {
            player.sendMessage(
                    ChatColor.RED + "Potrzebujesz "
                            + ChatColor.LIGHT_PURPLE + cost + " ODLAMKOW"
                            + ChatColor.RED + "."
            );
            player.playSound(
                    player.getLocation(),
                    Sound.BLOCK_NOTE_BLOCK_BASS,
                    0.8F,
                    0.7F
            );
            return;
        }

        // Koszt przepada ZAWSZE - zarowno przy sukcesie, jak i failu.
        takeShards(player, cost);

        double chance = upgradeChance();
        boolean success = ThreadLocalRandom.current().nextDouble() < chance;

        if (success) {
            plugin.safeZoneTrader().upgradeMagicPickaxe(pickaxe);
            top.setItem(PICKAXE_SLOT, pickaxe);

            player.sendTitle(
                    ChatColor.GREEN + "" + ChatColor.BOLD + "ULEPSZENIE UDANE",
                    ChatColor.AQUA + "MAGICZNY KILOF | LVL: " + (level + 1),
                    5,
                    36,
                    10
            );
            player.playSound(
                    player.getLocation(),
                    Sound.ENTITY_PLAYER_LEVELUP,
                    1.0F,
                    1.35F
            );
        } else {
            player.sendTitle(
                    ChatColor.RED + "" + ChatColor.BOLD + "ULEPSZENIE NIEUDANE",
                    ChatColor.GRAY + "Kilof zostal. Straciles tylko " + cost + " odlamkow.",
                    5,
                    36,
                    10
            );
            player.playSound(
                    player.getLocation(),
                    Sound.BLOCK_ANVIL_LAND,
                    0.55F,
                    0.75F
            );
        }

        refresh(player, top);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void drag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof UpgradeHolder) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void close(InventoryCloseEvent event) {
        if (!(event.getInventory().getHolder() instanceof UpgradeHolder)) return;
        if (!(event.getPlayer() instanceof Player player)) return;

        ItemStack pickaxe = event.getInventory().getItem(PICKAXE_SLOT);
        if (pickaxe == null || pickaxe.getType().isAir()) return;

        event.getInventory().setItem(PICKAXE_SLOT, null);

        Map<Integer, ItemStack> left =
                player.getInventory().addItem(pickaxe.clone());

        for (ItemStack item : left.values()) {
            player.getWorld().dropItemNaturally(
                    player.getLocation(),
                    item
            );
        }
    }

    private int countShards(Player player) {
        int total = 0;

        for (ItemStack stack : player.getInventory().getContents()) {
            if (isShard(stack)) total += stack.getAmount();
        }

        return total;
    }

    private void takeShards(Player player, int amount) {
        ItemStack[] contents = player.getInventory().getContents();

        for (int i = 0; i < contents.length && amount > 0; i++) {
            ItemStack stack = contents[i];
            if (!isShard(stack)) continue;

            int take = Math.min(amount, stack.getAmount());
            amount -= take;

            int left = stack.getAmount() - take;
            if (left <= 0) contents[i] = null;
            else stack.setAmount(left);
        }

        player.getInventory().setContents(contents);
        player.updateInventory();
    }

    private void giveShards(Player player, int amount) {
        int left = Math.max(0, amount);

        while (left > 0) {
            int stackSize = Math.min(64, left);
            left -= stackSize;

            Map<Integer, ItemStack> overflow =
                    player.getInventory().addItem(createShardItem(stackSize));

            for (ItemStack item : overflow.values()) {
                player.getWorld().dropItemNaturally(player.getLocation(), item);
            }
        }

        player.updateInventory();
    }

    private int smeltReward(int level) {
        int base = Math.max(
                0,
                plugin.getConfig().getInt(
                        "safe-zone-upgrader.smelt-base-shards",
                        8
                )
        );

        int perLevel = Math.max(
                0,
                plugin.getConfig().getInt(
                        "safe-zone-upgrader.smelt-per-level",
                        4
                )
        );

        return base + Math.max(0, level - 1) * perLevel;
    }

    private int shardCost() {
        return Math.max(
                1,
                plugin.getConfig().getInt(
                        "safe-zone-upgrader.shard-cost",
                        20
                )
        );
    }

    private double upgradeChance() {
        return Math.max(
                0.0D,
                Math.min(
                        1.0D,
                        plugin.getConfig().getDouble(
                                "safe-zone-upgrader.chance",
                                0.16D
                        )
                )
        );
    }

    private int chancePercent() {
        return (int) Math.round(upgradeChance() * 100.0D);
    }

    private ItemStack item(
            Material material,
            String name,
            String... loreLines) {

        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Text.nonItalicMini(name));

        if (loreLines.length > 0) {
            List<Component> lore = new ArrayList<Component>();
            for (String line : loreLines) lore.add(Text.nonItalicMini(line));
            meta.lore(lore);
        }

        item.setItemMeta(meta);
        return item;
    }

    public void close() {
        if (vendor != null && vendor.isValid()) vendor.remove();
        if (hologram != null && hologram.isValid()) hologram.remove();
        vendor = null;
        hologram = null;
    }

    private static final class UpgradeHolder implements InventoryHolder {
        private final Inventory inventory =
                Bukkit.createInventory(this, 27, TITLE);

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
}
