package pl.rustbuild.manager;

import pl.rustbuild.RustBuildPlugin;
import pl.rustbuild.util.ActionBar;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;

import java.util.*;

public final class BarrelManager implements Listener {
    /*
     * Barylki maja byc czyms, na co gracz faktycznie wpada podczas biegania,
     * a nie dywanem z dragon eggow. Jedna proba spawnu na swiat co 90 sekund,
     * bez globalnego limitu liczby barylek. Minimum 40 blokow miedzy
     * sledzonymi barylkami zostaje bez zmian.
     */
    private static final int MIN_SPACING = 40;
    private static final int CANDIDATE_TRIES = 10;
    private static final long SPAWN_PERIOD_TICKS = 20L * 90L;

    private final RustBuildPlugin plugin;
    private final BlueprintManager blueprints;
    private final Random random = new Random();
    private final Set<String> barrels = new HashSet<String>();

    public BarrelManager(RustBuildPlugin p, BlueprintManager b) {
        plugin = p;
        blueprints = b;
        Bukkit.getScheduler().runTaskTimer(p, new Runnable() {
            public void run() {
                spawnPass();
            }
        }, 100L, SPAWN_PERIOD_TICKS);
    }

    private String key(Block b) {
        return b.getWorld().getName() + ":" + b.getX() + ":" + b.getY() + ":" + b.getZ();
    }

    private void spawnPass() {
        for (World w : Bukkit.getWorlds()) {
            List<Player> players = w.getPlayers();
            if (players.isEmpty()) continue;

            // Maksymalnie jedna nowa barylka na swiat podczas jednego przebiegu.
            for (int attempt = 0; attempt < CANDIDATE_TRIES; attempt++) {
                Player p = players.get(random.nextInt(players.size()));
                double a = random.nextDouble() * Math.PI * 2.0D;
                int dist = 35 + random.nextInt(86); // 35-120 blokow od gracza
                int x = p.getLocation().getBlockX() + (int) Math.round(Math.cos(a) * dist);
                int z = p.getLocation().getBlockZ() + (int) Math.round(Math.sin(a) * dist);

                Block ground = findSpawnGround(w, x, z);
                if (ground == null) continue;

                Block at = ground.getRelative(BlockFace.UP);
                if (!at.getType().isAir()) continue;
                if (tooCloseToSafeZone(at.getLocation())) continue;
                if (tooCloseToTrackedBarrel(w, at.getX(), at.getZ(), MIN_SPACING)) continue;

                at.setType(Material.DRAGON_EGG, false);
                barrels.add(key(at));
                break;
            }
        }
    }


    /**
     * Generator RustWorldGen ma green/desert/stone biome, wiec barylka nie moze
     * wymagac tylko GRASS/DIRT. Szukamy najwyzszej sensownej powierzchni i
     * akceptujemy wszystkie glowne podloza generatora.
     */
    private Block findSpawnGround(World world, int x, int z) {
        int top = world.getHighestBlockYAt(x, z);
        int max = Math.min(world.getMaxHeight() - 2, top + 2);
        int min = Math.max(world.getMinHeight(), top - 48);

        for (int y = max; y >= min; y--) {
            Block ground = world.getBlockAt(x, y, z);
            if (!isBarrelGround(ground.getType())) continue;
            Block above = ground.getRelative(BlockFace.UP);
            if (above.getType().isAir()) return ground;
        }
        return null;
    }

    private boolean isBarrelGround(Material type) {
        return type == Material.GRASS_BLOCK
                || type == Material.DIRT
                || type == Material.COARSE_DIRT
                || type == Material.ROOTED_DIRT
                || type == Material.PODZOL
                || type == Material.SAND
                || type == Material.RED_SAND
                || type == Material.STONE
                || type == Material.GRAVEL
                || type == Material.SANDSTONE
                || type == Material.RED_SANDSTONE
                || type == Material.TERRACOTTA
                || type == Material.SNOW_BLOCK;
    }

