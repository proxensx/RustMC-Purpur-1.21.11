package pl.rustbuild.manager;

import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerItemDamageEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import pl.rustbuild.RustBuildPlugin;
import pl.rustbuild.util.Text;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class SafeZoneTraderManager implements Listener, CommandExecutor {

    private static final String SHOP_TITLE =
            ChatColor.DARK_GRAY + "Safe Zone " + ChatColor.GOLD + "» " + ChatColor.YELLOW + "Handlarz";
    private static final int PICKAXE_SLOT = 11;
    private static final int AXE_SLOT = 15;

    private final RustBuildPlugin plugin;
    private final NamespacedKey vendorKey;
    private final NamespacedKey hologramKey;
    private final NamespacedKey magicPickaxeKey;
    private final NamespacedKey brokenPickaxeKey;
    private final NamespacedKey magicPickaxeLevelKey;
    private final NamespacedKey magicAxeKey;
    private final NamespacedKey brokenAxeKey;

    private Villager vendor;
    private TextDisplay hologram;

    public SafeZoneTraderManager(RustBuildPlugin plugin) {
        this.plugin = plugin;
        this.vendorKey = new NamespacedKey(plugin, "safezone_trader");
        this.hologramKey = new NamespacedKey(plugin, "safezone_trader_hologram");
        this.magicPickaxeKey = new NamespacedKey(plugin, "magic_pickaxe");
        this.brokenPickaxeKey = new NamespacedKey(plugin, "magic_pickaxe_broken");
        this.magicPickaxeLevelKey = new NamespacedKey(plugin, "magic_pickaxe_level");
        this.magicAxeKey = new NamespacedKey(plugin, "magic_axe");
        this.brokenAxeKey = new NamespacedKey(plugin, "magic_axe_broken");
    }

    public void start() {
        Bukkit.getScheduler().runTaskLater(plugin, this::spawnOrRefresh, 40L);
    }

    public boolean isVendor(Entity entity) {
        if (entity == null || !entity.getPersistentDataContainer().has(vendorKey, PersistentDataType.BYTE)) {
            return false;
        }
        Byte value = entity.getPersistentDataContainer().get(vendorKey, PersistentDataType.BYTE);
        return value != null && value == (byte) 1;
    }

    /**
     * CreatureSpawnEvent moze odpalic sie zanim wszystkie modyfikacje encji
     * zostana zauwazone przez inne listenery. Ten check pozwala wpuscic tylko
     * Villagera tworzonego w dokladnej okolicy stanowiska handlarza.
     */
    public boolean isVendorSpawn(Entity entity) {
        if (!(entity instanceof Villager) || entity.getWorld() == null) return false;

        String worldName = plugin.getConfig().getString("safe-zone-trader.world",
                plugin.getConfig().getString("safe-zone.world", "world"));
        if (!entity.getWorld().getName().equalsIgnoreCase(worldName)) return false;

        double x = plugin.getConfig().getInt("safe-zone-trader.x", 24) + 0.5D;
        double z = plugin.getConfig().getInt("safe-zone-trader.z", 10) + 0.5D;
        double dx = entity.getLocation().getX() - x;
        double dz = entity.getLocation().getZ() - z;
        return dx * dx + dz * dz <= 2.25D;
    }

    private boolean isHologram(Entity entity) {
        if (entity == null || !entity.getPersistentDataContainer().has(hologramKey, PersistentDataType.BYTE)) {
            return false;
        }
        Byte value = entity.getPersistentDataContainer().get(hologramKey, PersistentDataType.BYTE);
        return value != null && value == (byte) 1;
    }

    private void spawnOrRefresh() {
        World world = Bukkit.getWorld(plugin.getConfig().getString("safe-zone-trader.world",
                plugin.getConfig().getString("safe-zone.world", "world")));
        if (world == null) {
            plugin.getLogger().warning("Nie znaleziono swiata dla handlarza Safe Zone.");
            return;
        }

        int x = plugin.getConfig().getInt("safe-zone-trader.x", 24);
        int z = plugin.getConfig().getInt("safe-zone-trader.z", 10);

        world.getChunkAt(x >> 4, z >> 4).load();

        // Sprzatamy vendorow/hologramy pozostale np. po crashu albo /reload.
        for (Entity entity : world.getChunkAt(x >> 4, z >> 4).getEntities()) {
            if (isVendor(entity) || isHologram(entity)) entity.remove();
        }

        int configuredY = plugin.getConfig().getInt("safe-zone-trader.y", -1);
        int groundY = configuredY == -1
                ? findGroundY(world, x, z)
                : Math.max(world.getMinHeight(), Math.min(world.getMaxHeight() - 2, configuredY - 1));

        Location spawn = new Location(world, x + 0.5D, groundY + 1.0D, z + 0.5D, 180.0F, 0.0F);

        vendor = world.spawn(spawn, Villager.class, v -> {
            v.getPersistentDataContainer().set(vendorKey, PersistentDataType.BYTE, (byte) 1);
            v.setProfession(Villager.Profession.TOOLSMITH);
            v.setVillagerLevel(5);
            v.setAI(false);
            v.setInvulnerable(true);
            v.setSilent(true);
            v.setCollidable(false);
            v.setCanPickupItems(false);
            v.setRemoveWhenFarAway(false);
            v.setPersistent(true);
            v.customName(Text.nonItalicMini("<gradient:#f59e0b:#fde047><bold>HANDLARZ</bold></gradient>"));
            v.setCustomNameVisible(false);
        });

        Location holoLoc = spawn.clone().add(0.0D, 2.45D, 0.0D);
        hologram = world.spawn(holoLoc, TextDisplay.class, display -> {
            display.getPersistentDataContainer().set(hologramKey, PersistentDataType.BYTE, (byte) 1);
            display.setPersistent(false);
            display.setInvulnerable(true);
            display.setBillboard(Display.Billboard.CENTER);
            display.setSeeThrough(true);
            display.setShadowed(true);
            display.setDefaultBackground(false);
            display.text(Text.nonItalicMini(
                    "<gradient:#f59e0b:#fde047><bold>HANDLARZ NARZEDZI</bold></gradient>\n"
                            + "<aqua>MAGICZNY KILOF</aqua> <dark_gray>•</dark_gray> <green>MAGICZNA SIEKIERA</green>\n"
                            + "<gray>PPM - otworz sklep</gray>"
            ));
        });
    }

    private int findGroundY(World world, int x, int z) {
        int top = world.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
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
        openShop(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void protect(EntityDamageEvent event) {
        if (isVendor(event.getEntity())) event.setCancelled(true);
    }

    private void openShop(Player player) {
        TraderHolder holder = new TraderHolder();
        Inventory inv = holder.getInventory();

        ItemStack filler = item(Material.BLACK_STAINED_GLASS_PANE, "<dark_gray> </dark_gray>");
        for (int i = 0; i < inv.getSize(); i++) inv.setItem(i, filler);

        int pickaxePrice = pickaxePrice();
        ItemStack pickaxe = createMagicPickaxe();
        ItemMeta pickaxeMeta = pickaxe.getItemMeta();
        List<Component> pickaxeLore = new ArrayList<Component>();
        pickaxeLore.add(Text.nonItalicMini("<gray>Poziom: <aqua><bold>1</bold></aqua></gray>"));
        pickaxeLore.add(Text.nonItalicMini("<gray>Efficiency <light_purple>VI</light_purple></gray>"));
        pickaxeLore.add(Text.nonItalicMini("<gray>Unbreaking <white>I</white></gray>"));
        pickaxeLore.add(Text.nonItalicMini("<gray>Fortune <dark_gray>brak</dark_gray></gray>"));
        pickaxeLore.add(Component.empty());
        pickaxeLore.add(Text.nonItalicMini("<gray>Cena: <aqua><bold>" + pickaxePrice + "x DIAMENT</bold></aqua></gray>"));
        pickaxeLore.add(Text.nonItalicMini("<yellow>Kliknij, aby kupic</yellow>"));
        pickaxeMeta.lore(pickaxeLore);
        pickaxe.setItemMeta(pickaxeMeta);
        inv.setItem(PICKAXE_SLOT, pickaxe);

        int axePrice = axePrice();
        ItemStack axe = createMagicAxe();
        ItemMeta axeMeta = axe.getItemMeta();
        List<Component> axeLore = new ArrayList<Component>();
        axeLore.add(Text.nonItalicMini("<gray>Efficiency <light_purple>X</light_purple></gray>"));
        axeLore.add(Text.nonItalicMini("<gray>Unbreaking <white>III</white></gray>"));
        axeLore.add(Component.empty());
        axeLore.add(Text.nonItalicMini("<gray>Cena: <aqua><bold>" + axePrice + "x DIAMENT</bold></aqua></gray>"));
        axeLore.add(Text.nonItalicMini("<yellow>Kliknij, aby kupic</yellow>"));
        axeMeta.lore(axeLore);
        axe.setItemMeta(axeMeta);
        inv.setItem(AXE_SLOT, axe);

        inv.setItem(22, item(
                Material.EMERALD,
                "<gold><bold>HANDLARZ SAFE ZONE</bold></gold>",
                "<gray>Specjalne przedmioty dostepne tylko tutaj.</gray>",
                "<dark_gray>Ceny dopracujemy pozniej.</dark_gray>"
        ));

        player.openInventory(inv);
        player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.8F, 1.2F);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void click(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof TraderHolder)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;

        int raw = event.getRawSlot();
        if (raw != PICKAXE_SLOT && raw != AXE_SLOT) return;

        boolean axe = raw == AXE_SLOT;
        int price = axe ? axePrice() : pickaxePrice();
        String name = axe ? "MAGICZNA SIEKIERE" : "MAGICZNY KILOF";

        if (count(player, Material.DIAMOND) < price) {
            player.sendMessage(ChatColor.RED + "Potrzebujesz " + ChatColor.AQUA + price
                    + " diamentow" + ChatColor.RED + ", aby kupic " + name + ".");
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.8F, 0.7F);
            return;
        }

        take(player, Material.DIAMOND, price);
        ItemStack purchased = axe ? createMagicAxe() : createMagicPickaxe();
        Map<Integer, ItemStack> left = player.getInventory().addItem(purchased);
        for (ItemStack item : left.values()) {
            player.getWorld().dropItemNaturally(player.getLocation(), item);
        }

        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1.0F, 1.25F);
        player.sendMessage(ChatColor.GREEN + "Kupiles "
                + (axe ? ChatColor.GREEN + "MAGICZNA SIEKIERE" : ChatColor.AQUA + "MAGICZNY KILOF")
                + ChatColor.GREEN + " za " + ChatColor.WHITE + price + " diamentow.");
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void drag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof TraderHolder) {
            event.setCancelled(true);
        }
    }

    public ItemStack createMagicPickaxe() {
        ItemStack item = new ItemStack(Material.NETHERITE_PICKAXE);
        ItemMeta meta = item.getItemMeta();
        meta.getPersistentDataContainer().set(magicPickaxeKey, PersistentDataType.BYTE, (byte) 1);
        meta.getPersistentDataContainer().set(magicPickaxeLevelKey, PersistentDataType.INTEGER, 1);
        meta.getPersistentDataContainer().remove(brokenPickaxeKey);
        item.setItemMeta(meta);

        applyMagicPickaxeLevel(item, 1);
        return item;
    }

    public int getMagicPickaxeLevel(ItemStack item) {
        if (!isMagicPickaxe(item) || !item.hasItemMeta()) return 0;

        Integer level = item.getItemMeta().getPersistentDataContainer().get(
                magicPickaxeLevelKey,
                PersistentDataType.INTEGER
        );

        if (level == null) return 1;
        return Math.max(1, Math.min(6, level.intValue()));
    }

    /**
     * Naklada statystyki wynikajace z poziomu bez ruszania durability.
     * LVL 1: Eff VI, Unbreaking I, brak Fortune
     * LVL 2: Fortune I
     * LVL 3: Unbreaking II
     * LVL 4: Fortune II
     * LVL 5: Unbreaking III
     * LVL 6: Fortune III + opis MAX
     */
    public void applyMagicPickaxeLevel(ItemStack item, int requestedLevel) {
        if (item == null || item.getType() != Material.NETHERITE_PICKAXE || !item.hasItemMeta()) return;

        int level = Math.max(1, Math.min(6, requestedLevel));
        ItemMeta meta = item.getItemMeta();

        meta.getPersistentDataContainer().set(magicPickaxeKey, PersistentDataType.BYTE, (byte) 1);
        meta.getPersistentDataContainer().set(magicPickaxeLevelKey, PersistentDataType.INTEGER, level);

        meta.removeEnchant(Enchantment.EFFICIENCY);
        meta.removeEnchant(Enchantment.UNBREAKING);
        meta.removeEnchant(Enchantment.FORTUNE);

        meta.addEnchant(Enchantment.EFFICIENCY, 6, true);

        int unbreaking = level >= 5 ? 3 : (level >= 3 ? 2 : 1);
        int fortune = level >= 6 ? 3 : (level >= 4 ? 2 : (level >= 2 ? 1 : 0));

        meta.addEnchant(Enchantment.UNBREAKING, unbreaking, true);
        if (fortune > 0) {
            meta.addEnchant(Enchantment.FORTUNE, fortune, true);
        }

        if (level >= 6) {
            meta.displayName(Text.nonItalicMini(
                    "<gradient:#fde047:#22d3ee><bold>MAGICZNY KILOF</bold></gradient>"
                            + "<dark_gray> | </dark_gray><yellow><bold>LVL: 6</bold></yellow>"
            ));

            if (!isBrokenMagicPickaxe(item)) {
                List<Component> lore = new ArrayList<Component>();
                lore.add(Text.nonItalicMini("<gradient:#fde047:#22d3ee><bold>LEVEL MAKSYMALNY</bold></gradient>"));
                meta.lore(lore);
            }

            // W vanilla nie da sie zwiekszyc intensywnosci glintu ponad normalny
            // enchant-glint bez resource packa. Wymuszamy go jednak stale.
            try {
                meta.getClass()
                        .getMethod("setEnchantmentGlintOverride", Boolean.class)
                        .invoke(meta, Boolean.TRUE);
            } catch (Throwable ignored) {
            }
        } else {
            meta.displayName(Text.nonItalicMini(
                    "<gradient:#a855f7:#22d3ee><bold>MAGICZNY KILOF</bold></gradient>"
                            + "<dark_gray> | </dark_gray><aqua><bold>LVL: " + level + "</bold></aqua>"
            ));

            if (!isBrokenMagicPickaxe(item)) {
                meta.lore(null);
            }

            try {
                meta.getClass()
                        .getMethod("setEnchantmentGlintOverride", Boolean.class)
                        .invoke(meta, (Object) null);
            } catch (Throwable ignored) {
            }
        }

        item.setItemMeta(meta);
    }

    public boolean upgradeMagicPickaxe(ItemStack item) {
        if (!isMagicPickaxe(item) || isBrokenMagicPickaxe(item)) return false;

        int level = getMagicPickaxeLevel(item);
        if (level >= 6) return false;

        applyMagicPickaxeLevel(item, level + 1);
        return true;
    }

    public ItemStack createMagicAxe() {
        ItemStack item = new ItemStack(Material.NETHERITE_AXE);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Text.nonItalicMini("<gradient:#22c55e:#a3e635><bold>MAGICZNA SIEKIERA</bold></gradient>"));
        meta.addEnchant(Enchantment.EFFICIENCY, 10, true);
        meta.addEnchant(Enchantment.UNBREAKING, 3, true);
        meta.getPersistentDataContainer().set(magicAxeKey, PersistentDataType.BYTE, (byte) 1);
        meta.getPersistentDataContainer().remove(brokenAxeKey);
        item.setItemMeta(meta);
        return item;
    }

    public boolean isMagicPickaxe(ItemStack item) {
        if (item == null || item.getType() != Material.NETHERITE_PICKAXE || !item.hasItemMeta()) return false;
        ItemMeta meta = item.getItemMeta();

        Byte tag = meta.getPersistentDataContainer().get(magicPickaxeKey, PersistentDataType.BYTE);
        if (tag != null && tag == (byte) 1) return true;

        // Migracja kilofow kupionych przed dodaniem PDC / leveli.
        if (java.util.Objects.equals(
                meta.displayName(),
                Text.nonItalicMini("<gradient:#a855f7:#22d3ee><bold>MAGICZNY KILOF</bold></gradient>")
        )) {
            return true;
        }

        String legacyName = ChatColor.stripColor(meta.getDisplayName());
        return legacyName != null && legacyName.startsWith("MAGICZNY KILOF");
    }

    public boolean isMagicAxe(ItemStack item) {
        if (item == null || item.getType() != Material.NETHERITE_AXE || !item.hasItemMeta()) return false;
        ItemMeta meta = item.getItemMeta();

        Byte tag = meta.getPersistentDataContainer().get(magicAxeKey, PersistentDataType.BYTE);
        if (tag != null && tag == (byte) 1) return true;

        return java.util.Objects.equals(
                meta.displayName(),
                Text.nonItalicMini("<gradient:#22c55e:#a3e635><bold>MAGICZNA SIEKIERA</bold></gradient>")
        );
    }

    public boolean isMagicTool(ItemStack item) {
        return isMagicPickaxe(item) || isMagicAxe(item);
    }

    public boolean isBrokenMagicAxe(ItemStack item) {
        if (!isMagicAxe(item)) return false;
        Byte broken = item.getItemMeta().getPersistentDataContainer()
                .get(brokenAxeKey, PersistentDataType.BYTE);
        return broken != null && broken == (byte) 1;
    }

    public boolean isBrokenMagicTool(ItemStack item) {
        return isBrokenMagicPickaxe(item) || isBrokenMagicAxe(item);
    }

    public boolean isBrokenMagicPickaxe(ItemStack item) {
        if (!isMagicPickaxe(item)) return false;
        Byte broken = item.getItemMeta().getPersistentDataContainer()
                .get(brokenPickaxeKey, PersistentDataType.BYTE);
        return broken != null && broken == (byte) 1;
    }

    public void breakMagicPickaxe(Player player, ItemStack item) {
        if (player == null || !isMagicPickaxe(item)) return;

        int level = getMagicPickaxeLevel(item);
        ItemMeta meta = item.getItemMeta();
        meta.getPersistentDataContainer().set(magicPickaxeKey, PersistentDataType.BYTE, (byte) 1);
        meta.getPersistentDataContainer().set(magicPickaxeLevelKey, PersistentDataType.INTEGER, Math.max(1, level));
        meta.getPersistentDataContainer().set(brokenPickaxeKey, PersistentDataType.BYTE, (byte) 1);

        if (meta instanceof Damageable damageable) {
            damageable.setDamage(Math.max(0, item.getType().getMaxDurability() - 1));
        }

        List<Component> lore = new ArrayList<Component>();
        lore.add(Text.nonItalicMini("<red><bold>ZNISZCZONY</bold></red>"));
        lore.add(Text.nonItalicMini("<gray>Nie moze kopac, dopoki go nie naprawisz.</gray>"));
        lore.add(Text.nonItalicMini("<yellow>/naprawkilof</yellow>"));
        meta.lore(lore);

        item.setItemMeta(meta);
        player.getInventory().setItemInMainHand(item);
        player.updateInventory();
        player.playSound(player.getLocation(), Sound.ENTITY_ITEM_BREAK, 0.9F, 0.85F);
        showBrokenPickaxeWarning(player);
    }

    public void breakMagicAxe(Player player, ItemStack item) {
        if (player == null || !isMagicAxe(item)) return;

        ItemMeta meta = item.getItemMeta();
        meta.getPersistentDataContainer().set(magicAxeKey, PersistentDataType.BYTE, (byte) 1);
        meta.getPersistentDataContainer().set(brokenAxeKey, PersistentDataType.BYTE, (byte) 1);

        if (meta instanceof Damageable damageable) {
            damageable.setDamage(Math.max(0, item.getType().getMaxDurability() - 1));
        }

        List<Component> lore = new ArrayList<Component>();
        lore.add(Text.nonItalicMini("<red><bold>ZNISZCZONA</bold></red>"));
        lore.add(Text.nonItalicMini("<gray>Nie moze scinac, dopoki jej nie naprawisz.</gray>"));
        lore.add(Text.nonItalicMini("<yellow>/naprawsiekiere</yellow>"));
        meta.lore(lore);

        item.setItemMeta(meta);
        player.getInventory().setItemInMainHand(item);
        player.updateInventory();
        player.playSound(player.getLocation(), Sound.ENTITY_ITEM_BREAK, 0.9F, 0.85F);
        showBrokenAxeWarning(player);
    }

    public void setMagicToolDurabilityAdmin(Player player, ItemStack item, int remaining) {
        if (isMagicPickaxe(item)) {
            setMagicPickaxeDurabilityAdmin(player, item, remaining);
            return;
        }
        if (!isMagicAxe(item) || player == null) return;

        int max = item.getType().getMaxDurability();
        int clamped = Math.max(0, Math.min(max, remaining));

        if (clamped <= 0) {
            breakMagicAxe(player, item);
            return;
        }

        ItemMeta meta = item.getItemMeta();
        meta.getPersistentDataContainer().set(magicAxeKey, PersistentDataType.BYTE, (byte) 1);
        meta.getPersistentDataContainer().remove(brokenAxeKey);

        if (meta instanceof Damageable damageable) {
            damageable.setDamage(Math.max(0, max - clamped));
        }

        meta.lore(null);
        item.setItemMeta(meta);
        player.getInventory().setItemInMainHand(item);
        player.updateInventory();
    }

    public void setMagicPickaxeDurabilityAdmin(Player player, ItemStack item, int remaining) {
        if (player == null || !isMagicPickaxe(item)) return;

        int max = item.getType().getMaxDurability();
        int clamped = Math.max(0, Math.min(max, remaining));

        if (clamped <= 0) {
            breakMagicPickaxe(player, item);
            return;
        }

        ItemMeta meta = item.getItemMeta();
        meta.getPersistentDataContainer().set(magicPickaxeKey, PersistentDataType.BYTE, (byte) 1);
        meta.getPersistentDataContainer().remove(brokenPickaxeKey);

        if (meta instanceof Damageable damageable) {
            damageable.setDamage(Math.max(0, max - clamped));
        }

        meta.lore(null);
        item.setItemMeta(meta);
        applyMagicPickaxeLevel(item, getMagicPickaxeLevel(item));
        player.getInventory().setItemInMainHand(item);
        player.updateInventory();
    }

    public void showBrokenPickaxeWarning(Player player) {
        if (player == null) return;
        player.sendTitle(
                ChatColor.RED + "" + ChatColor.BOLD + "KILOF ZNISZCZONY",
                ChatColor.YELLOW + "Napraw go komenda " + ChatColor.GOLD + "/naprawkilof",
                0,
                30,
                8
        );
        player.playSound(player.getLocation(), Sound.BLOCK_ANVIL_LAND, 0.35F, 1.45F);
    }

    public void showBrokenAxeWarning(Player player) {
        if (player == null) return;
        player.sendTitle(
                ChatColor.RED + "" + ChatColor.BOLD + "SIEKIERA ZNISZCZONA",
                ChatColor.YELLOW + "Napraw ja komenda " + ChatColor.GOLD + "/naprawsiekiere",
                0,
                30,
                8
        );
        player.playSound(player.getLocation(), Sound.BLOCK_ANVIL_LAND, 0.35F, 1.45F);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void blockBrokenMagicToolDamage(BlockDamageEvent event) {
        ItemStack held = event.getPlayer().getInventory().getItemInMainHand();
        if (!isBrokenMagicTool(held)) return;

        event.setCancelled(true);
        if (isBrokenMagicAxe(held)) showBrokenAxeWarning(event.getPlayer());
        else showBrokenPickaxeWarning(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void blockBrokenMagicToolBreak(BlockBreakEvent event) {
        ItemStack held = event.getPlayer().getInventory().getItemInMainHand();
        if (!isBrokenMagicTool(held)) return;

        event.setCancelled(true);
        event.setExpToDrop(0);
        if (isBrokenMagicAxe(held)) showBrokenAxeWarning(event.getPlayer());
        else showBrokenPickaxeWarning(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void preserveMagicTool(PlayerItemDamageEvent event) {
        ItemStack item = event.getItem();
        if (!isMagicTool(item)) return;

        if (isBrokenMagicTool(item)) {
            event.setCancelled(true);
            return;
        }

        ItemMeta meta = item.getItemMeta();
        if (!(meta instanceof Damageable damageable)) return;

        int max = item.getType().getMaxDurability();
        if (max <= 0) return;

        if (damageable.getDamage() + Math.max(1, event.getDamage()) >= max) {
            event.setCancelled(true);
            if (isMagicAxe(item)) breakMagicAxe(event.getPlayer(), item);
            else breakMagicPickaxe(event.getPlayer(), item);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void blockVanillaAnvilRepair(PrepareAnvilEvent event) {
        ItemStack first = event.getInventory().getFirstItem();
        ItemStack second = event.getInventory().getSecondItem();
        if (isMagicTool(first) || isMagicTool(second)) {
            event.setResult(null);
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        boolean axeCommand = command.getName().equalsIgnoreCase("naprawsiekiere");
        boolean pickaxeCommand = command.getName().equalsIgnoreCase("naprawkilof");
        if (!axeCommand && !pickaxeCommand) return false;

        if (!(sender instanceof Player player)) {
            sender.sendMessage("Ta komenda jest tylko dla graczy.");
            return true;
        }

        ItemStack item = player.getInventory().getItemInMainHand();
        boolean correctTool = axeCommand ? isMagicAxe(item) : isMagicPickaxe(item);

        if (!correctTool) {
            player.sendMessage(
                    ChatColor.RED + "Musisz trzymac "
                            + (axeCommand ? "MAGICZNA SIEKIERE" : "MAGICZNY KILOF")
                            + " w rece."
            );
            return true;
        }

        ItemMeta currentMeta = item.getItemMeta();
        int currentDamage = currentMeta instanceof Damageable damageable
                ? Math.max(0, damageable.getDamage())
                : 0;

        boolean broken = axeCommand
                ? isBrokenMagicAxe(item)
                : isBrokenMagicPickaxe(item);

        if (!broken && currentDamage <= 0) {
            player.sendMessage(
                    ChatColor.YELLOW + "To narzedzie ma juz pelna wytrzymalosc."
            );
            return true;
        }

        int emeraldCost = 32;
        int levelCost = 30;

        if (count(player, Material.EMERALD) < emeraldCost) {
            player.sendMessage(ChatColor.RED + "Naprawa wymaga " + ChatColor.GREEN + emeraldCost
                    + " emeraldow" + ChatColor.RED + ".");
            return true;
        }

        if (player.getLevel() < levelCost) {
            player.sendMessage(ChatColor.RED + "Naprawa wymaga " + ChatColor.GOLD + levelCost
                    + " poziomow EXP" + ChatColor.RED + ".");
            return true;
        }

        take(player, Material.EMERALD, emeraldCost);
        player.setLevel(player.getLevel() - levelCost);

        ItemMeta meta = item.getItemMeta();
        if (axeCommand) {
            meta.getPersistentDataContainer().set(magicAxeKey, PersistentDataType.BYTE, (byte) 1);
            meta.getPersistentDataContainer().remove(brokenAxeKey);
        } else {
            meta.getPersistentDataContainer().set(magicPickaxeKey, PersistentDataType.BYTE, (byte) 1);
            meta.getPersistentDataContainer().remove(brokenPickaxeKey);
        }

        if (meta instanceof Damageable damageable) damageable.setDamage(0);
        meta.lore(new ArrayList<Component>());
        item.setItemMeta(meta);

        if (pickaxeCommand) {
            applyMagicPickaxeLevel(item, getMagicPickaxeLevel(item));
        }

        player.getInventory().setItemInMainHand(item);
        player.updateInventory();
        player.playSound(player.getLocation(), Sound.BLOCK_ANVIL_USE, 1.0F, 1.15F);
        player.sendTitle(
                ChatColor.GREEN + "" + ChatColor.BOLD
                        + (axeCommand ? "SIEKIERA NAPRAWIONA" : "KILOF NAPRAWIONY"),
                ChatColor.GRAY + "Koszt: " + ChatColor.GREEN + emeraldCost + " emeraldow"
                        + ChatColor.DARK_GRAY + " + " + ChatColor.GOLD + levelCost + " lvli",
                5,
                35,
                10
        );
        return true;
    }

    private int pickaxePrice() {
        return Math.max(
                1,
                plugin.getConfig().getInt(
                        "safe-zone-trader.magic-pickaxe-price-diamonds",
                        32
                )
        );
    }

    private int axePrice() {
        return Math.max(
                1,
                plugin.getConfig().getInt(
                        "safe-zone-trader.magic-axe-price-diamonds",
                        32
                )
        );
    }

    private int count(Player player, Material material) {
        int total = 0;
        for (ItemStack stack : player.getInventory().getContents()) {
            if (stack != null && stack.getType() == material) total += stack.getAmount();
        }
        return total;
    }

    private void take(Player player, Material material, int amount) {
        ItemStack[] contents = player.getInventory().getContents();
        for (int i = 0; i < contents.length && amount > 0; i++) {
            ItemStack stack = contents[i];
            if (stack == null || stack.getType() != material) continue;

            int take = Math.min(amount, stack.getAmount());
            amount -= take;
            int left = stack.getAmount() - take;
            if (left <= 0) contents[i] = null;
            else stack.setAmount(left);
        }
        player.getInventory().setContents(contents);
        player.updateInventory();
    }

    private ItemStack item(Material material, String name, String... loreLines) {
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

    private static final class TraderHolder implements InventoryHolder {
        private final Inventory inventory = Bukkit.createInventory(this, 27, SHOP_TITLE);

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
}
