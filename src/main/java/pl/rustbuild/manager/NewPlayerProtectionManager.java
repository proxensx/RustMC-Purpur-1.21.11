package pl.rustbuild.manager;

import pl.rustbuild.RustBuildPlugin;
import pl.rustbuild.util.ActionBar;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.projectiles.ProjectileSource;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * Ochrona nowego gracza:
 * - aktywowana TYLKO przy pierwszym wejsciu przez FirstJoinListener,
 * - domyslnie 30 minut,
 * - blokuje PvP w obie strony,
 * - chroniony gracz nie moze wejsc na wrogie terytorium Szafy,
 * - /ochrona otwiera potwierdzenie dobrowolnego, przedwczesnego wylaczenia.
 */
public final class NewPlayerProtectionManager implements Listener, org.bukkit.command.CommandExecutor {

    private static final String MENU_TITLE = ChatColor.DARK_GRAY + "Ochrona nowego gracza";

    private final RustBuildPlugin plugin;
    private final File file;
    private final long durationMillis;

    private final Map<UUID, Long> protectedUntil = new HashMap<UUID, Long>();
    private final Map<UUID, Long> nextPvpMessageAt = new HashMap<UUID, Long>();
    private final Map<UUID, Long> nextTerritoryMessageAt = new HashMap<UUID, Long>();

    private final BukkitTask task;

    public NewPlayerProtectionManager(RustBuildPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "new-player-protection.yml");
        this.durationMillis = Math.max(
                1L,
                plugin.getConfig().getLong("new-player-protection.seconds", 1800L)
        ) * 1000L;

        load();

