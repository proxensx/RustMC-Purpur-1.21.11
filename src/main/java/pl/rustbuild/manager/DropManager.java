package pl.rustbuild.manager;

import pl.rustbuild.*;
import pl.rustbuild.listener.*;
import pl.rustbuild.manager.*;
import pl.rustbuild.model.*;
import pl.rustbuild.build.*;
import pl.rustbuild.util.*;
import pl.rustbuild.command.*;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.io.File;
import java.io.IOException;
import java.util.*;

public final class DropManager implements Listener, CommandExecutor {

    public static final String MAIN_TITLE = ChatColor.GOLD + "Drop " + ChatColor.DARK_GRAY + "» " + ChatColor.YELLOW + "Kategorie";
    public static final String ROCK_TITLE = ChatColor.GOLD + "Drop " + ChatColor.DARK_GRAY + "» " + ChatColor.YELLOW + "Skalka";
    public static final String TREE_TITLE = ChatColor.GOLD + "Drop " + ChatColor.DARK_GRAY + "» " + ChatColor.YELLOW + "Drzewo";
    public static final String STATION_TITLE = ChatColor.GOLD + "Drop " + ChatColor.DARK_GRAY + "» " + ChatColor.RED + "Stacja Benzynowa";

    private static final String ACTIONBAR_MESSAGES_KEY = "__ACTIONBAR_MESSAGES__";

    private final RustBuildPlugin plugin;
    private final Random random = new Random();
    private final Map<UUID, Set<String>> disabled = new HashMap<UUID, Set<String>>();

    private static final class DropDef {
        final String key;
        final String label;
        final Material material;
        final short data;
        final double chance;
        final boolean fortune;
        final boolean actionbar;

        DropDef(String key, String label, Material material, short data, double chance, boolean fortune, boolean actionbar) {
            this.key = key;
            this.label = label;
            this.material = material;
            this.data = data;
            this.chance = chance;
            this.fortune = fortune;
            this.actionbar = actionbar;
        }
    }

    private final List<DropDef> rockDrops = Arrays.asList(
            new DropDef("COBBLESTONE", "Cobblestone", Material.COBBLESTONE, (short) 0, 1.00D, true, false),
            new DropDef("COAL", "Wegiel", Material.COAL, (short) 0, 0.32D, true, true),
            new DropDef("IRON_ORE", "Iron Ore", Material.IRON_ORE, (short) 0, 0.18D, true, true),
            new DropDef("GOLD_ORE", "Gold Ore", Material.GOLD_ORE, (short) 0, 0.07D, true, true),
            new DropDef("REDSTONE", "Redstone", Material.REDSTONE, (short) 0, 0.10D, true, true),
            new DropDef("CLAY_BALL", "Clay Ball", Material.CLAY_BALL, (short) 0, 0.15D, true, true),
            new DropDef("EMERALD", "Emerald", Material.EMERALD, (short) 0, 0.025D, true, true),
            new DropDef("DIAMOND", "Diament", Material.DIAMOND, (short) 0, 0.01D, true, true)
    );

    private final List<DropDef> treeDrops = Arrays.asList(
            // Fortune na siekierze zwieksza liczbe logow z kazdego trafienia drzewa.
            new DropDef("OAK_LOG", "Oak Log", Material.OAK_LOG, (short) 0, 1.00D, true, true),
            new DropDef("APPLE", "Apple", Material.APPLE, (short) 0, 0.08D, true, true),
            new DropDef("OAK_SAPLING", "Oak Sapling", Material.OAK_SAPLING, (short) 0, 0.08D, false, true)
    );

    // Dwie linie dropu ze skalki. Diament jest bezposrednio pod cobblestone.
    private static final int[] ROCK_SLOTS = {10, 11, 12, 13, 14, 15, 16, 19};

    public DropManager(RustBuildPlugin plugin) {
        this.plugin = plugin;
        load();
    }

