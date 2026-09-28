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
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;

import java.util.*;

public final class CraftingManager {

    public static final String MAIN_TITLE = ChatColor.GOLD + "Crafting " + ChatColor.DARK_GRAY + "» " + ChatColor.YELLOW + "Kategorie";
    public static final String MISC_TITLE = ChatColor.GOLD + "Crafting " + ChatColor.DARK_GRAY + "» " + ChatColor.YELLOW + "Rozne";
    public static final String TOOLS_TITLE = ChatColor.GOLD + "Crafting " + ChatColor.DARK_GRAY + "» " + ChatColor.YELLOW + "Narzedzia";
    public static final String COMBAT_TITLE = ChatColor.GOLD + "Crafting " + ChatColor.DARK_GRAY + "» " + ChatColor.YELLOW + "Walka";
    public static final String AMOUNT_TITLE = ChatColor.GOLD + "Crafting " + ChatColor.DARK_GRAY + "» " + ChatColor.YELLOW + "Ilosc";
    public static final String BED_COLOR_TITLE = ChatColor.GOLD + "Crafting " + ChatColor.DARK_GRAY + "» " + ChatColor.LIGHT_PURPLE + "Kolor lozka";
    public static final String QUEUE_TITLE = ChatColor.GOLD + "Crafting " + ChatColor.DARK_GRAY + "» " + ChatColor.YELLOW + "Kolejka";

    private final RustBuildPlugin plugin;
    private final Map<UUID, CraftRecipe> selected = new HashMap<UUID, CraftRecipe>();
    private final Map<UUID, Integer> selectedBedAmounts = new HashMap<UUID, Integer>();
    private final Map<UUID, Deque<CraftJob>> queues = new HashMap<UUID, Deque<CraftJob>>();

    private static final Material[] BED_COLORS = {
            Material.WHITE_BED,
            Material.ORANGE_BED,
            Material.MAGENTA_BED,
            Material.LIGHT_BLUE_BED,
            Material.YELLOW_BED,
            Material.LIME_BED,
            Material.PINK_BED,
            Material.GRAY_BED,
            Material.LIGHT_GRAY_BED,
            Material.CYAN_BED,
            Material.PURPLE_BED,
            Material.BLUE_BED,
            Material.BROWN_BED,
            Material.GREEN_BED,
            Material.RED_BED,
            Material.BLACK_BED
    };

    private static final int[] BED_COLOR_SLOTS = {
            1,2,3,4,5,6,7,
            10,11,12,13,14,15,16,
            19,20
    };
    private final Map<UUID, Scoreboard> previousBoards = new HashMap<UUID, Scoreboard>();

    private final CraftRecipe plan;
    private final CraftRecipe hammer;
    private final CraftRecipe cupboard;
    private final CraftRecipe furnace;
    private final CraftRecipe chest;
    private final CraftRecipe door;
    private final CraftRecipe ladder;
    private final CraftRecipe smallRock;
    private final CraftRecipe largeRock;
    private final CraftRecipe enchantingTable;
    private final CraftRecipe pumpkinPie;
    private final CraftRecipe anvil;
    private final CraftRecipe bed;
    private final CraftRecipe researchTable;
    private final CraftRecipe c4;
    private final CraftRecipe woodPickaxe;
    private final CraftRecipe stonePickaxe;
    private final CraftRecipe ironPickaxe;
    private final CraftRecipe diamondPickaxe;
    private final CraftRecipe woodAxe;
    private final CraftRecipe stoneAxe;
    private final CraftRecipe ironAxe;
    private final CraftRecipe diamondAxe;
    private final CraftRecipe woodHoe;
    private final CraftRecipe stoneHoe;
    private final CraftRecipe ironHoe;
    private final CraftRecipe diamondHoe;
    private final CraftRecipe ironHelmet;
    private final CraftRecipe ironChestplate;
    private final CraftRecipe ironLeggings;
    private final CraftRecipe ironBoots;
    private final CraftRecipe diamondHelmet;
    private final CraftRecipe diamondChestplate;
    private final CraftRecipe diamondLeggings;
    private final CraftRecipe diamondBoots;
    private final CraftRecipe stoneSword;
    private final CraftRecipe ironSword;
    private final CraftRecipe diamondSword;
    private final CraftRecipe bow;
    private final CraftRecipe arrows;
    private final CraftRecipe goldenApple;
    private final CraftRecipe enchantedGoldenApple;

