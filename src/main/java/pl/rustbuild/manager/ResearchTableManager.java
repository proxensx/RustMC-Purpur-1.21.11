package pl.rustbuild.manager;

import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.joml.Vector3f;
import pl.rustbuild.RustBuildPlugin;
import pl.rustbuild.util.Text;

import java.io.File;
import java.util.*;

public final class ResearchTableManager implements Listener {

    private static final String CONFIRM_TITLE =
            ChatColor.GOLD + "Stol Badawczy " + ChatColor.DARK_GRAY + "» " + ChatColor.YELLOW + "Potwierdzenie";
    private static final String WITHDRAW_TITLE =
            ChatColor.GOLD + "Stol Badawczy " + ChatColor.DARK_GRAY + "» " + ChatColor.RED + "Przerwij badanie";

    private static final int YES_SLOT = 11;
    private static final int ITEM_SLOT = 13;
    private static final int NO_SLOT = 15;

    private final RustBuildPlugin plugin;
    private final BlueprintManager blueprints;
    private final File file;
    private final NamespacedKey tableItemKey;

    private final Map<String, TableData> tables = new HashMap<String, TableData>();
    private final Map<String, BukkitTask> running = new HashMap<String, BukkitTask>();
    private final Map<UUID, PendingResearch> pending = new HashMap<UUID, PendingResearch>();
    private final Map<UUID, PendingWithdrawal> pendingWithdrawals = new HashMap<UUID, PendingWithdrawal>();
    private final Random random = new Random();

    public ResearchTableManager(RustBuildPlugin plugin, BlueprintManager blueprints) {
        this.plugin = plugin;
        this.blueprints = blueprints;
        this.file = new File(plugin.getDataFolder(), "research_tables.yml");
        this.tableItemKey = new NamespacedKey(plugin, "research_table");
    }

    public ItemStack createItem() {
        ItemStack item = new ItemStack(Material.LECTERN);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Text.mini("<gradient:#f59e0b:#fde047><bold>Stol Badawczy</bold></gradient>"));
        meta.lore(Arrays.asList(
                Text.mini("<gray>Postaw i kliknij PPM przedmiotem,</gray>"),
                Text.mini("<gray>aby sprobowac stworzyc jego schemat.</gray>")
        ));
        meta.getPersistentDataContainer().set(tableItemKey, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    private boolean isResearchTableItem(ItemStack item) {
        if (item == null || item.getType() != Material.LECTERN || !item.hasItemMeta()) return false;
        Byte value = item.getItemMeta().getPersistentDataContainer().get(tableItemKey, PersistentDataType.BYTE);
        return value != null && value == (byte) 1;
    }

    public boolean isResearchTable(Block block) {
        return block != null
                && block.getType() == Material.LECTERN
                && tables.containsKey(key(block));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (!isResearchTableItem(e.getItemInHand())) return;
        Block block = e.getBlockPlaced();
        if (block.getType() != Material.LECTERN) return;

        TableData data = new TableData(block.getWorld().getName(), block.getX(), block.getY(), block.getZ());
        tables.put(key(block), data);
        spawnVisuals(data);
        save();
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null) return;
        if (e.getHand() != EquipmentSlot.HAND) return;

        Block block = e.getClickedBlock();
        TableData data = tables.get(key(block));
        if (data == null || block.getType() != Material.LECTERN) return;

        e.setCancelled(true);
        Player p = e.getPlayer();

        if (data.state == State.RESEARCHING) {
            openWithdrawalConfirmation(p, data);
            return;
        }

        if (data.state == State.SUCCESS && data.blueprintId != null) {
            BlueprintManager.Blueprint bp = blueprints.get(data.blueprintId);
            if (bp == null) {
                reset(data);
                save();
                return;
            }

            give(p, blueprints.createBlueprint(bp));
            p.playSound(block.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.2f);
            p.sendMessage(ChatColor.GREEN + "Odebrano schemat: " + ChatColor.GOLD + bp.name);
            reset(data);
            save();
            return;
        }

        ItemStack held = p.getInventory().getItemInMainHand();
        BlueprintManager.Blueprint bp = blueprints.forItem(held);

        if (bp == null) {
            p.sendMessage(ChatColor.RED + "Na ten przedmiot nie istnieje schemat do zbadania.");
            return;
        }

        if ("research_table".equals(bp.id)) {
            p.sendMessage(ChatColor.RED + "Stolu badawczego nie mozna badac na stole badawczym.");
            return;
        }

        // Nawet gdy gracz zna juz schemat, pozwalamy mu zaryzykowac kolejny item
        // i stworzyc dodatkowy blueprint do handlu / oddania innej osobie.
        openConfirmation(p, data, bp, held);
    }

