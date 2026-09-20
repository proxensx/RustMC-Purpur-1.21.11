package pl.rustbuild.listener;

import pl.rustbuild.RustBuildPlugin;
import pl.rustbuild.model.BlockSpec;
import pl.rustbuild.model.PieceType;
import pl.rustbuild.model.Structure;
import pl.rustbuild.util.ActionBar;

import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Openable;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPhysicsEvent;
import org.bukkit.event.block.BlockRedstoneEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;

/**
 * Obsluga zamykanych przejsc nalezacych do konstrukcji RustMC.
 * Doorway uzywa IRON_DOOR, a GATEWAY dwoch OAK_FENCE_GATE jeden nad drugim.
 * Oba typy maja identyczna autoryzacje TC.
 */
public final class DoorListener implements Listener {
    private final RustBuildPlugin plugin;

    public DoorListener(RustBuildPlugin plugin) {
        this.plugin = plugin;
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

    private boolean managed(Block block) {
        return passageAt(block) != null;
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
        // dwoch gate'ach ich stan moglby sie rozjechac.
        e.setCancelled(true);
        e.setUseInteractedBlock(Event.Result.DENY);
        e.setUseItemInHand(Event.Result.DENY);

        Location accessLocation = e.getClickedBlock().getLocation().add(0.5D, 0.5D, 0.5D);
        Location center = new Location(
                e.getClickedBlock().getWorld(),
                passage.x + 2.5D,
                passage.y,
                passage.z + 2.5D);

        if (plugin.cupboards().hasTerritory(center)) {
            accessLocation = center;
        }

        if (plugin.cupboards().hasTerritory(accessLocation)
                && !plugin.cupboards().isAuthorized(p, accessLocation)) {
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
        Material filler = passage.type == PieceType.GATEWAY
                ? Material.OAK_FENCE_GATE
                : Material.IRON_DOOR;

        // Synchronizujemy WSZYSTKIE elementy przejscia. Dla Doorway sa to dwie
        // polowy drzwi, a dla GATEWAY dwa plotki jeden nad drugim.
        for (BlockSpec spec : passage.blocks.values()) {
            if (spec.mat != filler) continue;

            Block block = e.getClickedBlock().getWorld().getBlockAt(spec.x, spec.y, spec.z);
            BlockData data = block.getBlockData();
            if (data instanceof Openable openable) {
                openable.setOpen(open);
                block.setBlockData(openable, false);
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
