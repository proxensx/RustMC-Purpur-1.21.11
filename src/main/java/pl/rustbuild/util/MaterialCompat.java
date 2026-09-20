package pl.rustbuild.util;

import org.bukkit.Material;

/** Mapowanie nazw materialow zapisanych jeszcze przez serwer 1.8.8. */
public final class MaterialCompat {
    private MaterialCompat() {
    }

    public static Material fromSavedName(String name, byte legacyData) {
        Material current = Material.matchMaterial(name);
        if (current != null) return current;

        return switch (name.toUpperCase(java.util.Locale.ROOT)) {
            case "LOG" -> Material.OAK_LOG;
            case "LOG_2" -> Material.ACACIA_LOG;
            case "LEAVES" -> Material.OAK_LEAVES;
            case "LEAVES_2" -> Material.ACACIA_LEAVES;
            case "WOOD" -> Material.OAK_PLANKS;
            case "WOOD_STEP" -> Material.OAK_SLAB;
            case "STEP" -> switch (legacyData & 0x7) {
                case 3 -> Material.COBBLESTONE_SLAB;
                case 7 -> Material.QUARTZ_SLAB;
                default -> Material.STONE_SLAB;
            };
            case "WOOD_STAIRS" -> Material.OAK_STAIRS;
            case "SMOOTH_STAIRS" -> Material.STONE_BRICK_STAIRS;
            case "COBBLE_WALL" -> Material.COBBLESTONE_WALL;
            case "IRON_DOOR_BLOCK" -> Material.IRON_DOOR;
            case "GRASS" -> Material.GRASS_BLOCK;
            case "LONG_GRASS" -> Material.TALL_GRASS;
            case "MYCEL" -> Material.MYCELIUM;
            case "SOIL" -> Material.FARMLAND;
            case "HARD_CLAY", "STAINED_CLAY" -> Material.TERRACOTTA;
            case "YELLOW_FLOWER" -> Material.DANDELION;
            case "RED_ROSE" -> Material.POPPY;
            default -> throw new IllegalArgumentException("Nieznany material ze starego zapisu: " + name);
        };
    }
}
