package pl.rustbuild.manager;

import pl.rustbuild.RustBuildPlugin;
import pl.rustbuild.model.PieceType;
import pl.rustbuild.model.Structure;
import pl.rustbuild.util.ActionBar;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Rustowe lozka: jeden aktywny respawn na gracza. */
public final class BedManager implements Listener {
    private final RustBuildPlugin plugin;
    private final File file;
    private final Map<UUID, Location> beds = new HashMap<UUID, Location>();
    private final Map<UUID, Long> bedRespawnCooldownUntil = new HashMap<UUID, Long>();
    private final long bedRespawnCooldownMillis;

    public BedManager(RustBuildPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "beds.yml");
        this.bedRespawnCooldownMillis = Math.max(
                0L,
                plugin.getConfig().getLong("beds.respawn-cooldown-seconds", 90L)
        ) * 1000L;
        load();
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void place(BlockPlaceEvent e) {
        if (!isBed(e.getBlockPlaced().getType())) return;
        Block below = e.getBlockPlaced().getRelative(0, -1, 0);
        Structure s = plugin.manager().getAt(below);
        if (s == null || !allowedSurface(s.type)) {
            e.setCancelled(true);
            ActionBar.send(e.getPlayer(), ChatColor.RED + "Lozko mozesz postawic tylko na fundamencie albo dachu");
            return;
        }
        Location loc = e.getBlockPlaced().getLocation();
        beds.put(e.getPlayer().getUniqueId(), loc);
        save();
        e.getPlayer().sendMessage(ChatColor.GREEN + "To lozko jest teraz Twoim punktem odrodzenia.");
    }

