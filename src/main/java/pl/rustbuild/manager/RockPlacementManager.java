package pl.rustbuild.manager;

import pl.rustbuild.RustBuildPlugin;
import pl.rustbuild.model.Structure;
import pl.rustbuild.util.ActionBar;

import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.RayTraceResult;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Crafted resource rocks:
 * - POLISHED_GRANITE = Mala Skalka
 * - POLISHED_ANDESITE = Duza Skalka
 * - po wzieciu do reki gracz widzi prywatny glass preview,
 * - PPM stawia regularny ksztalt ze STONE i od razu rejestruje resource-node.
 */
public final class RockPlacementManager implements Listener {

    public static final String SMALL_NAME = ChatColor.GOLD + "Mala Skalka";
    public static final String LARGE_NAME = ChatColor.GOLD + "Duza Skalka";

    private static final int[][] SMALL_SHAPE = {
            {0,0,0},
            {1,0,0},{-1,0,0},{0,0,1},{0,0,-1},
            {1,0,1},{-1,0,1},{1,0,-1},{-1,0,-1},
            {0,1,0},{1,1,0},{-1,1,0},{0,1,1},{0,1,-1},
            {0,2,0}
    };

    private static final int[][] LARGE_SHAPE = {
            {0,0,0},
            {1,0,0},{-1,0,0},{0,0,1},{0,0,-1},
            {1,0,1},{-1,0,1},{1,0,-1},{-1,0,-1},
            {2,0,0},{-2,0,0},{0,0,2},{0,0,-2},
            {2,0,1},{2,0,-1},{-2,0,1},{-2,0,-1},
            {1,0,2},{-1,0,2},{1,0,-2},{-1,0,-2},

            {0,1,0},
            {1,1,0},{-1,1,0},{0,1,1},{0,1,-1},
            {1,1,1},{-1,1,1},{1,1,-1},{-1,1,-1},
            {2,1,0},{-2,1,0},{0,1,2},{0,1,-2},

            {0,2,0},
            {1,2,0},{-1,2,0},{0,2,1},{0,2,-1},
            {1,2,1},{-1,2,-1},

            {0,3,0},{1,3,0},{0,3,-1}
    };

    private final RustBuildPlugin plugin;
    private final Map<UUID, List<BlockDisplay>> previews = new HashMap<UUID, List<BlockDisplay>>();
    private final Map<UUID, String> previewSignatures = new HashMap<UUID, String>();
    private final BukkitTask task;

    public RockPlacementManager(RustBuildPlugin plugin) {
        this.plugin = plugin;

        this.task = plugin.getServer().getScheduler().runTaskTimer(
                plugin,
                this::tick,
                2L,
                4L
        );
    }

    public static ItemStack createSmallRockItem() {
        return named(Material.POLISHED_GRANITE, SMALL_NAME,
                ChatColor.GRAY + "PPM - postaw regularna mala skalke",
                ChatColor.DARK_GRAY + "HP po postawieniu: 20000");
    }

    public static ItemStack createLargeRockItem() {
        return named(Material.POLISHED_ANDESITE, LARGE_NAME,
                ChatColor.GRAY + "PPM - postaw regularna duza skalke",
                ChatColor.DARK_GRAY + "HP po postawieniu: 50000");
    }

    public static boolean isSmallRockItem(ItemStack item) {
        return hasName(item, Material.POLISHED_GRANITE, SMALL_NAME);
    }

    public static boolean isLargeRockItem(ItemStack item) {
        return hasName(item, Material.POLISHED_ANDESITE, LARGE_NAME);
    }

    public static boolean isRockItem(ItemStack item) {
        return isSmallRockItem(item) || isLargeRockItem(item);
    }

    private static boolean hasName(ItemStack item, Material material, String expected) {
        if (item == null || item.getType() != material || !item.hasItemMeta()) return false;
        ItemMeta meta = item.getItemMeta();
        return meta != null && meta.hasDisplayName()
                && expected.equals(meta.getDisplayName());
    }

