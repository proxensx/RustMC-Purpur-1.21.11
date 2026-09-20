package pl.rustbuild.util;

import org.bukkit.Axis;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Orientable;
import org.bukkit.block.data.type.Door;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.block.data.type.Wall;

/** Translacja danych blokow z zapisu 1.8 na wspolczesne BlockData. */
public final class BlockDataUtil {
    private BlockDataUtil() {
    }

    public static BlockData fromLegacy(Material material, byte legacyData) {
        BlockData data = material.createBlockData();
        int value = legacyData & 0xFF;

        if (data instanceof Stairs stairs) {
            stairs.setFacing(switch (value & 0x3) {
                case 0 -> BlockFace.EAST;
                case 1 -> BlockFace.WEST;
                case 2 -> BlockFace.SOUTH;
                default -> BlockFace.NORTH;
            });
            stairs.setHalf((value & 0x4) != 0 ? Bisected.Half.TOP : Bisected.Half.BOTTOM);
            return stairs;
        }

        if (data instanceof Slab slab) {
            slab.setType((value & 0x8) != 0 ? Slab.Type.TOP : Slab.Type.BOTTOM);
            return slab;
        }

        if (data instanceof Door door) {
            door.setHalf((value & 0x8) != 0 ? Bisected.Half.TOP : Bisected.Half.BOTTOM);
            door.setFacing(switch (value & 0x3) {
                case 0 -> BlockFace.EAST;
                case 1 -> BlockFace.SOUTH;
                case 2 -> BlockFace.WEST;
                default -> BlockFace.NORTH;
            });
            if ((value & 0x8) == 0) {
                door.setOpen((value & 0x4) != 0);
            }
            return door;
        }

        if (data instanceof Orientable orientable) {
            orientable.setAxis(switch (value & 0xC) {
                case 0x4 -> Axis.X;
                case 0x8 -> Axis.Z;
                default -> Axis.Y;
            });
            return orientable;
        }

        if (data instanceof Directional directional && directional.getFaces().size() >= 4) {
            BlockFace face = switch (value & 0x3) {
                case 0 -> BlockFace.EAST;
                case 1 -> BlockFace.SOUTH;
                case 2 -> BlockFace.WEST;
                default -> BlockFace.NORTH;
            };
            if (directional.getFaces().contains(face)) directional.setFacing(face);
        }

        return data;
    }

    public static void set(Block block, Material material, byte legacyData, boolean physics) {
        clearTallReplaceable(block);
        if (material == Material.AIR) {
            block.setType(Material.AIR, physics);
            return;
        }

        BlockData data = fromLegacy(material, legacyData);

        /*
         * Fundament WOOD+ uzywa COBBLESTONE_WALL jako niezniszczalnej oslony.
         * Po migracji z 1.8 BlockData startowalo z wszystkimi bokami = NONE,
         * dlatego trzy wall-e wygladaly jak osobne slupki. Ustawiamy polaczenia
         * na podstawie realnych sasiadow. Refresh konstrukcji wykona te metode
         * ponownie po postawieniu calego modelu, wiec finalny rzad laczy sie
         * rowno pomiedzy naroznymi LOG-ami.
         */
        if (data instanceof Wall wall) {
            connectWall(block, wall);
            block.setBlockData(wall, false);
            return;
        }

        block.setBlockData(data, physics);
    }

    private static void connectWall(Block block, Wall wall) {
        boolean north = connectsWallTo(block.getRelative(BlockFace.NORTH));
        boolean east = connectsWallTo(block.getRelative(BlockFace.EAST));
        boolean south = connectsWallTo(block.getRelative(BlockFace.SOUTH));
        boolean west = connectsWallTo(block.getRelative(BlockFace.WEST));

        wall.setHeight(BlockFace.NORTH, north ? Wall.Height.TALL : Wall.Height.NONE);
        wall.setHeight(BlockFace.EAST, east ? Wall.Height.TALL : Wall.Height.NONE);
        wall.setHeight(BlockFace.SOUTH, south ? Wall.Height.TALL : Wall.Height.NONE);
        wall.setHeight(BlockFace.WEST, west ? Wall.Height.TALL : Wall.Height.NONE);

        boolean straightNS = north && south && !east && !west;
        boolean straightEW = east && west && !north && !south;
        wall.setUp(!(straightNS || straightEW));
    }

    private static boolean connectsWallTo(Block neighbour) {
        Material type = neighbour.getType();
        return type == Material.COBBLESTONE_WALL
                || type == Material.OAK_LOG
                || type == Material.ACACIA_LOG;
    }

    /** Usuwa tez druga polowe wysokiej trawy/kwiatu przed postawieniem konstrukcji. */
    private static void clearTallReplaceable(Block block) {
        Material current = block.getType();
        if (isLiquidMaterial(current) || !Tag.REPLACEABLE.isTagged(current)) return;
        if (!(block.getBlockData() instanceof Bisected bisected)) return;

        Block other = block.getRelative(
                bisected.getHalf() == Bisected.Half.TOP ? BlockFace.DOWN : BlockFace.UP);
        if (other.getType() == current
                || (!isLiquidMaterial(other.getType()) && Tag.REPLACEABLE.isTagged(other.getType()))) {
            other.setType(Material.AIR, false);
        }
    }

    private static boolean isLiquidMaterial(Material material) {
        return material == Material.WATER
                || material == Material.LAVA
                || material == Material.BUBBLE_COLUMN;
    }
}