    /**
     * Barylki nie moga pojawiac sie ani w Safe Zone, ani tuz przy jej borderze.
     * Safe Zone jest kwadratem, wiec uzywamy tej samej geometrii co jej manager.
     */
    private boolean tooCloseToSafeZone(Location location) {
        if (location == null || location.getWorld() == null) return false;

        String safeWorld = plugin.getConfig().getString("safe-zone.world", "world");
        if (!location.getWorld().getName().equalsIgnoreCase(safeWorld)) return false;

        double centerX = plugin.getConfig().getDouble("safe-zone.center-x", 0.0D);
        double centerZ = plugin.getConfig().getDouble("safe-zone.center-z", 0.0D);
        double radius = Math.max(1.0D, plugin.getConfig().getDouble("safe-zone.radius", 76.0D));
        double buffer = Math.max(
                0.0D,
                plugin.getConfig().getDouble("barrels.safe-zone-buffer", 56.0D)
        );

        double limit = radius + buffer;
        double dx = Math.abs(location.getX() - centerX);
        double dz = Math.abs(location.getZ() - centerZ);

        return dx <= limit && dz <= limit;
    }

    private boolean tooCloseToTrackedBarrel(World world, int x, int z, int minDistance) {
        int minSq = minDistance * minDistance;
        String prefix = world.getName() + ":";

        for (String k : barrels) {
            if (!k.startsWith(prefix)) continue;
            String[] parts = k.split(":");
            if (parts.length < 4) continue;
            try {
                int bx = Integer.parseInt(parts[parts.length - 3]);
                int bz = Integer.parseInt(parts[parts.length - 1]);
                int dx = bx - x;
                int dz = bz - z;
                if (dx * dx + dz * dz < minSq) return true;
            } catch (NumberFormatException ignored) {
            }
        }
        return false;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void hit(PlayerInteractEvent e) {
        if (e.getClickedBlock() == null || e.getClickedBlock().getType() != Material.DRAGON_EGG) return;
        if (e.getAction() != Action.LEFT_CLICK_BLOCK && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Block b = e.getClickedBlock();

        // Kazdy Dragon Egg na serwerze traktujemy jako barylke.
        e.setCancelled(true);
        open(e.getPlayer(), b);
    }

    public int clearAllBarrels() {
        int removed = 0;
        for (World world : Bukkit.getWorlds()) {
            for (org.bukkit.Chunk chunk : world.getLoadedChunks()) {
                int minX = chunk.getX() << 4;
                int minZ = chunk.getZ() << 4;
                for (int x = minX; x < minX + 16; x++) {
                    for (int z = minZ; z < minZ + 16; z++) {
                        for (int y = world.getMinHeight(); y < world.getMaxHeight(); y++) {
                            Block block = world.getBlockAt(x, y, z);
                            if (block.getType() == Material.DRAGON_EGG) {
                                barrels.remove(key(block));
                                block.setType(Material.AIR, false);
                                removed++;
                            }
                        }
                    }
                }
            }
        }
        barrels.clear();
        return removed;
    }

    private void open(Player player, Block b) {
        if (b == null || b.getType() != Material.DRAGON_EGG) return;
        barrels.remove(key(b));
        Location fx = b.getLocation().add(0.5D, 0.5D, 0.5D);
        b.setType(Material.AIR, false);

        b.getWorld().spawnParticle(org.bukkit.Particle.EXPLOSION_EMITTER, fx, 1);
        b.getWorld().playSound(fx, Sound.ENTITY_GENERIC_EXPLODE, 1.0F, 1.15F);

        BlueprintManager.Blueprint bp = blueprints.random(random);
        Map<Integer, org.bukkit.inventory.ItemStack> left = player.getInventory().addItem(blueprints.createBlueprint(bp));
        for (org.bukkit.inventory.ItemStack x : left.values()) b.getWorld().dropItemNaturally(fx, x);
        ActionBar.send(player, ChatColor.GOLD + "Wylosowales schemat: " + ChatColor.WHITE + bp.name);
        player.sendMessage(ChatColor.GOLD + "Barylka: " + ChatColor.GREEN + "znalazles schemat " + ChatColor.WHITE + bp.name + ChatColor.GREEN + "!");
    }
}
