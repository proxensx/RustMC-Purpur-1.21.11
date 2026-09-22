package pl.rustbuild.listener;

import pl.rustbuild.*;
import pl.rustbuild.listener.*;
import pl.rustbuild.manager.*;
import pl.rustbuild.model.*;
import pl.rustbuild.build.*;
import pl.rustbuild.util.*;
import pl.rustbuild.command.*;

import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.ItemStack;

import java.util.Map;

public final class CraftingListener implements Listener {

    private final RustBuildPlugin plugin;

    public CraftingListener(RustBuildPlugin plugin) {
        this.plugin = plugin;
    }

    // =========================================================
    // JEDYNY VANILLA CRAFT:
    // DOKLADNIE JEDEN ZAJETY SLOT Z OAK LOG -> WORKBENCH
    // Stack 64 logow w jednym slocie tez jest OK i zuzywa po 1.
    // =========================================================

    @EventHandler(priority = EventPriority.HIGHEST)
    public void prepare(PrepareItemCraftEvent e) {
        CraftingInventory inv = e.getInventory();

        if (isWorkbenchRecipe(inv)) {
            inv.setResult(new ItemStack(Material.CRAFTING_TABLE, 1));
        } else {
            inv.setResult(null);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void craft(CraftItemEvent e) {
        CraftingInventory inv = e.getInventory();

        if (!isWorkbenchRecipe(inv)) {
            e.setCancelled(true);
            if (e.getWhoClicked() instanceof Player) {
                ((Player) e.getWhoClicked()).sendMessage(ChatColor.RED + "Vanilla crafting jest wylaczony.");
            }
            return;
        }

        e.setCancelled(true);

        if (!(e.getWhoClicked() instanceof Player)) return;
        Player p = (Player) e.getWhoClicked();

        ItemStack[] matrix = inv.getMatrix();
        boolean consumed = false;

        for (int i = 0; i < matrix.length; i++) {
            ItemStack it = matrix[i];
            if (!isOakLog(it)) continue;

            if (it.getAmount() <= 1) {
                matrix[i] = null;
            } else {
                it.setAmount(it.getAmount() - 1);
                matrix[i] = it;
            }

            consumed = true;
            break;
        }

        if (!consumed) {
            inv.setResult(null);
            return;
        }

        inv.setMatrix(matrix);

        ItemStack table = new ItemStack(Material.CRAFTING_TABLE, 1);
        Map<Integer, ItemStack> rest = p.getInventory().addItem(table);
        for (ItemStack left : rest.values()) {
            p.getWorld().dropItemNaturally(p.getLocation(), left);
        }

        p.updateInventory();

        if (isWorkbenchRecipe(inv)) {
            inv.setResult(new ItemStack(Material.CRAFTING_TABLE, 1));
        } else {
            inv.setResult(null);
        }
    }

    private boolean isWorkbenchRecipe(CraftingInventory inv) {
        if (inv == null) return false;

        int occupied = 0;

        for (ItemStack it : inv.getMatrix()) {
            if (it == null || it.getType() == Material.AIR) continue;
            if (!isOakLog(it)) return false;
            occupied++;
        }

        return occupied == 1;
    }

    @SuppressWarnings("deprecation")
    private boolean isOakLog(ItemStack it) {
        if (it == null || it.getType() != Material.OAK_LOG) return false;
        return (it.getDurability() & 0x3) == 0;
    }

    // =========================================================
    // CRAFTING TABLE -> RUST CRAFTING
    // =========================================================

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void workbench(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null) return;
        if (e.getClickedBlock().getType() != Material.CRAFTING_TABLE) return;

        e.setCancelled(true);
        plugin.crafting().openMain(e.getPlayer());
    }

    // =========================================================
    // RUST GUI
    // =========================================================

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void menu(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player)) return;

        String title = e.getView().getTitle();
        if (!plugin.crafting().isMenu(title)) return;

        e.setCancelled(true);

        if (e.getRawSlot() < 0 || e.getRawSlot() >= e.getInventory().getSize()) return;

