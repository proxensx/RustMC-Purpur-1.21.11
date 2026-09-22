package pl.rustbuild.listener;

import pl.rustbuild.RustBuildPlugin;
import pl.rustbuild.manager.BuildManager;
import pl.rustbuild.model.BlockSpec;
import pl.rustbuild.model.PieceType;
import pl.rustbuild.model.Structure;
import pl.rustbuild.util.ActionBar;

import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Openable;
import org.bukkit.block.data.type.Door;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPhysicsEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockRedstoneEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/**
 * Obsluga zamykanych przejsc nalezacych do konstrukcji RustMC.
 *
 * Doorway sam w sobie jest teraz PUSTY. Dwa srodkowe AIR BlockSpecy sa
 * logicznymi slotami, w ktorych gracz moze recznie postawic crafted "Drzwi".
 * GATEWAY nadal ma dwa OAK_FENCE_GATE jako czesc konstrukcji.
 */
public final class DoorListener implements Listener {
    private final RustBuildPlugin plugin;

    public DoorListener(RustBuildPlugin plugin) {
        this.plugin = plugin;
    }

    public static ItemStack createDoorItem() {
        ItemStack item = new ItemStack(Material.IRON_DOOR);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.GOLD + "Drzwi");
            item.setItemMeta(meta);
        }
        return item;
    }

    private Structure passageAt(Block block) {
        if (block == null) return null;

        Material material = block.getType();
        for (Structure structure : plugin.manager().occupants(
                block.getWorld().getName(), block.getX(), block.getY(), block.getZ())) {

            if (structure.type == PieceType.DOORWAY && material == Material.IRON_DOOR) {
                return structure;
            }
            if (structure.type == PieceType.GATEWAY && material == Material.OAK_FENCE_GATE) {
                return structure;
            }
        }
        return null;
    }

    /**
     * Zwraca Doorway tylko wtedy, gdy wskazany blok jest jednym z jego
     * logicznych AIR-slotow drzwiowych.
     */
    private Structure doorwaySlotAt(Block block, boolean lowerOnly) {
        if (block == null) return null;

        for (Structure structure : plugin.manager().occupants(
                block.getWorld().getName(), block.getX(), block.getY(), block.getZ())) {

            if (structure.type != PieceType.DOORWAY) continue;

            BlockSpec spec = structure.blocks.get(
                    BuildManager.key(block.getX(), block.getY(), block.getZ())
            );

            if (spec == null || spec.mat != Material.AIR) continue;
            if (lowerOnly && block.getY() != structure.y + 1) continue;

            return structure;
        }

        return null;
    }

    private boolean managed(Block block) {
        return passageAt(block) != null;
    }

    private Location accessLocation(Structure passage, Block block) {
        Location clicked = block.getLocation().add(0.5D, 0.5D, 0.5D);
        Location center = new Location(
                block.getWorld(),
                passage.x + 2.5D,
                passage.y,
                passage.z + 2.5D
        );

        return plugin.cupboards().hasTerritory(center) ? center : clicked;
    }

    /**
     * Otwieranie zachowuje stare zasady: jezeli jest TC, wymaga autoryzacji.
     * Poza TC przejscie nadal moze byc normalnie otwierane.
     */
    private boolean canOpen(Player player, Structure passage, Block block) {
        Location access = accessLocation(passage, block);
        return !plugin.cupboards().hasTerritory(access)
                || plugin.cupboards().isAuthorized(player, access);
    }

    /**
     * Stawianie/wyjmowanie drzwi jest mocniejsze:
     * - na terenie Szafy wymaga autoryzacji,
     * - poza TC wymaga wlasciciela Doorwaya albo admina.
     */
    private boolean canModify(Player player, Structure passage, Block block) {
        Location access = accessLocation(passage, block);

        if (plugin.cupboards().hasTerritory(access)) {
            return plugin.cupboards().isAuthorized(player, access);
        }

        return (passage.owner != null && passage.owner.equals(player.getUniqueId()))
                || player.hasPermission("rustbuild.admin");
    }

    private boolean isPickaxe(ItemStack item) {
        return item != null
                && item.getType() != Material.AIR
                && item.getType().name().endsWith("_PICKAXE");
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void placeDoor(BlockPlaceEvent event) {
        Block placed = event.getBlockPlaced();
        if (placed.getType() != Material.IRON_DOOR) return;

        Structure doorway = doorwaySlotAt(placed, true);
        if (doorway == null) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(
                    ChatColor.RED + "Drzwi mozna postawic tylko w pustym Doorwayu."
            );
            return;
        }

        if (!canModify(event.getPlayer(), doorway, placed)) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(
                    ChatColor.RED + "Nie masz autoryzacji do postawienia drzwi w tym Doorwayu."
            );
            return;
        }

        // Wymuszamy kierunek zgodny ze sciana Doorwaya zamiast kierunku
        // wynikajacego z miejsca, z ktorego gracz kliknal.
        orientDoor(doorway, placed);
    }

    private void orientDoor(Structure doorway, Block lower) {
        BlockFace facing;
        switch (doorway.rot & 3) {
            case 0: facing = BlockFace.NORTH; break;
            case 1: facing = BlockFace.EAST; break;
            case 2: facing = BlockFace.SOUTH; break;
            default: facing = BlockFace.WEST; break;
        }

        for (BlockSpec spec : doorway.blocks.values()) {
            if (spec.mat != Material.AIR) continue;

            Block block = lower.getWorld().getBlockAt(spec.x, spec.y, spec.z);
            if (block.getType() != Material.IRON_DOOR) continue;

            BlockData data = block.getBlockData();
            if (data instanceof Door door) {
                door.setFacing(facing);
                door.setOpen(false);
                block.setBlockData(door, false);
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void breakDoor(BlockBreakEvent event) {
        Block block = event.getBlock();
        if (block.getType() != Material.IRON_DOOR) return;

        Structure doorway = passageAt(block);
        if (doorway == null) return;

        // Przejmujemy break przed BuildListenerem, zeby kopanie osobnych drzwi
        // nigdy nie zadawalo damage HP calego Doorwaya.
        event.setCancelled(true);
        event.setDropItems(false);

        Player player = event.getPlayer();

        if (!isPickaxe(player.getInventory().getItemInMainHand())) {
            ActionBar.send(player, ChatColor.RED + "Drzwi musisz zniszczyc kilofem.");
            return;
        }

        if (!canModify(player, doorway, block)) {
            ActionBar.send(player, ChatColor.RED + "Nie masz autoryzacji do tych drzwi.");
            return;
        }

        Block dropAt = block;
        boolean removed = false;

        for (BlockSpec spec : doorway.blocks.values()) {
            if (spec.mat != Material.AIR) continue;

            Block part = block.getWorld().getBlockAt(spec.x, spec.y, spec.z);
            if (part.getType() == Material.IRON_DOOR) {
                if (spec.y == doorway.y + 1) dropAt = part;
                part.setType(Material.AIR, false);
                removed = true;
            }
        }

        if (!removed) return;

        if (player.getGameMode() != GameMode.CREATIVE) {
            block.getWorld().dropItemNaturally(
                    dropAt.getLocation().add(0.5D, 0.25D, 0.5D),
                    createDoorItem()
            );
        }

        block.getWorld().playSound(
                dropAt.getLocation(),
                Sound.BLOCK_IRON_DOOR_CLOSE,
                0.8F,
                0.75F
        );
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void interact(PlayerInteractEvent e) {
        // PPM potrafi przyjsc osobno dla obu rak.
        if (e.getHand() != null && e.getHand() != EquipmentSlot.HAND) return;
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null) return;

        Structure passage = passageAt(e.getClickedBlock());
        if (passage == null) return;

        Player p = e.getPlayer();
        if (RustBuildPlugin.isHammer(e.getItem())
                || RustBuildPlugin.isPlan(e.getItem())
                || (e.getItem() != null && e.getItem().getType() == Material.TNT)) {
            return;
        }

        // Nie pozwalamy vanilla samemu przelaczac gate'a/drzwi - inaczej przy
        // dwoch elementach ich stan moglby sie rozjechac.
        e.setCancelled(true);
        e.setUseInteractedBlock(Event.Result.DENY);
        e.setUseItemInHand(Event.Result.DENY);

        if (!canOpen(p, passage, e.getClickedBlock())) {
            ActionBar.send(
                    p,
                    ChatColor.RED + (passage.type == PieceType.GATEWAY
                            ? "Nie masz dostepu do tego przejscia."
                            : "Nie masz dostepu do tych drzwi."));
            return;
        }

        BlockData clickedData = e.getClickedBlock().getBlockData();
        if (!(clickedData instanceof Openable clickedOpenable)) return;

        boolean open = !clickedOpenable.isOpen();

        // Synchronizujemy wszystkie funkcjonalne elementy przejscia.
        for (BlockSpec spec : passage.blocks.values()) {
            boolean functional;
            if (passage.type == PieceType.GATEWAY) {
                functional = spec.mat == Material.OAK_FENCE_GATE;
            } else {
                // W Doorwayu AIR spec jest logicznym miejscem osobnych drzwi.
                functional = spec.mat == Material.AIR;
            }

            if (!functional) continue;

            Block part = e.getClickedBlock().getWorld().getBlockAt(spec.x, spec.y, spec.z);

            if (passage.type == PieceType.DOORWAY
                    && part.getType() != Material.IRON_DOOR) {
                continue;
            }

            BlockData data = part.getBlockData();
            if (data instanceof Openable openable) {
                openable.setOpen(open);
                part.setBlockData(openable, false);
            }
        }

        Sound sound;
        if (passage.type == PieceType.GATEWAY) {
            sound = open ? Sound.BLOCK_FENCE_GATE_OPEN : Sound.BLOCK_FENCE_GATE_CLOSE;
        } else {
            sound = open ? Sound.BLOCK_IRON_DOOR_OPEN : Sound.BLOCK_IRON_DOOR_CLOSE;
        }
        e.getClickedBlock().getWorld().playSound(e.getClickedBlock().getLocation(), sound, 1f, 1f);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void redstone(BlockRedstoneEvent e) {
        if (managed(e.getBlock())) {
            e.setNewCurrent(e.getOldCurrent());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void physics(BlockPhysicsEvent e) {
        if (managed(e.getBlock())) {
            e.setCancelled(true);
        }
    }
}
