package pl.rustbuild.manager;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import pl.rustbuild.RustBuildPlugin;

import java.util.HashMap;
import java.util.Map;

/**
 * Four genuine humanoid AI guards in diamond armour.
 * This uses vanilla Zombie AI rather than pretending to spawn player-skinned NPCs.
 */
public final class GasStationGuardManager implements Listener {
    private static final int[][] POSITIONS = {{-29, 12}, {-8, 11}, {29, 12}, {30, -15}};
    private final RustBuildPlugin plugin;
    private final NamespacedKey guardKey;
    private final Map<Integer, Zombie> guards = new HashMap<>();
    private final Map<Integer, Long> respawnAt = new HashMap<>();
    private BukkitTask task;
    private boolean spawning;

    public GasStationGuardManager(RustBuildPlugin plugin) {
        this.plugin = plugin;
        this.guardKey = new NamespacedKey(plugin, "gas_station_guard");
    }

    public boolean isGuard(Entity entity) {
        return entity instanceof Zombie && entity.getPersistentDataContainer()
                .has(guardKey, PersistentDataType.INTEGER);
    }

    /** CreatureSpawnEvent can fire before the spawn consumer sets the PDC. */
    public boolean isSpawningGuard(Entity entity) {
        return spawning && entity instanceof Zombie && plugin.gasStation() != null
                && plugin.gasStation().isNearMonument(entity.getLocation());
    }