        this.task = Bukkit.getScheduler().runTaskTimer(
                plugin,
                this::tick,
                20L,
                20L
        );
    }

    public void activate(Player player) {
        if (player == null) return;

        protectedUntil.put(
                player.getUniqueId(),
                System.currentTimeMillis() + durationMillis
        );
        save();

        player.sendMessage(
                ChatColor.GREEN + "Otrzymales "
                        + ChatColor.YELLOW + format(durationMillis)
                        + ChatColor.GREEN + " ochrony nowego gracza."
        );
        player.sendMessage(
                ChatColor.GRAY + "Podczas ochrony nie mozesz walczyc ani wchodzic na wrogie tereny Szaf. "
                        + ChatColor.YELLOW + "/ochrona"
                        + ChatColor.GRAY + " - wczesniejsze wylaczenie."
        );
    }

    public boolean isProtected(Player player) {
        return player != null && isProtected(player.getUniqueId());
    }

    public boolean isProtected(UUID uuid) {
        if (uuid == null) return false;

        Long until = protectedUntil.get(uuid);
        if (until == null) return false;

        if (until.longValue() <= System.currentTimeMillis()) {
            protectedUntil.remove(uuid);
            save();
            return false;
        }

        return true;
    }

    public long remainingMillis(Player player) {
        if (player == null) return 0L;

        Long until = protectedUntil.get(player.getUniqueId());
        if (until == null) return 0L;

        long remaining = until.longValue() - System.currentTimeMillis();
        if (remaining <= 0L) {
            protectedUntil.remove(player.getUniqueId());
            save();
            return 0L;
        }

        return remaining;
    }

    public void deactivate(Player player, boolean voluntary) {
        if (player == null) return;

        if (protectedUntil.remove(player.getUniqueId()) == null) return;
        save();

        if (voluntary) {
            player.sendMessage(
                    ChatColor.RED + "Wylaczyles ochrone nowego gracza. "
                            + ChatColor.GRAY + "Nie mozna jej ponownie wlaczyc."
            );
            player.playSound(
                    player.getLocation(),
                    Sound.BLOCK_BEACON_DEACTIVATE,
                    0.8F,
                    0.85F
            );
        }
    }

    private void tick() {
        long now = System.currentTimeMillis();
        boolean changed = false;

        Iterator<Map.Entry<UUID, Long>> iterator = protectedUntil.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, Long> entry = iterator.next();
            if (entry.getValue().longValue() > now) continue;

            UUID uuid = entry.getKey();
            iterator.remove();
            changed = true;

            Player player = Bukkit.getPlayer(uuid);
            if (player != null && player.isOnline()) {
                player.sendMessage(
                        ChatColor.YELLOW + "Ochrona nowego gracza wygasla. "
                                + ChatColor.GRAY + "Od teraz mozesz normalnie walczyc i wchodzic na wrogie tereny."
                );
                player.playSound(
                        player.getLocation(),
                        Sound.BLOCK_BEACON_DEACTIVATE,
                        0.55F,
                        1.25F
                );
            }
        }

        if (changed) save();
    }

    // ---------------------------------------------------------------- PvP

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void pvp(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) return;

        Player attacker = resolvePlayer(event.getDamager());
        if (attacker == null) return;
        if (attacker.getUniqueId().equals(victim.getUniqueId())) return;

        boolean attackerProtected = isProtected(attacker);
        boolean victimProtected = isProtected(victim);

        if (!attackerProtected && !victimProtected) return;

        event.setCancelled(true);

        long now = System.currentTimeMillis();
        Long next = nextPvpMessageAt.get(attacker.getUniqueId());
        if (next != null && next.longValue() > now) return;

        nextPvpMessageAt.put(attacker.getUniqueId(), now + 1200L);

        if (attackerProtected) {
            ActionBar.send(
                    attacker,
                    ChatColor.RED + "OCHRONA: "
                            + ChatColor.YELLOW + "Nie mozesz atakowac innych graczy."
            );
        } else {
            ActionBar.send(
                    attacker,
                    ChatColor.RED + "OCHRONA: "
                            + ChatColor.YELLOW + "Ten gracz ma ochrone nowego gracza."
            );
        }
    }

    private Player resolvePlayer(Entity damager) {
        if (damager instanceof Player player) return player;

        if (damager instanceof Projectile projectile) {
            ProjectileSource shooter = projectile.getShooter();
            if (shooter instanceof Player player) return player;
        }

        return null;
    }

    // ---------------------------------------------------------------- hostile TC territory

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void move(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (!isProtected(player)) return;
        if (event.getTo() == null) return;

        Location from = event.getFrom();
        Location to = event.getTo();

        if (from.getWorld() != to.getWorld()) return;

        double dxMove = to.getX() - from.getX();
        double dzMove = to.getZ() - from.getZ();

        // Sam obrot kamera nie odpala territory checku.
        if (dxMove * dxMove + dzMove * dzMove < 0.000001D) return;

        Location hostileCenter = plugin.cupboards() == null
                ? null
                : plugin.cupboards().hostileTerritoryCenter(player, to);

        if (hostileCenter == null) return;

        // Cofamy sam krok przekraczajacy granice.
        event.setTo(from);

        Vector push = from.toVector().subtract(hostileCenter.toVector());
        push.setY(0.0D);

        if (push.lengthSquared() < 0.0001D) {
            push = new Vector(-dxMove, 0.0D, -dzMove);
        }

        if (push.lengthSquared() < 0.0001D) {
            push = player.getLocation().getDirection().multiply(-1.0D);
            push.setY(0.0D);
        }

        push.normalize().multiply(0.75D);
        push.setY(0.20D);
        player.setVelocity(push);

        long now = System.currentTimeMillis();
        Long next = nextTerritoryMessageAt.get(player.getUniqueId());
        if (next == null || next.longValue() <= now) {
            nextTerritoryMessageAt.put(player.getUniqueId(), now + 1400L);
            ActionBar.send(
                    player,
                    ChatColor.RED + "OCHRONA: "
                            + ChatColor.YELLOW + "Nie mozesz wejsc na wrogi teren Szafy."
            );
            player.playSound(
                    player.getLocation(),
                    Sound.BLOCK_NOTE_BLOCK_BASS,
                    0.55F,
                    0.8F
            );
        }
    }

    // ---------------------------------------------------------------- command / confirmation menu

    @Override
    public boolean onCommand(
            org.bukkit.command.CommandSender sender,
            org.bukkit.command.Command command,
            String label,
            String[] args) {

        if (!(sender instanceof Player player)) {
            sender.sendMessage(ChatColor.RED + "Ta komenda jest tylko dla graczy.");
            return true;
        }

        if (!isProtected(player)) {
            player.sendMessage(ChatColor.GRAY + "Nie masz aktywnej ochrony nowego gracza.");
            return true;
        }

        openConfirm(player);
        return true;
    }

    private void openConfirm(Player player) {
        ProtectionMenuHolder holder = new ProtectionMenuHolder();
        Inventory inv = holder.getInventory();

        ItemStack filler = named(
                Material.BLACK_STAINED_GLASS_PANE,
                " "
        );
        for (int i = 0; i < inv.getSize(); i++) inv.setItem(i, filler);

        long remaining = remainingMillis(player);

        inv.setItem(
                13,
                named(
                        Material.CLOCK,
                        ChatColor.YELLOW + "Ochrona nowego gracza",
                        ChatColor.GRAY + "Pozostalo: " + ChatColor.WHITE + format(remaining),
                        "",
                        ChatColor.GRAY + "Chroni Cie przed PvP",
                        ChatColor.GRAY + "i wrogimi terenami Szaf."
                )
        );

        inv.setItem(
                11,
                named(
                        Material.RED_DYE,
                        ChatColor.RED + "" + ChatColor.BOLD + "TAK - USUN OCHRONE",
                        ChatColor.RED + "" + ChatColor.BOLD + "OCHRONA ZNIKA NA ZAWSZE!",
                        ChatColor.GRAY + "Nie bedzie mozna jej ponownie wlaczyc.",
                        ChatColor.YELLOW + "Kliknij, aby potwierdzic."
                )
        );

        inv.setItem(
                15,
                named(
                        Material.LIME_DYE,
                        ChatColor.GREEN + "" + ChatColor.BOLD + "NIE - ZOSTAW OCHRONE",
                        ChatColor.GRAY + "Zamknij menu i zachowaj ochrone."
                )
        );

        player.openInventory(inv);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void menuClick(InventoryClickEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder() instanceof ProtectionMenuHolder)) return;

        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;

        int raw = event.getRawSlot();
        if (raw < 0 || raw >= top.getSize()) return;

        if (raw == 11) {
            player.closeInventory();
            deactivate(player, true);
            return;
        }

        if (raw == 15) {
            player.closeInventory();
            player.playSound(
                    player.getLocation(),
                    Sound.UI_BUTTON_CLICK,
                    0.6F,
                    1.25F
            );
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void menuDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof ProtectionMenuHolder) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void join(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (!isProtected(player)) return;

        player.sendMessage(
                ChatColor.GREEN + "Ochrona nowego gracza nadal aktywna: "
                        + ChatColor.WHITE + format(remainingMillis(player))
        );
    }

    private ItemStack named(Material material, String name, String... lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(name);
        meta.setLore(Arrays.asList(lore));
        item.setItemMeta(meta);
        return item;
    }

    private String format(long millis) {
        long totalSeconds = Math.max(0L, (millis + 999L) / 1000L);
        long minutes = totalSeconds / 60L;
        long seconds = totalSeconds % 60L;
        return String.format(java.util.Locale.ROOT, "%d:%02d", minutes, seconds);
    }

    // ---------------------------------------------------------------- persistence

    private void load() {
        if (!file.exists()) return;

        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection section = yaml.getConfigurationSection("players");
        if (section == null) return;

        long now = System.currentTimeMillis();

        for (String raw : section.getKeys(false)) {
            try {
                UUID uuid = UUID.fromString(raw);
                long until = yaml.getLong("players." + raw + ".until", 0L);
                if (until > now) protectedUntil.put(uuid, until);
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    public void save() {
        YamlConfiguration yaml = new YamlConfiguration();
        long now = System.currentTimeMillis();

        for (Map.Entry<UUID, Long> entry : protectedUntil.entrySet()) {
            if (entry.getValue().longValue() <= now) continue;
            yaml.set(
                    "players." + entry.getKey().toString() + ".until",
                    entry.getValue()
            );
        }

        try {
            plugin.getDataFolder().mkdirs();
            yaml.save(file);
        } catch (IOException ex) {
            plugin.getLogger().warning(
                    "Nie mozna zapisac new-player-protection.yml: " + ex.getMessage()
            );
        }
    }

    public void close() {
        if (task != null) task.cancel();
        save();
        nextPvpMessageAt.clear();
        nextTerritoryMessageAt.clear();
    }

    private static final class ProtectionMenuHolder implements InventoryHolder {
        private final Inventory inventory =
                Bukkit.createInventory(this, 27, MENU_TITLE);

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
}
