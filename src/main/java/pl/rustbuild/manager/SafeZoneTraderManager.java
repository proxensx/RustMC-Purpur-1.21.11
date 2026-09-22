package pl.rustbuild.manager;

import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.enchantments.Enchantment;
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

public final class SafeZoneTraderManager implements Listener {

    private static final String SHOP_TITLE =
            ChatColor.DARK_GRAY + "Safe Zone " + ChatColor.GOLD + "» " + ChatColor.YELLOW + "Handlarz";
    private static final int PICKAXE_SLOT = 13;

    private final RustBuildPlugin plugin;
    private final NamespacedKey vendorKey;
    private final NamespacedKey hologramKey;

    private Villager vendor;
    private TextDisplay hologram;

    public SafeZoneTraderManager(RustBuildPlugin plugin) {
        this.plugin = plugin;
        this.vendorKey = new NamespacedKey(plugin, "safezone_trader");
        this.hologramKey = new NamespacedKey(plugin, "safezone_trader_hologram");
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
            v.customName(Text.mini("<gradient:#f59e0b:#fde047><bold>HANDLARZ</bold></gradient>"));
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
            display.text(Text.mini(
                    "<gradient:#f59e0b:#fde047><bold>HANDLARZ NARZEDZI</bold></gradient>\n"
                            + "<aqua>MAGICZNY KILOF</aqua>\n"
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

        int price = price();
        ItemStack pickaxe = createMagicPickaxe();
        ItemMeta meta = pickaxe.getItemMeta();
        List<Component> lore = new ArrayList<Component>();
        lore.add(Text.mini("<gray>Efficiency <light_purple>VI</light_purple></gray>"));
        lore.add(Text.mini("<gray>Unbreaking <white>I</white></gray>"));
        lore.add(Text.mini("<gray>Fortune <aqua>I</aqua></gray>"));
        lore.add(Component.empty());
        lore.add(Text.mini("<gray>Cena: <aqua><bold>" + price + "x DIAMENT</bold></aqua></gray>"));
        lore.add(Text.mini("<yellow>Kliknij, aby kupic</yellow>"));
        meta.lore(lore);
        pickaxe.setItemMeta(meta);
        inv.setItem(PICKAXE_SLOT, pickaxe);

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
        if (event.getRawSlot() != PICKAXE_SLOT) return;

        int price = price();
        if (count(player, Material.DIAMOND) < price) {
            player.sendMessage(ChatColor.RED + "Potrzebujesz " + ChatColor.AQUA + price
                    + " diamentow" + ChatColor.RED + ", aby kupic MAGICZNY KILOF.");
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.8F, 0.7F);
            return;
        }

        take(player, Material.DIAMOND, price);
        Map<Integer, ItemStack> left = player.getInventory().addItem(createMagicPickaxe());
        for (ItemStack item : left.values()) {
            player.getWorld().dropItemNaturally(player.getLocation(), item);
        }

        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1.0F, 1.25F);
        player.sendMessage(ChatColor.GREEN + "Kupiles " + ChatColor.AQUA + "MAGICZNY KILOF"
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
        meta.displayName(Text.mini("<gradient:#a855f7:#22d3ee><bold>MAGICZNY KILOF</bold></gradient>"));
        meta.addEnchant(Enchantment.EFFICIENCY, 6, true);
        meta.addEnchant(Enchantment.UNBREAKING, 1, true);
        meta.addEnchant(Enchantment.FORTUNE, 1, true);
        item.setItemMeta(meta);
        return item;
    }

    private int price() {
        return Math.max(1, plugin.getConfig().getInt("safe-zone-trader.magic-pickaxe-price-diamonds", 32));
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
        meta.displayName(Text.mini(name));
        if (loreLines.length > 0) {
            List<Component> lore = new ArrayList<Component>();
            for (String line : loreLines) lore.add(Text.mini(line));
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
