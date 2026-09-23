package pl.rustbuild.manager;

import pl.rustbuild.RustBuildPlugin;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.persistence.PersistentDataType;
import pl.rustbuild.util.Text;
import org.bukkit.configuration.file.YamlConfiguration;
import java.io.File;
import java.util.*;

public final class BlueprintManager implements Listener, CommandExecutor, TabCompleter {
    public static final String TITLE = ChatColor.GOLD + "Schematy "
            + ChatColor.DARK_GRAY + "» "
            + ChatColor.YELLOW + "Postep";
    private static final int GUI_SIZE = 54;
    private static final int ITEMS_PER_PAGE = 45; // 5 pelnych rzedow
    private static final int PREV_SLOT = 45;
    private static final int NEXT_SLOT = 53;
    private final RustBuildPlugin plugin;
    private final File file;
    private final NamespacedKey blueprintKey;
    private final Map<UUID, Set<String>> learned = new HashMap<UUID, Set<String>>();
    private final LinkedHashMap<String, Blueprint> blueprints = new LinkedHashMap<String, Blueprint>();

    public BlueprintManager(RustBuildPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "blueprints.yml");
        this.blueprintKey = new NamespacedKey(plugin, "blueprint_id");
        add("iron_pickaxe", "Zelazny Kilof", Material.IRON_PICKAXE, 15.0);
        add("iron_axe", "Zelazna Siekiera", Material.IRON_AXE, 15.0);
        add("diamond_pickaxe", "Diamentowy Kilof", Material.DIAMOND_PICKAXE, 3.0);
        add("diamond_axe", "Diamentowa Siekiera", Material.DIAMOND_AXE, 3.0);
        add("wood_hoe", "Drewniana Motyka", Material.WOODEN_HOE, 18.0);
        add("stone_hoe", "Kamienna Motyka", Material.STONE_HOE, 15.0);
        add("iron_hoe", "Zelazna Motyka", Material.IRON_HOE, 10.0);
        add("diamond_hoe", "Diamentowa Motyka", Material.DIAMOND_HOE, 3.0);
        add("iron_sword", "Zelazny Miecz", Material.IRON_SWORD, 12.0);
        add("diamond_sword", "Diamentowy Miecz", Material.DIAMOND_SWORD, 2.0);
        add("bow", "Luk", Material.BOW, 10.0);
        add("arrows", "Strzala", Material.ARROW, 12.0);
        add("iron_helmet", "Zelazny Helm", Material.IRON_HELMET, 5.0);
        add("iron_chestplate", "Zelazny Napiersnik", Material.IRON_CHESTPLATE, 5.0);
        add("iron_leggings", "Zelazne Spodnie", Material.IRON_LEGGINGS, 5.0);
        add("iron_boots", "Zelazne Buty", Material.IRON_BOOTS, 5.0);
        add("diamond_helmet", "Diamentowy Helm", Material.DIAMOND_HELMET, 1.9);
        add("diamond_chestplate", "Diamentowy Napiersnik", Material.DIAMOND_CHESTPLATE, 1.9);
        add("diamond_leggings", "Diamentowe Spodnie", Material.DIAMOND_LEGGINGS, 1.9);
        add("diamond_boots", "Diamentowe Buty", Material.DIAMOND_BOOTS, 1.9);
        add("c4", "C4", Material.TNT, 0.4);
        add("golden_apple", "Golden Apple", Material.GOLDEN_APPLE, 2.0);
        add("enchanted_golden_apple", "Enchanted Golden Apple", Material.ENCHANTED_GOLDEN_APPLE, 0.35);
        add("enchanting_table", "Enchanting Table", Material.ENCHANTING_TABLE, 2.5);
        add("anvil", "Kowadlo", Material.ANVIL, 4.0);
        add("door", "Drzwi", Material.IRON_DOOR, 6.0);
        add("small_rock", "Mala Skalka", Material.POLISHED_GRANITE, 4.5);
        add("large_rock", "Duza Skalka", Material.POLISHED_ANDESITE, 2.5);
        add("bed", "Lozko", Material.RED_BED, 6.0);
        add("research_table", "Stol Badawczy", Material.LECTERN, 3.5);