    public void start() {
        if (task != null) return;
        World world = world();
        if (world != null) {
            for (Zombie zombie : world.getEntitiesByClass(Zombie.class)) {
                if (isGuard(zombie)) zombie.remove();
            }
        }
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 40L, 10L);
    }

    private World world() {
        return Bukkit.getWorld(plugin.getConfig().getString("gas-station.world", "world"));
    }

    private void tick() {
        if (plugin.gasStation() == null || !plugin.gasStation().isEnabled()) return;
        if (!plugin.getConfig().getBoolean("gas-station.guards.enabled", true)) {
            removeAll();
            return;
        }

        World world = world();
        if (world == null) return;
        GasStationLocator.Site site = GasStationLocator.locate(world.getSeed());
        if (!world.isChunkLoaded(site.x() >> 4, site.z() >> 4)) return;

        boolean playerNearby = false;
        for (Player player : world.getPlayers()) {
            double dx = player.getLocation().getX() - site.x();
            double dz = player.getLocation().getZ() - site.z();
            if (dx * dx + dz * dz <= 105.0D * 105.0D) {
                playerNearby = true;
                break;
            }
        }
        if (!playerNearby) return;

        long now = System.currentTimeMillis();
        for (int slot = 0; slot < POSITIONS.length; slot++) {
            int gx = site.x() + POSITIONS[slot][0];
            int gz = site.z() + POSITIONS[slot][1];
            if (!world.isChunkLoaded(gx >> 4, gz >> 4)) continue;

            Zombie guard = guards.get(slot);
            if (guard == null || !guard.isValid() || guard.isDead()) {
                guards.remove(slot);
                if (now >= respawnAt.getOrDefault(slot, 0L)) spawn(world, gx, gz, slot);
                continue;
            }

            double homeX = gx + 0.5D - guard.getLocation().getX();
            double homeZ = gz + 0.5D - guard.getLocation().getZ();
            double homeDistSq = homeX * homeX + homeZ * homeZ;
            if (homeDistSq > 29.0D * 29.0D) {
                guard.setTarget(null);
                guard.teleport(new Location(world, gx + 0.5D,
                        world.getHighestBlockYAt(gx, gz) + 1.0D, gz + 0.5D));
                continue;
            }

            Player oldTarget = guard.getTarget() instanceof Player player ? player : null;
            if (oldTarget != null && (!inside(oldTarget.getLocation(), site)
                    || oldTarget.getGameMode() == org.bukkit.GameMode.CREATIVE
                    || oldTarget.getGameMode() == org.bukkit.GameMode.SPECTATOR)) {
                guard.setTarget(null);
                oldTarget = null;
            }
            if (homeDistSq > 20.0D * 20.0D) {
                guard.setTarget(null);
                Vector v = new Vector(homeX, 0.0D, homeZ);
                if (v.lengthSquared() > 0.001D) {
                    v.normalize().multiply(0.23D).setY(guard.getVelocity().getY());
                    guard.setVelocity(v);
                }
                continue;
            }
            if (oldTarget != null) continue;

            Player nearest = null;
            double bestDistance = 21.0D * 21.0D;
            for (Player player : world.getPlayers()) {
                if (!inside(player.getLocation(), site)
                        || player.getGameMode() == org.bukkit.GameMode.CREATIVE
                        || player.getGameMode() == org.bukkit.GameMode.SPECTATOR) continue;
                double dist = player.getLocation().distanceSquared(guard.getLocation());
                if (dist < bestDistance) {
                    bestDistance = dist;
                    nearest = player;
                }
            }
            if (nearest != null) guard.setTarget(nearest);
        }
    }

    private boolean inside(Location location, GasStationLocator.Site site) {
        return location != null
                && Math.abs(location.getX() - site.x()) <= 37.0D
                && Math.abs(location.getZ() - site.z()) <= 30.0D;
    }

    private void spawn(World world, int x, int z, int slot) {
        Location at = new Location(world, x + 0.5D,
                world.getHighestBlockYAt(x, z) + 1.0D, z + 0.5D);
        spawning = true;
        try {
            Zombie zombie = world.spawn(at, Zombie.class, entity -> {
                entity.getPersistentDataContainer().set(guardKey, PersistentDataType.INTEGER, slot);
                entity.setBaby(false);
                entity.setAI(true);
                entity.setCanPickupItems(false);
                entity.setRemoveWhenFarAway(false);
                entity.setPersistent(false);
                entity.setCustomName(ChatColor.RED + "[STACJA] "
                        + ChatColor.GOLD + "Ochroniarz " + (slot + 1));
                entity.setCustomNameVisible(true);
                entity.addPotionEffect(new PotionEffect(
                        PotionEffectType.FIRE_RESISTANCE, Integer.MAX_VALUE, 0, false, false));

                EntityEquipment eq = entity.getEquipment();
                if (eq != null) {
                    eq.setHelmet(new ItemStack(Material.DIAMOND_HELMET));
                    eq.setChestplate(new ItemStack(Material.DIAMOND_CHESTPLATE));
                    eq.setLeggings(new ItemStack(Material.DIAMOND_LEGGINGS));
                    eq.setBoots(new ItemStack(Material.DIAMOND_BOOTS));
                    eq.setItemInMainHand(new ItemStack(Material.DIAMOND_SWORD));
                    eq.setHelmetDropChance(0.0F);
                    eq.setChestplateDropChance(0.0F);
                    eq.setLeggingsDropChance(0.0F);
                    eq.setBootsDropChance(0.0F);
                    eq.setItemInMainHandDropChance(0.0F);
                }
            });
            guards.put(slot, zombie);
        } finally {
            spawning = false;
        }
    }

    @EventHandler
    public void onGuardDeath(EntityDeathEvent event) {
        if (!isGuard(event.getEntity())) return;
        Integer slot = event.getEntity().getPersistentDataContainer()
                .get(guardKey, PersistentDataType.INTEGER);
        event.getDrops().clear();
        event.setDroppedExp(0);
        if (slot != null) {
            guards.remove(slot);
            respawnAt.put(slot, System.currentTimeMillis() + 1000L
                    * Math.max(20, plugin.getConfig().getInt(
                            "gas-station.guards.respawn-seconds", 180)));
        }
        Player killer = event.getEntity().getKiller();
        if (killer != null) {
            ItemStack reward = new ItemStack(Material.GOLDEN_APPLE);
            for (ItemStack overflow : killer.getInventory().addItem(reward).values()) {
                killer.getWorld().dropItemNaturally(killer.getLocation(), overflow);
            }
            killer.sendMessage(ChatColor.GREEN
                    + "Pokonales ochroniarza Stacji Benzynowej! +1 Golden Apple");
        }
    }

    private void removeAll() {
        for (Zombie guard : guards.values()) {
            if (guard != null && guard.isValid()) guard.remove();
        }
        guards.clear();
    }

    public void close() {
        if (task != null) task.cancel();
        task = null;
        removeAll();
    }
}