    public CraftingManager(RustBuildPlugin plugin) {
        this.plugin = plugin;

        plan = new CraftRecipe("Plan Budowy", Material.PAPER, Material.OAK_LOG, 10, 60, new ItemFactory() {
            public ItemStack create() { return RustBuildPlugin.createPlan(); }
        });

        hammer = new CraftRecipe("Mlotek", Material.GOLDEN_AXE, Material.OAK_LOG, 10, 60, new ItemFactory() {
            public ItemStack create() { return RustBuildPlugin.createHammer(); }
        });

        cupboard = new CraftRecipe("Szafa", Material.SPONGE, Material.OAK_LOG, 64, 120, new ItemFactory() {
            public ItemStack create() { return ToolCupboardManager.createItem(); }
        });

        furnace = new CraftRecipe("Piecyk", Material.FURNACE, Material.COBBLESTONE, 20, 80, new ItemFactory() {
            public ItemStack create() { return new ItemStack(Material.FURNACE); }
        });

        chest = new CraftRecipe("Skrzynka", Material.CHEST, Material.OAK_LOG, 20, 60, new ItemFactory() {
            public ItemStack create() { return new ItemStack(Material.CHEST); }
        });

        door = new CraftRecipe("Drzwi", Material.IRON_DOOR, Material.IRON_INGOT, 10, 80, new ItemFactory() {
            public ItemStack create() { return DoorListener.createDoorItem(); }
        });

        // Jedna drabina kosztuje 2 Oak Logi. Wrogie TC zuzywa potem
        // 32 gotowe drabiny za jedno faktyczne postawienie.
        ladder = new CraftRecipe("Drabina", Material.LADDER, Material.OAK_LOG, 2, 20, new ItemFactory() {
            public ItemStack create() { return new ItemStack(Material.LADDER); }
        });

        smallRock = new CraftRecipe("Mala Skalka", Material.POLISHED_GRANITE, Material.COBBLESTONE, 64, 120, new ItemFactory() {
            public ItemStack create() { return RockPlacementManager.createSmallRockItem(); }
        });

        largeRock = new CraftRecipe("Duza Skalka", Material.POLISHED_ANDESITE, Material.COBBLESTONE, 128, 240, new ItemFactory() {
            public ItemStack create() { return RockPlacementManager.createLargeRockItem(); }
        });

        enchantingTable = new CraftRecipe("Enchanting Table", Material.ENCHANTING_TABLE, Material.DIAMOND, 5, 120, new ItemFactory() {
            public ItemStack create() { return new ItemStack(Material.ENCHANTING_TABLE); }
        });

        pumpkinPie = new CraftRecipe("Pumpkin Pie", Material.PUMPKIN_PIE, Material.OAK_SAPLING, 1, 40, new ItemFactory() {
            public ItemStack create() { return new ItemStack(Material.PUMPKIN_PIE); }
        });

        anvil = new CraftRecipe("Kowadlo", Material.ANVIL, Material.IRON_INGOT, 10, 100, new ItemFactory() {
            public ItemStack create() { return new ItemStack(Material.ANVIL); }
        });

        bed = new CraftRecipe("Lozko", Material.RED_BED, Material.OAK_LOG, 20, 80, new ItemFactory() {
            public ItemStack create() { return new ItemStack(Material.RED_BED); }
        });

        researchTable = new CraftRecipe(
                "Stol Badawczy",
                Material.LECTERN,
                160,
                new ItemFactory() {
                    public ItemStack create() { return plugin.researchTables().createItem(); }
                },
                new Ingredient(Material.OAK_LOG, 64),
                new Ingredient(Material.IRON_INGOT, 8)
        );

        // 2 min 30 s = 150 sekund = 3000 tickow.
        c4 = new CraftRecipe("C4", Material.TNT, Material.DIAMOND, 1, 3000, new ItemFactory() {
            public ItemStack create() { return RaidCharges.createC4Item(); }
        });

        woodPickaxe = new CraftRecipe("Drewniany Kilof", Material.WOODEN_PICKAXE, Material.OAK_LOG, 3, 40, new ItemFactory() {
            public ItemStack create() { return new ItemStack(Material.WOODEN_PICKAXE); }
        });

        stonePickaxe = new CraftRecipe("Kamienny Kilof", Material.STONE_PICKAXE, Material.COBBLESTONE, 3, 50, new ItemFactory() {
            public ItemStack create() { return new ItemStack(Material.STONE_PICKAXE); }
        });

        ironPickaxe = new CraftRecipe("Zelazny Kilof", Material.IRON_PICKAXE, Material.IRON_INGOT, 3, 60, new ItemFactory() {
            public ItemStack create() { return new ItemStack(Material.IRON_PICKAXE); }
        });

        diamondPickaxe = new CraftRecipe("Diamentowy Kilof", Material.DIAMOND_PICKAXE, Material.DIAMOND, 3, 100, new ItemFactory() {
            public ItemStack create() { return new ItemStack(Material.DIAMOND_PICKAXE); }
        });

        woodAxe = new CraftRecipe("Drewniana Siekiera", Material.WOODEN_AXE, Material.OAK_LOG, 3, 40, new ItemFactory() {
            public ItemStack create() { return new ItemStack(Material.WOODEN_AXE); }
        });

        stoneAxe = new CraftRecipe("Kamienna Siekiera", Material.STONE_AXE, Material.COBBLESTONE, 3, 50, new ItemFactory() {
            public ItemStack create() { return new ItemStack(Material.STONE_AXE); }
        });

        ironAxe = new CraftRecipe("Zelazna Siekiera", Material.IRON_AXE, Material.IRON_INGOT, 3, 60, new ItemFactory() {
            public ItemStack create() { return new ItemStack(Material.IRON_AXE); }
        });

        diamondAxe = new CraftRecipe("Diamentowa Siekiera", Material.DIAMOND_AXE, Material.DIAMOND, 3, 100, new ItemFactory() {
            public ItemStack create() { return new ItemStack(Material.DIAMOND_AXE); }
        });

        woodHoe = new CraftRecipe("Drewniana Motyka", Material.WOODEN_HOE, Material.OAK_LOG, 2, 40, new ItemFactory() {
            public ItemStack create() { return new ItemStack(Material.WOODEN_HOE); }
        });

        stoneHoe = new CraftRecipe("Kamienna Motyka", Material.STONE_HOE, Material.COBBLESTONE, 2, 50, new ItemFactory() {
            public ItemStack create() { return new ItemStack(Material.STONE_HOE); }
        });

        ironHoe = new CraftRecipe("Zelazna Motyka", Material.IRON_HOE, Material.IRON_INGOT, 2, 60, new ItemFactory() {
            public ItemStack create() { return new ItemStack(Material.IRON_HOE); }
        });

        diamondHoe = new CraftRecipe("Diamentowa Motyka", Material.DIAMOND_HOE, Material.DIAMOND, 2, 100, new ItemFactory() {
            public ItemStack create() { return new ItemStack(Material.DIAMOND_HOE); }
        });

        ironHelmet = simple("Zelazny Helm", Material.IRON_HELMET, Material.IRON_INGOT, 5, 80);
        ironChestplate = simple("Zelazny Napiersnik", Material.IRON_CHESTPLATE, Material.IRON_INGOT, 8, 120);
        ironLeggings = simple("Zelazne Spodnie", Material.IRON_LEGGINGS, Material.IRON_INGOT, 7, 100);
        ironBoots = simple("Zelazne Buty", Material.IRON_BOOTS, Material.IRON_INGOT, 4, 70);
        diamondHelmet = simple("Diamentowy Helm", Material.DIAMOND_HELMET, Material.DIAMOND, 5, 120);
        diamondChestplate = simple("Diamentowy Napiersnik", Material.DIAMOND_CHESTPLATE, Material.DIAMOND, 8, 180);
        diamondLeggings = simple("Diamentowe Spodnie", Material.DIAMOND_LEGGINGS, Material.DIAMOND, 7, 160);
        diamondBoots = simple("Diamentowe Buty", Material.DIAMOND_BOOTS, Material.DIAMOND, 4, 100);
        stoneSword = simple("Kamienny Miecz", Material.STONE_SWORD, Material.COBBLESTONE, 2, 50);
        ironSword = simple("Zelazny Miecz", Material.IRON_SWORD, Material.IRON_INGOT, 2, 70);
        diamondSword = simple("Diamentowy Miecz", Material.DIAMOND_SWORD, Material.DIAMOND, 2, 110);
        bow = simple("Luk", Material.BOW, Material.OAK_LOG, 10, 80);
        arrows = new CraftRecipe("Strzala", Material.ARROW, Material.IRON_INGOT, 1, 40, new ItemFactory() {
            public ItemStack create() { return new ItemStack(Material.ARROW, 1); }
        });

        goldenApple = new CraftRecipe(
                "Golden Apple",
                Material.GOLDEN_APPLE,
                120,
                new ItemFactory() {
                    public ItemStack create() { return new ItemStack(Material.GOLDEN_APPLE); }
                },
                new Ingredient(Material.GOLD_INGOT, 32),
                new Ingredient(Material.APPLE, 1)
        );

        enchantedGoldenApple = new CraftRecipe(
                "Enchanted Golden Apple",
                Material.ENCHANTED_GOLDEN_APPLE,
                200,
                new ItemFactory() {
                    public ItemStack create() { return new ItemStack(Material.ENCHANTED_GOLDEN_APPLE); }
                },
                new Ingredient(Material.GOLD_INGOT, 64),
                new Ingredient(Material.DIAMOND, 16),
                new Ingredient(Material.APPLE, 1)
        );

        Bukkit.getScheduler().runTaskTimer(plugin, new Runnable() {
            public void run() { tick(); }
        }, 1L, 1L);
    }