    private void openConfirmation(Player p, TableData data, BlueprintManager.Blueprint bp, ItemStack held) {
        PendingResearch choice = new PendingResearch(data.key(), bp.id);
        pending.put(p.getUniqueId(), choice);

        Inventory inv = Bukkit.createInventory(null, 27, CONFIRM_TITLE);
        ItemStack glass = menuItem(Material.BLACK_STAINED_GLASS_PANE, "<dark_gray> </dark_gray>");
        for (int i = 0; i < inv.getSize(); i++) inv.setItem(i, glass);

        inv.setItem(YES_SLOT, menuItem(
                Material.LIME_CONCRETE,
                "<green><bold>TAK - ROZPOCZNIJ</bold></green>",
                "<gray>Przedmiot zostanie <red>zniszczony</red>.</gray>",
                "<gray>Szansa: <white>" + format(researchChance(bp)) + "%</white></gray>",
                "<gray>Czas: <white>" + formatTime(researchTimeTicks(bp)) + "</white></gray>"
        ));

        ItemStack preview = held.clone();
        preview.setAmount(1);
        ItemMeta previewMeta = preview.getItemMeta();
        if (previewMeta != null) {
            List<Component> lore = new ArrayList<Component>();
            lore.add(Text.mini("<gold><bold>BADANIE</bold></gold>"));
            lore.add(Text.mini("<gray>Schemat: <white>" + bp.name + "</white></gray>"));
            lore.add(Text.mini("<gray>Szansa: <white>" + format(researchChance(bp)) + "%</white></gray>"));
            lore.add(Text.mini("<gray>Czas: <white>" + formatTime(researchTimeTicks(bp)) + "</white></gray>"));
            lore.add(Text.mini("<red>Po potwierdzeniu item przepada.</red>"));
            previewMeta.lore(lore);
            preview.setItemMeta(previewMeta);
        }
        inv.setItem(ITEM_SLOT, preview);

        inv.setItem(NO_SLOT, menuItem(
                Material.RED_CONCRETE,
                "<red><bold>NIE - ANULUJ</bold></red>",
                "<gray>Zachowasz swoj przedmiot.</gray>"
        ));

        p.openInventory(inv);
        p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.8f, 1.1f);
    }

    private void openWithdrawalConfirmation(Player p, TableData data) {
        if (data.shownItem == null || data.shownItem.getType() == Material.AIR) {
            p.sendMessage(ChatColor.RED + "Nie ma przedmiotu do wyciagniecia z tego stolu.");
            return;
        }

        pendingWithdrawals.put(p.getUniqueId(), new PendingWithdrawal(data.key()));

        Inventory inv = Bukkit.createInventory(null, 27, WITHDRAW_TITLE);
        ItemStack glass = menuItem(Material.BLACK_STAINED_GLASS_PANE, "<dark_gray> </dark_gray>");
        for (int i = 0; i < inv.getSize(); i++) inv.setItem(i, glass);

        inv.setItem(YES_SLOT, menuItem(
                Material.LIME_CONCRETE,
                "<green><bold>TAK - WYCIAGNIJ ITEM</bold></green>",
                "<red>Badanie zostanie przerwane.</red>",
                "<gray>Przedmiot wroci do Twojego ekwipunku.</gray>"
        ));

        ItemStack preview = data.shownItem.clone();
        preview.setAmount(1);
        ItemMeta meta = preview.getItemMeta();
        if (meta != null) {
            List<Component> lore = new ArrayList<Component>();
            lore.add(Text.mini("<yellow><bold>BADANIE W TOKU</bold></yellow>"));
            lore.add(Text.mini("<gray>Pozostalo: <white>" + formatTime(data.remainingTicks) + "</white></gray>"));
            lore.add(Component.empty());
            lore.add(Text.mini("<red>Wyjecie przedmiotu przerwie badanie.</red>"));
            meta.lore(lore);
            preview.setItemMeta(meta);
        }
        inv.setItem(ITEM_SLOT, preview);

        inv.setItem(NO_SLOT, menuItem(
                Material.RED_CONCRETE,
                "<red><bold>NIE - KONTYNUUJ BADANIE</bold></red>",
                "<gray>Zamknij menu i zostaw przedmiot w stole.</gray>"
        ));

        p.openInventory(inv);
        p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.8f, 1.15f);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onConfirmClick(InventoryClickEvent e) {
        if (!CONFIRM_TITLE.equals(e.getView().getTitle())) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player)) return;

        Player p = (Player) e.getWhoClicked();
        if (e.getRawSlot() < 0 || e.getRawSlot() >= e.getView().getTopInventory().getSize()) return;

        if (e.getRawSlot() == NO_SLOT) {
            pending.remove(p.getUniqueId());
            p.closeInventory();
            p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.8f, 0.8f);
            p.sendMessage(ChatColor.YELLOW + "Anulowano badanie.");
            return;
        }

        if (e.getRawSlot() != YES_SLOT) return;

        PendingResearch choice = pending.remove(p.getUniqueId());
        p.closeInventory();

        if (choice == null) {
            p.sendMessage(ChatColor.RED + "To potwierdzenie badania wygaslo.");
            return;
        }

        TableData data = tables.get(choice.tableKey);
        BlueprintManager.Blueprint bp = blueprints.get(choice.blueprintId);

        if (data == null || bp == null || data.block() == null || data.block().getType() != Material.LECTERN) {
            p.sendMessage(ChatColor.RED + "Ten stol badawczy nie jest juz dostepny.");
            return;
        }

        if (data.state != State.IDLE && data.state != State.FAILED) {
            p.sendMessage(ChatColor.RED + "Ten stol jest juz zajety.");
            return;
        }

        ItemStack held = p.getInventory().getItemInMainHand();
        BlueprintManager.Blueprint current = blueprints.forItem(held);
        if (current == null || !current.id.equals(bp.id)) {
            p.sendMessage(ChatColor.RED + "Musisz nadal trzymac ten sam przedmiot w rece.");
            return;
        }

        startResearch(p, data, bp, held);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onWithdrawClick(InventoryClickEvent e) {
        if (!WITHDRAW_TITLE.equals(e.getView().getTitle())) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player)) return;

        Player p = (Player) e.getWhoClicked();
        if (e.getRawSlot() < 0 || e.getRawSlot() >= e.getView().getTopInventory().getSize()) return;

        if (e.getRawSlot() == NO_SLOT) {
            pendingWithdrawals.remove(p.getUniqueId());
            p.closeInventory();
            p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.8f, 0.8f);
            return;
        }

        if (e.getRawSlot() != YES_SLOT) return;

        PendingWithdrawal choice = pendingWithdrawals.remove(p.getUniqueId());
        p.closeInventory();

        if (choice == null) {
            p.sendMessage(ChatColor.RED + "To potwierdzenie wygaslo.");
            return;
        }

        TableData data = tables.get(choice.tableKey);
        if (data == null || data.block() == null || data.block().getType() != Material.LECTERN) {
            p.sendMessage(ChatColor.RED + "Ten stol badawczy nie jest juz dostepny.");
            return;
        }

        if (data.state != State.RESEARCHING || data.shownItem == null || data.shownItem.getType() == Material.AIR) {
            p.sendMessage(ChatColor.YELLOW + "To badanie nie jest juz w toku.");
            return;
        }

        ItemStack returned = data.shownItem.clone();
        returned.setAmount(1);

        cancelTask(data);
        reset(data);
        give(p, returned);
        save();

        p.playSound(p.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.9f, 1.1f);
        p.sendMessage(ChatColor.GREEN + "Wyjeto przedmiot ze Stolu Badawczego. "
                + ChatColor.YELLOW + "Badanie zostalo przerwane.");
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onConfirmDrag(InventoryDragEvent e) {
        if (CONFIRM_TITLE.equals(e.getView().getTitle())
                || WITHDRAW_TITLE.equals(e.getView().getTitle())) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void onConfirmClose(InventoryCloseEvent e) {
        if (CONFIRM_TITLE.equals(e.getView().getTitle())) {
            pending.remove(e.getPlayer().getUniqueId());
        }
        if (WITHDRAW_TITLE.equals(e.getView().getTitle())) {
            pendingWithdrawals.remove(e.getPlayer().getUniqueId());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        TableData data = tables.remove(key(e.getBlock()));
        if (data == null) return;

        e.setDropItems(false);
        cancelTask(data);
        removeVisuals(data);
        pending.entrySet().removeIf(entry -> data.key().equals(entry.getValue().tableKey));
        pendingWithdrawals.entrySet().removeIf(entry -> data.key().equals(entry.getValue().tableKey));
        e.getBlock().getWorld().dropItemNaturally(e.getBlock().getLocation().add(0.5, 0.4, 0.5), createItem());
        save();
    }

    private void startResearch(Player p, TableData data, BlueprintManager.Blueprint bp, ItemStack held) {
        ItemStack shown = held.clone();
        shown.setAmount(1);

        if (held.getAmount() <= 1) p.getInventory().setItemInMainHand(new ItemStack(Material.AIR));
        else held.setAmount(held.getAmount() - 1);
        p.updateInventory();

        cancelTask(data);
        data.state = State.RESEARCHING;
        data.blueprintId = bp.id;
        data.shownItem = shown;
        data.remainingTicks = researchTimeTicks(bp);
        refreshVisuals(data);

        p.playSound(data.location(), Sound.BLOCK_SMITHING_TABLE_USE, 0.8f, 1.0f);
        p.sendMessage(ChatColor.YELLOW + "Rozpoczeto badanie: " + ChatColor.WHITE + bp.name
                + ChatColor.GRAY + " | Szansa: " + ChatColor.WHITE + format(researchChance(bp)) + "%"
                + ChatColor.GRAY + " | Czas: " + ChatColor.WHITE + formatTime(data.remainingTicks));

        BukkitTask task = new BukkitRunnable() {
            @Override
            public void run() {
                Block block = data.block();
                if (block == null || block.getType() != Material.LECTERN || !tables.containsKey(data.key())) {
                    running.remove(data.key());
                    cancel();
                    return;
                }

                data.remainingTicks = Math.max(0L, data.remainingTicks - 20L);

                if (data.remainingTicks <= 0L) {
                    running.remove(data.key());
                    cancel();
                    finishResearch(data, bp);
                    return;
                }

                if (data.text != null && data.text.isValid()) {
                    data.text.text(textFor(data));
                }
            }
        }.runTaskTimer(plugin, 20L, 20L);

        running.put(data.key(), task);
        save();
    }

    private void finishResearch(TableData data, BlueprintManager.Blueprint bp) {
        Block block = data.block();
        if (block == null || block.getType() != Material.LECTERN || !tables.containsKey(data.key())) return;

        data.remainingTicks = 0L;
        boolean success = random.nextDouble() * 100.0 < researchChance(bp);
        data.state = success ? State.SUCCESS : State.FAILED;

        if (success) {
            data.shownItem = blueprints.createBlueprint(bp);
            block.getWorld().playSound(block.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.9f, 1.25f);
        } else {
            data.shownItem = null;
            block.getWorld().playSound(block.getLocation(), Sound.BLOCK_ANVIL_LAND, 0.55f, 0.65f);
        }

        refreshVisuals(data);
        save();
    }

    private double researchChance(BlueprintManager.Blueprint bp) {
        switch (bp.id) {
            case "c4": return 20.0;
            case "enchanted_golden_apple": return 18.0;
            case "diamond_sword":
            case "diamond_pickaxe":
            case "diamond_axe":
            case "diamond_helmet":
            case "diamond_chestplate":
            case "diamond_leggings":
            case "diamond_boots":
                return 42.0;
            case "enchanting_table": return 50.0;
            case "golden_apple": return 55.0;
            case "iron_sword":
            case "iron_pickaxe":
            case "iron_axe":
            case "iron_helmet":
            case "iron_chestplate":
            case "iron_leggings":
            case "iron_boots":
                return 68.0;
            case "bow":
            case "arrows":
            case "anvil":
            case "bed":
                return 75.0;
            default:
                return 80.0;
        }
    }

    private long researchTimeTicks(BlueprintManager.Blueprint bp) {
        switch (bp.id) {
            case "c4":
                return 20L * 120L; // 2 minuty
            case "enchanted_golden_apple":
                return 20L * 90L;
            case "diamond_sword":
            case "diamond_pickaxe":
            case "diamond_axe":
            case "diamond_helmet":
            case "diamond_chestplate":
            case "diamond_leggings":
            case "diamond_boots":
                return 20L * 45L;
            case "enchanting_table":
            case "golden_apple":
                return 20L * 30L;
            case "iron_sword":
            case "iron_pickaxe":
            case "iron_axe":
            case "iron_helmet":
            case "iron_chestplate":
            case "iron_leggings":
            case "iron_boots":
                return 20L * 20L;
            case "bow":
            case "arrows":
            case "anvil":
            case "bed":
                return 20L * 15L;
            default:
                return 20L * 10L;
        }
    }

    private void reset(TableData data) {
        cancelTask(data);
        data.state = State.IDLE;
        data.blueprintId = null;
        data.shownItem = null;
        data.remainingTicks = 0L;
        refreshVisuals(data);
    }

    private void spawnVisuals(TableData data) {
        removeVisuals(data);
        World world = Bukkit.getWorld(data.world);
        if (world == null) return;

        Location textLoc = new Location(world, data.x + 0.5, data.y + 1.55, data.z + 0.5);
        data.text = world.spawn(textLoc, TextDisplay.class, display -> {
            display.setPersistent(false);
            display.setInvulnerable(true);
            display.setBillboard(Display.Billboard.CENTER);
            // Research Table nie jest waypointem. Hologram ma byc widoczny
            // tylko wtedy, gdy faktycznie widzisz stol - bez wallhacka przez baze.
            display.setSeeThrough(false);
            display.setShadowed(true);
            display.setDefaultBackground(false);
            display.text(textFor(data));
        });

        spawnItemDisplay(data);
    }

    private void spawnItemDisplay(TableData data) {
        if (data.shownItem == null || data.shownItem.getType() == Material.AIR) return;
        World world = Bukkit.getWorld(data.world);
        if (world == null) return;

        Location itemLoc = new Location(world, data.x + 0.5, data.y + 1.12, data.z + 0.5);
        data.item = world.spawn(itemLoc, ItemDisplay.class, display -> {
            display.setPersistent(false);
            display.setInvulnerable(true);
            display.setBillboard(Display.Billboard.FIXED);
            display.setItemStack(data.shownItem.clone());
            Transformation t = display.getTransformation();
            t.getScale().set(new Vector3f(0.48f, 0.48f, 0.48f));
            display.setTransformation(t);
        });
    }

    private void refreshVisuals(TableData data) {
        if (data.text == null || !data.text.isValid()) {
            spawnVisuals(data);
            return;
        }

        data.text.text(textFor(data));

        if (data.item != null && data.item.isValid()) {
            data.item.remove();
            data.item = null;
        }
        spawnItemDisplay(data);
    }

    private Component textFor(TableData data) {
        if (data.state == State.RESEARCHING) {
            BlueprintManager.Blueprint bp = blueprints.get(data.blueprintId);
            String name = bp == null ? "przedmiot" : bp.name;
            double chance = bp == null ? 0.0 : researchChance(bp);
            return Text.mini(
                    "<gold><bold>Stol Badawczy</bold></gold>\n"
                            + "<yellow>Badanie: " + name + "</yellow>\n"
                            + "<gray>Czas: <white>" + formatTime(data.remainingTicks) + "</white></gray>\n"
                            + "<gray>Szansa: <white>" + format(chance) + "%</white></gray>\n"
                            + "<white>PPM - wyjmij item i przerwij</white>"
            );
        }

        if (data.state == State.SUCCESS) {
            return Text.mini("<green><bold>BADANIE UDANE</bold></green>\n<white>PPM, aby odebrac schemat</white>");
        }

        if (data.state == State.FAILED) {
            return Text.mini("<red><bold>BADANIE NIEUDANE</bold></red>\n<gray>PPM kolejnym przedmiotem, aby sprobowac ponownie</gray>");
        }

        return Text.mini("<gold><bold>Stol Badawczy</bold></gold>\n<gray>PPM przedmiotem, aby rozpoczac badanie</gray>");
    }

    private ItemStack menuItem(Material material, String name, String... loreLines) {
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

    private void removeVisuals(TableData data) {
        if (data.text != null && data.text.isValid()) data.text.remove();
        if (data.item != null && data.item.isValid()) data.item.remove();
        data.text = null;
        data.item = null;
    }

    private void cancelTask(TableData data) {
        BukkitTask task = running.remove(data.key());
        if (task != null) task.cancel();
    }

    private String key(Block block) {
        return block.getWorld().getName() + ":" + block.getX() + ":" + block.getY() + ":" + block.getZ();
    }

    private void give(Player p, ItemStack item) {
        Map<Integer, ItemStack> left = p.getInventory().addItem(item);
        for (ItemStack rest : left.values()) p.getWorld().dropItemNaturally(p.getLocation(), rest);
    }

    private String format(double n) {
        return n == (long) n ? String.valueOf((long) n) : String.valueOf(n);
    }

    private String formatTime(long ticks) {
        long totalSeconds = Math.max(0L, (ticks + 19L) / 20L);
        long minutes = totalSeconds / 60L;
        long seconds = totalSeconds % 60L;
        return String.format(Locale.US, "%02d:%02d", minutes, seconds);
    }

    public void load() {
        if (!file.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);

        for (String id : y.getKeys(false)) {
            String world = y.getString(id + ".world");
            int x = y.getInt(id + ".x");
            int yy = y.getInt(id + ".y");
            int z = y.getInt(id + ".z");
            World w = Bukkit.getWorld(world);
            if (w == null) continue;

            Block block = w.getBlockAt(x, yy, z);
            if (block.getType() != Material.LECTERN) continue;

            TableData data = new TableData(world, x, yy, z);

            // Gotowy SUCCESS zostaje po restarcie. Aktywne badanie wraca do IDLE,
            // bo badany przedmiot zostal juz zuzyty przed restartem.
            String state = y.getString(id + ".state", "IDLE");
            if ("SUCCESS".equalsIgnoreCase(state)) {
                data.state = State.SUCCESS;
                data.blueprintId = y.getString(id + ".blueprint");
                BlueprintManager.Blueprint bp = blueprints.get(data.blueprintId);
                if (bp != null) data.shownItem = blueprints.createBlueprint(bp);
                else {
                    data.state = State.IDLE;
                    data.blueprintId = null;
                }
            } else {
                data.state = State.IDLE;
            }

            tables.put(data.key(), data);
            spawnVisuals(data);
        }
    }

    public void save() {
        try {
            YamlConfiguration y = new YamlConfiguration();
            int i = 0;

            for (TableData data : tables.values()) {
                String root = "table" + (++i);
                y.set(root + ".world", data.world);
                y.set(root + ".x", data.x);
                y.set(root + ".y", data.y);
                y.set(root + ".z", data.z);
                y.set(root + ".state", data.state.name());
                y.set(root + ".blueprint", data.blueprintId);
            }

            y.save(file);
        } catch (Exception ex) {
            plugin.getLogger().warning("Nie mozna zapisac research_tables.yml: " + ex.getMessage());
        }
    }

    public void close() {
        for (BukkitTask task : running.values()) task.cancel();
        running.clear();
        pending.clear();
        pendingWithdrawals.clear();
        save();

        for (TableData data : tables.values()) removeVisuals(data);
    }

    private enum State {
        IDLE, RESEARCHING, SUCCESS, FAILED
    }

    private static final class PendingWithdrawal {
        final String tableKey;

        PendingWithdrawal(String tableKey) {
            this.tableKey = tableKey;
        }
    }

    private static final class PendingResearch {
        final String tableKey;
        final String blueprintId;

        PendingResearch(String tableKey, String blueprintId) {
            this.tableKey = tableKey;
            this.blueprintId = blueprintId;
        }
    }

    private static final class TableData {
        final String world;
        final int x, y, z;
        State state = State.IDLE;
        String blueprintId;
        ItemStack shownItem;
        TextDisplay text;
        ItemDisplay item;
        long remainingTicks;

        TableData(String world, int x, int y, int z) {
            this.world = world;
            this.x = x;
            this.y = y;
            this.z = z;
        }

        String key() {
            return world + ":" + x + ":" + y + ":" + z;
        }

        Location location() {
            World w = Bukkit.getWorld(world);
            return w == null ? null : new Location(w, x + 0.5, y + 0.5, z + 0.5);
        }

        Block block() {
            World w = Bukkit.getWorld(world);
            return w == null ? null : w.getBlockAt(x, y, z);
        }
    }
}