        // Kazdy enchant dostepny w naszym Enchanting Table ma OSOBNY schemat.
        // Mozna go znalezc w barylkach lub zbadac odpowiednia enchanted book.
        add("enchant_protection", "Enchant: Protection", Material.ENCHANTED_BOOK, 0.90);
        add("enchant_unbreaking", "Enchant: Unbreaking", Material.ENCHANTED_BOOK, 0.90);
        add("enchant_sharpness", "Enchant: Sharpness", Material.ENCHANTED_BOOK, 0.75);
        add("enchant_fire_aspect", "Enchant: Fire Aspect", Material.ENCHANTED_BOOK, 0.65);
        add("enchant_knockback", "Enchant: Knockback", Material.ENCHANTED_BOOK, 0.75);
        add("enchant_efficiency", "Enchant: Efficiency", Material.ENCHANTED_BOOK, 0.75);
        add("enchant_fortune", "Enchant: Fortune", Material.ENCHANTED_BOOK, 0.50);
        add("enchant_power", "Enchant: Power", Material.ENCHANTED_BOOK, 0.75);
        add("enchant_punch", "Enchant: Punch", Material.ENCHANTED_BOOK, 0.60);
        load();
    }
    private void add(String id,String name,Material icon,double chance){ blueprints.put(id,new Blueprint(id,name,icon,chance)); }
    public Collection<Blueprint> all(){ return blueprints.values(); }
    public Blueprint get(String id){ return blueprints.get(normalize(id)); }
    public Blueprint forItem(ItemStack item) {
        if (item == null || item.getType() == Material.AIR) return null;
        if (item.getType() == Material.ENCHANTED_BOOK) {
            if (!(item.getItemMeta() instanceof EnchantmentStorageMeta stored)) return null;
            for (Enchantment enchant : stored.getStoredEnchants().keySet()) {
                Blueprint blueprint = blueprints.get("enchant_" + enchant.getKey().value());
                if (blueprint != null) return blueprint;
            }
            return null;
        }
        for (Blueprint b : blueprints.values()) {
            if (b.icon == item.getType()) return b;
        }
        return null;
    }
    public boolean hasLearned(Player p, Blueprint b) {
        return b != null && learned(p.getUniqueId()).contains(b.id);
    }

    public boolean hasLearnedId(Player player, String id) {
        return player != null && id != null
                && learned(player.getUniqueId()).contains(normalize(id));
    }
    public boolean isUnlocked(Player p, String recipeName) {
        String id = idForRecipe(recipeName);
        return id == null || learned(p.getUniqueId()).contains(id);
    }
    public String idForRecipe(String n) {
        for(Blueprint b:blueprints.values()) if(b.name.equalsIgnoreCase(n)) return b.id;
        return null;
    }
    private Set<String> learned(UUID id){ Set<String>s=learned.get(id); if(s==null){s=new HashSet<String>();learned.put(id,s);} return s; }
    public ItemStack createBlueprint(Blueprint b) {
        ItemStack it=new ItemStack(Material.BOOK); ItemMeta m=it.getItemMeta();
        m.displayName(Text.mini("<gradient:#22d3ee:#60a5fa><bold>Schemat:</bold></gradient> <white>"+b.name+"</white>"));
        m.lore(Arrays.asList(
                Text.mini("<gray>PPM, aby nauczyc sie schematu</gray>"),
                Text.mini("<dark_gray>ID: "+b.id+"</dark_gray>")));
        m.getPersistentDataContainer().set(blueprintKey, PersistentDataType.STRING, b.id);
        it.setItemMeta(m); return it;
    }
    public Blueprint random(Random r) {
        double total=0; for(Blueprint b:blueprints.values()) total+=b.chance;
        double x=r.nextDouble()*total; for(Blueprint b:blueprints.values()){x-=b.chance;if(x<=0)return b;} return blueprints.values().iterator().next();
    }
    @EventHandler(priority=EventPriority.HIGHEST, ignoreCancelled=false)
    public void use(PlayerInteractEvent e){
        if(e.getAction()!=org.bukkit.event.block.Action.RIGHT_CLICK_AIR && e.getAction()!=org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK)return;
        ItemStack it=e.getItem(); Blueprint b=fromItem(it); if(b==null)return; e.setCancelled(true);
        Player p=e.getPlayer(); if(learned(p.getUniqueId()).contains(b.id)){p.sendMessage(ChatColor.RED+"Ten schemat masz juz odblokowany.");return;}
        learned(p.getUniqueId()).add(b.id); if(it.getAmount()<=1)p.getInventory().setItemInMainHand(new ItemStack(Material.AIR)); else it.setAmount(it.getAmount()-1);
        p.updateInventory(); save(); p.playSound(p.getLocation(), org.bukkit.Sound.ENTITY_PLAYER_LEVELUP,1f,1.2f);
        p.sendMessage(ChatColor.GREEN+"Odblokowano schemat: "+ChatColor.GOLD+b.name+ChatColor.GREEN+"!");
    }
    private Blueprint fromItem(ItemStack it){
        if(it==null||!it.hasItemMeta())return null;
        // Nowe schematy sa BOOK. PAPER zostaje tylko jako migracja starych itemow.
        if(it.getType()!=Material.BOOK && it.getType()!=Material.PAPER)return null;
        ItemMeta meta=it.getItemMeta();
        String id=meta.getPersistentDataContainer().get(blueprintKey, PersistentDataType.STRING);
        if(id!=null)return get(id);
        // Zgodnosc ze schematami utworzonymi przez wersje 1.8.8.
        if(meta.getLore()!=null)for(String l:meta.getLore()){String s=ChatColor.stripColor(l);if(s.startsWith("SCHEMAT:"))return get(s.substring(8));}
        return null;
    }
    public void open(Player p) {
        open(p, 0);
    }

    private void open(Player p, int requestedPage) {
        Set<String> own = learned(p.getUniqueId());

        int unlocked = 0;
        for (Blueprint blueprint : blueprints.values()) {
            if (own.contains(blueprint.id)) unlocked++;
        }

        int total = blueprints.size();
        int pages = Math.max(1, (int) Math.ceil(total / (double) ITEMS_PER_PAGE));
        int page = Math.max(0, Math.min(pages - 1, requestedPage));

        String title = TITLE
                + ChatColor.DARK_GRAY + " ("
                + ChatColor.GREEN + unlocked
                + ChatColor.GRAY + "/"
                + ChatColor.WHITE + total
                + ChatColor.DARK_GRAY + ")";

        BlueprintMenuHolder holder = new BlueprintMenuHolder(page, title);
        Inventory inv = holder.getInventory();

        List<Blueprint> all = new ArrayList<Blueprint>(blueprints.values());
        int from = page * ITEMS_PER_PAGE;
        int to = Math.min(all.size(), from + ITEMS_PER_PAGE);

        /*
         * Pierwsza strona ma dwa pionowe "manekiny" zbroi:
         * IRON i DIAMOND: helm -> chest -> legs -> boots dokladnie nad soba.
         * Reszta schematow wypelnia wolne miejsca, a ostatnia porcja w rzedzie
         * jest centrowana. Kolejne strony sa juz czystym, centrowanym gridem.
         */
        List<Blueprint> pageItems =
                new ArrayList<Blueprint>(all.subList(from, to));
        Set<Integer> usedSlots = new HashSet<Integer>();
        List<Blueprint> remainingItems = new ArrayList<Blueprint>();

        for (Blueprint blueprint : pageItems) {
            int preferred = page == 0
                    ? preferredArmorSlot(blueprint.id)
                    : -1;

            if (preferred >= 0) {
                putBlueprintIcon(inv, preferred, blueprint, own);
                usedSlots.add(preferred);
            } else {
                remainingItems.add(blueprint);
            }
        }

        int itemIndex = 0;
        for (int row = 0; row < 5 && itemIndex < remainingItems.size(); row++) {
            List<Integer> free = new ArrayList<Integer>();

            for (int col = 0; col < 9; col++) {
                int slot = row * 9 + col;
                if (!usedSlots.contains(slot)) free.add(slot);
            }

            int remaining = remainingItems.size() - itemIndex;
            int count = Math.min(free.size(), remaining);

            // Jezeli to ostatnia niepelna porcja, bierzemy srodkowe wolne sloty.
            int start = remaining <= free.size()
                    ? Math.max(0, (free.size() - count) / 2)
                    : 0;

            for (int i = 0; i < count; i++) {
                Blueprint blueprint = remainingItems.get(itemIndex++);
                int slot = free.get(start + i);
                putBlueprintIcon(inv, slot, blueprint, own);
                usedSlots.add(slot);
            }
        }

        // Dolny rzad jest pusty poza nawigacja. Strzalki pojawiaja sie tylko
        // wtedy, gdy faktycznie istnieje poprzednia/nastepna strona.
        if (page > 0) {
            inv.setItem(
                    PREV_SLOT,
                    named(
                            Material.ARROW,
                            (byte) 0,
                            ChatColor.YELLOW + "← Poprzednia strona",
                            ChatColor.GRAY + "Strona " + page + "/" + pages
                    )
            );
        }

        if (page + 1 < pages) {
            inv.setItem(
                    NEXT_SLOT,
                    named(
                            Material.ARROW,
                            (byte) 0,
                            ChatColor.YELLOW + "Nastepna strona →",
                            ChatColor.GRAY + "Strona " + (page + 2) + "/" + pages
                    )
            );
        }

        p.openInventory(inv);
    }

    private int preferredArmorSlot(String id) {
        if ("iron_helmet".equals(id)) return 5;
        if ("iron_chestplate".equals(id)) return 14;
        if ("iron_leggings".equals(id)) return 23;
        if ("iron_boots".equals(id)) return 32;

        if ("diamond_helmet".equals(id)) return 7;
        if ("diamond_chestplate".equals(id)) return 16;
        if ("diamond_leggings".equals(id)) return 25;
        if ("diamond_boots".equals(id)) return 34;

        return -1;
    }

    private void putBlueprintIcon(
            Inventory inv,
            int slot,
            Blueprint blueprint,
            Set<String> own) {

        boolean ok = own.contains(blueprint.id);
        inv.setItem(
                slot,
                named(
                        blueprint.icon,
                        (byte) 0,
                        (ok ? ChatColor.GREEN : ChatColor.RED) + blueprint.name,
                        ok
                                ? ChatColor.GREEN + "ODBLOKOWANY"
                                : ChatColor.RED + "ZABLOKOWANY",
                        ChatColor.GRAY + "Szansa z barylki: "
                                + ChatColor.WHITE + format(blueprint.chance) + "%"
                )
        );
    }

    @EventHandler
    public void menu(InventoryClickEvent e) {
        Inventory top = e.getView().getTopInventory();
        if (!(top.getHolder() instanceof BlueprintMenuHolder holder)) return;

        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player player)) return;

        int raw = e.getRawSlot();
        if (raw < 0 || raw >= top.getSize()) return;

        if (raw == PREV_SLOT && holder.page > 0) {
            player.playSound(player.getLocation(), org.bukkit.Sound.UI_BUTTON_CLICK, 0.7F, 0.9F);
            open(player, holder.page - 1);
            return;
        }

        int pages = Math.max(
                1,
                (int) Math.ceil(blueprints.size() / (double) ITEMS_PER_PAGE)
        );

        if (raw == NEXT_SLOT && holder.page + 1 < pages) {
            player.playSound(player.getLocation(), org.bukkit.Sound.UI_BUTTON_CLICK, 0.7F, 1.2F);
            open(player, holder.page + 1);
        }
    }

    @Override public boolean onCommand(CommandSender s,Command c,String l,String[] a){
        if(!(s instanceof Player)){s.sendMessage("Tylko gracz.");return true;} Player p=(Player)s;
        if(c.getName().equalsIgnoreCase("schematy")){open(p);return true;}
        if(c.getName().equalsIgnoreCase("schemat")){
            if(!p.hasPermission("rustbuild.admin")){p.sendMessage(ChatColor.RED+"Brak uprawnien.");return true;}
            if(a.length>=1 && (a[0].equalsIgnoreCase("clear") || a[0].equalsIgnoreCase("reset"))){ learned(p.getUniqueId()).clear(); save(); p.sendMessage(ChatColor.GREEN+"Usunieto wszystkie odblokowane schematy. Mozesz testowac od nowa."); return true;}

            if(a.length >= 2 && a[0].equalsIgnoreCase("learn")) {
                if(a[1].equalsIgnoreCase("all")) {
                    int before = learned(p.getUniqueId()).size();
                    for(Blueprint bp : blueprints.values()) learned(p.getUniqueId()).add(bp.id);
                    save();
                    int added = learned(p.getUniqueId()).size() - before;
                    p.sendMessage(ChatColor.GREEN + "Nauczono wszystkich schematow. " + ChatColor.GRAY + "Nowych: " + added);
                    return true;
                }

                Blueprint bp = get(a[1]);
                if(bp == null) {
                    p.sendMessage(ChatColor.RED + "Nieznany schemat. Uzyj /schematy aby zobaczyc liste.");
                    return true;
                }

                if(!learned(p.getUniqueId()).add(bp.id)) {
                    p.sendMessage(ChatColor.YELLOW + "Ten schemat jest juz nauczony: " + ChatColor.WHITE + bp.name);
                    return true;
                }

                save();
                p.playSound(p.getLocation(), org.bukkit.Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.2f);
                p.sendMessage(ChatColor.GREEN + "Nauczono schematu: " + ChatColor.GOLD + bp.name + ChatColor.GRAY + " (" + bp.id + ")");
                return true;
            }

            if(a.length<2||!a[0].equalsIgnoreCase("give")){
                p.sendMessage(ChatColor.RED+"Uzycie: /schemat give <id|all>, /schemat learn <id|all> lub /schemat clear");
                return true;
            }
            if(a[1].equalsIgnoreCase("all")){for(Blueprint b:blueprints.values())give(p,createBlueprint(b));p.sendMessage(ChatColor.GREEN+"Dano wszystkie schematy.");return true;}
            Blueprint b=get(a[1]); if(b==null){p.sendMessage(ChatColor.RED+"Nieznany schemat. Uzyj /schematy aby zobaczyc liste.");return true;}
            give(p,createBlueprint(b));p.sendMessage(ChatColor.GREEN+"Dano schemat: "+ChatColor.GOLD+b.name);return true;
        } return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if(!command.getName().equalsIgnoreCase("schemat") || !sender.hasPermission("rustbuild.admin")) {
            return Collections.emptyList();
        }

        if(args.length == 1) {
            return complete(args[0], Arrays.asList("give", "learn", "clear"));
        }

        if(args.length == 2 && (args[0].equalsIgnoreCase("give") || args[0].equalsIgnoreCase("learn"))) {
            List<String> ids = new ArrayList<String>();
            ids.add("all");
            for(Blueprint bp : blueprints.values()) ids.add(bp.id);
            return complete(args[1], ids);
        }

        return Collections.emptyList();
    }

    private List<String> complete(String prefix, Collection<String> values) {
        String start = prefix == null ? "" : prefix.toLowerCase(Locale.ENGLISH);
        List<String> result = new ArrayList<String>();
        for(String value : values) {
            if(value.toLowerCase(Locale.ENGLISH).startsWith(start)) result.add(value);
        }
        return result;
    }
    private void give(Player p,ItemStack it){Map<Integer,ItemStack>left=p.getInventory().addItem(it);for(ItemStack x:left.values())p.getWorld().dropItemNaturally(p.getLocation(),x);}
    private String normalize(String s){return s.toLowerCase(Locale.ENGLISH).replace(' ','_').replace('-','_');}
    private String format(double d){return d==(long)d?String.valueOf((long)d):String.valueOf(d);}
    private ItemStack named(Material mat,byte data,String name,String...lore){ItemStack it=new ItemStack(mat);ItemMeta m=it.getItemMeta();m.displayName(Text.legacy(name));if(lore.length>0)m.lore(Arrays.stream(lore).map(Text::legacy).toList());it.setItemMeta(m);return it;}
    private void load(){if(!file.exists())return;YamlConfiguration y=YamlConfiguration.loadConfiguration(file);for(String u:y.getKeys(false)){try{UUID id=UUID.fromString(u);learned.put(id,new HashSet<String>(y.getStringList(u)));}catch(Exception ignored){}}}
    public void save(){try{YamlConfiguration y=new YamlConfiguration();for(Map.Entry<UUID,Set<String>>e:learned.entrySet())y.set(e.getKey().toString(),new ArrayList<String>(e.getValue()));y.save(file);}catch(Exception ex){plugin.getLogger().warning("Nie mozna zapisac blueprints.yml: "+ex.getMessage());}}
    private static final class BlueprintMenuHolder implements InventoryHolder {
        final int page;
        private final Inventory inventory;

        BlueprintMenuHolder(int page, String title) {
            this.page = page;
            this.inventory = Bukkit.createInventory(this, GUI_SIZE, title);
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    public static final class Blueprint { public final String id,name; public final Material icon; public final double chance; Blueprint(String i,String n,Material m,double c){id=i;name=n;icon=m;chance=c;} }
}