    /*
     * Vanilla recipe jest celowo obslugiwane recznie w CraftingListener.
     * Dzieki temu JEDYNY vanilla craft to dokladnie:
     * 1 zajety slot z Oak Log -> Crafting Table.
     */
    private CraftRecipe simple(final String name, final Material result, Material cost, int amount, int ticks) {
        return new CraftRecipe(name, result, cost, amount, ticks, new ItemFactory() {
            public ItemStack create() { return new ItemStack(result); }
        });
    }

    public void registerWorkbenchRecipe() {
    }

    public void openMain(Player p) { openCategory(p, 0); }

    private boolean denySafeZoneCrafting(Player p) {
        if (p == null
                || plugin.safeZone() == null
                || !plugin.safeZone().isInside(p.getLocation())) {
            return false;
        }

        p.sendMessage(
                ChatColor.RED + "Nie mozesz korzystac z craftingu na terenie Safe Zone."
        );
        p.playSound(
                p.getLocation(),
                Sound.BLOCK_NOTE_BLOCK_BASS,
                0.65F,
                0.8F
        );
        return true;
    }

    private void openCategory(Player p, int category) {
        if (denySafeZoneCrafting(p)) return;
        Inventory inv = Bukkit.createInventory(null, 54, MAIN_TITLE);
        fill(inv);

        // Gorny pasek kategorii - zawsze widoczny.
        inv.setItem(1, named(Material.COMPASS, category == 0 ? ChatColor.GREEN + "Rozne" : ChatColor.YELLOW + "Rozne",
                ChatColor.GRAY + "Przedmioty podstawowe"));
        inv.setItem(4, named(Material.IRON_AXE, category == 1 ? ChatColor.GREEN + "Narzedzia" : ChatColor.YELLOW + "Narzedzia",
                ChatColor.GRAY + "Kilofy, siekiery i motyki"));
        inv.setItem(7, named(Material.DIAMOND_SWORD, category == 2 ? ChatColor.GREEN + "Walka" : ChatColor.YELLOW + "Walka",
                ChatColor.GRAY + "Bron i pancerze"));

        // Srodek GUI zmienia sie po wybraniu kategorii.
        if (category == 0) {
            CraftRecipe[] rs = {plan, hammer, cupboard, furnace, chest, door, ladder, smallRock, largeRock, enchantingTable, pumpkinPie, anvil, bed, researchTable};
            putRecipes(inv, p, rs);
        } else if (category == 1) {
            // Narzedzia w czytelnych rzedach: drewno -> kamien -> zelazo -> diament.
            inv.setItem(19, recipeIcon(p, woodPickaxe));
            inv.setItem(20, recipeIcon(p, stonePickaxe));
            inv.setItem(21, recipeIcon(p, ironPickaxe));
            inv.setItem(22, recipeIcon(p, diamondPickaxe));

            inv.setItem(28, recipeIcon(p, woodAxe));
            inv.setItem(29, recipeIcon(p, stoneAxe));
            inv.setItem(30, recipeIcon(p, ironAxe));
            inv.setItem(31, recipeIcon(p, diamondAxe));

            inv.setItem(37, recipeIcon(p, woodHoe));
            inv.setItem(38, recipeIcon(p, stoneHoe));
            inv.setItem(39, recipeIcon(p, ironHoe));
            inv.setItem(40, recipeIcon(p, diamondHoe));
        } else {
            // Walka: pancerze sa ulozone zestawami. C4 siedzi obok
            // diamentowych butow, a dolny rzad zostaje czysty dla broni/consumables.
            inv.setItem(19, recipeIcon(p, ironHelmet));
            inv.setItem(20, recipeIcon(p, ironChestplate));
            inv.setItem(21, recipeIcon(p, ironLeggings));
            inv.setItem(22, recipeIcon(p, ironBoots));

            inv.setItem(28, recipeIcon(p, diamondHelmet));
            inv.setItem(29, recipeIcon(p, diamondChestplate));
            inv.setItem(30, recipeIcon(p, diamondLeggings));
            inv.setItem(31, recipeIcon(p, diamondBoots));
            inv.setItem(32, recipeIcon(p, c4));

            inv.setItem(37, recipeIcon(p, stoneSword));
            inv.setItem(38, recipeIcon(p, ironSword));
            inv.setItem(39, recipeIcon(p, diamondSword));
            inv.setItem(40, recipeIcon(p, bow));
            inv.setItem(41, recipeIcon(p, arrows));
            inv.setItem(42, recipeIcon(p, goldenApple));
            inv.setItem(43, recipeIcon(p, enchantedGoldenApple));
        }

        int queued = queueSize(p);
        inv.setItem(53, named(Material.CHEST, ChatColor.GOLD + "Kolejka",
                ChatColor.GRAY + "Crafty w kolejce: " + ChatColor.WHITE + queued,
                ChatColor.YELLOW + "Kliknij, aby otworzyc"));
        p.openInventory(inv);
    }