        plugin.crafting().click((Player) e.getWhoClicked(), title, e.getRawSlot());
    }

    // =========================================================
    // STAWIANIE BLOKOW NA MAPIE
    // =========================================================

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void protectMapPlacement(BlockPlaceEvent e) {
        // Creative omija blokade recznego stawiania mapy.
        if (e.getPlayer().getGameMode() == org.bukkit.GameMode.CREATIVE) return;

        Material type = e.getBlockPlaced().getType();

        // Nawet dozwolonych recznych blokow nie mozna stawiac na cudzym
        // terenie Tool Cupboard bez autoryzacji.
        if (!plugin.cupboards().canBuild(e.getPlayer(), e.getBlockPlaced().getLocation())) {
            e.setCancelled(true);
            ActionBar.send(e.getPlayer(), ChatColor.RED + "Ten teren jest chroniony przez cudza Szafe");
            return;
        }

        // Jedyne zwykle bloki, ktore gracz moze stawiac recznie.
        // Szafa (SPONGE) ma dalej swoja dodatkowa walidacje w BuildListener.
        if (type == Material.CRAFTING_TABLE
                || type == Material.FURNACE
                || type == Material.CHEST
                || type == Material.ENCHANTING_TABLE
                || type == Material.ANVIL
                || isBed(type)
                || type == Material.SPONGE
                || (type == Material.IRON_DOOR && isDoorwayDoorSlot(e.getBlockPlaced()))) {
            return;
        }

        // TNT/C4 jest obslugiwane osobno przez RaidCharges i nie moze byc
        // stawiane jako zwykly vanilla blok.
        e.setCancelled(true);
        ActionBar.send(e.getPlayer(), ChatColor.RED + "Nie mozesz stawiac tego bloku na mapie");
    }

    /**
     * Craftowane Drzwi sa jedynym dodatkowym blokiem, ktory wolno recznie
     * postawic na mapie, ale tylko w logicznym AIR slocie konstrukcji DOORWAY.
     * Dokladna autoryzacje i orientacje drzwi sprawdza DoorListener.
     */
    private boolean isDoorwayDoorSlot(Block block) {
        if (block == null) return false;

        for (Structure structure : plugin.manager().occupants(
                block.getWorld().getName(),
                block.getX(),
                block.getY(),
                block.getZ())) {

            if (structure.type != PieceType.DOORWAY) continue;

            BlockSpec spec = structure.blocks.get(
                    BuildManager.key(block.getX(), block.getY(), block.getZ())
            );

            if (spec != null && spec.mat == Material.AIR) {
                return true;
            }
        }

        return false;
    }

    // =========================================================
    // OCHRONA NORMALNEJ MAPY
    // =========================================================

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void protectMap(BlockBreakEvent e) {
        if (e.isCancelled()) return;

        // Creative moze normalnie niszczyc naturalne bloki mapy.
        if (e.getPlayer().getGameMode() == org.bukkit.GameMode.CREATIVE) return;

        Block b = e.getBlock();

        // RustBuild structures obsluguje BuildListener.
        if (plugin.manager().getAt(b) != null) return;

        // Fizyczny blok szafy jest obslugiwany przez system TC.
        if (b.getType() == Material.SPONGE) return;

        // Crafting table i piece gracz moze normalnie niszczyc.
        if (b.getType() == Material.CRAFTING_TABLE
                || b.getType() == Material.FURNACE
                || b.getType() == Material.FURNACE
                || b.getType() == Material.CHEST
                || b.getType() == Material.ENCHANTING_TABLE
                || b.getType() == Material.ANVIL
                || isBed(b.getType())) return;

        // STONE i LOG/LOG_2 zostawiamy RockManagerowi.
        // Jesli to prawdziwa skalka/drzewo, RockManager przejmie event.
        if (b.getType() == Material.STONE
                || b.getType() == Material.OAK_LOG
                || b.getType() == Material.ACACIA_LOG) return;

        // Reszta naturalnej mapy jest niezniszczalna.
        e.setCancelled(true);
        e.setExpToDrop(0);
        ActionBar.send(e.getPlayer(), ChatColor.RED + "Nie mozesz niszczyc mapy");
    }

    private boolean isBed(Material material) {
        return material != null && material.name().endsWith("_BED");
    }

    @EventHandler
    public void quit(PlayerQuitEvent e) {
        plugin.crafting().quit(e.getPlayer());
    }
}