    public void openMain(Player p) {
        Inventory inv = Bukkit.createInventory(null, 54, MAIN_TITLE);
        fill(inv);
        inv.setItem(4, item(Material.COMPASS, ChatColor.GOLD + "DROP RUSTMC",
                Arrays.asList(ChatColor.GRAY + "Wybierz kategorie dropu ponizej.")));
        inv.setItem(20, item(Material.STONE, ChatColor.YELLOW + "Skalka", Arrays.asList(ChatColor.GRAY + "Kliknij, aby ustawic drop ze skalek")));
        inv.setItem(24, item(Material.OAK_LOG, (short) 0, ChatColor.YELLOW + "Drzewo", Arrays.asList(ChatColor.GRAY + "Kliknij, aby ustawic drop z drzew")));
        inv.setItem(22, item(Material.BARREL, ChatColor.RED + "STACJA BENZYNOWA",
                Arrays.asList(ChatColor.GRAY + "4 barylki na caly monument.",
                        ChatColor.GRAY + "Pokaz szanse i ilosci itemow.",
                        ChatColor.YELLOW + "Tego dropu nie mozna wylaczac.")));

        boolean messages = actionbarMessagesEnabled(p);
        inv.setItem(
                49,
                item(
                        messages ? Material.LIME_DYE : Material.GRAY_DYE,
                        (messages ? ChatColor.GREEN : ChatColor.RED) + "Wiadomosci o dropie",
                        Arrays.asList(
                                ChatColor.GRAY + "Teksty typu: Trafiles Diament...",
                                ChatColor.GRAY + "doklejane do actionbara HP skalki/drzewa.",
                                "",
                                messages
                                        ? ChatColor.GREEN + "WLACZONE"
                                        : ChatColor.RED + "WYLACZONE",
                                ChatColor.YELLOW + "Kliknij, aby "
                                        + (messages ? "wylaczyc" : "wlaczyc")
                        )
                )
        );

        p.openInventory(inv);
    }

    private void openStation(Player player) {
        Inventory inv = Bukkit.createInventory(null, 54, STATION_TITLE);
        fill(inv);
        int available = plugin.gasStation() == null ? 0 : plugin.gasStation().availableChests();
        int minRolls = Math.max(1, plugin.getConfig().getInt("gas-station.loot-rolls-min", 2));
        int maxRolls = Math.max(minRolls, plugin.getConfig().getInt("gas-station.loot-rolls-max", 4));

        inv.setItem(4, item(Material.BARREL,
                ChatColor.GOLD + "STACJA BENZYNOWA " + ChatColor.GRAY + "• "
                        + ChatColor.YELLOW + available + "/4",
                Arrays.asList(
                        ChatColor.GRAY + "Losowania na barylke: "
                                + ChatColor.WHITE + minRolls + "-" + maxRolls,
                        ChatColor.GRAY + "Cooldown kazdej barylki: "
                                + ChatColor.WHITE + "2 godziny",
                        ChatColor.YELLOW + "Lista informacyjna - bez przelaczania."
                )));

        List<Map<?, ?>> entries = plugin.getConfig().getMapList("gas-station.temporary-loot");
        int[] slots = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25};
        for (int i = 0; i < entries.size() && i < slots.length; i++) {
            Map<?, ?> entry = entries.get(i);
            Object raw = entry.get("material");
            if (raw == null) continue;
            Material material = Material.matchMaterial(String.valueOf(raw));
            if (material == null || !material.isItem()) continue;
            double chance = entry.get("chance") instanceof Number n ? n.doubleValue() : 1.0D;
            double perRoll = Math.max(0.0D, Math.min(1.0D, chance))
                    / Math.max(1, entries.size());
            // rollLoot first picks a random table entry and THEN tests the
            // entry's chance. Show real per-roll odds, not conditional chance.
            int cappedMaxRolls = Math.min(maxRolls, minRolls + 23);
            double perBarrel = 0.0D;
            for (int draws = minRolls; draws <= cappedMaxRolls; draws++) {
                perBarrel += 1.0D - Math.pow(1.0D - perRoll, draws);
            }
            perBarrel /= Math.max(1, cappedMaxRolls - minRolls + 1);
            int min = entry.get("min") instanceof Number n ? n.intValue() : 1;
            int max = entry.get("max") instanceof Number n ? n.intValue() : min;
            inv.setItem(slots[i], item(material,
                    ChatColor.AQUA + material.name().replace('_', ' '),
                    Arrays.asList(
                            ChatColor.GRAY + "Szansa na pojedynczy roll: "
                                    + ChatColor.YELLOW + formatChance(perRoll),
                            ChatColor.GRAY + "Szansa w barylce (srednio): "
                                    + ChatColor.YELLOW + formatChance(perBarrel),
                            ChatColor.GRAY + "Ilosc przy trafieniu: "
                                    + ChatColor.WHITE + min + "-" + max,
                            ChatColor.DARK_GRAY + "Kazde losowanie jest niezalezne."
                    )));
        }