    private void putRecipes(Inventory inv, Player p, CraftRecipe[] recipes) {
        int[] slots = {19,20,21,22,23,24,25,28,29,30,31,32,33,34,37,38,39,40,41,42,43};
        for (int i = 0; i < recipes.length && i < slots.length; i++) inv.setItem(slots[i], recipeIcon(p, recipes[i]));
    }

    public void openMisc(Player p) { openCategory(p, 0); }
    public void openTools(Player p) { openCategory(p, 1); }
    public void openCombat(Player p) { openCategory(p, 2); }

    public void openAmount(Player p, CraftRecipe recipe) {
        if (denySafeZoneCrafting(p)) return;

        if (!plugin.blueprints().isUnlocked(p, recipe.name)) {
            p.sendMessage(ChatColor.RED + "Ten przedmiot wymaga schematu: " + ChatColor.WHITE + recipe.name);
            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 1f, 0.7f);
            return;
        }
        selected.put(p.getUniqueId(), recipe);

        Inventory inv = Bukkit.createInventory(null, 27, AMOUNT_TITLE);
        fill(inv);

        int[] amounts = {1, 2, 4, 8, 16, 32, 64};
        int[] slots = {1, 2, 3, 4, 5, 6, 7};

        for (int i = 0; i < amounts.length; i++) {
            int amount = amounts[i];
            ItemStack icon = named(Material.GOLDEN_AXE,
                    ChatColor.YELLOW + "Craftuj x" + amount,
                    ChatColor.GRAY + "Koszt: " + ChatColor.WHITE + costSummary(recipe, amount),
                    ChatColor.DARK_GRAY + "Kliknij, aby dodac do kolejki");
            icon.setAmount(Math.min(64, amount));
            inv.setItem(slots[i], icon);
        }

        inv.setItem(8, named(Material.BLACK_STAINED_GLASS_PANE, (byte) 14,
                ChatColor.RED + "Anuluj",
                ChatColor.GRAY + "Wroc do kategorii"));

