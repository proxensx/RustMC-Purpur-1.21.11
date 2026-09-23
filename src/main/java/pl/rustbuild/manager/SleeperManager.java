package pl.rustbuild.manager;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.SkinParts;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import org.bukkit.NamespacedKey;
import org.bukkit.projectiles.ProjectileSource;
import pl.rustbuild.RustBuildPlugin;
import pl.rustbuild.util.ActionBar;

import java.io.File;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Rustowy system "sleepers".
 *
 * Po wylogowaniu prawdziwy ekwipunek gracza jest przenoszony do rekordu
 * sleepa, a na mapie zostaje Mannequin wygladajacy jak normalny gracz. Dzięki
 * temu przedmioty istnieją tylko w jednym miejscu i nie mogą zdublować się
 * po ponownym wejściu gracza.
 */
public final class SleeperManager implements Listener {
    private final RustBuildPlugin plugin;
    private final File file;
    private final NamespacedKey ownerKey;
    private final Map<UUID, Sleeper> sleepers = new HashMap<UUID, Sleeper>();
    private final Set<UUID> joiningDeath = new HashSet<UUID>();
    private final double maxHp;
    private final boolean enabled;
    private final long safeZoneLifetimeMillis;
    private final BukkitTask safeZoneExpiryTask;

    public SleeperManager(RustBuildPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "sleepers.yml");
        this.ownerKey = new NamespacedKey(plugin, "sleeper_owner");
        this.enabled = plugin.getConfig().getBoolean("sleepers.enabled", true);
        this.maxHp = Math.max(1.0D, plugin.getConfig().getDouble("sleepers.hp", 100.0D));
        this.safeZoneLifetimeMillis = Math.max(
                1L,
                plugin.getConfig().getLong("sleepers.safe-zone-lifetime-seconds", 900L)
        ) * 1000L;

        load();

