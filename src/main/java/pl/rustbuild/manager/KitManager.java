package pl.rustbuild.manager;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import pl.rustbuild.RustBuildPlugin;
import pl.rustbuild.util.ActionBar;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Proste Rustowe GUI kitow. */
public final class KitManager implements Listener, CommandExecutor {

    private static final String TITLE = ChatColor.DARK_GRAY + "Zestawy " + ChatColor.GOLD + "RustMC";
    private static final long START_COOLDOWN_MS = 30L * 60L * 1000L;
    private static final long VIP_COOLDOWN_MS = 30L * 60L * 1000L;

    private final RustBuildPlugin plugin;
    private final Map<UUID, Long> startCooldowns = new HashMap<UUID, Long>();
    private final Map<UUID, Long> vipCooldowns = new HashMap<UUID, Long>();

    public KitManager(RustBuildPlugin plugin) {
        this.plugin = plugin;
        load();
    }

    public void open(Player player) {
        KitHolder holder = new KitHolder();
        Inventory inv = holder.getInventory();

        ItemStack filler = item(Material.BLACK_STAINED_GLASS_PANE, " ", null);
        for (int i = 0; i < inv.getSize(); i++) inv.setItem(i, filler);

        long left = remaining(player);
        List<String> startLore = new ArrayList<String>();
        startLore.add(ChatColor.GRAY + "Zawartosc:");
        startLore.add(ChatColor.WHITE + "• 1x Drewniana siekiera");
        startLore.add(ChatColor.WHITE + "• 64x Pumpkin Pie");
        startLore.add("");
        if (left <= 0L) {
            startLore.add(ChatColor.GREEN + "DOSTEPNY");
            startLore.add(ChatColor.YELLOW + "Kliknij, aby odebrac.");
        } else {
            startLore.add(ChatColor.RED + "COOLDOWN: " + formatTime(left));
            startLore.add(ChatColor.GRAY + "Kit odnawia sie co 30 minut.");
        }
        inv.setItem(11, item(Material.WOODEN_AXE, ChatColor.GREEN + "Kit START", startLore));

        long vipLeft = remainingVip(player);
        List<String> vipLore = new ArrayList<String>();
        vipLore.add(ChatColor.GRAY + "Zawartosc:");
        vipLore.add(ChatColor.WHITE + "• Diamentowy miecz " + ChatColor.LIGHT_PURPLE + "Sharpness V, Unbreaking III");
        vipLore.add(ChatColor.WHITE + "• Diamentowy helm " + ChatColor.AQUA + "Protection III, Unbreaking III");
        vipLore.add(ChatColor.WHITE + "• Diamentowy napierśnik " + ChatColor.AQUA + "Protection III, Unbreaking III");
        vipLore.add(ChatColor.WHITE + "• Diamentowe spodnie " + ChatColor.AQUA + "Protection III, Unbreaking III");
        vipLore.add(ChatColor.WHITE + "• Diamentowe buty " + ChatColor.AQUA + "Protection III, Unbreaking III");
        vipLore.add("");

        if (!player.hasPermission("rustbuild.vip")) {
            vipLore.add(ChatColor.RED + "WYMAGA RANGI VIP");
        } else if (vipLeft <= 0L) {
            vipLore.add(ChatColor.GREEN + "DOSTEPNY");
            vipLore.add(ChatColor.YELLOW + "Kliknij, aby odebrac.");
        } else {
            vipLore.add(ChatColor.RED + "COOLDOWN: " + formatTime(vipLeft));
            vipLore.add(ChatColor.GRAY + "Kit odnawia sie co 30 minut.");
        }

        inv.setItem(15, item(
                Material.DIAMOND_SWORD,
                ChatColor.LIGHT_PURPLE + "Kit VIP",
                vipLore
        ));

        player.openInventory(inv);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage("Ta komenda jest tylko dla graczy.");
            return true;
        }
        open((Player) sender);
        return true;
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player)) return;
        if (!(event.getView().getTopInventory().getHolder() instanceof KitHolder)) return;

        event.setCancelled(true);
        if (event.getRawSlot() < 0 || event.getRawSlot() >= event.getView().getTopInventory().getSize()) return;

        Player player = (Player) event.getWhoClicked();

        if (event.getRawSlot() == 11) {
            claimStart(player);
            return;
        }

        if (event.getRawSlot() == 15) {
            claimVip(player);
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof KitHolder) {
            event.setCancelled(true);
        }
    }

    private void claimStart(Player player) {
        long left = remaining(player);
        if (left > 0L) {
            ActionBar.send(
                    player,
                    ChatColor.RED + "Kit START bedzie dostepny za " + ChatColor.WHITE + formatTime(left)
            );
            open(player);
            return;
        }

        give(player, new ItemStack(Material.WOODEN_AXE, 1));
        give(player, new ItemStack(Material.PUMPKIN_PIE, 64));

        startCooldowns.put(player.getUniqueId(), System.currentTimeMillis() + START_COOLDOWN_MS);
        save();

        player.closeInventory();
        ActionBar.send(player, ChatColor.GREEN + "Odebrales Kit START. " + ChatColor.GRAY + "Ponowny odbior mozliwy za 30 minut.");
    }

    private long remaining(Player player) {
        Long until = startCooldowns.get(player.getUniqueId());
        if (until == null) return 0L;

        long left = until - System.currentTimeMillis();
        if (left <= 0L) {
            startCooldowns.remove(player.getUniqueId());
            return 0L;
        }
        return left;
    }

    private long remainingVip(Player player) {
        Long until = vipCooldowns.get(player.getUniqueId());
        if (until == null) return 0L;

        long left = until - System.currentTimeMillis();
        if (left <= 0L) {
            vipCooldowns.remove(player.getUniqueId());
            return 0L;
        }
        return left;
    }

    private void claimVip(Player player) {
        if (!player.hasPermission("rustbuild.vip")) {
            ActionBar.send(player, ChatColor.RED + "Ten zestaw wymaga rangi VIP.");
            return;
        }

        long left = remainingVip(player);
        if (left > 0L) {
            ActionBar.send(
                    player,
                    ChatColor.RED + "Kit VIP bedzie dostepny za " + ChatColor.WHITE + formatTime(left)
            );
            open(player);
            return;
        }

        give(player, vipSword());
        give(player, vipArmor(Material.DIAMOND_HELMET));
        give(player, vipArmor(Material.DIAMOND_CHESTPLATE));
        give(player, vipArmor(Material.DIAMOND_LEGGINGS));
        give(player, vipArmor(Material.DIAMOND_BOOTS));

        vipCooldowns.put(player.getUniqueId(), System.currentTimeMillis() + VIP_COOLDOWN_MS);
        save();

        player.closeInventory();
        ActionBar.send(player, ChatColor.LIGHT_PURPLE + "Odebrales Kit VIP. "
                + ChatColor.GRAY + "Ponowny odbior mozliwy za 30 minut.");
    }

    private ItemStack vipSword() {
        ItemStack sword = new ItemStack(Material.DIAMOND_SWORD);
        sword.addUnsafeEnchantment(Enchantment.SHARPNESS, 5);
        sword.addUnsafeEnchantment(Enchantment.UNBREAKING, 3);
        return sword;
    }

    private ItemStack vipArmor(Material material) {
        ItemStack armor = new ItemStack(material);
        armor.addUnsafeEnchantment(Enchantment.PROTECTION, 3);
        armor.addUnsafeEnchantment(Enchantment.UNBREAKING, 3);
        return armor;
    }

    private String formatTime(long millis) {
        long total = Math.max(0L, (millis + 999L) / 1000L);
        long minutes = total / 60L;
        long seconds = total % 60L;
        return String.format("%02d:%02d", minutes, seconds);
    }

    private void give(Player player, ItemStack item) {
        Map<Integer, ItemStack> left = player.getInventory().addItem(item);
        for (ItemStack stack : left.values()) {
            player.getWorld().dropItemNaturally(player.getLocation(), stack);
        }
    }

    private ItemStack item(Material material, String name, List<String> lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(name);
        if (lore != null) meta.setLore(lore);
        item.setItemMeta(meta);
        return item;
    }

    private File file() {
        return new File(plugin.getDataFolder(), "kit-cooldowns.yml");
    }

    public void save() {
        YamlConfiguration yaml = new YamlConfiguration();
        long now = System.currentTimeMillis();
        for (Map.Entry<UUID, Long> entry : startCooldowns.entrySet()) {
            if (entry.getValue() > now) {
                yaml.set("cooldowns." + entry.getKey().toString() + ".start", entry.getValue());
            }
        }
        for (Map.Entry<UUID, Long> entry : vipCooldowns.entrySet()) {
            if (entry.getValue() > now) {
                yaml.set("cooldowns." + entry.getKey().toString() + ".vip", entry.getValue());
            }
        }

        try {
            plugin.getDataFolder().mkdirs();
            yaml.save(file());
        } catch (IOException ex) {
            plugin.getLogger().warning("Nie mozna zapisac kit-cooldowns.yml: " + ex.getMessage());
        }
    }

    private void load() {
        File file = file();
        if (!file.exists()) return;

        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection section = yaml.getConfigurationSection("cooldowns");
        if (section == null) return;

        long now = System.currentTimeMillis();
        for (String id : section.getKeys(false)) {
            try {
                UUID uuid = UUID.fromString(id);
                long until = yaml.getLong("cooldowns." + id + ".start", 0L);
                if (until > now) startCooldowns.put(uuid, until);

                long vipUntil = yaml.getLong("cooldowns." + id + ".vip", 0L);
                if (vipUntil > now) vipCooldowns.put(uuid, vipUntil);
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    private static final class KitHolder implements InventoryHolder {
        private final Inventory inventory;

        private KitHolder() {
            this.inventory = Bukkit.createInventory(this, 27, TITLE);
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
}