        p.openInventory(inv);
    }

    private void openBedColor(Player p, int amount) {
        if (denySafeZoneCrafting(p)) return;

        selectedBedAmounts.put(p.getUniqueId(), amount);

        Inventory inv = Bukkit.createInventory(null, 27, BED_COLOR_TITLE);
        fill(inv);

        for (int i = 0; i < BED_COLORS.length; i++) {
            Material material = BED_COLORS[i];
            ItemStack bedIcon = named(
                    material,
                    ChatColor.LIGHT_PURPLE + bedColorName(material),
                    ChatColor.GRAY + "Ilosc: " + ChatColor.WHITE + amount,
                    ChatColor.GRAY + "Koszt: " + ChatColor.WHITE + costSummary(bed, amount),
                    ChatColor.YELLOW + "Kliknij, aby wybrac kolor"
            );
            bedIcon.setAmount(Math.max(1, Math.min(64, amount)));
            inv.setItem(BED_COLOR_SLOTS[i], bedIcon);
        }

        inv.setItem(26, named(
                Material.BLACK_STAINED_GLASS_PANE,
                (byte) 14,
                ChatColor.RED + "Wroc",
                ChatColor.GRAY + "Wroc do wyboru ilosci"
        ));

        p.openInventory(inv);
    }

    private Material bedMaterialForSlot(int slot) {
        for (int i = 0; i < BED_COLOR_SLOTS.length; i++) {
            if (BED_COLOR_SLOTS[i] == slot) return BED_COLORS[i];
        }
        return null;
    }

    private String bedColorName(Material material) {
        if (material == Material.WHITE_BED) return "Biale";
        if (material == Material.ORANGE_BED) return "Pomaranczowe";
        if (material == Material.MAGENTA_BED) return "Magenta";
        if (material == Material.LIGHT_BLUE_BED) return "Jasnoniebieskie";
        if (material == Material.YELLOW_BED) return "Zolte";
        if (material == Material.LIME_BED) return "Limonkowe";
        if (material == Material.PINK_BED) return "Rozowe";
        if (material == Material.GRAY_BED) return "Szare";
        if (material == Material.LIGHT_GRAY_BED) return "Jasnoszare";
        if (material == Material.CYAN_BED) return "Turkusowe";
        if (material == Material.PURPLE_BED) return "Fioletowe";
        if (material == Material.BLUE_BED) return "Niebieskie";
        if (material == Material.BROWN_BED) return "Brazowe";
        if (material == Material.GREEN_BED) return "Zielone";
        if (material == Material.RED_BED) return "Czerwone";
        if (material == Material.BLACK_BED) return "Czarne";
        return "Lozko";
    }

    public void openQueue(Player p) {
        if (denySafeZoneCrafting(p)) return;

        Inventory inv = Bukkit.createInventory(null, 54, QUEUE_TITLE);
        fill(inv);

        Deque<CraftJob> q = queues.get(p.getUniqueId());
        int slot = 0;

        if (q == null || q.isEmpty()) {
            inv.setItem(22, named(Material.CHEST,
                    ChatColor.GRAY + "Kolejka jest pusta",
                    ChatColor.DARK_GRAY + "Dodaj cos do craftingu."));
        } else {
            int index = 0;
            for (CraftJob job : q) {
                if (slot >= 45) break;

                boolean active = index == 0;
                double seconds = active ? Math.max(0, job.ticksLeft) / 20.0D : totalSecondsBefore(q, index);

                ItemStack icon = job.factory.create();
                if (icon == null || icon.getType() == Material.AIR) {
                    icon = new ItemStack(job.recipe.icon);
                }
                icon = icon.clone();
                icon.setAmount(Math.max(1, Math.min(64, job.remaining)));

                ItemMeta meta = icon.getItemMeta();
                if (meta != null) {
                    meta.setDisplayName((active ? ChatColor.GREEN : ChatColor.YELLOW) + job.recipe.name + " x" + job.remaining);
                    List<String> lore = new ArrayList<String>();
                    lore.add(active ? ChatColor.GREEN + "Aktualnie craftowane" : ChatColor.GRAY + "Oczekuje w kolejce");
                    lore.add(ChatColor.GRAY + "Pozostalo: " + ChatColor.WHITE + job.remaining);
                    if (active) lore.add(ChatColor.GRAY + "Do nastepnego: " + ChatColor.WHITE + formatTicks(job.ticksLeft));
                    lore.add("");
                    lore.add(ChatColor.RED + "Kliknij, aby anulowac");
                    lore.add(ChatColor.GRAY + "Zwrot: " + ChatColor.WHITE + costSummary(job.recipe, job.remaining));
                    meta.setLore(lore);
                    icon.setItemMeta(meta);
                }

                inv.setItem(slot++, icon);
                index++;
            }
        }

        inv.setItem(49, named(Material.BLACK_STAINED_GLASS_PANE, (byte) 14,
                ChatColor.RED + "Wroc",
                ChatColor.GRAY + "Wroc do kategorii"));

        p.openInventory(inv);
    }

    private double totalSecondsBefore(Deque<CraftJob> q, int wantedIndex) {
        long ticks = 0;
        int index = 0;
        for (CraftJob job : q) {
            if (index >= wantedIndex) break;
            if (index == 0) {
                ticks += Math.max(0, job.ticksLeft);
                ticks += (long) Math.max(0, job.remaining - 1) * job.recipe.ticksPerItem;
            } else {
                ticks += (long) job.remaining * job.recipe.ticksPerItem;
            }
            index++;
        }
        return ticks / 20.0D;
    }

    public void click(Player p, String title, int slot) {
        if (denySafeZoneCrafting(p)) {
            p.closeInventory();
            return;
        }

        if (MAIN_TITLE.equals(title)) {
            if (slot == 1) { openCategory(p, 0); return; }
            if (slot == 4) { openCategory(p, 1); return; }
            if (slot == 7) { openCategory(p, 2); return; }
            if (slot == 53) { openQueue(p); return; }

            CraftRecipe[] all = {plan, hammer, cupboard, furnace, chest, door, ladder, smallRock, largeRock, enchantingTable, pumpkinPie, anvil, bed, researchTable,
                    woodPickaxe, stonePickaxe, ironPickaxe, diamondPickaxe,
                    woodAxe, stoneAxe, ironAxe, diamondAxe,
                    woodHoe, stoneHoe, ironHoe, diamondHoe,
                    c4, stoneSword, ironSword, diamondSword, bow, arrows, goldenApple, enchantedGoldenApple,
                    ironHelmet, ironChestplate, ironLeggings, ironBoots,
                    diamondHelmet, diamondChestplate, diamondLeggings, diamondBoots};
            ItemStack clicked = (slot >= 0 && slot < 54) ? p.getOpenInventory().getTopInventory().getItem(slot) : null;
            if (clicked != null && clicked.hasItemMeta() && clicked.getItemMeta().hasDisplayName()) {
                String dn = ChatColor.stripColor(clicked.getItemMeta().getDisplayName());
                for (CraftRecipe r : all) if (r.name.equals(dn)) { openAmount(p, r); return; }
            }
            return;
        }

        if (AMOUNT_TITLE.equals(title)) {
            if (slot == 8) {
                openMain(p);
                return;
            }

            int amount = amountForSlot(slot);
            CraftRecipe recipe = selected.get(p.getUniqueId());

            if (amount > 0 && recipe != null) {
                if (recipe == bed) {
                    openBedColor(p, amount);
                } else {
                    queue(p, recipe, amount);
                }
            }
            return;
        }

        if (BED_COLOR_TITLE.equals(title)) {
            if (slot == 26) {
                selectedBedAmounts.remove(p.getUniqueId());
                openAmount(p, bed);
                return;
            }

            Material chosenBed = bedMaterialForSlot(slot);
            Integer amount = selectedBedAmounts.get(p.getUniqueId());

            if (chosenBed != null && amount != null && amount > 0) {
                final Material outputMaterial = chosenBed;
                selectedBedAmounts.remove(p.getUniqueId());

                queue(
                        p,
                        bed,
                        amount,
                        new ItemFactory() {
                            @Override
                            public ItemStack create() {
                                return new ItemStack(outputMaterial);
                            }
                        }
                );
            }
            return;
        }

        if (QUEUE_TITLE.equals(title)) {
            if (slot == 49) {
                openMain(p);
                return;
            }

            if (slot >= 0 && slot < 45) {
                cancelQueueSlot(p, slot);
            }
        }
    }

    private void cancelQueueSlot(Player p, int slot) {
        Deque<CraftJob> q = queues.get(p.getUniqueId());
        if (q == null || q.isEmpty()) {
            openQueue(p);
            return;
        }

        CraftJob target = null;
        int index = 0;
        for (CraftJob job : q) {
            if (index == slot) {
                target = job;
                break;
            }
            index++;
        }

        if (target == null) {
            openQueue(p);
            return;
        }

        q.remove(target);

        refundIngredients(p, target.recipe, target.remaining);

        p.sendMessage(ChatColor.YELLOW + "Anulowano: " + ChatColor.WHITE + target.recipe.name
                + ChatColor.YELLOW + " x" + target.remaining
                + ChatColor.GRAY + " | Zwrot: " + ChatColor.WHITE + costSummary(target.recipe, target.remaining));

        if (q.isEmpty()) {
            queues.remove(p.getUniqueId());
            clearBoard(p);
        } else {
            updateBoard(p);
        }

        openQueue(p);
    }

    private int amountForSlot(int slot) {
        switch (slot) {
            case 1: return 1;
            case 2: return 2;
            case 3: return 4;
            case 4: return 8;
            case 5: return 16;
            case 6: return 32;
            case 7: return 64;
            default: return 0;
        }
    }

    private void queue(Player p, CraftRecipe recipe, int amount) {
        queue(p, recipe, amount, recipe.factory);
    }

    private void queue(Player p, CraftRecipe recipe, int amount, ItemFactory outputFactory) {
        if (plugin.combat() != null && plugin.combat().isTagged(p)) {
            p.sendMessage(ChatColor.RED + "Nie mozesz craftowac podczas walki.");
            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.8F, 0.70F);
            return;
        }

        // 1 aktywny craft + maksymalnie 4 oczekujace pozycje,
        // dokladnie tyle ile pokazuje sidebar "W kolejce".
        Deque<CraftJob> existingQueue = queues.get(p.getUniqueId());
        if (existingQueue != null && existingQueue.size() >= 5) {
            p.sendMessage(ChatColor.RED + "Kolejka craftingu jest pelna. "
                    + ChatColor.GRAY + "(1 aktywny + 4 oczekujace)");
            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.8F, 0.75F);
            return;
        }

        if (!plugin.blueprints().isUnlocked(p, recipe.name)) {
            p.sendMessage(ChatColor.RED + "Nie masz wymaganego schematu.");
            return;
        }

        for (Ingredient ingredient : recipe.ingredients) {
            long totalLong = (long) ingredient.amount * (long) amount;
            if (totalLong > Integer.MAX_VALUE) return;
            int total = (int) totalLong;
            if (countMaterial(p, ingredient.material) < total) {
                p.sendMessage(ChatColor.RED + "Brakuje materialow. Potrzebujesz: "
                        + ChatColor.WHITE + costSummary(recipe, amount) + ChatColor.RED + ".");
                return;
            }
        }

        for (Ingredient ingredient : recipe.ingredients) {
            takeMaterial(p, ingredient.material, ingredient.amount * amount);
        }

        Deque<CraftJob> q = queues.get(p.getUniqueId());
        if (q == null) {
            q = new ArrayDeque<CraftJob>();
            queues.put(p.getUniqueId(), q);
        }

        q.addLast(new CraftJob(recipe, amount, recipe.ticksPerItem, outputFactory));

        p.closeInventory();
        p.sendMessage(ChatColor.GREEN + "Dodano do kolejki: " + ChatColor.WHITE + recipe.name + " x" + amount);
        updateBoard(p);
    }

    private void tick() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            Deque<CraftJob> q = queues.get(p.getUniqueId());
            if (q == null || q.isEmpty()) continue;

            CraftJob job = q.peekFirst();
            if (job == null) continue;

            job.ticksLeft--;

            if (job.ticksLeft <= 0) {
                give(p, job.factory.create());
                p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.65F, 1.65F);
                job.remaining--;

                if (job.remaining <= 0) {
                    q.removeFirst();
                } else {
                    job.ticksLeft = job.recipe.ticksPerItem;
                }
            }

            if (q.isEmpty()) {
                queues.remove(p.getUniqueId());
                clearBoard(p);
            } else {
                updateBoard(p);
            }
        }
    }

    /**
     * Combat tag natychmiast przerywa cala kolejke i oddaje materialy
     * za WSZYSTKIE jeszcze niewytworzone sztuki. Gotowe itemy zostaja.
     */
    public void cancelForCombat(Player player) {
        if (player == null) return;

        Deque<CraftJob> q = queues.remove(player.getUniqueId());
        if (q == null || q.isEmpty()) return;

        int jobs = 0;
        for (CraftJob job : q) {
            if (job == null || job.remaining <= 0) continue;
            refundIngredients(player, job.recipe, job.remaining);
            jobs++;
        }

        clearBoard(player);

        if (isMenu(player.getOpenInventory().getTitle())) {
            player.closeInventory();
        }

        player.sendMessage(
                ChatColor.RED + "Walka przerwala crafting. "
                        + ChatColor.GRAY + "Anulowano pozycji: "
                        + ChatColor.WHITE + jobs
                        + ChatColor.GRAY + " | Materialy zwrocone."
        );
        player.playSound(player.getLocation(), Sound.BLOCK_ANVIL_LAND, 0.45F, 1.65F);
    }

    private int queueSize(Player p) {
        Deque<CraftJob> q = queues.get(p.getUniqueId());
        return q == null ? 0 : q.size();
    }

    private void give(Player p, ItemStack item) {
        if (item == null) return;
        Map<Integer, ItemStack> rest = p.getInventory().addItem(item);
        for (ItemStack left : rest.values()) {
            p.getWorld().dropItemNaturally(p.getLocation(), left);
        }
    }

    @SuppressWarnings("deprecation")
    private void giveMaterial(Player p, Material material, int amount) {
        while (amount > 0) {
            int stack = Math.min(64, amount);
            ItemStack item;
            if (material == Material.OAK_LOG) {
                item = new ItemStack(Material.OAK_LOG, stack);
            } else {
                item = new ItemStack(material, stack);
            }
            give(p, item);
            amount -= stack;
        }
    }

    private void updateBoard(Player p) {
        Deque<CraftJob> q = queues.get(p.getUniqueId());
        if (q == null || q.isEmpty()) return;
        if (!previousBoards.containsKey(p.getUniqueId())) previousBoards.put(p.getUniqueId(), p.getScoreboard());

        Scoreboard board = Bukkit.getScoreboardManager().getNewScoreboard();
        Objective obj = board.registerNewObjective("rustcraft", "dummy");
        obj.setDisplaySlot(DisplaySlot.SIDEBAR);
        obj.setDisplayName(ChatColor.GOLD + "McRust");

        // Crafting uzywa osobnego scoreboardu, wiec kopiujemy na niego
        // native BELOW_NAME z rankingiem, zeby napis pod nickiem nie migal/znikał.
        if (plugin.ranking() != null) {
            plugin.ranking().applyBelowName(board, p);
        }

        CraftJob active = q.peekFirst();
        int score = 12;
        obj.getScore(ChatColor.YELLOW + "Wytwarzanie:").setScore(score--);
        obj.getScore(ChatColor.RED + "- " + shortName(active.recipe.name, 22) + " x" + active.remaining).setScore(score--);
        obj.getScore(ChatColor.YELLOW + formatTicks(active.ticksLeft)).setScore(score--);
        obj.getScore(" ").setScore(score--);
        obj.getScore(ChatColor.GRAY + "W kolejce:").setScore(score--);

        int shown = 0;
        for (CraftJob job : q) {
            if (job == active) continue;
            if (shown >= 4) break;
            String line = ChatColor.WHITE + "" + (shown + 1) + ". " + shortName(job.recipe.name, 22) + " x" + job.remaining;
            obj.getScore(line).setScore(score--);
            shown++;
        }
        while (shown < 4) {
            String line = ChatColor.WHITE + "" + (shown + 1) + ". " + ChatColor.GRAY + "Wolne";
            obj.getScore(line).setScore(score--);
            shown++;
        }
        p.setScoreboard(board);
    }

    private String formatTicks(int ticks) {
        long seconds = Math.max(0L, (ticks + 19L) / 20L);

        if (seconds < 60L) {
            return seconds + " s";
        }

        long minutes = seconds / 60L;
        long rest = seconds % 60L;

        return rest == 0L
                ? minutes + " min"
                : minutes + " min " + rest + " s";
    }

    private String shortName(String name, int max) {
        if (name == null) return "?";
        return name.length() <= max ? name : name.substring(0, max);
    }

    private void clearBoard(Player p) {
        Scoreboard old = previousBoards.remove(p.getUniqueId());
        if (old != null) p.setScoreboard(old);
    }

    public void quit(Player p) {
        selectedBedAmounts.remove(p.getUniqueId());
        clearBoard(p);
    }

    public void close() {
        for (Player p : Bukkit.getOnlinePlayers()) clearBoard(p);
    }

    public boolean isMenu(String title) {
        return MAIN_TITLE.equals(title)
                || MISC_TITLE.equals(title)
                || TOOLS_TITLE.equals(title)
                || COMBAT_TITLE.equals(title)
                || AMOUNT_TITLE.equals(title)
                || BED_COLOR_TITLE.equals(title)
                || QUEUE_TITLE.equals(title);
    }

    private ItemStack recipeIcon(Player p, CraftRecipe r) {
        if (!plugin.blueprints().isUnlocked(p, r.name)) {
            return named(Material.BARRIER, ChatColor.RED + r.name,
                    ChatColor.RED + "ZABLOKOWANE - wymagany schemat",
                    ChatColor.GRAY + "Znajdz schemat w barylce (Dragon Egg)",
                    ChatColor.DARK_GRAY + "Postep: /schematy");
        }
        ItemStack icon = named(r.icon,
                ChatColor.YELLOW + r.name,
                ChatColor.GRAY + "Koszt: " + ChatColor.WHITE + costSummary(r, 1),
                ChatColor.DARK_GRAY + "Kliknij, aby wybrac ilosc");

        if (r == c4 && icon.hasItemMeta()) {
            ItemMeta meta = icon.getItemMeta();
            meta.displayName(Text.mini("<bold><gradient:#AA0000:#FF5555>C4</gradient></bold>"));
            icon.setItemMeta(meta);
        }

        return icon;
    }

    private ItemStack back() {
        return named(Material.BLACK_STAINED_GLASS_PANE, (byte) 14,
                ChatColor.RED + "Wroc",
                ChatColor.GRAY + "Kategorie");
    }

    private void fill(Inventory inv) {
        ItemStack glass = named(Material.BLACK_STAINED_GLASS_PANE, (byte) 15, " ");
        for (int i = 0; i < inv.getSize(); i++) inv.setItem(i, glass);
    }

    private ItemStack named(Material mat, String name, String... lore) {
        return named(mat, (byte) 0, name, lore);
    }

    @SuppressWarnings("deprecation")
    private ItemStack named(Material mat, byte data, String name, String... lore) {
        ItemStack it = new ItemStack(mat);
        ItemMeta meta = it.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            if (lore != null && lore.length > 0) meta.setLore(Arrays.asList(lore));
            it.setItemMeta(meta);
        }
        return it;
    }

    private String costSummary(CraftRecipe recipe, int multiplier) {
        StringBuilder out = new StringBuilder();
        for (Ingredient ingredient : recipe.ingredients) {
            if (out.length() > 0) out.append(ChatColor.DARK_GRAY).append(" + ").append(ChatColor.WHITE);
            out.append((long) ingredient.amount * (long) multiplier)
                    .append("x ")
                    .append(nice(ingredient.material));
        }
        return out.toString();
    }

    private void refundIngredients(Player player, CraftRecipe recipe, int multiplier) {
        for (Ingredient ingredient : recipe.ingredients) {
            giveMaterial(player, ingredient.material, ingredient.amount * multiplier);
        }
    }

    private String nice(Material m) {
        if (m == Material.OAK_LOG) return "Oak Log";
        if (m == Material.DIAMOND) return "Diamond";
        if (m == Material.IRON_INGOT) return "Iron Ingot";
        if (m == Material.GOLD_INGOT) return "Gold Ingot";
        if (m == Material.APPLE) return "Apple";
        if (m == Material.OAK_SAPLING) return "Oak Sapling";
        if (m == Material.COBBLESTONE) return "Cobblestone";
        return m.name();
    }

    @SuppressWarnings("deprecation")
    private boolean matchesCost(ItemStack it, Material mat) {
        if (it == null || it.getType() != mat) return false;
        if (mat == Material.OAK_LOG) return (it.getDurability() & 0x3) == 0;
        if (mat == Material.OAK_SAPLING) return (it.getDurability() & 0x7) == 0;
        return true;
    }

    private int countMaterial(Player p, Material mat) {
        int n = 0;
        for (ItemStack it : p.getInventory().getContents()) {
            if (matchesCost(it, mat)) n += it.getAmount();
        }
        return n;
    }

    private void takeMaterial(Player p, Material mat, int amount) {
        ItemStack[] items = p.getInventory().getContents();

        for (int i = 0; i < items.length && amount > 0; i++) {
            ItemStack it = items[i];
            if (!matchesCost(it, mat)) continue;

            int use = Math.min(amount, it.getAmount());
            int left = it.getAmount() - use;
            amount -= use;

            if (left <= 0) items[i] = null;
            else it.setAmount(left);
        }

        p.getInventory().setContents(items);
        p.updateInventory();
    }

    private interface ItemFactory {
        ItemStack create();
    }

    private static final class Ingredient {
        final Material material;
        final int amount;

        Ingredient(Material material, int amount) {
            this.material = material;
            this.amount = amount;
        }
    }

    private static final class CraftRecipe {
        final String name;
        final Material icon;
        final Ingredient[] ingredients;
        final int ticksPerItem;
        final ItemFactory factory;

        CraftRecipe(String name, Material icon, Material costMaterial, int costAmount, int ticksPerItem, ItemFactory factory) {
            this(name, icon, ticksPerItem, factory, new Ingredient(costMaterial, costAmount));
        }

        CraftRecipe(String name, Material icon, int ticksPerItem, ItemFactory factory, Ingredient... ingredients) {
            this.name = name;
            this.icon = icon;
            this.ingredients = ingredients == null ? new Ingredient[0] : ingredients;
            this.ticksPerItem = ticksPerItem;
            this.factory = factory;
        }
    }

    private static final class CraftJob {
        final CraftRecipe recipe;
        final ItemFactory factory;
        int remaining;
        int ticksLeft;

        CraftJob(CraftRecipe recipe, int remaining, int ticksLeft, ItemFactory factory) {
            this.recipe = recipe;
            this.factory = factory == null ? recipe.factory : factory;
            this.remaining = remaining;
            this.ticksLeft = ticksLeft;
        }
    }
}