    private boolean allowedSurface(PieceType t) {
        return t == PieceType.FOUNDATION || t == PieceType.TRI_FOUNDATION
                || t == PieceType.ROOF || t == PieceType.TRI_ROOF;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void interact(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null) return;
        if (!isBed(e.getClickedBlock().getType())) return;
        e.setCancelled(true);
        UUID owner = ownerNear(e.getClickedBlock().getLocation());
        if (owner == null) {
            ActionBar.send(e.getPlayer(), ChatColor.GRAY + "To lozko nie ma wlasciciela.");
            return;
        }
        String name = plugin.getServer().getOfflinePlayer(owner).getName();
        if (name == null) name = owner.toString().substring(0, 8);
        ActionBar.send(e.getPlayer(), ChatColor.YELLOW + "Lozko gracza: " + ChatColor.WHITE + name);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void breakBed(BlockBreakEvent e) {
        if (!isBed(e.getBlock().getType())) return;
        UUID owner = ownerNear(e.getBlock().getLocation());
        if (owner != null) {
            beds.remove(owner);
            save();
            Player online = plugin.getServer().getPlayer(owner);
            if (online != null) ActionBar.send(online, ChatColor.RED + "Twoje lozko zostalo zniszczone");
        }
    }

    @EventHandler
    public void respawn(PlayerRespawnEvent e) {
        // Nowy native death-dialog sam pozwala graczowi wybrac lozko/random.
        // Techniczny immediate-respawn idzie najpierw do bezpiecznej lokacji
        // oczekiwania, a finalny teleport nastapi dopiero po kliknieciu dialogu.
        if (plugin.deathRespawns() != null
                && plugin.deathRespawns().isAwaitingChoice(e.getPlayer())) {
            Location holding = plugin.deathRespawns().holdingLocation(e.getPlayer());
            if (holding != null) e.setRespawnLocation(holding);
            return;
        }

        Location bedSpawn = activeBedSpawn(e.getPlayer());
        if (bedSpawn != null) {
            e.setRespawnLocation(bedSpawn);
            return;
        }

        // Bez aktywnego lozka gracz odradza sie losowo po mapie,
        // nigdy na world spawnie w Safe Zone.
        Location random = plugin.spawns() == null ? null : plugin.spawns().randomSpawn();
        if (random != null) e.setRespawnLocation(random);
    }

    /**
     * Zwraca aktualny, bezpieczny punkt przy aktywnym lozku gracza.
     * Uzywa tego respawn oraz /escape. Zniszczone lozko jest od razu
     * usuwane z zapisu, zeby oba systemy zachowywaly sie identycznie.
     */
    public Location activeBedSpawn(Player player) {
        if (player == null) return null;

        Location bed = beds.get(player.getUniqueId());
        if (bed == null) return null;

        if (bed.getWorld() != null && bedStillExists(bed)) {
            return bed.clone().add(0.5D, 1.0D, 0.5D);
        }

        beds.remove(player.getUniqueId());
        save();
        return null;
    }

    /** Ile jeszcze zostalo cooldownu na odrodzenie przy lozku. */
    public long bedRespawnCooldownRemainingMillis(Player player) {
        if (player == null) return 0L;

        Long until = bedRespawnCooldownUntil.get(player.getUniqueId());
        if (until == null) return 0L;

        long remaining = until.longValue() - System.currentTimeMillis();
        if (remaining <= 0L) {
            bedRespawnCooldownUntil.remove(player.getUniqueId());
            return 0L;
        }

        return remaining;
    }

    public boolean canRespawnAtBed(Player player) {
        return activeBedSpawn(player) != null
                && bedRespawnCooldownRemainingMillis(player) <= 0L;
    }

    /** Start cooldownu dopiero po faktycznym wyborze respawnu w lozku. */
    public void markBedRespawnUsed(Player player) {
        if (player == null || bedRespawnCooldownMillis <= 0L) return;

        bedRespawnCooldownUntil.put(
                player.getUniqueId(),
                System.currentTimeMillis() + bedRespawnCooldownMillis
        );
        save();
    }

    private boolean bedStillExists(Location loc) {
        if (isBed(loc.getBlock().getType())) return true;
        for (int dx=-1; dx<=1; dx++) for (int dz=-1; dz<=1; dz++)
            if (isBed(loc.clone().add(dx,0,dz).getBlock().getType())) return true;
        return false;
    }

    private boolean isBed(Material material) {
        return material != null && material.name().endsWith("_BED");
    }

    private UUID ownerNear(Location loc) {
        UUID best = null; double dist = 9.0;
        for (Map.Entry<UUID,Location> en : beds.entrySet()) {
            Location b = en.getValue();
            if (b == null || b.getWorld() == null || loc.getWorld() == null || !b.getWorld().equals(loc.getWorld())) continue;
            double d = b.distanceSquared(loc);
            if (d <= 4.0 && d < dist) { dist = d; best = en.getKey(); }
        }
        return best;
    }

    public void save() {
        try {
            YamlConfiguration y = new YamlConfiguration();
            Set<UUID> ids = new HashSet<UUID>();
            ids.addAll(beds.keySet());
            ids.addAll(bedRespawnCooldownUntil.keySet());

            for (UUID id : ids) {
                String p = id.toString();
                Location l = beds.get(id);

                if (l != null && l.getWorld() != null) {
                    y.set(p + ".world", l.getWorld().getName());
                    y.set(p + ".x", l.getBlockX());
                    y.set(p + ".y", l.getBlockY());
                    y.set(p + ".z", l.getBlockZ());
                }

                Long cooldown = bedRespawnCooldownUntil.get(id);
                if (cooldown != null && cooldown.longValue() > System.currentTimeMillis()) {
                    y.set(p + ".cooldown-until", cooldown.longValue());
                }
            }
            y.save(file);
        } catch (Exception ex) { plugin.getLogger().warning("Nie mozna zapisac beds.yml: " + ex.getMessage()); }
    }

    private void load() {
        if (!file.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        for (String key : y.getKeys(false)) {
            try {
                UUID id = UUID.fromString(key);

                String worldName = y.getString(key + ".world");
                World w = worldName == null ? null : plugin.getServer().getWorld(worldName);
                if (w != null) {
                    beds.put(
                            id,
                            new Location(
                                    w,
                                    y.getInt(key + ".x"),
                                    y.getInt(key + ".y"),
                                    y.getInt(key + ".z")
                            )
                    );
                }

                long cooldown = y.getLong(key + ".cooldown-until", 0L);
                if (cooldown > System.currentTimeMillis()) {
                    bedRespawnCooldownUntil.put(id, cooldown);
                }
            } catch (Exception ignored) {}
        }
    }
}
