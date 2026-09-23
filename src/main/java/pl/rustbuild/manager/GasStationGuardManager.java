package pl.rustbuild.manager;

import com.destroystokyo.paper.SkinParts;
import com.destroystokyo.paper.profile.PlayerProfile;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import pl.rustbuild.RustBuildPlugin;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Four PLAYER-MODEL guards with configurable real player skins. No zombie
 * model, no invisible zombie passenger and no external NPC plugin.
 *
 * Paper 1.21.11 Mannequin already supports player skins, real equipment,
 * physics, health and damage (RustMC uses it for sleepers). Mannequins do NOT
 * have vanilla navigation or combat AI, so patrol/chase/return/melee are
 * implemented here by a short synchronous scheduler task.
 */
public final class GasStationGuardManager implements Listener {
    private static final int[][] POSITIONS = {
            {-29, 12}, {-8, 11}, {29, 12}, {30, -15}
    };
    private static final String[] DEFAULT_SKINS = {
            "Notch", "jeb_", "Dinnerbone", "Grumm"
    };

    private final RustBuildPlugin plugin;
    private final NamespacedKey guardKey;
    private final Map<Integer, Guard> guards = new HashMap<>();
    private final Map<Integer, Long> respawnAt = new HashMap<>();
    private final Map<Integer, Long> lastSpawnWarning = new HashMap<>();
    private final Map<Integer, String> lastSpawnFailure = new HashMap<>();
    private final Set<UUID> insidePlayers = new HashSet<>();
    private final Map<UUID, UUID> lastAttacker = new HashMap<>();
    private final Map<Integer, PlayerProfile> skinProfiles = new HashMap<>();
    private final Map<Integer, String> skinNames = new HashMap<>();
    private BukkitTask task;
    private boolean spawning;
    private int pulses;

    private static final class Guard {
        final int slot;
        final Mannequin mannequin;
        final Location home;
        UUID target;
        long nextAttackAt;
        boolean healing;
        boolean healUsed;
        long healFinishAt;
        long regenUntil;
        long nextRegenAt;
        double lastX;
        double lastZ;
        int stuckPulses;

        Guard(int slot, Mannequin mannequin, Location home) {
            this.slot = slot;
            this.mannequin = mannequin;
            this.home = home;
            this.lastX = home.getX();
            this.lastZ = home.getZ();
        }
    }

    public GasStationGuardManager(RustBuildPlugin plugin) {
        this.plugin = plugin;
        this.guardKey = new NamespacedKey(plugin, "gas_station_guard");
    }

    public boolean isGuard(Entity entity) {
        return entity instanceof Mannequin
                && entity.getPersistentDataContainer().has(
                        guardKey, PersistentDataType.INTEGER);
    }

    /**
     * Spawn cancellation listener can run before the spawn consumer sets PDC.
     * Mannequins are already exempted by NoMobSpawnListener, but keep this
     * method for the existing integration.
     */
    public boolean isSpawningGuard(Entity entity) {
        return spawning && entity instanceof Mannequin;
    }

