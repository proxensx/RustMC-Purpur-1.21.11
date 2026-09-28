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
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Ladder;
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
import org.bukkit.inventory.EquipmentSlot;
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

    /**
     * Na wrogim TC gracz jest juz FAKTYCZNIE w GameMode.ADVENTURE
     * (ustawia to ToolCupboardManager), wiec zwyklych blokow klient nawet nie
     * probuje stawiac. Jedyny wyjatek to raidowa drabina: obslugujemy ja
     * recznie, bo vanilla Adventure nie pozwolilby jej postawic.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void hostileAdventureLadder(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null) return;

        ItemStack used = e.getItem();
        if (used == null || used.getType() != Material.LADDER) return;

        Player player = e.getPlayer();
        BlockFace face = e.getBlockFace();
        if (face != BlockFace.NORTH
                && face != BlockFace.SOUTH
                && face != BlockFace.EAST
                && face != BlockFace.WEST) {
            return;
        }

        Block target = e.getClickedBlock().getRelative(face);
        if (plugin.cupboards().hostileTerritoryCenter(
                player, target.getLocation()) == null) {
            return;
        }

        // Od tej chwili to my obslugujemy placement - vanilla Adventure
        // nie moze ani postawic itemu, ani pobrac jednej sztuki ze stacka.
        e.setCancelled(true);
        e.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
        e.setUseItemInHand(org.bukkit.event.Event.Result.DENY);

        if (countLadders(player) < 32) {
            player.sendMessage(
                    ChatColor.RED + "Zeby postawic drabine na wrogim terenie potrzebujesz 32 sztuk."
            );
            return;
        }

        // Po udanym manualnym placementcie klient potrafi jeszcze raz wyslac
        // interact dla tego samego miejsca. Nie pokazujemy wtedy falszywego
        // "Tutaj nie mozesz..." na actionbarze.
        if (target.getType() == Material.LADDER) {
            return;
        }

        if (!Placer.isReplaceableDecoration(target.getType())
                || !e.getClickedBlock().getType().isSolid()) {
            ActionBar.send(player, ChatColor.RED + "Tutaj nie mozesz postawic drabiny.");
            return;
        }

        Ladder ladder = (Ladder) Material.LADDER.createBlockData();
        ladder.setFacing(face);
        target.setBlockData(ladder, true);

        // Manualny placement nie zuzywa itemu sam, wiec pobieramy pelne 32.
        takeLadders(player, 32);
        player.updateInventory();
        player.playSound(target.getLocation(), Sound.BLOCK_LADDER_PLACE, 1.0F, 1.0F);

        ActionBar.send(
                player,
                ChatColor.YELLOW + "Drabina na wrogim terenie: "
                        + ChatColor.RED + "-32 drabiny"
        );
    }

    /**
     * Adventure nie pozwala vanilla niszczyc blokow, dlatego raidowe drabiny
     * na wrogim TC obslugujemy recznie. Nie dropimy drabiny z powrotem, zeby
     * koszt 32 sztuk nie dal sie odzyskiwac przez stawianie/lamanie.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void breakHostileAdventureLadder(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (e.getAction() != Action.LEFT_CLICK_BLOCK || e.getClickedBlock() == null) return;

        Player player = e.getPlayer();
        Block block = e.getClickedBlock();

        if (block.getType() != Material.LADDER) return;
        if (player.getGameMode() != org.bukkit.GameMode.ADVENTURE) return;
        if (plugin.cupboards().hostileTerritoryCenter(
                player, block.getLocation()) == null) {
            return;
        }

        e.setCancelled(true);
        e.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);

        block.setType(Material.AIR, false);
        player.playSound(block.getLocation(), Sound.BLOCK_LADDER_BREAK, 1.0F, 1.0F);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void protectMapPlacement(BlockPlaceEvent e) {
        // Creative omija blokade recznego stawiania mapy.
        if (e.getPlayer().getGameMode() == org.bukkit.GameMode.CREATIVE) return;

        Material type = e.getBlockPlaced().getType();
        boolean hostileTerritory = plugin.cupboards().hostileTerritoryCenter(
                e.getPlayer(), e.getBlockPlaced().getLocation()) != null;

        // Poza wrogim TC drabina jest zwyklym blokiem i kosztuje 1 sztuke.
        // Na wrogim TC placement obsluguje hostileAdventureLadder().
        if (type == Material.LADDER) {
            if (hostileTerritory) {
                e.setCancelled(true);
            }
            return;
        }

        // Nawet dozwolonych recznych blokow nie mozna stawiac na cudzym
        // terenie Tool Cupboard bez autoryzacji.
        if (hostileTerritory) {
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
                || type == Material.LECTERN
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

    private int countLadders(Player player) {
        int amount = 0;
        for (ItemStack item : player.getInventory().getContents()) {
            if (item != null && item.getType() == Material.LADDER) {
                amount += item.getAmount();
            }
        }
        return amount;
    }

    private void takeLadders(Player player, int amount) {
        if (amount <= 0) return;

        ItemStack[] contents = player.getInventory().getContents();
        for (int i = 0; i < contents.length && amount > 0; i++) {
            ItemStack item = contents[i];
            if (item == null || item.getType() != Material.LADDER) continue;

            int take = Math.min(amount, item.getAmount());
            int left = item.getAmount() - take;
            amount -= take;

            if (left <= 0) contents[i] = null;
            else item.setAmount(left);
        }

        player.getInventory().setContents(contents);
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
                || b.getType() == Material.CHEST
                || b.getType() == Material.ENCHANTING_TABLE
                || b.getType() == Material.ANVIL
                || b.getType() == Material.LECTERN
                || b.getType() == Material.LADDER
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
