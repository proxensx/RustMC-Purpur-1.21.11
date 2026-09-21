package pl.rustbuild.build;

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
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class BuildMenus {

    public static final String BUILD_TITLE =
            ChatColor.GOLD
                    + "Budowanie » Kategorie";

    public static final String UPGRADE_TITLE =
            ChatColor.DARK_GRAY
                    + "Budowanie » Mlotek";

    private final RustBuildPlugin plugin;

    private final Map<UUID, Integer> upgradeTargets =
            new HashMap<UUID, Integer>();

    public BuildMenus(
            RustBuildPlugin plugin) {

        this.plugin =
                plugin;
    }

    public static final String STAIRS_TITLE = ChatColor.GOLD + "Budowanie » Schody";
    public static final String WALLS_TITLE = ChatColor.GOLD + "Budowanie » Sciany";
    public static final String FOUNDATIONS_TITLE = ChatColor.GOLD + "Budowanie » Fundamenty";
    public static final String CEILINGS_TITLE = ChatColor.GOLD + "Budowanie » Sufity";
    public static final String FENCES_TITLE = ChatColor.GOLD + "Budowanie » Ploty";

    public void openBuild(Player player) {
        Inventory inv = Bukkit.createInventory(null, 54, BUILD_TITLE);
        fill(inv);
        inv.setItem(19, item(Material.OAK_STAIRS, ChatColor.YELLOW + "Schody", ChatColor.GRAY + "Schody i wejscia na fundament"));
        inv.setItem(21, item(Material.OAK_PLANKS, ChatColor.YELLOW + "Sciany", ChatColor.GRAY + "Sciany, drzwi i okna"));
        inv.setItem(23, item(Material.BRICK, ChatColor.YELLOW + "Fundamenty", ChatColor.GRAY + "Podstawy budynku"));
        inv.setItem(25, item(Material.STONE_SLAB, ChatColor.YELLOW + "Sufity", ChatColor.GRAY + "Dachy i stropy"));
        inv.setItem(31, item(Material.COBBLESTONE_WALL, ChatColor.YELLOW + "Ploty", ChatColor.GRAY + "Niskie sciany i ogrodzenia"));
        player.openInventory(inv);
    }

    public void openCategory(Player player, String title) {
        Inventory inv = Bukkit.createInventory(null, 54, title);
        fill(inv);
        if (STAIRS_TITLE.equals(title)) {
            putPiece(inv, 20, PieceType.STAIRS, Material.OAK_STAIRS);
            putPiece(inv, 22, PieceType.FOUNDATION_STAIRS, Material.OAK_STAIRS);
        } else if (WALLS_TITLE.equals(title)) {
            // Gorny rzad = typy scian/podpory, dolny = przejscia/specjalne.
            putPiece(inv, 19, PieceType.WALL, Material.OAK_PLANKS);
            putPiece(inv, 21, PieceType.WINDOW, Material.GLASS);
            putPiece(inv, 23, PieceType.TRIPLE_WINDOW, Material.GLASS_PANE);
            putPiece(inv, 25, PieceType.SUPPORT, Material.OAK_LOG);

            putPiece(inv, 29, PieceType.DOORWAY, Material.OAK_DOOR);
            putPiece(inv, 31, PieceType.GATEWAY, Material.OAK_FENCE_GATE);
            putPiece(inv, 33, PieceType.TRI_WALL, Material.NETHER_BRICK);
        } else if (FOUNDATIONS_TITLE.equals(title)) {
            putPiece(inv, 21, PieceType.FOUNDATION, Material.BRICK);
            putPiece(inv, 23, PieceType.TRI_FOUNDATION, Material.SANDSTONE);
        } else if (CEILINGS_TITLE.equals(title)) {
            putPiece(inv, 21, PieceType.ROOF, Material.STONE_SLAB);
            putPiece(inv, 23, PieceType.TRI_ROOF, Material.QUARTZ_BLOCK);
        } else if (FENCES_TITLE.equals(title)) {
            putPiece(inv, 22, PieceType.HALF_WALL, Material.COBBLESTONE_WALL);
        }
        inv.setItem(49, item(Material.BLACK_STAINED_GLASS_PANE, ChatColor.RED + "Wroc", ChatColor.GRAY + "Kategorie budowania"));
        player.openInventory(inv);
    }

    public static boolean isBuildMenu(String title) {
        return BUILD_TITLE.equals(title) || STAIRS_TITLE.equals(title) || WALLS_TITLE.equals(title)
                || FOUNDATIONS_TITLE.equals(title) || CEILINGS_TITLE.equals(title) || FENCES_TITLE.equals(title);
    }

    public void openUpgrade(
            Player player,
            Structure structure) {

        upgradeTargets.put(
                player.getUniqueId(),
                structure.id
        );

        Inventory inv =
                Bukkit.createInventory(
                        null,
                        36,
                        UPGRADE_TITLE
                );

        fill(inv);

        // Rozbieranie jest o jeden pelny rzad nizej od naprawy,
        // zeby opcje nie byly scisniete obok siebie.
        inv.setItem(
                31,
                item(
                        Material.BARRIER,
                        ChatColor.RED
                                + "Rozbierz konstrukcje",

                        ChatColor.GRAY
                                + "Zwrot czesci materialu aktualnego tieru (zalezny od HP)",

                        ChatColor.YELLOW
                                + "Kliknij, aby rozebrac"
                )
        );

        int missingHp = Math.max(0, structure.maxHp - structure.hp);
        int repairCost = repairCost(structure);

        if (missingHp <= 0) {
            inv.setItem(
                    13,
                    item(
                            Material.BARRIER,
                            ChatColor.GRAY + "Konstrukcja ma pelne HP",
                            ChatColor.DARK_GRAY + "Naprawa nie jest teraz potrzebna."
                    )
            );
        } else {
            inv.setItem(
                    13,
                    item(
                            Material.ANVIL,
                            ChatColor.GREEN + "Napraw konstrukcje",
                            ChatColor.GRAY + "Przywroci: " + ChatColor.WHITE + missingHp + " HP",
                            ChatColor.GRAY + "Koszt: " + ChatColor.WHITE + repairCost + "x " + structure.tier.repairItem().name(),
                            ChatColor.YELLOW + "Kliknij, aby naprawic do pelna"
                    )
            );
        }

        Tier next =
                structure.tier.upgrade();

        inv.setItem(
                11,
                item(
                        materialFor(
                                structure.tier),

                        ChatColor.YELLOW
                                + "Aktualnie: "
                                + structure.tier.label,

                        ChatColor.GRAY
                                + structure.type.label,

                        ChatColor.GRAY
                                + "HP: "
                                + structure.hp
                                + "/"
                                + structure.maxHp
                )
        );

        if (next == null) {

            inv.setItem(
                    15,
                    item(
                            Material.BARRIER,

                            ChatColor.RED
                                    + "Maksymalny poziom",

                            ChatColor.GRAY
                                    + "Ta konstrukcja jest juz maksymalna."
                    )
            );

        } else {
            // Podczas raidu nie podmieniamy przycisku na bariere.
            // Gracz nadal widzi normalny upgrade i jego koszt, a blokada
            // jest egzekwowana dopiero przy kliknieciu.
            List<String> upgradeLore = new ArrayList<String>();
            upgradeLore.add(ChatColor.GRAY + "Koszt:");
            for (Map.Entry<Material, Integer> entry : next.upgradeCosts(structure.type).entrySet()) {
                upgradeLore.add(ChatColor.DARK_GRAY + "- "
                        + ChatColor.WHITE + entry.getValue() + "x "
                        + ChatColor.YELLOW + entry.getKey().name());
            }
            upgradeLore.add("");
            upgradeLore.add(ChatColor.YELLOW + "Kliknij, aby ulepszyc");

            inv.setItem(
                    15,
                    item(
                            materialFor(next),
                            ChatColor.GREEN + "Ulepsz do: " + next.label,
                            upgradeLore.toArray(new String[0])
                    )
            );
        }

        player.openInventory(inv);
    }

    public static int repairCost(Structure structure) {
        if (structure == null || structure.maxHp <= 0) return 0;
        int missing = Math.max(0, structure.maxHp - structure.hp);
        if (missing <= 0) return 0;

        int fullRepairCost = structure.tier.materialCost(structure.type);
        return Math.max(1, (int) Math.ceil(fullRepairCost * (missing / (double) structure.maxHp)));
    }

    public Structure upgradeTarget(
            Player player) {

        Integer id =
                upgradeTargets.get(
                        player.getUniqueId()
                );

        return id == null
                ? null
                : plugin.manager()
                .getById(id);
    }

    public void clearUpgradeTarget(
            Player player) {

        upgradeTargets.remove(
                player.getUniqueId()
        );
    }

    private static void putPiece(
            Inventory inv,
            int slot,
            PieceType type,
            Material icon) {

        inv.setItem(
                slot,
                item(
                        icon,

                        ChatColor.GOLD
                                + type.label,

                        ChatColor.GRAY + "Maksymalne HP zalezy od poziomu budowli.",
                        "",
                        ChatColor.GRAY + "Potrzebne przedmioty do zbudowania:",
                        ChatColor.WHITE + " - " + type.cost + " x Oak Log",
                        "",
                        ChatColor.YELLOW + "Kliknij, aby wybrac"
                )
        );
    }

    public static PieceType pieceAt(String title, int slot) {
        if (STAIRS_TITLE.equals(title)) {
            if (slot == 20) return PieceType.STAIRS;
            if (slot == 22) return PieceType.FOUNDATION_STAIRS;
        } else if (WALLS_TITLE.equals(title)) {
            if (slot == 19) return PieceType.WALL;
            if (slot == 21) return PieceType.WINDOW;
            if (slot == 23) return PieceType.TRIPLE_WINDOW;
            if (slot == 25) return PieceType.SUPPORT;
            if (slot == 29) return PieceType.DOORWAY;
            if (slot == 31) return PieceType.GATEWAY;
            if (slot == 33) return PieceType.TRI_WALL;
        } else if (FOUNDATIONS_TITLE.equals(title)) {
            if (slot == 21) return PieceType.FOUNDATION;
            if (slot == 23) return PieceType.TRI_FOUNDATION;
        } else if (CEILINGS_TITLE.equals(title)) {
            if (slot == 21) return PieceType.ROOF;
            if (slot == 23) return PieceType.TRI_ROOF;
        } else if (FENCES_TITLE.equals(title) && slot == 22) return PieceType.HALF_WALL;
        return null;
    }

    private static Material materialFor(
            Tier tier) {

        return tier.block;
    }

    private static void fill(Inventory inv) {
        ItemStack pane = new ItemStack(Material.BLACK_STAINED_GLASS_PANE);
        ItemMeta meta = pane.getItemMeta();
        meta.setDisplayName(" ");
        pane.setItemMeta(meta);
        for (int i = 0; i < inv.getSize(); i++) {
            inv.setItem(i, pane);
        }
    }

    private static ItemStack item(
            Material material,
            String name,
            String... lore) {

        ItemStack item =
                new ItemStack(material);

        ItemMeta meta =
                item.getItemMeta();

        meta.setDisplayName(
                name
        );

        meta.setLore(
                Arrays.asList(lore)
        );

        item.setItemMeta(
                meta
        );

        return item;
    }
}