    public void start() {
        if (task != null) return;

        // Remove old Zombie guards from previous builds as well as duplicate
        // mannequins left loaded after a crash/reload.
        for (World world : Bukkit.getWorlds()) {
            for (Zombie zombie : world.getEntitiesByClass(Zombie.class)) {
                if (zombie.getPersistentDataContainer().has(guardKey,
                        PersistentDataType.INTEGER)) zombie.remove();
            }
            for (Mannequin mannequin : world.getEntitiesByClass(Mannequin.class)) {
                if (isGuard(mannequin)) mannequin.remove();
            }
        }

        loadSkins();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 40L, 2L);
    }

    private World world() {
        return Bukkit.getWorld(plugin.getConfig().getString(
                "gas-station.world", "world"));
    }

    private void loadSkins() {
        List<String> configured = plugin.getConfig().getStringList(
                "gas-station.guards.skin-usernames");
        for (int slot = 0; slot < POSITIONS.length; slot++) {
            String name = configured.size() > slot
                    ? configured.get(slot).trim() : DEFAULT_SKINS[slot];
            if (name.isEmpty()) name = DEFAULT_SKINS[slot];
            final String skinName = name;
            final int index = slot;
            skinNames.put(index, skinName);
            try {
                PlayerProfile initial = Bukkit.createProfile(name);
                if (initial.hasTextures()) skinProfiles.put(index, initial);

                // Mojang skin lookup is asynchronous: never block the server
                // thread on profile.complete() or CompletableFuture#get().
                initial.update().whenComplete((updated, error) -> {
                    if (error != null) {
                        plugin.getLogger().warning(
                                "Nie udalo sie pobrac skina ochroniarza " + skinName
                                        + ": " + error.getMessage());
                        return;
                    }
                    if (updated == null || updated.getTextures().getSkin() == null
                            || !plugin.isEnabled()) return;
                    try {
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            PlayerProfile complete = Bukkit.createProfile(
                                    updated.getUniqueId(), updated.getName());
                            complete.setTextures(updated.getTextures());
                            skinProfiles.put(index, complete);
                            Guard current = guards.get(index);
                            if (current != null && current.mannequin.isValid()) {
                                applyProfile(current.mannequin, complete);
                            }
                        });
                    } catch (IllegalStateException ignored) {
                        // Plugin disabled while async profile lookup completed.
                    }
                });
            } catch (IllegalArgumentException ex) {
                plugin.getLogger().warning(
                        "Nieprawidlowy nick skina ochroniarza: " + name);
            }
        }
    }

    private void applyProfile(Mannequin mannequin, PlayerProfile profile) {
        if (profile == null || !profile.hasTextures()) return;
        mannequin.setProfile(ResolvableProfile.resolvableProfile(profile));
        mannequin.setSkinParts(SkinParts.allParts());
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

        // We notify on entering, independently of which guard chunks are
        // already loaded. Do NOT require the station's centre chunk to be
        // loaded: at the edge of a large monument it may be outside view.
        Set<UUID> currentlyInside = new HashSet<>();
        for (Player player : world.getPlayers()) {
            if (!inside(player.getLocation(), site)) continue;
            currentlyInside.add(player.getUniqueId());
            if (insidePlayers.add(player.getUniqueId())) {
                int available = plugin.gasStation().availableChests();
                player.sendTitle(
                        ChatColor.GOLD + "" + ChatColor.BOLD + "STACJA BENZYNOWA",
                        ChatColor.YELLOW + "Dostępne skrzynki: "
                                + ChatColor.WHITE + available + "/4",
                        10, 60, 15);
            }
        }
        insidePlayers.retainAll(currentlyInside);

        boolean nearby = false;
        for (Player player : world.getPlayers()) {
            double dx = player.getLocation().getX() - site.x();
            double dz = player.getLocation().getZ() - site.z();
            if (dx * dx + dz * dz <= 170.0D * 170.0D) {
                nearby = true;
                break;
            }
        }
        if (!nearby) return;

        pulses++;
        long now = System.currentTimeMillis();
        for (int slot = 0; slot < POSITIONS.length; slot++) {
            int gx = site.x() + POSITIONS[slot][0];
            int gz = site.z() + POSITIONS[slot][1];
            if (!world.isChunkLoaded(gx >> 4, gz >> 4)) {
                // The station can be visible while the corner guard chunk
                // is outside the player's simulation distance. Once someone
                // ENTERS the monument, load the four actual guard chunks.
                if (currentlyInside.isEmpty()) continue;
                world.getChunkAt(gx >> 4, gz >> 4);
            }

            Guard guard = guards.get(slot);
            if (guard == null || !guard.mannequin.isValid()
                    || guard.mannequin.isDead()) {
                guards.remove(slot);
                if (now >= respawnAt.getOrDefault(slot, 0L)) {
                    try {
                        spawn(world, gx, gz, slot);
                    } catch (RuntimeException | LinkageError error) {
                        // A single invalid skin/profile/spawn must not stop
                        // the entire two-tick guard scheduler permanently.
                        respawnAt.put(slot, now + 10000L);
                        String message = error.getClass().getSimpleName()
                                + ": " + (error.getMessage() == null
                                ? "bez szczegolow" : error.getMessage());
                        lastSpawnFailure.put(slot, message);
                        if (now >= lastSpawnWarning.getOrDefault(slot, 0L)) {
                            lastSpawnWarning.put(slot, now + 60000L);
                            plugin.getLogger().log(
                                    Level.WARNING,
                                    "[Stacja] NPC ochraniarz " + (slot + 1)
                                            + " nie pojawil sie w chunku "
                                            + (gx >> 4) + "," + (gz >> 4)
                                            + ": " + message,
                                    error);
                        }
                    }
                }
                continue;
            }
            updateGuard(guard, site, now);
        }
    }

    private void updateGuard(Guard guard, GasStationLocator.Site site, long now) {
        Mannequin entity = guard.mannequin;
        Location here = entity.getLocation();
        double homeX = guard.home.getX() - here.getX();
        double homeZ = guard.home.getZ() - here.getZ();
        double homeSq = homeX * homeX + homeZ * homeZ;

        if (homeSq > 85.0D * 85.0D) {
            guard.target = null;
            entity.teleport(guard.home);
            guard.stuckPulses = 0;
            entity.setVelocity(new Vector());
            return;
        }

        // After the apple is eaten, HP comes back quickly for a short time.
        // This is deliberately server-side/deterministic instead of depending
        // on potion-effect quirks of Mannequins.
        if (guard.healUsed && now < guard.regenUntil
                && now >= guard.nextRegenAt
                && entity.getHealth() < entity.getMaxHealth()) {
            guard.nextRegenAt = now + 200L;
            entity.setHealth(Math.min(entity.getMaxHealth(),
                    entity.getHealth() + 1.5D));
        }

        Player player = guard.target == null ? null : Bukkit.getPlayer(guard.target);

        // Rust-like "panic heal": once per life, a badly wounded guard
        // backs away while visibly eating a golden apple, then returns to combat.
        if (!guard.healUsed && entity.getHealth() <= 12.0D) {
            if (!guard.healing) {
                guard.healing = true;
                guard.healFinishAt = now + 900L;
                EntityEquipment equipment = entity.getEquipment();
                if (equipment != null) {
                    equipment.setItemInMainHand(new ItemStack(Material.GOLDEN_APPLE));
                }
                entity.getWorld().playSound(entity.getLocation(),
                        Sound.ENTITY_GENERIC_EAT, 0.75F, 1.0F);
            }

            Player threat = player;
            if (!validTarget(threat, site, entity, 75.0D)) {
                threat = nearestTarget(entity, site);
            }

            if (now < guard.healFinishAt) {
                if (threat != null) {
                    Vector away = here.toVector()
                            .subtract(threat.getLocation().toVector());
                    if (Math.hypot(away.getX(), away.getZ()) < 0.1D) {
                        away = new Vector(1.0D, 0.0D, 0.0D);
                    }
                    face(entity, away);
                    moveToward(guard, away, 0.30D);
                } else {
                    stop(entity);
                }
                return;
            }

            guard.healing = false;
            guard.healUsed = true;
            entity.setHealth(Math.min(entity.getMaxHealth(),
                    entity.getHealth() + 12.0D));
            entity.setAbsorptionAmount(Math.max(entity.getAbsorptionAmount(), 4.0D));
            guard.regenUntil = now + 2400L;
            guard.nextRegenAt = now + 200L;
            EntityEquipment equipment = entity.getEquipment();
            if (equipment != null) {
                equipment.setItemInMainHand(guardSword());
            }
            entity.getWorld().playSound(entity.getLocation(),
                    Sound.ENTITY_PLAYER_BURP, 0.65F, 1.15F);
        }
        if (!validTarget(player, site, entity, 75.0D)) {
            guard.target = null;
            player = null;
        }

        if (player == null && homeSq <= 19.0D * 19.0D && pulses % 5 == 0) {
            player = nearestTarget(entity, site);
            if (player != null) guard.target = player.getUniqueId();
        }

        if (player != null) {
            Location target = player.getLocation();
            Vector delta = target.toVector().subtract(here.toVector());
            double horizontalSq = delta.getX() * delta.getX()
                    + delta.getZ() * delta.getZ();
            face(entity, delta);
            if (horizontalSq <= 2.6D * 2.6D
                    && Math.abs(delta.getY()) <= 2.3D) {
                stop(entity);
                if (now >= guard.nextAttackAt && entity.hasLineOfSight(player)) {
                    guard.nextAttackAt = now + 900L;
                    entity.swingMainHand();

                    // Troche slabszy hit niz poprzednio: 9 raw damage daje
                    // wyrazny cios, ale nie zjada tak szybko gracza w pancerzu.
                    // Nie podajemy Mannequina jako damage source, bo jego
                    // wbudowany impuls powodowal nienaturalne wystrzeliwanie.
                    if (plugin.ranking() != null) {
                        plugin.ranking().markGuardHit(player);
                    }
                    player.damage(9.0D);

                    // Apply our small predictable melee bump one tick later,
                    // after the damage pipeline has finished touching velocity.
                    final Player victim = player;
                    final Mannequin attacker = entity;
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        if (victim.isOnline() && !victim.isDead()
                                && victim.getWorld() == attacker.getWorld()) {
                            applyNaturalKnockback(victim, attacker);
                        }
                    });
                }
            } else {
                moveToward(guard, delta, 0.27D);
            }
            return;
        }

        // Target escaped the station: stop chasing and walk back to post.
        if (homeSq > 2.0D * 2.0D) {
            Vector home = guard.home.toVector().subtract(here.toVector());
            face(entity, home);
            moveToward(guard, home, 0.22D);
        } else {
            guard.stuckPulses = 0;
            stop(entity);
        }
    }

    private Player nearestTarget(Mannequin entity, GasStationLocator.Site site) {
        Player found = null;
        double best = 65.0D * 65.0D;
        for (Player player : entity.getWorld().getPlayers()) {
            if (!validTarget(player, site, entity, 65.0D)) continue;
            double sq = entity.getLocation().distanceSquared(player.getLocation());
            if (sq < best) {
                best = sq;
                found = player;
            }
        }
        return found;
    }

    private boolean validTarget(Player player, GasStationLocator.Site site,
                                Mannequin guard, double range) {
        if (player == null || !player.isOnline() || player.isDead()
                || player.getWorld() != guard.getWorld()
                || player.getGameMode() == GameMode.CREATIVE
                || player.getGameMode() == GameMode.SPECTATOR
                || !inside(player.getLocation(), site)) return false;
        return guard.getLocation().distanceSquared(player.getLocation())
                <= range * range;
    }

    private boolean inside(Location location, GasStationLocator.Site site) {
        return location != null
                && Math.abs(location.getX() - site.x()) <= 50.0D
                && Math.abs(location.getZ() - site.z()) <= 42.0D;
    }

    private void moveToward(Guard guard, Vector delta, double speed) {
        Mannequin entity = guard.mannequin;
        double horizontal = Math.hypot(delta.getX(), delta.getZ());
        if (horizontal < 0.1D) {
            stop(entity);
            return;
        }

        double vx = delta.getX() / horizontal * speed;
        double vz = delta.getZ() / horizontal * speed;
        Location here = entity.getLocation();
        double moved = (here.getX() - guard.lastX) * (here.getX() - guard.lastX)
                + (here.getZ() - guard.lastZ) * (here.getZ() - guard.lastZ);
        guard.stuckPulses = moved < 0.001D
                ? Math.min(180, guard.stuckPulses + 1) : 0;
        guard.lastX = here.getX();
        guard.lastZ = here.getZ();

        // Keep vanilla collision/gravity. Jump over one-block obstacles.
        Location ahead = here.clone().add(vx * 3.0D, 0.05D, vz * 3.0D);
        boolean obstacle = ahead.getBlock().getType().isSolid();
        if (obstacle && entity.isOnGround()) {
            // Sidestep a two-block wall instead of pushing through it.
            if (ahead.clone().add(0, 1, 0).getBlock().getType().isSolid()) {
                double sideX = -vz;
                double sideZ = vx;
                Location side = here.clone().add(sideX * 3.0D, 0, sideZ * 3.0D);
                if (!side.getBlock().getType().isSolid()) {
                    vx = sideX;
                    vz = sideZ;
                }
            }
        }
        double y = entity.getVelocity().getY();
        if ((obstacle || guard.stuckPulses > 12)
                && entity.isOnGround()) y = 0.43D;
        entity.setVelocity(new Vector(vx, y, vz));

        // Return-home recovery only; never teleport toward a player.
        if (guard.target == null && guard.stuckPulses > 85) {
            entity.teleport(guard.home);
            guard.stuckPulses = 0;
        }
    }

    private void face(Mannequin entity, Vector direction) {
        if (pulses % 3 != 0) return;
        float yaw = (float) Math.toDegrees(
                Math.atan2(-direction.getX(), direction.getZ()));
        entity.setRotation(yaw, 0.0F);
    }

    private void stop(Mannequin entity) {
        Vector velocity = entity.getVelocity();
        entity.setVelocity(new Vector(0.0D, velocity.getY(), 0.0D));
    }

    private void applyNaturalKnockback(Player player, Mannequin guard) {
        Vector away = player.getLocation().toVector()
                .subtract(guard.getLocation().toVector());
        away.setY(0.0D);
        if (away.lengthSquared() < 0.0001D) {
            away = player.getLocation().getDirection().multiply(-1.0D);
            away.setY(0.0D);
        }
        if (away.lengthSquared() > 0.0001D) {
            away.normalize().multiply(0.36D);
        }

        // Blizej normalnemu PvP: zachowujemy czesc aktualnego pedu i dodajemy
        // czytelny poziomy knockback + umiarkowane wybicie w gore.
        Vector current = player.getVelocity().clone().multiply(0.35D);
        Vector result = current.add(away);
        result.setY(player.isOnGround()
                ? 0.30D
                : Math.max(-0.05D, Math.min(0.30D, result.getY())));
        player.setVelocity(result);
    }

    private ItemStack guardSword() {
        ItemStack sword = new ItemStack(Material.DIAMOND_SWORD);
        sword.addUnsafeEnchantment(Enchantment.SHARPNESS, 3);
        return sword;
    }

    private int stationFloorY(World world) {
        Location target = plugin.gasStation().stationTarget();
        if (target != null && target.getWorld() == world) {
            return target.getBlockY() - 10;
        }
        GasStationLocator.Site site = GasStationLocator.locate(world.getSeed());
        return world.getHighestBlockYAt(site.x(), site.z());
    }

    private void spawn(World world, int x, int z, int slot) {
        Location home = new Location(world, x + 0.5D,
                stationFloorY(world) + 1.0D, z + 0.5D);

        // IMPORTANT: The Consumer overload initializes the mannequin BEFORE
        // it has been added to the world. In Purpur, assigning components,
        // profile, equipment and 40 HP inside that consumer can fail before
        // any NPC is registered. Spawn FIRST, initialize SECOND. This is the
        // same proven sequence already used by RustMC's SleeperManager.
        Mannequin mannequin = null;
        spawning = true;
        try {
            mannequin = world.spawn(home, Mannequin.class);
            if (mannequin == null || !mannequin.isValid()) {
                throw new IllegalStateException(
                        "World.spawn nie dodal Mannequina do swiata");
            }

            mannequin.getPersistentDataContainer().set(
                    guardKey, PersistentDataType.INTEGER, slot);
            mannequin.setGravity(true);
            mannequin.setCollidable(true);
            mannequin.setImmovable(false);
            mannequin.setRemoveWhenFarAway(false);
            mannequin.setPersistent(false);
            mannequin.setCanPickupItems(false);
            mannequin.setDescription(null);
            mannequin.setCustomName(ChatColor.RED + "[STACJA] "
                    + ChatColor.GOLD + "Ochroniarz " + (slot + 1));
            mannequin.setCustomNameVisible(true);

            // A skin lookup or invalid profile must NEVER prevent the guard
            // from spawning. A valid skin is applied once async lookup ends.
            try {
                mannequin.setSkinParts(SkinParts.allParts());
                applyProfile(mannequin, skinProfiles.get(slot));
            } catch (RuntimeException | LinkageError profileError) {
                plugin.getLogger().warning(
                        "[Stacja] Skin NPC #" + (slot + 1) + ": "
                                + profileError.getMessage());
            }

            AttributeInstance maxHp = mannequin.getAttribute(Attribute.MAX_HEALTH);
            if (maxHp != null) {
                maxHp.setBaseValue(40.0D);
                mannequin.setHealth(Math.min(40.0D,
                        maxHp.getValue()));
            } else {
                mannequin.setHealth(Math.min(20.0D,
                        mannequin.getMaxHealth()));
            }

            EntityEquipment equipment = mannequin.getEquipment();
            if (equipment != null) {
                equipment.setHelmet(new ItemStack(Material.DIAMOND_HELMET));
                equipment.setChestplate(new ItemStack(Material.DIAMOND_CHESTPLATE));
                equipment.setLeggings(new ItemStack(Material.DIAMOND_LEGGINGS));
                equipment.setBoots(new ItemStack(Material.DIAMOND_BOOTS));
                equipment.setItemInMainHand(guardSword());

                // Mannequin nie jest Mobem. Paper rzuca
                // IllegalArgumentException przy set*DropChance(...) dla
                // non-Mob entity. Drop i tak zerujemy w EntityDeathEvent.
            }

            guards.put(slot, new Guard(slot, mannequin, home));
            lastSpawnFailure.remove(slot);
        } catch (RuntimeException | LinkageError failure) {
            if (mannequin != null && mannequin.isValid()) mannequin.remove();
            throw failure;
        } finally {
            spawning = false;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGuardHit(EntityDamageByEntityEvent event) {
        if (!isGuard(event.getEntity())) return;
        if (event.getDamager() instanceof Player player) {
            lastAttacker.put(event.getEntity().getUniqueId(), player.getUniqueId());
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

        UUID savedKiller = lastAttacker.remove(event.getEntity().getUniqueId());
        Player killer = event.getEntity().getKiller();
        if (killer == null && savedKiller != null) {
            killer = Bukkit.getPlayer(savedKiller);
        }

        // Reward is real loot now: it drops from the guard's body instead of
        // being silently inserted into the killer's inventory.
        event.getDrops().add(new ItemStack(Material.GOLDEN_APPLE));

        if (killer != null && killer.isOnline()) {
            killer.sendMessage(ChatColor.GREEN
                    + "Pokonales ochroniarza Stacji Benzynowej!");
        }
    }

    public int activeGuards() {
        int alive = 0;
        for (Guard guard : guards.values()) {
            if (guard != null && guard.mannequin.isValid()
                    && !guard.mannequin.isDead()) {
                alive++;
            }
        }
        return alive;
    }

    /**
     * /plan guards - admin diagnostics when NPCs do not appear.
     * All checks are synchronous and do not load a large world area.
     */
    public void sendDiagnostics(Player admin) {
        World world = world();
        admin.sendMessage(ChatColor.GOLD + "[Stacja NPC] "
                + ChatColor.GRAY + "config.guards="
                + plugin.getConfig().getBoolean("gas-station.guards.enabled", true)
                + ", generator=" + (plugin.gasStation() != null
                    && plugin.gasStation().isEnabled())
                + ", swiat=" + (world == null ? "BRAK" : world.getName()));
        if (world == null) return;
        GasStationLocator.Site site = GasStationLocator.locate(world.getSeed());
        double dx = admin.getLocation().getX() - site.x();
        double dz = admin.getLocation().getZ() - site.z();
        admin.sendMessage(ChatColor.GRAY + "Stacja: X=" + site.x() + " Z=" + site.z()
                + ", odleglosc=" + Math.round(Math.hypot(dx, dz))
                + "m, w strefie=" + inside(admin.getLocation(), site));
        for (int slot = 0; slot < POSITIONS.length; slot++) {
            int gx = site.x() + POSITIONS[slot][0];
            int gz = site.z() + POSITIONS[slot][1];
            Guard guard = guards.get(slot);
            boolean active = guard != null && guard.mannequin.isValid()
                    && !guard.mannequin.isDead();
            long seconds = Math.max(0L,
                    (respawnAt.getOrDefault(slot, 0L) - System.currentTimeMillis() + 999L) / 1000L);
            admin.sendMessage(ChatColor.GRAY + "NPC #" + (slot + 1)
                    + ": " + (active ? ChatColor.GREEN + "SPAWNED"
                                   : ChatColor.RED + "BRAK")
                    + ChatColor.GRAY + ", chunk="
                    + world.isChunkLoaded(gx >> 4, gz >> 4)
                    + ", respawn za " + seconds + "s");
            if (!active && lastSpawnFailure.containsKey(slot)) {
                admin.sendMessage(ChatColor.RED + "  OSTATNI BLAD: "
                        + lastSpawnFailure.get(slot));
            }
        }
    }

    /** /plan guards respawn: rebuild only the four guards, never touch sleepers. */
    public void forceRespawn() {
        removeAll();
        respawnAt.clear();
        lastSpawnWarning.clear();
        lastSpawnFailure.clear();
    }

    private void removeAll() {
        for (Guard guard : guards.values()) {
            if (guard.mannequin.isValid()) guard.mannequin.remove();
            lastAttacker.remove(guard.mannequin.getUniqueId());
        }
        guards.clear();
        insidePlayers.clear();
    }

    public void close() {
        if (task != null) task.cancel();
        task = null;
        removeAll();
    }
}
