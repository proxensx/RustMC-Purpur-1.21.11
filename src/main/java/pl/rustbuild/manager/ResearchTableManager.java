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
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.joml.Vector3f;
import pl.rustbuild.RustBuildPlugin;
import pl.rustbuild.util.Text;

import java.io.File;
import java.util.*;

public final class ResearchTableManager implements Listener {

    private static final long RESEARCH_TICKS = 100L; // 5 sekund

    private final RustBuildPlugin plugin;
    private final BlueprintManager blueprints;
    private final File file;
    private final NamespacedKey tableItemKey;

    private final Map<String, TableData> tables = new HashMap<String, TableData>();
    private final Map<String, BukkitTask> running = new HashMap<String, BukkitTask>();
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
            p.sendMessage(ChatColor.YELLOW + "Badanie jest jeszcze w toku...");
            p.playSound(block.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.5f, 1.4f);
            return;
        }

        if (data.state == State.SUCCESS && data.blueprintId != null) {
            BlueprintManager.Blueprint bp = blueprints.get(data.blueprintId);
            if (bp == null) {
                reset(data);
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

        if (blueprints.hasLearned(p, bp)) {
            p.sendMessage(ChatColor.YELLOW + "Masz juz odblokowany ten schemat: " + ChatColor.WHITE + bp.name);
            return;
        }

        startResearch(p, data, bp, held);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        TableData data = tables.remove(key(e.getBlock()));
        if (data == null) return;

        e.setDropItems(false);
        cancelTask(data);
        removeVisuals(data);
        e.getBlock().getWorld().dropItemNaturally(e.getBlock().getLocation().add(0.5, 0.4, 0.5), createItem());
        save();
    }

    private void startResearch(Player p, TableData data, BlueprintManager.Blueprint bp, ItemStack held) {
        ItemStack shown = held.clone();
        shown.setAmount(1);

        if (held.getAmount() <= 1) p.getInventory().setItemInMainHand(new ItemStack(Material.AIR));
        else held.setAmount(held.getAmount() - 1);
        p.updateInventory();

        data.state = State.RESEARCHING;
        data.blueprintId = bp.id;
        data.shownItem = shown;
        refreshVisuals(data);

        p.playSound(data.location(), Sound.BLOCK_SMITHING_TABLE_USE, 0.8f, 1.0f);
        p.sendMessage(ChatColor.YELLOW + "Rozpoczeto badanie: " + ChatColor.WHITE + bp.name
                + ChatColor.GRAY + " | Szansa: " + ChatColor.WHITE + format(researchChance(bp)) + "%");

        BukkitTask task = Bukkit.getScheduler().runTaskLater(plugin, new Runnable() {
            @Override
            public void run() {
                running.remove(data.key());
                finishResearch(data, bp);
            }
        }, RESEARCH_TICKS);

        running.put(data.key(), task);
        save();
    }

    private void finishResearch(TableData data, BlueprintManager.Blueprint bp) {
        Block block = data.block();
        if (block == null || block.getType() != Material.LECTERN || !tables.containsKey(data.key())) return;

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

    private void reset(TableData data) {
        cancelTask(data);
        data.state = State.IDLE;
        data.blueprintId = null;
        data.shownItem = null;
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
            display.setSeeThrough(true);
            display.setShadowed(true);
            display.setDefaultBackground(false);
            display.text(textFor(data));
        });

        if (data.shownItem != null && data.shownItem.getType() != Material.AIR) {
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

        if (data.shownItem != null && data.shownItem.getType() != Material.AIR) {
            World world = Bukkit.getWorld(data.world);
            if (world != null) {
                Location itemLoc = new Location(world, data.x + 0.5, data.y + 1.12, data.z + 0.5);
                data.item = world.spawn(itemLoc, ItemDisplay.class, display -> {
                    display.setPersistent(false);
                    display.setInvulnerable(true);
                    display.setItemStack(data.shownItem.clone());
                    Transformation t = display.getTransformation();
                    t.getScale().set(new Vector3f(0.48f, 0.48f, 0.48f));
                    display.setTransformation(t);
                });
            }
        }
    }

    private Component textFor(TableData data) {
        if (data.state == State.RESEARCHING) {
            BlueprintManager.Blueprint bp = blueprints.get(data.blueprintId);
            String name = bp == null ? "przedmiot" : bp.name;
            return Text.mini("<gold><bold>Stol Badawczy</bold></gold>\n<yellow>Badanie: " + name + "...</yellow>");
        }
        if (data.state == State.SUCCESS) {
            return Text.mini("<green><bold>BADANIE UDANE</bold></green>\n<white>PPM, aby odebrac schemat</white>");
        }
        if (data.state == State.FAILED) {
            return Text.mini("<red><bold>BADANIE NIEUDANE</bold></red>\n<gray>PPM kolejnym przedmiotem, aby sprobowac ponownie</gray>");
        }
        return Text.mini("<gold><bold>Stol Badawczy</bold></gold>\n<gray>PPM przedmiotem, aby rozpoczac badanie</gray>");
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
            // Aktywne badanie nie jest wznawiane po restarcie, bo item zostal juz zuzyty.
            // Stany SUCCESS zostaja, zeby gracz mogl odebrac gotowy schemat po restarcie.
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
        save();
        for (TableData data : tables.values()) removeVisuals(data);
    }

    private enum State {
        IDLE, RESEARCHING, SUCCESS, FAILED
    }

    private static final class TableData {
        final String world;
        final int x, y, z;
        State state = State.IDLE;
        String blueprintId;
        ItemStack shownItem;
        TextDisplay text;
        ItemDisplay item;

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
