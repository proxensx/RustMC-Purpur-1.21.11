package pl.rustbuild.manager;

import pl.rustbuild.RustBuildPlugin;
import org.bukkit.Bukkit;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;

import java.lang.reflect.Method;
import java.util.concurrent.ThreadLocalRandom;

/** Losowy Rustowy spawn/respawn poza Safe Zone. */
public final class SpawnManager {
    private final RustBuildPlugin plugin;
    private final String worldName;
    private final int minRadius;
    private final int maxRadius;
    private final int attempts;

    private boolean terrainLookupDone;
    private Method terrainHeightMethod;

    public SpawnManager(RustBuildPlugin plugin) {
        this.plugin = plugin;
        this.worldName = plugin.getConfig().getString("random-spawn.world", "world");

        int configuredMin = plugin.getConfig().getInt("random-spawn.min-radius", 140);
        int safeMin = plugin.safeZone() == null ? 80 : plugin.safeZone().radius() + 60;
        this.minRadius = Math.max(configuredMin, safeMin);
        this.maxRadius = Math.max(minRadius + 16, plugin.getConfig().getInt("random-spawn.max-radius", 1800));
        this.attempts = Math.max(8, plugin.getConfig().getInt("random-spawn.attempts", 48));
    }

    public World spawnWorld() {
        World world = Bukkit.getWorld(worldName);
        if (world != null) return world;
        return Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().get(0);
    }

    public Location randomSpawn() {
        World world = spawnWorld();
        if (world == null) return null;

        ThreadLocalRandom random = ThreadLocalRandom.current();
        double minSq = (double) minRadius * minRadius;
        double maxSq = (double) maxRadius * maxRadius;

        for (int i = 0; i < attempts; i++) {
            double distance = Math.sqrt(random.nextDouble(minSq, maxSq));
            double angle = random.nextDouble(0.0D, Math.PI * 2.0D);
            int x = (int) Math.round(Math.cos(angle) * distance);
            int z = (int) Math.round(Math.sin(angle) * distance);

            Location candidate = safeSurface(world, x, z);
            if (candidate != null) return candidate;
        }

        // Awaryjny punkt daleko od Outpostu. Nadal dobieramy Y do terenu.
        Location fallback = safeSurface(world, Math.max(minRadius, 160), Math.max(minRadius, 160));
        return fallback != null ? fallback : world.getSpawnLocation().clone().add(0.5D, 0.0D, 0.5D);
    }

    private Location safeSurface(World world, int x, int z) {
        if (plugin.safeZone() != null && plugin.safeZone().isInside(world, x, z)) return null;

        // getBlockAt zaladuje chunk synchronicznie, co tutaj jest celowe -
        // spawn musi byc gotowy zanim ustawimy pozycje respawnu.
        Integer terrainY = generatorTerrainY(world, x, z);
        int y;
        if (terrainY != null) {
            y = terrainY;
        } else {
            y = world.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
        }

        if (y <= world.getMinHeight() || y + 2 >= world.getMaxHeight()) return null;

        Block ground = world.getBlockAt(x, y, z);
        Block feet = world.getBlockAt(x, y + 1, z);
        Block head = world.getBlockAt(x, y + 2, z);

        if (!isSafeGround(ground.getType())) return null;
        if (!feet.isPassable() || !head.isPassable()) return null;
        if (feet.isLiquid() || head.isLiquid()) return null;

        return new Location(world, x + 0.5D, y + 1.0D, z + 0.5D, 0.0F, 0.0F);
    }

    private boolean isSafeGround(Material material) {
        if (material == null || !material.isSolid()) return false;
        if (Tag.LOGS.isTagged(material) || Tag.LEAVES.isTagged(material)) return false;
        return material != Material.CACTUS
                && material != Material.MAGMA_BLOCK
                && material != Material.CAMPFIRE
                && material != Material.SOUL_CAMPFIRE;
    }

    private Integer generatorTerrainY(World world, int x, int z) {
        if (!terrainLookupDone) {
            terrainLookupDone = true;
            try {
                org.bukkit.plugin.Plugin worldGen = Bukkit.getPluginManager().getPlugin("RustWorldGen");
                if (worldGen != null && worldGen.isEnabled()) {
                    Class<?> sampler = Class.forName(
                            "pl.rustmc.worldgen.generator.TerrainSampler",
                            true,
                            worldGen.getClass().getClassLoader()
                    );
                    terrainHeightMethod = sampler.getMethod("height", long.class, int.class, int.class);
                }
            } catch (Throwable ignored) {
                terrainHeightMethod = null;
            }
        }

        if (terrainHeightMethod == null) return null;
        try {
            Object value = terrainHeightMethod.invoke(null, world.getSeed(), x, z);
            return value instanceof Number ? ((Number) value).intValue() : null;
        } catch (Throwable ignored) {
            return null;
        }
    }
}
