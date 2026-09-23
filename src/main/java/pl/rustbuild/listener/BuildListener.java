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
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemDamageEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;

import java.util.Iterator;
import java.util.Map;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

public final class BuildListener implements Listener {

    private final RustBuildPlugin plugin;

    public BuildListener(
            RustBuildPlugin plugin) {

        this.plugin = plugin;
    }

    // =========================================================
    // MLOTEK: ZERO PVP + ZERO DURABILITY
    // =========================================================

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onHammerPvP(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof Player victim)) return;
        if (!(e.getDamager() instanceof Player attacker)) return;

        if (!RustBuildPlugin.isHammer(
                attacker.getInventory().getItemInMainHand())) {
            return;
        }

        e.setCancelled(true);
        e.setDamage(0.0D);

        ActionBar.send(
                attacker,
                ChatColor.RED + "Mlotek nie zadaje obrazen graczom."
        );
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onHammerDurability(PlayerItemDamageEvent e) {
        if (!RustBuildPlugin.isHammer(e.getItem())) return;
        e.setCancelled(true);
    }

    // =========================================================
    // INTERACT
    // =========================================================

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(
            PlayerInteractEvent e) {

        Player p =
                e.getPlayer();

        // PlayerInteractEvent przy PPM potrafi odpalic sie drugi raz dla OFF_HAND.
        // Gdy mlotek byl w main hand, drugi event mial e.getItem() == null i
        // wpadal do zwyklego podgladu HP konstrukcji. Obslugujemy tylko glowna reke.
        if (e.getHand() == EquipmentSlot.OFF_HAND) return;

        Action a =
                e.getAction();

        if ((a == Action.LEFT_CLICK_BLOCK
                || a == Action.RIGHT_CLICK_BLOCK)

                && e.getClickedBlock() != null

                && plugin.cupboards()
                .isCupboard(
                        e.getClickedBlock())) {

            if (!plugin.cupboards().canInteract(p, e.getClickedBlock())) {
                e.setCancelled(true);
                p.sendMessage(ChatColor.RED + "Podejdz blizej do Szafy.");
                return;
            }

            UUID owner =
                    plugin.cupboards()
                            .owner(
                                    e.getClickedBlock()
                            );

            String ownerName =
                    owner == null
                            ? "?"
                            : org.bukkit.Bukkit
                            .getOfflinePlayer(owner)
                            .getName();

            ActionBar.send(
                    p,

                    ChatColor.GOLD
                            + "SZAFA "
                            + ChatColor.GRAY
                            + "• wlasciciel: "
                            + ChatColor.WHITE

                            + (ownerName == null
                            ? owner.toString()
                            : ownerName)
            );

            if (a == Action.RIGHT_CLICK_BLOCK) {
                e.setCancelled(true);
                plugin.cupboards().openMenu(p, e.getClickedBlock());
                return;
            }
        }


        // Zwykly PPM moze pokazac HP, ale NIE gdy gracz trzyma mlotek.
        // Autoryzacja mlotka jest sprawdzana nizej i obcy gracz nie moze
        // dostac HP konstrukcji zanim ten check sie wykona.
        if (a == Action.RIGHT_CLICK_BLOCK
                && e.getClickedBlock() != null
                && !RustBuildPlugin.isHammer(e.getItem())) {

            Structure structure =
                    plugin.manager()
                            .getAt(e.getClickedBlock());

            if (structure != null
                    && !((e.getClickedBlock().getType() == Material.IRON_DOOR
                    && structure.type == PieceType.DOORWAY)
                    || (e.getClickedBlock().getType() == Material.OAK_FENCE_GATE
                    && structure.type == PieceType.GATEWAY))) {

                showHealth(
                        p,
                        structure
                );
            }
        }
        // =====================================================
        // HAMMER
        // =====================================================

        if (RustBuildPlugin.isHammer(
                e.getItem())) {

            if ((a == Action.LEFT_CLICK_BLOCK
                    || a == Action.RIGHT_CLICK_BLOCK)

                    && e.getClickedBlock() != null) {

                Structure structure =
                        plugin.manager()
                                .getAt(
                                        e.getClickedBlock()
                                );

                if (structure != null) {

                    e.setCancelled(true);

                    // Autoryzacje sprawdzamy dokladnie w miejscu kliknietego bloku.
                    // To wazne przy konstrukcjach stojacych blisko krawedzi zasiegu TC.
                    org.bukkit.Location accessLocation = e.getClickedBlock().getLocation().add(0.5D, 0.5D, 0.5D);

                    // Na terenie Szafy autoryzacja w TC jest OBOWIAZKOWA rowniez dla OP/admina.
                    // Dzieki temu testowanie jako OP nie omija systemu autoryzacji.
                    if (!canUseHammer(p, structure, accessLocation)) {
                        if (a == Action.RIGHT_CLICK_BLOCK) {
                            p.sendMessage(ChatColor.RED + "Nie masz dostepu do tej konstrukcji.");
                        } else {
                            ActionBar.send(p, ChatColor.RED + "Nie masz dostepu do tej konstrukcji");
                        }
                        return;
                    }

                    // Mlotek NIE pokazuje HP konstrukcji. PPM po poprawnej autoryzacji
                    // sluzy tylko do otwarcia menu mlotka.
                    if (a == Action.RIGHT_CLICK_BLOCK) {
                        plugin.menus().openUpgrade(p, structure);
                    }
                }
            }

            return;
        }

        // =====================================================
        // NIE PLAN
        // =====================================================

        if (!RustBuildPlugin.isPlan(
                e.getItem())) {

            if (a == Action.LEFT_CLICK_BLOCK
                    && e.getClickedBlock() != null) {

                Structure structure =
                        plugin.manager()
                                .getAt(
                                        e.getClickedBlock()
                                );

                if (structure != null) {

                    showHealth(
                            p,
                            structure
                    );
                }
            }

            return;
        }

        // =====================================================
        // PLAN
        // =====================================================

        e.setCancelled(true);

        PlayerState st =
                plugin.state(p);

        if (a == Action.LEFT_CLICK_AIR
                || a == Action.LEFT_CLICK_BLOCK) {

            plugin.tryPlace(
                    p,
                    st
            );

        } else if (
                a == Action.RIGHT_CLICK_AIR
                        || a == Action.RIGHT_CLICK_BLOCK) {

            plugin.menus()
                    .openBuild(p);
        }
    }

    // =========================================================
    // TOOL CUPBOARD
    // =========================================================

    @EventHandler(
            priority = EventPriority.HIGH,
            ignoreCancelled = true
    )
    public void onCupboardPlace(
            BlockPlaceEvent e) {

        if (!ToolCupboardManager.isItem(
                e.getItemInHand())) {

            return;
        }

        if (plugin.safeZone() != null
                && plugin.safeZone().isInsideBuildBuffer(e.getBlockPlaced().getLocation())) {
            e.setCancelled(true);
            e.getPlayer().sendMessage(ChatColor.RED + "Nie mozesz postawic Szafy tak blisko Safe Zone.");
            return;
        }

        Block below =
                e.getBlockPlaced()
                        .getRelative(
                                0,
                                -1,
                                0
                        );

        // Szafa moze stac na srodku/podlodze fundamentu, ale nigdy
        // bezposrednio na drewnianym obramowaniu fundamentu.
        if (below.getType() == Material.OAK_LOG || below.getType() == Material.ACACIA_LOG) {
            e.setCancelled(true);
            e.getPlayer().sendMessage(
                    ChatColor.RED + "Nie mozesz postawic Szafy na obramowaniu fundamentu"
            );
            return;
        }

        boolean foundation =
                false;

        boolean roof =
                false;

        for (Structure support :
                plugin.manager()
                        .occupants(
                                below.getWorld().getName(),
                                below.getX(),
                                below.getY(),
                                below.getZ())) {

            if (support.type.isGround()
                    && support.y == below.getY()) {

                foundation = true;
            }

            if (support.type == PieceType.ROOF
                    || support.type == PieceType.TRI_ROOF) {

                roof = true;
            }
        }

        if (!foundation
                || roof
                || !below.equals(
                e.getBlockAgainst())) {

            e.setCancelled(true);

            e.getPlayer()
                    .sendMessage(
                            ChatColor.RED
                                    + "Szafe mozna postawic tylko na fundamencie"
                    );

            return;
        }

        if (!plugin.cupboards()
                .place(
                        e.getPlayer(),
                        e.getBlockPlaced())) {

            e.setCancelled(true);

            e.getPlayer()
                    .sendMessage(
                            ChatColor.RED
                                    + "Zbyt blisko innej Szafy. Strefy ochrony nie moga sie nakladac."
                    );

            return;
        }

        e.getPlayer()
                .sendMessage(
                        ChatColor.GREEN
                                + "Postawiono Szafe. Teren bazy jest chroniony."
                );
    }

    // =========================================================
    // MENU
    // =========================================================

    @EventHandler(priority = EventPriority.HIGH)
    public void onMenuClick(
            InventoryClickEvent e) {

        if (!(e.getWhoClicked()
                instanceof Player)) {

            return;
        }

        Player p =
                (Player) e.getWhoClicked();

        String title =
                e.getView().getTitle();

        if (!BuildMenus.isBuildMenu(title)
                && !BuildMenus.UPGRADE_TITLE.equals(title)) {

            return;
        }

        e.setCancelled(true);

        if (e.getRawSlot() < 0
                || e.getRawSlot()
                >= e.getInventory().getSize()) {

            return;
        }

        // =====================================================
        // BUILD MENU
        // =====================================================

        if (BuildMenus.isBuildMenu(title)) {

            if (BuildMenus.BUILD_TITLE.equals(title)) {
                int slot = e.getRawSlot();
                if (slot == 19) plugin.menus().openCategory(p, BuildMenus.STAIRS_TITLE);
                else if (slot == 21) plugin.menus().openCategory(p, BuildMenus.WALLS_TITLE);
                else if (slot == 23) plugin.menus().openCategory(p, BuildMenus.FOUNDATIONS_TITLE);
                else if (slot == 25) plugin.menus().openCategory(p, BuildMenus.CEILINGS_TITLE);
                else if (slot == 31) plugin.menus().openCategory(p, BuildMenus.FENCES_TITLE);
                return;
            }
            if (e.getRawSlot() == 49) { plugin.menus().openBuild(p); return; }

            PieceType type = BuildMenus.pieceAt(title, e.getRawSlot());

            if (type == null) {
                return;
            }

            PlayerState state =
                    plugin.state(p);

            state.piece =
                    type;

            state.lastSig =
                    "";

            p.closeInventory();

            p.sendMessage(
                    plugin.describe(state)
            );

            return;
        }

        // =====================================================
        // UPGRADE MENU
        // =====================================================

        if (e.getRawSlot() != 13
                && e.getRawSlot() != 15
                && e.getRawSlot() != 31) {

            return;
        }

        Structure structure =
                plugin.menus()
                        .upgradeTarget(p);

        if (structure == null) {

            p.closeInventory();

            p.sendMessage(
                    ChatColor.RED
                            + "Ta konstrukcja juz nie istnieje."
            );

            return;
        }

        org.bukkit.Location structureLocation = new org.bukkit.Location(
                p.getWorld(), structure.x + 2.5D, structure.y, structure.z + 2.5D);

        if (!canUseHammer(p, structure, structureLocation)) {
            p.closeInventory();
            p.sendMessage(ChatColor.RED + "Nie masz dostepu do tej konstrukcji.");
            return;
        }

        if (!RustBuildPlugin.isHammer(
                p.getInventory().getItemInMainHand())

                || !p.getWorld()
                .getName()
                .equals(
                        structure.world)

                || p.getLocation()
                .distanceSquared(
                        new org.bukkit.Location(
                                p.getWorld(),
                                structure.x + 2.5,
                                structure.y + 2.5,
                                structure.z + 2.5))

                > 144) {

            p.closeInventory();

            return;
        }

        // =====================================================
        // REPAIR
        // =====================================================

        if (e.getRawSlot() == 13) {
            boolean repairAllowed = p.hasPermission("rustbuild.admin")
                    || (structure.owner != null && structure.owner.equals(p.getUniqueId()))
                    || (plugin.cupboards().hasTerritory(structureLocation)
                    && plugin.cupboards().isAuthorized(p, structureLocation));

            if (!repairAllowed) {
                p.closeInventory();
                p.sendMessage(ChatColor.RED + "Nie masz dostepu do naprawy tej konstrukcji.");
                return;
            }

            if (plugin.cupboards().isRaidActive(structureLocation)) {
                p.sendMessage(ChatColor.RED + "Raid jest aktywny. Podczas raidu nie mozna naprawiac budowli.");
                return;
            }

            int missingHp = Math.max(0, structure.maxHp - structure.hp);
            if (missingHp <= 0) {
                p.sendMessage(ChatColor.YELLOW + "Ta konstrukcja ma juz pelne HP.");
                return;
            }

            Material repairItem = structure.tier.repairItem();
            int repairCost = BuildMenus.repairCost(structure);

            if (!plugin.placer().freeBuild(p)
                    && Placer.count(p, repairItem) < repairCost) {
                p.sendMessage(
                        ChatColor.RED + "Brak surowcow: "
                                + repairCost + "x " + repairItem.name() + "."
                );
                return;
            }

            if (!plugin.placer().freeBuild(p)) {
                Placer.take(p, repairItem, repairCost);
            }

            structure.hp = structure.maxHp;
            plugin.manager().save();

            p.playSound(p.getLocation(), org.bukkit.Sound.BLOCK_ANVIL_USE, 0.8F, 1.25F);
            ActionBar.send(
                    p,
                    healthBar(structure, ChatColor.GREEN + "NAPRAWIONO")
            );
            p.closeInventory();
            return;
        }

        // =====================================================
        // DEMOLISH
        // =====================================================

        if (e.getRawSlot() == 31) {

            if (!p.getUniqueId()
                    .equals(
                            structure.owner)

                    && !p.hasPermission(
                    "rustbuild.admin")) {

                p.sendMessage(
                        ChatColor.RED
                                + "Mozesz rozebrac tylko swoja konstrukcje."
                );

                return;
            }

            int refund =
                    (int) Math.floor(

                            structure.refundBase

                                    * Math.max(
                                    0,
                                    Math.min(
                                            1,
                                            plugin.getConfig()
                                                    .getDouble(
                                                            "demolition.refund",
                                                            0.5)))

                                    * Math.max(
                                    0,
                                    structure.hp)

                                    / structure.maxHp
                    );

            // Mocny, "lamany" efekt rozbierania konstrukcji mlotkiem.
            // Jeden spójny dzwiek zamiast warstwowego item-break + tier-break.
            p.getWorld().playSound(
                    p.getLocation(),
                    org.bukkit.Sound.ENTITY_ZOMBIE_BREAK_WOODEN_DOOR,
                    0.85F,
                    0.9F
            );

            plugin.manager()
                    .remove(
                            structure
                    );

            if (!plugin.placer()
                    .freeBuild(p)

                    && refund > 0) {

                for (org.bukkit.inventory.ItemStack left :
                        p.getInventory()
                                .addItem(
                                        new org.bukkit.inventory.ItemStack(
                                                structure.tier.costItem,
                                                refund))
                                .values()) {

                    p.getWorld()
                            .dropItemNaturally(
                                    p.getLocation(),
                                    left
                            );
                }
            }

            plugin.manager()
                    .save();

            p.closeInventory();

            return;
        }

        // =====================================================
        // UPGRADE
        // =====================================================

        Tier next =
                structure.tier
                        .upgrade();

        if (next == null) {

            p.sendMessage(
                    ChatColor.RED
                            + "Konstrukcja ma juz maksymalny poziom."
            );

            return;
        }

        boolean upgradeAllowed = p.hasPermission("rustbuild.admin")
                || (structure.owner != null && structure.owner.equals(p.getUniqueId()))
                || (plugin.cupboards().hasTerritory(structureLocation)
                && plugin.cupboards().isAuthorized(p, structureLocation));

        if (!upgradeAllowed) {
            p.closeInventory();
            p.sendMessage(ChatColor.RED + "Nie masz dostepu do ulepszania tej konstrukcji.");
            return;
        }

        if (plugin.cupboards().isRaidActive(structureLocation)) {
            p.closeInventory();
            p.sendMessage(ChatColor.RED + "Raid jest aktywny. Podczas raidu nie mozna ulepszac budowli.");
            return;
        }

        Map<Material, Integer> upgradeCosts =
                next.upgradeCosts(structure.type);

        if (!plugin.placer().freeBuild(p)) {
            StringBuilder missing = new StringBuilder();
            for (Map.Entry<Material, Integer> entry : upgradeCosts.entrySet()) {
                int have = Placer.count(p, entry.getKey());
                if (have >= entry.getValue()) continue;
                if (missing.length() > 0) missing.append(ChatColor.GRAY).append(", ");
                missing.append(ChatColor.WHITE)
                        .append(entry.getValue() - have)
                        .append("x ")
                        .append(entry.getKey().name());
            }

            if (missing.length() > 0) {
                p.sendMessage(ChatColor.RED + "Brak surowcow: " + missing + ChatColor.RED + ".");
                return;
            }

            for (Map.Entry<Material, Integer> entry : upgradeCosts.entrySet()) {
                Placer.take(p, entry.getKey(), entry.getValue());
            }
        }

        // refundBase pozostaje liczony na podstawie glownego materialu tieru.
        int cost = next.materialCost(structure.type);

        if (plugin.manager()
                .upgrade(
                        structure,
                        next)) {

            structure.refundBase =
                    plugin.placer()
                            .freeBuild(p)

                            ? 0
                            : cost;

            p.closeInventory();

            p.playSound(
                    p.getLocation(),

                    next == Tier.WOOD
                            ? org.bukkit.Sound.BLOCK_WOOD_BREAK
                            : org.bukkit.Sound.BLOCK_ANVIL_USE,

                    1f,
                    1f
            );

            ActionBar.send(
                    p,

                    healthBar(
                            structure,
                            ChatColor.GREEN
                                    + "ULEPSZONO")
            );

            /*
             * Od razu zapisujemy upgrade.
             */
            plugin.manager()
                    .save();
        }
    }

    @EventHandler
    public void onMenuDrag(
            org.bukkit.event.inventory.InventoryDragEvent e) {

        String title =
                e.getView().getTitle();

        if (BuildMenus.isBuildMenu(title)
                || BuildMenus.UPGRADE_TITLE.equals(title)) {

            e.setCancelled(true);
        }
    }

    @EventHandler
    public void onMenuClose(
            InventoryCloseEvent e) {

        if (e.getPlayer()
                instanceof Player

                && BuildMenus.UPGRADE_TITLE.equals(
                e.getView().getTitle())) {

            plugin.menus()
                    .clearUpgradeTarget(
                            (Player) e.getPlayer()
                    );
        }
    }

    // =========================================================
    // BREAK / RAID
    // =========================================================

    @EventHandler(
            priority = EventPriority.HIGH,
            ignoreCancelled = true
    )
    public void onBreak(
            BlockBreakEvent e) {

        Player p =
                e.getPlayer();

        // =====================================================
        // CUPBOARD
        // =====================================================

        if (plugin.cupboards()
                .isCupboard(
                        e.getBlock())) {

            if (!plugin.cupboards().canInteract(p, e.getBlock())) {
                e.setCancelled(true);
                p.sendMessage(ChatColor.RED + "Podejdz blizej do Szafy.");
                return;
            }

            UUID owner =
                    plugin.cupboards()
                            .owner(
                                    e.getBlock()
                            );

            if (owner != null

                    && !owner.equals(
                    p.getUniqueId())

                    && !p.hasPermission(
                    "rustbuild.admin")) {

                e.setCancelled(true);

                p.sendMessage(
                        ChatColor.RED
                                + "Nie mozesz zniszczyc cudzej Szafy."
                );

                return;
            }

            plugin.cupboards()
                    .remove(
                            e.getBlock()
                    );

            p.sendMessage(
                    ChatColor.YELLOW
                            + "Usunieto Szafe. Ochrona terenu zniknela."
            );

            return;
        }

        // =====================================================
        // PLAN / HAMMER
        // =====================================================

        if (RustBuildPlugin.isPlan(
                p.getInventory().getItemInMainHand())

                || RustBuildPlugin.isHammer(
                p.getInventory().getItemInMainHand())) {

            e.setCancelled(true);

            return;
        }

        Block b =
                e.getBlock();

        /*
         * Najpierw sprawdzamy czy blok w ogole
         * nalezy do jakiejs konstrukcji.
         */
        Structure any =
                plugin.manager()
                        .getAt(b);

        if (any == null) {
            return;
        }

        /*
         * Konstrukcji Minecraft NIE wolno
         * fizycznie niszczyc.
         */
        e.setCancelled(true);

        /*
         * MAGICZNY KILOF jest narzedziem do resource node'ow, nie do raidu.
         * Skalki/drzewa nadal obsluguje RockManager, ale jesli trafimy tutaj,
         * blok nalezy juz do konstrukcji RustMC i kilof ma zadac DOKLADNIE 0 HP.
         */
        if (plugin.safeZoneTrader() != null
                && plugin.safeZoneTrader().isMagicTool(
                        p.getInventory().getItemInMainHand())) {
            ActionBar.send(
                    p,
                    ChatColor.RED + "✖ "
                            + ChatColor.YELLOW + "Nie mozesz raidowac tym przedmiotem."
            );
            return;
        }

        /*
         * Teraz szukamy konstrukcji, ktora przez
         * TEN KONKRETNY BLOK wolno uszkodzic.
         *
         * LOG -> null
         * dol fundamentu -> null
         * wlasciwa powierzchnia -> Structure
         */
        Structure damageable =
                plugin.manager()
                        .getDamageableAt(b);

        if (damageable == null) {

            /*
             * Obramowanie / techniczna oslona.
             * Zero damage.
             */
            ActionBar.send(
                    p,

                    ChatColor.DARK_GRAY
                            + "✖ "
                            + ChatColor.GRAY
                            + "Ten element jest niezniszczalny"
            );

            return;
        }

        int dmg =
                plugin.getConfig()
                        .getInt(
                                "break-damage",
                                10
                        );

        if (dmg <= 0) {

            p.sendMessage(
                    ChatColor.RED
                            + "Tej konstrukcji nie da sie zniszczyc recznie."
            );

            return;
        }

        boolean destroyed =
                plugin.manager()
                        .damage(
                                damageable,
                                dmg
                        );

        if (destroyed) {

            ActionBar.send(
                    p,

                    ChatColor.DARK_RED
                            + "✖ KONSTRUKCJA ZNISZCZONA"
            );

        } else {

            showHealth(
                    p,
                    damageable
            );
        }
    }

    // =========================================================
    // EXPLOSION / RAID
    // =========================================================

    @EventHandler(
            priority = EventPriority.HIGH,
            ignoreCancelled = true
    )
    public void onExplode(
            EntityExplodeEvent e) {

        /*
         * LinkedHashSet sprawia, ze jedna eksplozja
         * zabierze damage konstrukcji tylko RAZ,
         * nawet jesli wybuch trafi kilka jej blokow.
         */
        Set<Structure> hit =
                new LinkedHashSet<Structure>();

        Iterator<Block> it =
                e.blockList()
                        .iterator();

        while (it.hasNext()) {

            Block block =
                    it.next();

            Structure any =
                    plugin.manager()
                            .getAt(block);

            if (any == null) {
                continue;
            }

            /*
             * Kazdy blok konstrukcji usuwamy z
             * vanilla blockList, zeby Minecraft
             * sam go fizycznie nie rozwalil.
             */
            it.remove();

            /*
             * Damage dostaje TYLKO konstrukcja,
             * ktorej wlasciwa powierzchnia zostala
             * trafiona.
             *
             * LOG i dol fundamentu = brak damage.
             */
            Structure damageable =
                    plugin.manager()
                            .getDamageableAt(block);

            if (damageable != null) {

                hit.add(
                        damageable
                );
            }
        }

        int dmg =
                plugin.getConfig()
                        .getInt(
                                "explosion-damage",
                                150
                        );

        if (dmg <= 0) {
            return;
        }

        for (Structure s :
                hit) {

            plugin.manager()
                    .damage(
                            s,
                            dmg
                    );
        }
    }

    // =========================================================
    // QUIT
    // =========================================================

    @EventHandler
    public void onQuit(
            PlayerQuitEvent e) {

        plugin.menus()
                .clearUpgradeTarget(
                        e.getPlayer()
                );

        plugin.forget(
                e.getPlayer()
        );
    }

    // =========================================================
    // HP BAR
    // =========================================================

    private boolean canUseHammer(
            Player player,
            Structure structure,
            org.bukkit.Location structureLocation) {

        if (player == null || structure == null || structureLocation == null) return false;

        // Na terenie dowolnej Szafy autoryzacja w TC jest zawsze wymagana.
        // Nie ma bypassu dla OP/rustbuild.admin, bo inaczej admin bez autoryzacji
        // nadal mogl otwierac GUI mlotka podczas testow.
        if (plugin.cupboards().hasTerritory(structureLocation)) {
            return plugin.cupboards().isAuthorized(player, structureLocation);
        }

        // Poza terenem Szafy wlasciciel konstrukcji moze uzywac mlotka.
        // Admin zachowuje bypass tylko poza chronionym terenem.
        return (structure.owner != null && structure.owner.equals(player.getUniqueId()))
                || player.hasPermission("rustbuild.admin");
    }

    private static void showHealth(
            Player player,
            Structure structure) {

        ActionBar.send(
                player,

                healthBar(
                        structure,
                        ChatColor.GOLD
                                + structure.type.label)
        );
    }

    private static String healthBar(
            Structure structure,
            String title) {

        int bars =
                20;

        int filled =
                structure.maxHp <= 0

                        ? 0

                        : (int) Math.round(
                        (double) structure.hp
                                / structure.maxHp
                                * bars
                );

        StringBuilder bar =
                new StringBuilder();

        for (int i = 0;
             i < bars;
             i++) {

            bar.append(
                    i < filled
                            ? ChatColor.GREEN
                            : ChatColor.DARK_GRAY
            );

            bar.append("▌");
        }

        return title
                + ChatColor.DARK_GRAY
                + "  ["
                + bar
                + ChatColor.DARK_GRAY
                + "] "
                + ChatColor.WHITE
                + structure.hp
                + ChatColor.GRAY
                + "/"
                + structure.maxHp
                + " HP";
    }
}