        double four = plugin.getConfig().getDouble("gas-station.shards-four-chance", 0.06D);
        double two = plugin.getConfig().getDouble("gas-station.shards-two-chance", 0.20D);
        ItemStack doubleShards = item(Material.ECHO_SHARD, ChatColor.LIGHT_PURPLE + "ODLAMEK",
                Arrays.asList(ChatColor.GRAY + "Szansa na 2 sztuki: "
                        + ChatColor.YELLOW + formatChance(two),
                        ChatColor.DARK_GRAY + "Tylko jedno bonusowe losowanie."));
        doubleShards.setAmount(2);
        inv.setItem(30, doubleShards);

        ItemStack quadrupleShards = item(Material.ECHO_SHARD, ChatColor.LIGHT_PURPLE + "ODLAMEK",
                Arrays.asList(ChatColor.GRAY + "Szansa na 4 sztuki: "
                        + ChatColor.YELLOW + formatChance(four),
                        ChatColor.DARK_GRAY + "Wynik 4 szt. ma pierwszenstwo."));
        quadrupleShards.setAmount(4);
        inv.setItem(32, quadrupleShards);
        inv.setItem(49, item(Material.ARROW, ChatColor.RED + "Powrot",
                Arrays.asList(ChatColor.GRAY + "Wroc do kategorii dropu.")));
        player.openInventory(inv);
    }

    private void openRock(Player p) {
        Inventory inv = Bukkit.createInventory(null, 36, ROCK_TITLE);
        fill(inv);
        for (int i = 0; i < rockDrops.size() && i < ROCK_SLOTS.length; i++) {
            inv.setItem(ROCK_SLOTS[i], toggleItem(p, rockDrops.get(i)));
        }
        inv.setItem(27, categoryToggleItem(p, rockDrops, "Caly drop ze skalki"));
        inv.setItem(31, item(Material.ARROW, ChatColor.RED + "Powrot", Arrays.asList(ChatColor.GRAY + "Kliknij, aby wrocic")));
        p.openInventory(inv);
    }

    private void openTree(Player p) {
        Inventory inv = Bukkit.createInventory(null, 27, TREE_TITLE);
        fill(inv);
        inv.setItem(11, toggleItem(p, treeDrops.get(0)));
        inv.setItem(13, toggleItem(p, treeDrops.get(1)));
        inv.setItem(15, toggleItem(p, treeDrops.get(2)));
        inv.setItem(18, categoryToggleItem(p, treeDrops, "Caly drop z drzewa"));
        inv.setItem(22, item(Material.ARROW, ChatColor.RED + "Powrot", Arrays.asList(ChatColor.GRAY + "Kliknij, aby wrocic")));
        p.openInventory(inv);
    }

    private ItemStack categoryToggleItem(Player p, List<DropDef> defs, String name) {
        boolean enabled = !categoryAllDisabled(p, defs);
        List<String> lore = new ArrayList<String>();
        lore.add(ChatColor.GRAY + "Przelacza wszystkie itemy w tej kategorii.");
        lore.add(ChatColor.GRAY + "Klikniecie ustawia kazdy drop osobno.");
        lore.add("");
        lore.add(enabled ? ChatColor.GREEN + "WLACZONY" : ChatColor.RED + "WYLACZONY");
        lore.add(ChatColor.GRAY + "Kliknij, aby " + (enabled ? "wylaczyc wszystkie" : "wlaczyc wszystkie"));
        return item(Material.LEVER, (enabled ? ChatColor.GREEN : ChatColor.RED) + name, lore);
    }

    private ItemStack toggleItem(Player p, DropDef def) {
        boolean enabled = enabled(p, def.key);
        List<String> lore = new ArrayList<String>();
        lore.add(ChatColor.GRAY + "Szansa: " + ChatColor.WHITE + formatChance(def.chance));
        lore.add(ChatColor.GRAY + "Fortuna: " + (def.fortune ? ChatColor.GREEN + "TAK" : ChatColor.RED + "NIE"));
        lore.add("");
        lore.add(enabled ? ChatColor.GREEN + "✓ WLACZONY" : ChatColor.RED + "X WYLACZONY");
        lore.add(ChatColor.GRAY + "Kliknij, aby " + (enabled ? "wylaczyc" : "wlaczyc") + " drop");
        return item(def.material, def.data, (enabled ? ChatColor.GREEN : ChatColor.RED) + def.label, lore);
    }

    private String formatChance(double chance) {
        double v = chance * 100.0D;
        if (v == Math.floor(v)) return ((int) v) + "%";
        return String.format(Locale.US, "%.1f%%", v);
    }

    @EventHandler
    public void click(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player)) return;
        Player p = (Player) e.getWhoClicked();
        String title = e.getView().getTitle();
        if (!MAIN_TITLE.equals(title) && !ROCK_TITLE.equals(title)
                && !TREE_TITLE.equals(title) && !STATION_TITLE.equals(title)) return;
        e.setCancelled(true);
        if (e.getRawSlot() < 0 || e.getRawSlot() >= e.getInventory().getSize()) return;

        if (MAIN_TITLE.equals(title)) {
            if (e.getRawSlot() == 20) {
                openRock(p);
            } else if (e.getRawSlot() == 24) {
                openTree(p);
            } else if (e.getRawSlot() == 22) {
                openStation(p);
            } else if (e.getRawSlot() == 49) {
                toggleActionbarMessages(p);
                openMain(p);
            }
            return;
        }

        if (STATION_TITLE.equals(title)) {
            if (e.getRawSlot() == 49) openMain(p);
            return;
        }

        if (ROCK_TITLE.equals(title)) {
            if (e.getRawSlot() == 31) {
                openMain(p);
                return;
            }
            if (e.getRawSlot() == 27) {
                toggleCategory(p, rockDrops);
                openRock(p);
                return;
            }
            for (int i = 0; i < ROCK_SLOTS.length && i < rockDrops.size(); i++) {
                if (e.getRawSlot() == ROCK_SLOTS[i]) {
                    toggle(p, rockDrops.get(i).key);
                    openRock(p);
                    return;
                }
            }
            return;
        }

        if (TREE_TITLE.equals(title)) {
            if (e.getRawSlot() == 22) {
                openMain(p);
                return;
            }
            if (e.getRawSlot() == 18) {
                toggleCategory(p, treeDrops);
                openTree(p);
            } else if (e.getRawSlot() == 11) {
                toggle(p, "OAK_LOG");
                openTree(p);
            } else if (e.getRawSlot() == 13) {
                toggle(p, "APPLE");
                openTree(p);
            } else if (e.getRawSlot() == 15) {
                toggle(p, "OAK_SAPLING");
                openTree(p);
            }
        }
    }

    private boolean actionbarMessagesEnabled(Player p) {
        return !disabledSet(p).contains(ACTIONBAR_MESSAGES_KEY);
    }

    private void toggleActionbarMessages(Player p) {
        Set<String> set = disabledSet(p);

        if (!set.add(ACTIONBAR_MESSAGES_KEY)) {
            set.remove(ACTIONBAR_MESSAGES_KEY);
        }

        save();

        p.sendMessage(
                ChatColor.GOLD + "Wiadomosci o dropie w actionbarze: "
                        + (actionbarMessagesEnabled(p)
                        ? ChatColor.GREEN + "WLACZONE"
                        : ChatColor.RED + "WYLACZONE")
        );
    }

    private void toggle(Player p, String key) {
        Set<String> set = disabledSet(p);
        if (!set.add(key)) set.remove(key);
        save();
    }

    private void toggleCategory(Player p, List<DropDef> defs) {
        Set<String> set = disabledSet(p);
        boolean disable = !categoryAllDisabled(p, defs);
        for (DropDef def : defs) {
            if (disable) set.add(def.key);
            else set.remove(def.key);
        }
        set.remove("ALL");
        save();
    }

    private boolean categoryAllDisabled(Player p, List<DropDef> defs) {
        Set<String> set = disabledSet(p);
        for (DropDef def : defs) if (!set.contains(def.key)) return false;
        return true;
    }

    /**
     * Nadaje drop i zwraca krotki tekst do dolaczenia do wspolnego HUD-u
     * resource node. Dzieki temu komunikat "Trafiles..." nie nadpisuje HP
     * skalki/drzewa osobnym actionbarem tick pozniej.
     */
    public String handleRockDrop(Player p) {
        List<String> hits = new ArrayList<String>();

        for (DropDef def : rockDrops) {
            if (random.nextDouble() >= def.chance) continue;
            int amount = def.fortune ? fortuneAmount(p) : 1;
            boolean on = enabled(p, def.key);
            if (on) give(p, new ItemStack(def.material, amount));
            if (def.actionbar && actionbarMessagesEnabled(p)) {
                hits.add(hitText(def.label, amount, !on));
            }
        }

        return joinHits(hits);
    }

    public String handleTreeDrop(Player p) {
        List<String> hits = new ArrayList<String>();

        for (DropDef def : treeDrops) {
            if (random.nextDouble() >= def.chance) continue;
            int amount = def.fortune ? fortuneAmount(p) : 1;
            boolean on = enabled(p, def.key);
            if (on) give(p, new ItemStack(def.material, amount));
            if (def.actionbar && actionbarMessagesEnabled(p)) {
                hits.add(hitText(def.label, amount, !on));
            }
        }

        return joinHits(hits);
    }

    private String hitText(String label, int amount, boolean off) {
        return ChatColor.GOLD + "Trafiles "
                + ChatColor.WHITE + label
                + ChatColor.YELLOW + " " + amount + " szt."
                + (off ? ChatColor.RED + " (WYLACZONE)" : "");
    }

    private String joinHits(List<String> hits) {
        if (hits.isEmpty()) return null;
        StringBuilder out = new StringBuilder();
        for (String hit : hits) {
            if (out.length() > 0) out.append(ChatColor.DARK_GRAY).append(", " );
            out.append(hit);
        }
        return out.toString();
    }

    private int fortuneAmount(Player p) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (hand == null || hand.getType() == Material.AIR) return 1;
        int level = hand.getEnchantmentLevel(Enchantment.FORTUNE);
        if (level <= 0) return 1;
        return 1 + random.nextInt(level + 1);
    }

    private void give(Player p, ItemStack item) {
        Map<Integer, ItemStack> left = p.getInventory().addItem(item);
        for (ItemStack it : left.values()) p.getWorld().dropItemNaturally(p.getLocation(), it);
    }

    private boolean enabled(Player p, String key) {
        Set<String> set = disabledSet(p);
        return !set.contains(key);
    }

    private Set<String> disabledSet(Player p) {
        Set<String> set = disabled.get(p.getUniqueId());
        if (set == null) {
            set = new HashSet<String>();
            disabled.put(p.getUniqueId(), set);
        }
        return set;
    }

    private ItemStack item(Material mat, String name, List<String> lore) {
        return item(mat, (short) 0, name, lore);
    }

    private ItemStack item(Material mat, short data, String name, List<String> lore) {
        ItemStack it = new ItemStack(mat);
        ItemMeta meta = it.getItemMeta();
        meta.setDisplayName(name);
        meta.setLore(lore);
        it.setItemMeta(meta);
        return it;
    }

    private void fill(Inventory inv) {
        ItemStack glass = item(Material.BLACK_STAINED_GLASS_PANE, (short) 15, " ", Collections.<String>emptyList());
        for (int i = 0; i < inv.getSize(); i++) inv.setItem(i, glass);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage("Ta komenda jest tylko dla graczy.");
            return true;
        }
        Player p = (Player) sender;
        if (command.getName().equalsIgnoreCase("drop")) {
            openMain(p);
            return true;
        }
        if (command.getName().equalsIgnoreCase("pomoc")) {
            p.sendMessage(ChatColor.DARK_GRAY + "---------------- " + ChatColor.GOLD + "POMOC RustMC" + ChatColor.DARK_GRAY + " ----------------");
            p.sendMessage(ChatColor.YELLOW + "/drop " + ChatColor.GRAY + "- ustawienia wlasnego dropu");
            p.sendMessage(ChatColor.YELLOW + "/schematy " + ChatColor.GRAY + "- odblokowane i brakujace schematy");
            p.sendMessage(ChatColor.YELLOW + "/kit " + ChatColor.GRAY + "- zestawy (aliasy: /kits, /zestawy)");
            p.sendMessage(ChatColor.YELLOW + "/ah " + ChatColor.GRAY + "- bazar graczy (alias: /bazar)");
            p.sendMessage(ChatColor.YELLOW + "/sprzedaj " + ChatColor.GRAY + "- wystaw trzymany przedmiot na bazarze");
            p.sendMessage(ChatColor.YELLOW + "/ranking [nick] " + ChatColor.GRAY + "- ranking PvP gracza");
            p.sendMessage(ChatColor.YELLOW + "/ranking reset " + ChatColor.GRAY + "- reset statystyk za 64 emeraldy");
            p.sendMessage(ChatColor.YELLOW + "/szafy " + ChatColor.GRAY + "- lista Szaf, do ktorych masz autoryzacje");
            p.sendMessage(ChatColor.YELLOW + "/waypoint " + ChatColor.GRAY + "- ustawienia waypointow");
            p.sendMessage(ChatColor.YELLOW + "/ochrona " + ChatColor.GRAY + "- ochrona nowego gracza (30 min) / wczesniejsze wylaczenie");
            p.sendMessage(ChatColor.YELLOW + "/msg <nick> <tekst> " + ChatColor.GRAY + "- prywatna wiadomosc");
            p.sendMessage(ChatColor.YELLOW + "/r <tekst> " + ChatColor.GRAY + "- odpowiedz na ostatnie /msg");
            p.sendMessage(ChatColor.YELLOW + "/escape " + ChatColor.GRAY + "- ucieczka po 30 s bez ruchu (60 s cooldown)");
            p.sendMessage(ChatColor.YELLOW + "/kill " + ChatColor.GRAY + "- samobojstwo, kara -10 rankingu");
            p.sendMessage(ChatColor.YELLOW + "/naprawkilof " + ChatColor.GRAY + "- napraw Magiczny Kilof");
            p.sendMessage(ChatColor.YELLOW + "/naprawsiekiere " + ChatColor.GRAY + "- napraw Magiczna Siekiere");
            p.sendMessage(ChatColor.YELLOW + "/pomoc " + ChatColor.GRAY + "- lista dostepnych komend");
            p.sendMessage(ChatColor.DARK_GRAY + "------------------------------------------------");
            return true;
        }
        return false;
    }

    private File file() {
        return new File(plugin.getDataFolder(), "player-drops.yml");
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<UUID, Set<String>> en : disabled.entrySet()) {
            y.set("players." + en.getKey().toString() + ".disabled", new ArrayList<String>(en.getValue()));
        }
        try {
            plugin.getDataFolder().mkdirs();
            y.save(file());
        } catch (IOException ex) {
            plugin.getLogger().warning("Nie mozna zapisac player-drops.yml: " + ex.getMessage());
        }
    }

    private void load() {
        if (!file().exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file());
        ConfigurationSection sec = y.getConfigurationSection("players");
        if (sec == null) return;
        for (String id : sec.getKeys(false)) {
            try {
                UUID uuid = UUID.fromString(id);
                disabled.put(uuid, new HashSet<String>(y.getStringList("players." + id + ".disabled")));
            } catch (IllegalArgumentException ignored) {}
        }
    }
}