    private static ItemStack named(Material material, String name, String... lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            if (lore != null && lore.length > 0) {
                meta.setLore(java.util.Arrays.asList(lore));
            }
            item.setItemMeta(meta);
        }
        return item;
    }

    private void tick() {
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            ItemStack held = player.getInventory().getItemInMainHand();
            boolean large = isLargeRockItem(held);

            if (!large && !isSmallRockItem(held)) {
                clearPreview(player);
                continue;
            }

            PlacementTarget target = target(player, large);
            if (target == null) {
                clearPreview(player);
                continue;
            }

            String signature = player.getWorld().getUID()
                    + ":" + target.base.getBlockX()
                    + ":" + target.base.getBlockY()
                    + ":" + target.base.getBlockZ()
                    + ":" + large
                    + ":" + target.valid;

            if (signature.equals(previewSignatures.get(player.getUniqueId()))) {
                continue;
            }

            clearPreview(player);
            previewSignatures.put(player.getUniqueId(), signature);

            Material glass = target.valid
                    ? Material.LIME_STAINED_GLASS
                    : Material.RED_STAINED_GLASS;

            List<BlockDisplay> list = new ArrayList<BlockDisplay>();
            for (Location location : shapeLocations(target.base, large)) {
                BlockDisplay display = location.getWorld().spawn(location, BlockDisplay.class, entity -> {
                    entity.setBlock(glass.createBlockData());
                    entity.setPersistent(false);
                    entity.setInvulnerable(true);
                    entity.setVisibleByDefault(false);
                    entity.setBrightness(new org.bukkit.entity.Display.Brightness(15, 15));
                    entity.setShadowRadius(0.0F);
                    entity.setShadowStrength(0.0F);
                });

                player.showEntity(plugin, display);
                list.add(display);
            }

            previews.put(player.getUniqueId(), list);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void place(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) return;

        ItemStack held = event.getItem();
        boolean large = isLargeRockItem(held);
        if (!large && !isSmallRockItem(held)) return;

        event.setCancelled(true);
        event.setUseInteractedBlock(Event.Result.DENY);
        event.setUseItemInHand(Event.Result.DENY);

        Player player = event.getPlayer();
        PlacementTarget target = target(player, large);

        if (target == null || !target.valid) {
            ActionBar.send(player, ChatColor.RED + "Nie mozesz postawic tutaj tej skalki.");
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.7F, 0.75F);
            return;
        }

        List<Location> blocks = shapeLocations(target.base, large);

        if (!plugin.rocks().registerPlacedRock(blocks, large)) {
            ActionBar.send(player, ChatColor.RED + "Nie udalo sie postawic skalki.");
            return;
        }

        if (player.getGameMode() != GameMode.CREATIVE) {
            ItemStack main = player.getInventory().getItemInMainHand();
            if (main.getAmount() <= 1) {
                player.getInventory().setItemInMainHand(new ItemStack(Material.AIR));
            } else {
                main.setAmount(main.getAmount() - 1);
                player.getInventory().setItemInMainHand(main);
            }
        }

        clearPreview(player);
        player.playSound(target.base, Sound.BLOCK_STONE_PLACE, 1.0F, large ? 0.72F : 0.92F);
        ActionBar.send(
                player,
                ChatColor.GREEN + (large ? "Postawiono DUZA SKALKE - 50000 HP" : "Postawiono MALA SKALKE - 20000 HP")
        );
    }

    private PlacementTarget target(Player player, boolean large) {
        RayTraceResult trace = player.rayTraceBlocks(7.0D);
        if (trace == null || trace.getHitBlock() == null || trace.getHitBlockFace() == null) {
            return null;
        }

        Block hit = trace.getHitBlock();
        BlockFace face = trace.getHitBlockFace();
        Block baseBlock = hit.getRelative(face);

        // Najbardziej naturalne stawianie jest na gornej powierzchni.
        // Boczne klikniecie moze nadal zadzialac, ale tylko jesli ksztalt ma
        // prawdziwe podloze pod swoim srodkiem.
        Location base = baseBlock.getLocation();
        boolean valid = validate(player, base, large);

        return new PlacementTarget(base, valid);
    }

    private boolean validate(Player player, Location base, boolean large) {
        if (base == null || base.getWorld() == null) return false;

        if (plugin.safeZone() != null
                && plugin.safeZone().isInsideBuildBuffer(base)) {
            return false;
        }

        if (!plugin.cupboards().canBuild(player, base)) {
            return false;
        }

        Block below = base.getBlock().getRelative(BlockFace.DOWN);
        if (!below.getType().isSolid()) {
            return false;
        }

        for (Location location : shapeLocations(base, large)) {
            Block block = location.getBlock();
            Material type = block.getType();

            if (!(type.isAir()
                    || type == Material.SHORT_GRASS
                    || type == Material.TALL_GRASS
                    || type == Material.FERN
                    || type == Material.LARGE_FERN
                    || type == Material.SNOW
                    || type == Material.DEAD_BUSH)) {
                return false;
            }

            Structure structure = plugin.manager().getAt(block);
            if (structure != null) {
                return false;
            }
        }

        return true;
    }

    private List<Location> shapeLocations(Location base, boolean large) {
        int[][] shape = large ? LARGE_SHAPE : SMALL_SHAPE;
        List<Location> out = new ArrayList<Location>(shape.length);

        for (int[] offset : shape) {
            out.add(base.clone().add(offset[0], offset[1], offset[2]));
        }

        return out;
    }

    private void clearPreview(Player player) {
        if (player == null) return;

        List<BlockDisplay> list = previews.remove(player.getUniqueId());
        if (list != null) {
            for (BlockDisplay display : list) {
                if (display != null && display.isValid()) {
                    display.remove();
                }
            }
        }

        previewSignatures.remove(player.getUniqueId());
    }

    @EventHandler
    public void quit(PlayerQuitEvent event) {
        clearPreview(event.getPlayer());
    }

    public void close() {
        if (task != null) task.cancel();

        for (List<BlockDisplay> list : previews.values()) {
            for (BlockDisplay display : list) {
                if (display != null && display.isValid()) {
                    display.remove();
                }
            }
        }

        previews.clear();
        previewSignatures.clear();
    }

    private static final class PlacementTarget {
        final Location base;
        final boolean valid;

        PlacementTarget(Location base, boolean valid) {
            this.base = base;
            this.valid = valid;
        }
    }
}