        if (enabled) {
            Bukkit.getScheduler().runTask(plugin, this::restoreBodies);
            this.safeZoneExpiryTask = Bukkit.getScheduler().runTaskTimer(
                    plugin,
                    this::expireSafeZoneSleepers,
                    20L,
                    20L
            );
        } else {
            this.safeZoneExpiryTask = null;
        }
    }

    public void close() {
        if (safeZoneExpiryTask != null) {
            safeZoneExpiryTask.cancel();
        }
        save();
    }

    /**
     * RankingManager wywołuje to przy technicznej śmierci gracza po wejściu.
     * Ta śmierć ma tylko pokazać vanilla death screen / uruchomić respawn;
     * ranking i drop zostały już rozliczone przy zabiciu sleepa.
     */
    public boolean consumeJoinDeath(UUID playerId) {
        if (!joiningDeath.remove(playerId)) return false;
        sleepers.remove(playerId);
        save();
        return true;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onQuit(PlayerQuitEvent event) {
        // Nigdy nie pokazujemy vanilla "left the game".
        event.setQuitMessage(null);
        if (!enabled) return;

        Player player = event.getPlayer();
        UUID id = player.getUniqueId();

        // Gracz, który właśnie wrócił po zabiciu sleepa, ma za moment dostać
        // techniczną śmierć. Gdyby wyszedł w tym jednym ticku, nie tworzymy
        // pustego drugiego sleepa.
        if (joiningDeath.contains(id) || player.isDead()) return;

        removeBody(sleepers.get(id));

        Sleeper sleeper = snapshot(player);
        sleepers.put(id, sleeper);
        clearPlayerItems(player);
        save();

        // Spawn robimy tick pozniej. Przy samym PlayerQuitEvent gracz jest jeszcze
        // w trakcie usuwania z worlda i na Paper potrafilo to powodowac, ze body
        // zostawalo od razu wyrejestrowane razem z graczem. Snapshot jest juz
        // zapisany, wiec nawet restart pomiedzy tickami niczego nie zgubi.
        Bukkit.getScheduler().runTask(plugin, () -> {
            Sleeper current = sleepers.get(id);
            if (current == null || current.dead || Bukkit.getPlayer(id) != null) return;
            spawnOrFindBody(current);
            save();
        });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        if (!enabled) return;

        Player player = event.getPlayer();
        Sleeper sleeper = sleepers.get(player.getUniqueId());
        if (sleeper == null) return;

        // Gdy serwer byl pusty/restartowany i timer minal przed tym tickiem,
        // rozliczamy wygasniecie Safe Zone natychmiast przy joinie.
        if (!sleeper.dead
                && sleeper.safeZoneExpireAt > 0L
                && sleeper.safeZoneExpireAt <= System.currentTimeMillis()) {
            expireSafeZoneSleeper(sleeper);
        }

        removeBody(sleeper);

        if (!sleeper.dead) {
            restorePlayerItems(player, sleeper);
            sleepers.remove(player.getUniqueId());
            save();
            return;
        }

        // Sleep został zabity offline. Ekwipunek został już zrzucony wtedy,
        // więc przy wejściu inventory ma pozostać puste. Zabijamy gracza
        // technicznie, aby dostał normalny ekran śmierci i respawn z BedManager.
        clearPlayerItems(player);
        joiningDeath.add(player.getUniqueId());
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline() || !joiningDeath.contains(player.getUniqueId())) return;
            if (player.isDead()) return;
            player.setHealth(0.0D);
        });
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onSleeperDamage(EntityDamageByEntityEvent event) {
        Sleeper sleeper = sleeperFor(event.getEntity());
        if (sleeper == null || sleeper.dead) return;

        Player attacker = attackingPlayer(event.getDamager());
        if (attacker == null) {
            event.setCancelled(true);
            return;
        }

        // Safe Zone ma PVP OFF również dla offline bodies.
        if (plugin.safeZone() != null
                && (plugin.safeZone().isInside(event.getEntity().getLocation())
                || plugin.safeZone().isInside(attacker.getLocation()))) {
            event.setCancelled(true);
            ActionBar.send(attacker, ChatColor.GREEN + "Safe Zone" + ChatColor.DARK_GRAY + " | " + ChatColor.RED + "PVP OFF");
            return;
        }

        if (!(event.getEntity() instanceof LivingEntity body)) {
            event.setCancelled(true);
            return;
        }

        // Mannequin dostaje normalny, NIE anulowany damage jak gracz:
        // armor reduction, czerwony flash i invulnerability frames. Sam knockback
        // kasujemy ponizej, zeby offline body nie dalo sie przepychac po mapie.
        if (event.isCancelled()) return;
        double damage = Math.max(0.0D, event.getFinalDamage());
        if (damage <= 0.0D) return;

        double hpAfter = Math.max(0.0D, body.getHealth() - damage);
        sleeper.lastAttacker = attacker.getUniqueId();
        ActionBar.send(attacker,
                ChatColor.GOLD + "DUSZEK " + ChatColor.WHITE + sleeper.name
                        + ChatColor.DARK_GRAY + " | " + ChatColor.RED
                        + (int) Math.ceil(hpAfter) + "/" + (int) Math.ceil(maxHp) + " HP");

        // Body ma zostac dokladnie w miejscu wylogowania. Damage jest normalny,
        // ale zadnego odrzutu ani przesuwania sleepa. Zerujemy velocity od razu
        // i jeszcze raz tick pozniej cofamy go na zapisana pozycje (Paper nadaje
        // knockback po obsludze damage eventu). Lethal hit rozlicza EntityDeathEvent.
        final Location fixedLocation = sleeper.location == null ? body.getLocation().clone() : sleeper.location.clone();
        body.setVelocity(new org.bukkit.util.Vector(0, 0, 0));

        UUID owner = sleeper.owner;
        UUID entityId = body.getUniqueId();
        Bukkit.getScheduler().runTask(plugin, () -> {
            Sleeper current = sleepers.get(owner);
            Entity currentEntity = Bukkit.getEntity(entityId);
            if (current == null || current.dead || !(currentEntity instanceof LivingEntity living) || !isBodyOf(currentEntity, owner)) return;

            living.setVelocity(new org.bukkit.util.Vector(0, 0, 0));
            if (living.getWorld().equals(fixedLocation.getWorld())
                    && living.getLocation().distanceSquared(fixedLocation) > 0.0001D) {
                living.teleport(fixedLocation);
            }

            current.hp = Math.max(0.0D, Math.min(maxHp, living.getHealth()));
            // Nie aktualizujemy current.location na podstawie knockbacku. To jest
            // stala pozycja sleepa z momentu wylogowania.
            updateBodyName(current);
            save();
        });
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onSleeperDeath(EntityDeathEvent event) {
        Sleeper sleeper = sleeperFor(event.getEntity());
        if (sleeper == null || sleeper.dead) return;

        // Mannequin ma zalozony ten sam armor/itemy tylko wizualnie. Dropimy
        // WYŁĄCZNIE zapisany snapshot, żeby nic nie wypadło podwójnie.
        event.getDrops().clear();
        event.setDroppedExp(0);

        Player killer = event.getEntity().getKiller();
        if (killer == null && sleeper.lastAttacker != null) killer = Bukkit.getPlayer(sleeper.lastAttacker);
        if (killer != null) {
            sleeper.location = event.getEntity().getLocation().clone();
            killSleeper(sleeper, killer);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onOtherSleeperDamage(EntityDamageEvent event) {
        if (event instanceof EntityDamageByEntityEvent) return;
        if (sleeperFor(event.getEntity()) != null) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onManipulate(PlayerArmorStandManipulateEvent event) {
        if (sleeperFor(event.getRightClicked()) != null) event.setCancelled(true);
    }

    private Player attackingPlayer(Entity damager) {
        if (damager instanceof Player player) return player;
        if (damager instanceof Projectile projectile) {
            ProjectileSource source = projectile.getShooter();
            if (source instanceof Player player) return player;
        }
        return null;
    }

    private void killSleeper(Sleeper sleeper, Player killer) {
        if (sleeper.dead) return;
        sleeper.dead = true;
        sleeper.hp = 0.0D;

        Location dropLocation = sleeper.location == null ? killer.getLocation() : sleeper.location.clone();
        dropItems(dropLocation, sleeper);
        wipeSnapshot(sleeper);
        removeBody(sleeper);

        if (plugin.ranking() != null) {
            plugin.ranking().recordOfflineKill(sleeper.owner, sleeper.name, killer);
        }

        save();
    }

    private Sleeper snapshot(Player player) {
        PlayerInventory inv = player.getInventory();
        Sleeper s = new Sleeper();
        s.owner = player.getUniqueId();
        s.name = player.getName();
        s.location = player.getLocation().clone();
        s.hp = maxHp;
        s.dead = false;
        s.safeZoneExpireAt =
                plugin.safeZone() != null
                        && plugin.safeZone().isInside(s.location)
                ? System.currentTimeMillis() + safeZoneLifetimeMillis
                : 0L;
        s.storage = cloneItems(inv.getStorageContents());
        s.armor = cloneItems(inv.getArmorContents());
        s.offhand = cloneItem(inv.getItemInOffHand());
        s.heldSlot = inv.getHeldItemSlot();
        s.profile = player.getPlayerProfile();
        return s;
    }

    private void clearPlayerItems(Player player) {
        PlayerInventory inv = player.getInventory();
        inv.clear();
        inv.setArmorContents(new ItemStack[4]);
        inv.setItemInOffHand(new ItemStack(Material.AIR));
    }

    private void restorePlayerItems(Player player, Sleeper sleeper) {
        PlayerInventory inv = player.getInventory();
        inv.clear();
        inv.setStorageContents(fit(sleeper.storage, inv.getStorageContents().length));
        inv.setArmorContents(fit(sleeper.armor, inv.getArmorContents().length));
        inv.setItemInOffHand(sleeper.offhand == null ? new ItemStack(Material.AIR) : sleeper.offhand.clone());
        if (sleeper.heldSlot >= 0 && sleeper.heldSlot <= 8) inv.setHeldItemSlot(sleeper.heldSlot);
    }

    private void dropItems(Location location, Sleeper sleeper) {
        if (location == null || location.getWorld() == null) return;
        for (ItemStack item : sleeper.storage) dropOne(location, item);
        for (ItemStack item : sleeper.armor) dropOne(location, item);
        dropOne(location, sleeper.offhand);
    }

    private void dropOne(Location location, ItemStack item) {
        if (item == null || item.getType().isAir() || item.getAmount() <= 0) return;
        location.getWorld().dropItemNaturally(location, item.clone());
    }

    private void wipeSnapshot(Sleeper sleeper) {
        sleeper.storage = new ItemStack[0];
        sleeper.armor = new ItemStack[0];
        sleeper.offhand = null;
    }

    /**
     * W Safe Zone sleeper nie moze wisiec wiecznie. Po 15 minutach (config)
     * automatycznie umiera tak jak offline body: itemy wypadaja, snapshot jest
     * czyszczony, a wlasciciel przy kolejnym joinie dostaje normalna smierc.
     * Nie przyznajemy nikomu rankingu, bo nie bylo killera.
     */
    private void expireSafeZoneSleepers() {
        long now = System.currentTimeMillis();
        boolean changed = false;

        for (Sleeper sleeper : new java.util.ArrayList<Sleeper>(sleepers.values())) {
            if (sleeper == null || sleeper.dead) continue;
            if (sleeper.safeZoneExpireAt <= 0L) continue;

            if (sleeper.safeZoneExpireAt <= now) {
                expireSafeZoneSleeper(sleeper);
                changed = true;
                continue;
            }

            // Mannequin ma natywne "description" renderowane dokladnie
            // pod nickiem, wiec odswiezamy licznik raz na sekunde.
            updateBodyName(sleeper);
        }

        if (changed) save();
    }

    private void expireSafeZoneSleeper(Sleeper sleeper) {
        if (sleeper == null || sleeper.dead) return;

        sleeper.dead = true;
        sleeper.hp = 0.0D;
        sleeper.safeZoneExpireAt = 0L;

        Location dropLocation = sleeper.location == null
                ? null
                : sleeper.location.clone();

        if (dropLocation != null && dropLocation.getWorld() != null) {
            dropLocation.getChunk().load();
            dropItems(dropLocation, sleeper);
        }

        wipeSnapshot(sleeper);
        removeBody(sleeper);
        save();
    }

    private void restoreBodies() {
        long now = System.currentTimeMillis();

        for (Sleeper sleeper : new java.util.ArrayList<Sleeper>(sleepers.values())) {
            if (sleeper.dead || Bukkit.getPlayer(sleeper.owner) != null) continue;

            if (sleeper.safeZoneExpireAt > 0L
                    && sleeper.safeZoneExpireAt <= now) {
                expireSafeZoneSleeper(sleeper);
                continue;
            }

            spawnOrFindBody(sleeper);
        }
    }

    private Mannequin spawnOrFindBody(Sleeper sleeper) {
        if (sleeper == null || sleeper.dead || sleeper.location == null || sleeper.location.getWorld() == null) return null;

        LivingEntity existing = findBody(sleeper);
        if (existing instanceof Mannequin mannequin) {
            sleeper.entityId = mannequin.getUniqueId();
            prepareMannequin(mannequin, sleeper);
            updateBodyName(sleeper);
            return mannequin;
        }

        // Migracja ze starszej wersji sleepa opartej o ArmorStand.
        if (existing != null) existing.remove();

        World world = sleeper.location.getWorld();
        sleeper.location.getChunk().load();
        Mannequin mannequin = world.spawn(sleeper.location, Mannequin.class);
        mannequin.getPersistentDataContainer().set(ownerKey, PersistentDataType.STRING, sleeper.owner.toString());
        prepareMannequin(mannequin, sleeper);

        sleeper.entityId = mannequin.getUniqueId();
        updateBodyName(sleeper);
        return mannequin;
    }

    private void prepareMannequin(Mannequin mannequin, Sleeper sleeper) {
        mannequin.getPersistentDataContainer().set(ownerKey, PersistentDataType.STRING, sleeper.owner.toString());
        mannequin.setCustomNameVisible(true);
        mannequin.setGravity(true);
        mannequin.setCollidable(true);
        mannequin.setPersistent(true);
        mannequin.setRemoveWhenFarAway(false);
        mannequin.setCanPickupItems(false);
        mannequin.setImmovable(false);
        mannequin.setDescription(null);

        // Prawdziwy model i skin gracza zamiast "nog ArmorStanda".
        try {
            PlayerProfile profile = sleeper.profile != null
                    ? sleeper.profile
                    : Bukkit.createProfile(sleeper.owner, sleeper.name);
            mannequin.setProfile(ResolvableProfile.resolvableProfile(profile));
            mannequin.setSkinParts(SkinParts.allParts());
        } catch (Throwable ex) {
            plugin.getLogger().warning("Nie udalo sie ustawic skina sleepa " + sleeper.name + ": " + ex.getMessage());
        }

        AttributeInstance maxHealth = mannequin.getAttribute(Attribute.MAX_HEALTH);
        if (maxHealth != null) maxHealth.setBaseValue(maxHp);
        double health = Math.max(0.1D, Math.min(maxHp, sleeper.hp));
        mannequin.setHealth(health);

        EntityEquipment eq = mannequin.getEquipment();
        if (eq != null) {
            ItemStack[] a = sleeper.armor == null ? new ItemStack[0] : sleeper.armor;
            // Bukkit armor order: boots, leggings, chestplate, helmet.
            ItemStack air = new ItemStack(Material.AIR);
            eq.setBoots(a.length > 0 && a[0] != null ? a[0].clone() : air);
            eq.setLeggings(a.length > 1 && a[1] != null ? a[1].clone() : air);
            eq.setChestplate(a.length > 2 && a[2] != null ? a[2].clone() : air);
            eq.setHelmet(a.length > 3 && a[3] != null ? a[3].clone() : air);

            ItemStack main = heldItem(sleeper);
            eq.setItemInMainHand(main != null ? main.clone() : air);
            eq.setItemInOffHand(sleeper.offhand != null ? sleeper.offhand.clone() : air);
        }
    }

    private ItemStack heldItem(Sleeper sleeper) {
        if (sleeper.storage == null || sleeper.heldSlot < 0 || sleeper.heldSlot >= sleeper.storage.length) return null;
        return sleeper.storage[sleeper.heldSlot];
    }

    private LivingEntity findBody(Sleeper sleeper) {
        if (sleeper == null || sleeper.location == null || sleeper.location.getWorld() == null) return null;
        sleeper.location.getChunk().load();

        if (sleeper.entityId != null) {
            Entity direct = Bukkit.getEntity(sleeper.entityId);
            if (direct instanceof LivingEntity living && isSleeperEntity(direct) && isBodyOf(direct, sleeper.owner)) return living;
        }

        Chunk chunk = sleeper.location.getChunk();
        for (Entity entity : chunk.getEntities()) {
            if (entity instanceof LivingEntity living && isSleeperEntity(entity) && isBodyOf(entity, sleeper.owner)) return living;
        }
        return null;
    }

    private void removeBody(Sleeper sleeper) {
        LivingEntity body = findBody(sleeper);
        if (body != null) body.remove();
        if (sleeper != null) sleeper.entityId = null;
    }

    private Sleeper sleeperFor(Entity entity) {
        if (!isSleeperEntity(entity)) return null;
        String raw = entity.getPersistentDataContainer().get(ownerKey, PersistentDataType.STRING);
        if (raw == null) return null;
        try {
            UUID owner = UUID.fromString(raw);
            Sleeper sleeper = sleepers.get(owner);
            if (sleeper != null) sleeper.entityId = entity.getUniqueId();
            return sleeper;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private boolean isSleeperEntity(Entity entity) {
        // ArmorStand zostaje tylko dla migracji body utworzonych przez starsza wersje.
        return entity instanceof Mannequin || entity instanceof ArmorStand;
    }

    private boolean isBodyOf(Entity entity, UUID owner) {
        String raw = entity.getPersistentDataContainer().get(ownerKey, PersistentDataType.STRING);
        return raw != null && raw.equals(owner.toString());
    }

    private void updateBodyName(Sleeper sleeper) {
        LivingEntity body = findBodyNoSpawn(sleeper);
        if (body == null) return;

        body.setCustomName(ChatColor.WHITE + sleeper.name + " " + ChatColor.RED + "OFFLINE");
        body.setCustomNameVisible(true);

        if (body instanceof Mannequin mannequin) {
            long now = System.currentTimeMillis();
            if (!sleeper.dead && sleeper.safeZoneExpireAt > now) {
                long remainingMillis = sleeper.safeZoneExpireAt - now;
                mannequin.setDescription(
                        Component.text(
                                "Umiera za " + formatRemainingTime(remainingMillis),
                                NamedTextColor.RED
                        )
                );
            } else {
                mannequin.setDescription(null);
            }
        }
    }

    private String formatRemainingTime(long remainingMillis) {
        long totalSeconds = Math.max(0L, (remainingMillis + 999L) / 1000L);
        long minutes = totalSeconds / 60L;
        long seconds = totalSeconds % 60L;
        return String.format(java.util.Locale.ROOT, "%02d:%02d", minutes, seconds);
    }

    private LivingEntity findBodyNoSpawn(Sleeper sleeper) {
        if (sleeper == null || sleeper.entityId == null) return null;
        Entity entity = Bukkit.getEntity(sleeper.entityId);
        return entity instanceof LivingEntity living && isSleeperEntity(entity) && isBodyOf(entity, sleeper.owner) ? living : null;
    }

    public void save() {
        try {
            YamlConfiguration y = new YamlConfiguration();
            for (Map.Entry<UUID, Sleeper> entry : sleepers.entrySet()) {
                Sleeper s = entry.getValue();
                String base = "sleepers." + entry.getKey() + ".";
                y.set(base + "name", s.name);
                y.set(base + "dead", s.dead);
                y.set(base + "hp", s.hp);
                y.set(base + "held-slot", s.heldSlot);
                y.set(base + "safe-zone-expire-at", s.safeZoneExpireAt);

                if (s.location != null && s.location.getWorld() != null) {
                    y.set(base + "world", s.location.getWorld().getName());
                    y.set(base + "x", s.location.getX());
                    y.set(base + "y", s.location.getY());
                    y.set(base + "z", s.location.getZ());
                    y.set(base + "yaw", s.location.getYaw());
                    y.set(base + "pitch", s.location.getPitch());
                }

                saveArray(y, base + "storage", s.storage);
                saveArray(y, base + "armor", s.armor);
                if (s.offhand != null && !s.offhand.getType().isAir()) y.set(base + "offhand", s.offhand);
            }
            y.save(file);
        } catch (Exception ex) {
            plugin.getLogger().warning("Nie mozna zapisac sleepers.yml: " + ex.getMessage());
        }
    }

    private void load() {
        if (!file.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        if (!y.isConfigurationSection("sleepers")) return;

        for (String rawId : y.getConfigurationSection("sleepers").getKeys(false)) {
            try {
                UUID id = UUID.fromString(rawId);
                String base = "sleepers." + rawId + ".";
                String worldName = y.getString(base + "world");
                World world = worldName == null ? null : Bukkit.getWorld(worldName);
                if (world == null) continue;

                Sleeper s = new Sleeper();
                s.owner = id;
                s.name = y.getString(base + "name", rawId.substring(0, 8));
                s.dead = y.getBoolean(base + "dead", false);
                s.hp = y.getDouble(base + "hp", maxHp);
                s.heldSlot = y.getInt(base + "held-slot", 0);
                s.safeZoneExpireAt = y.getLong(base + "safe-zone-expire-at", 0L);
                s.location = new Location(world,
                        y.getDouble(base + "x"), y.getDouble(base + "y"), y.getDouble(base + "z"),
                        (float) y.getDouble(base + "yaw"), (float) y.getDouble(base + "pitch"));

                // Migracja starych zapisow sprzed timera Safe Zone.
                if (!s.dead
                        && s.safeZoneExpireAt <= 0L
                        && plugin.safeZone() != null
                        && plugin.safeZone().isInside(s.location)) {
                    s.safeZoneExpireAt =
                            System.currentTimeMillis() + safeZoneLifetimeMillis;
                }

                s.storage = loadArray(y, base + "storage");
                s.armor = loadArray(y, base + "armor");
                s.offhand = y.getItemStack(base + "offhand");
                sleepers.put(id, s);
            } catch (Exception ex) {
                plugin.getLogger().warning("Pominieto uszkodzony sleeper " + rawId + ": " + ex.getMessage());
            }
        }
    }

    private void saveArray(YamlConfiguration y, String path, ItemStack[] items) {
        int length = items == null ? 0 : items.length;
        y.set(path + ".length", length);
        for (int i = 0; i < length; i++) {
            ItemStack item = items[i];
            if (item != null && !item.getType().isAir() && item.getAmount() > 0) y.set(path + "." + i, item);
        }
    }

    private ItemStack[] loadArray(YamlConfiguration y, String path) {
        int length = Math.max(0, y.getInt(path + ".length", 0));
        ItemStack[] result = new ItemStack[length];
        for (int i = 0; i < length; i++) result[i] = y.getItemStack(path + "." + i);
        return result;
    }

    private ItemStack[] cloneItems(ItemStack[] source) {
        if (source == null) return new ItemStack[0];
        ItemStack[] copy = new ItemStack[source.length];
        for (int i = 0; i < source.length; i++) copy[i] = cloneItem(source[i]);
        return copy;
    }

    private ItemStack cloneItem(ItemStack item) {
        return item == null ? null : item.clone();
    }

    private ItemStack[] fit(ItemStack[] source, int size) {
        ItemStack[] result = new ItemStack[size];
        if (source == null) return result;
        int limit = Math.min(source.length, size);
        for (int i = 0; i < limit; i++) result[i] = cloneItem(source[i]);
        return result;
    }

    private static final class Sleeper {
        UUID owner;
        UUID entityId;
        String name;
        Location location;
        double hp;
        boolean dead;
        long safeZoneExpireAt;
        int heldSlot;
        ItemStack[] storage = new ItemStack[0];
        ItemStack[] armor = new ItemStack[0];
        ItemStack offhand;
        transient PlayerProfile profile;
        transient UUID lastAttacker;
    }
}
