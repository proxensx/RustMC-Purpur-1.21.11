package pl.rustbuild.model;

import pl.rustbuild.*;
import pl.rustbuild.listener.*;
import pl.rustbuild.manager.*;
import pl.rustbuild.model.*;
import pl.rustbuild.build.*;
import pl.rustbuild.util.*;
import pl.rustbuild.command.*;

import org.bukkit.Material;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Poziomy konstrukcji:
 *
 * TWIG -> WOOD -> COBBLESTONE -> STONE -> BRICK -> METAL -> OBSIDIAN
 */
public enum Tier {

    TWIG(
            "Sloma",
            Material.HAY_BLOCK,
            (byte) 0,
            Material.OAK_LOG,
            (byte) 0,
            Material.OAK_SLAB,
            (byte) 0,
            Material.HAY_BLOCK,
            100
    ),

    WOOD(
            "Drewno",
            Material.OAK_PLANKS,
            (byte) 0,
            Material.OAK_LOG,
            (byte) 0,
            Material.OAK_SLAB,
            (byte) 0,
            Material.OAK_LOG,
            750
    ),

    COBBLESTONE(
            "Cobble",
            Material.COBBLESTONE,
            (byte) 0,
            Material.OAK_LOG,
            (byte) 0,
            Material.COBBLESTONE_SLAB,
            (byte) 0,
            Material.COBBLESTONE,
            1500
    ),

    STONE(
            "Kamien",
            Material.STONE,
            (byte) 0,
            Material.OAK_LOG,
            (byte) 0,
            Material.STONE_SLAB,
            (byte) 0,
            Material.STONE,
            2000
    ),

    BRICK(
            "Brick",
            Material.BRICKS,
            (byte) 0,
            Material.OAK_LOG,
            (byte) 0,
            Material.BRICK_SLAB,
            (byte) 0,
            Material.BRICK,
            3000
    ),

    METAL(
            "Metal",
            Material.IRON_BLOCK,
            (byte) 0,
            Material.OAK_LOG,
            (byte) 0,
            Material.SMOOTH_STONE_SLAB,
            (byte) 0,
            Material.IRON_INGOT,
            4000
    ),

    OBSIDIAN(
            "Obsydian",
            Material.OBSIDIAN,
            (byte) 0,
            Material.OAK_LOG,
            (byte) 0,
            Material.QUARTZ_SLAB,
            (byte) 0,
            Material.OBSIDIAN,
            8000
    );

    public final String label;

    public final Material block;
    public final byte blockData;

    public final Material frame;
    public final byte frameData;

    public final Material slab;
    public final byte slabData;

    public final Material costItem;

    public final int baseHp;

    Tier(
            String label,
            Material block,
            byte blockData,
            Material frame,
            byte frameData,
            Material slab,
            byte slabData,
            Material costItem,
            int baseHp) {

        this.label = label;

        this.block = block;
        this.blockData = blockData;

        /*
         * Rama jest ZAWSZE z LOG.
         * Jest tylko wizualna i nie bedzie przekazywala damage.
         */
        this.frame = Material.OAK_LOG;
        this.frameData = 0;

        this.slab = slab;
        this.slabData = slabData;

        this.costItem = costItem;

        this.baseHp = baseHp;
    }


    /**
     * Glowny koszt danego tieru. Uzywany przez naprawe i zwrot przy rozbiorce.
     * Sam upgrade moze wymagac kilku materialow - patrz upgradeCosts().
     */
    public int materialCost(PieceType type) {
        if (type == null) return 0;
        switch (this) {
            case WOOD: return 64;
            case COBBLESTONE: return 128;
            case STONE: return 64;
            case BRICK: return 64;
            case METAL: return 64;
            case OBSIDIAN: return 128;
            default: return Math.max(1, type.cost);
        }
    }

    /**
     * Pelny koszt ulepszenia DO tego tieru. LinkedHashMap zachowuje kolejnosc
     * wyswietlania w GUI i komunikatach.
     */
    public Map<Material, Integer> upgradeCosts(PieceType type) {
        LinkedHashMap<Material, Integer> costs = new LinkedHashMap<Material, Integer>();
        switch (this) {
            case WOOD:
                costs.put(Material.OAK_LOG, 64);
                break;
            case COBBLESTONE:
                costs.put(Material.COBBLESTONE, 128);
                break;
            case STONE:
                costs.put(Material.STONE, 64);
                costs.put(Material.CLAY_BALL, 16);
                break;
            case BRICK:
                costs.put(Material.BRICK, 64);
                break;
            case METAL:
                costs.put(Material.IRON_INGOT, 64);
                costs.put(Material.REDSTONE, 64);
                costs.put(Material.DIAMOND, 64);
                break;
            case OBSIDIAN:
                costs.put(Material.IRON_INGOT, 128);
                costs.put(Material.GOLD_INGOT, 128);
                costs.put(Material.DIAMOND, 64);
                break;
            default:
                costs.put(costItem, Math.max(1, type == null ? 1 : type.cost));
                break;
        }
        return costs;
    }

    /** Material zuzywany do naprawy aktualnego tieru. */
    public Material repairItem() {
        if (this == TWIG || this == WOOD) return Material.OAK_LOG;
        return costItem;
    }

    public Tier next() {

        Tier[] values = values();

        return values[
                (ordinal() + 1)
                        % values.length
                ];
    }

    public Tier upgrade() {

        Tier[] values = values();

        if (ordinal() + 1 >= values.length) {
            return null;
        }

        return values[
                ordinal() + 1
                ];
    }
}
