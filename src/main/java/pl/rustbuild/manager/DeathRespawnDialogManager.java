package pl.rustbuild.manager;

import io.papermc.paper.connection.PlayerGameConnection;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.event.player.PlayerCustomClickEvent;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;

import pl.rustbuild.RustBuildPlugin;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Natywny Paper Dialog API dla wyboru miejsca odrodzenia.
 *
 * Vanilla death screen jest omijany przez immediate-respawn. Po technicznym
 * respawnie gracz zostaje na chwile zatrzymany i dostaje prawdziwy dialog
 * klienta Minecraft z wyborem: lozko albo losowy Rustowy spawn.
 */
@SuppressWarnings("deprecation")
public final class DeathRespawnDialogManager implements Listener {

    private static final Key BED_ACTION = Key.key("rustmc", "respawn_bed");
    private static final Key RANDOM_ACTION = Key.key("rustmc", "respawn_random");

    private final RustBuildPlugin plugin;
    private final Set<UUID> awaitingChoice = new HashSet<UUID>();
    private final Map<UUID, Long> lastShownBedCooldownSecond = new HashMap<UUID, Long>();
    private final Map<UUID, Boolean> previousAllowFlight = new HashMap<UUID, Boolean>();
    private final Map<UUID, Boolean> previousFlying = new HashMap<UUID, Boolean>();
    private final org.bukkit.scheduler.BukkitTask cooldownRefreshTask;

    public DeathRespawnDialogManager(RustBuildPlugin plugin) {
        this.plugin = plugin;

        for (World world : Bukkit.getWorlds()) {
            enableImmediateRespawn(world);
        }

        // Dialog nie potrafi sam dynamicznie zmieniac tekstu przycisku,
        // wiec odswiezamy go tylko wtedy, gdy zmieni sie pelna sekunda cooldownu.
        this.cooldownRefreshTask = Bukkit.getScheduler().runTaskTimer(
                plugin,
                this::refreshCooldownDialogs,
                20L,
                20L
        );
    }

    @EventHandler
    public void worldLoad(WorldLoadEvent event) {
        enableImmediateRespawn(event.getWorld());
    }

    private void enableImmediateRespawn(World world) {
        if (world == null) return;
        world.setGameRule(GameRule.DO_IMMEDIATE_RESPAWN, true);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void death(PlayerDeathEvent event) {
        Player player = event.getEntity();
        UUID uuid = player.getUniqueId();

        awaitingChoice.add(uuid);
        previousAllowFlight.put(uuid, player.getAllowFlight());
        previousFlying.put(uuid, player.isFlying());
    }

    /**
     * BedManager pyta o to przed ustawieniem swojego normalnego respawnu.
     */
    public boolean isAwaitingChoice(Player player) {
        return player != null && awaitingChoice.contains(player.getUniqueId());
    }

    /**
     * Techniczna "poczekalnia smierci". Nie respimy juz na Safe Zone, bo przez
     * 1-2 ticki bylo widac Outpost pod przyciemnionym dialogiem.
     *
     * Trzymamy gracza wysoko, daleko poza grywalna mapa. Nie ma tam Safe Zone,
     * TC ani naszego per-player bordera. Chwile pozniej dochodzi Blindness,
     * wiec pod dialogiem zostaje praktycznie martwe/ciemne tlo.
     */
    public Location holdingLocation(Player player) {
        World world = plugin.spawns() == null ? null : plugin.spawns().spawnWorld();
        if (world == null && player != null) world = player.getWorld();
        if (world == null) return null;

        int safeX = plugin.getConfig().getInt("safe-zone.center-x", 0);
        int safeZ = plugin.getConfig().getInt("safe-zone.center-z", 0);

        double x = safeX + 100000.5D;
        double z = safeZ + 100000.5D;
        double y = world.getMaxHeight() + 96.0D;

        return new Location(world, x, y, z, 180.0F, 0.0F);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void respawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        if (!isAwaitingChoice(player)) return;

        // Po respawnie klient potrzebuje chwili zanim przyjmie dialog.
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!player.isOnline() || !isAwaitingChoice(player)) return;

            // Gracz jest celowo trzymany wysoko nad mapa i zamrozony przez
            // PlayerMoveEvent. Vanilla/Purpur uznaje takie dlugie wiszenie za
            // niedozwolone latanie i po chwili wyrzuca "Flying is not enabled".
            // Na czas dialogu legalnie wlaczamy flight, a po wyborze przywracamy
            // dokladnie stan sprzed smierci.
            player.setAllowFlight(true);
            player.setFlying(true);
            player.setInvulnerable(true);
            player.addPotionEffect(new PotionEffect(
                    PotionEffectType.BLINDNESS,
                    20 * 60 * 10,
                    0,
                    false,
                    false,
                    false
            ));
            showDialog(player);
        }, 2L);
    }

    private void showDialog(Player player) {
        Location activeBed = plugin.beds() == null
                ? null
                : plugin.beds().activeBedSpawn(player);
        boolean hasBed = activeBed != null;

        long cooldownMillis = plugin.beds() == null
                ? 0L
                : plugin.beds().bedRespawnCooldownRemainingMillis(player);
        long cooldownSeconds = cooldownMillis <= 0L
                ? 0L
                : Math.max(1L, (cooldownMillis + 999L) / 1000L);

        if (cooldownSeconds > 0L) {
            lastShownBedCooldownSecond.put(player.getUniqueId(), cooldownSeconds);
        } else {
            lastShownBedCooldownSecond.remove(player.getUniqueId());
        }

        Component bedLabel;
        Component bedTooltip;

        if (!hasBed) {
            bedLabel = Component.text("BRAK AKTYWNEGO LOZKA", NamedTextColor.DARK_GRAY);
            bedTooltip = Component.text("Nie masz aktywnego lozka.", NamedTextColor.RED);
        } else if (cooldownSeconds > 0L) {
            bedLabel = Component.text(
                    "LOZKO - COOLDOWN " + formatCooldown(cooldownSeconds),
                    NamedTextColor.RED
            );
            bedTooltip = Component.text(
                    "Odrodzenie w lozku bedzie dostepne za "
                            + formatCooldown(cooldownSeconds) + ".",
                    NamedTextColor.GRAY
            );
        } else {
            bedLabel = Component.text("ODRODZ SIE W LOZKU", NamedTextColor.GREEN);
            bedTooltip = Component.text(
                    "Odrodz sie przy swoim aktywnym lozku.",
                    NamedTextColor.GRAY
            );
        }

        ActionButton bedButton = ActionButton.builder(bedLabel)
                .tooltip(bedTooltip)
                .width(220)
                .action(DialogAction.customClick(BED_ACTION, null))
                .build();

        ActionButton randomButton = ActionButton.builder(
                        Component.text("ODRODZ SIE LOSOWO", NamedTextColor.GOLD))
                .tooltip(Component.text(
                        "Losowy bezpieczny punkt poza Safe Zone i bazami.",
                        NamedTextColor.GRAY))
                .width(220)
                .action(DialogAction.customClick(RANDOM_ACTION, null))
                .build();

        Dialog dialog = Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(
                                Component.text("ZGINALES", NamedTextColor.RED))
                        .externalTitle(Component.text("Wybierz odrodzenie", NamedTextColor.GOLD))
                        .canCloseWithEscape(false)
                        .body(java.util.List.of(
                                DialogBody.plainMessage(
                                        Component.text(
                                                        "WYBIERZ, GDZIE CHCESZ SIE ODRODZIC\n"
                                                                + "WYBIERZ, GDZIE CHCESZ SIE ODRODZIC\n"
                                                                + "WYBIERZ, GDZIE CHCESZ SIE ODRODZIC",
                                                        NamedTextColor.WHITE)
                                                .decorate(TextDecoration.BOLD),
                                        360
                                )
                        ))
                        .build())
                .type(DialogType.confirmation(bedButton, randomButton))
        );

        player.showDialog(dialog);
    }

    @EventHandler
    public void dialogClick(PlayerCustomClickEvent event) {
        Key identifier = event.getIdentifier();
        if (!BED_ACTION.equals(identifier) && !RANDOM_ACTION.equals(identifier)) {
            return;
        }

        if (!(event.getCommonConnection() instanceof PlayerGameConnection connection)) {
            return;
        }

        Player player = connection.getPlayer();
        if (!isAwaitingChoice(player)) return;

        if (BED_ACTION.equals(identifier)) {
            Location bed = plugin.beds() == null
                    ? null
                    : plugin.beds().activeBedSpawn(player);

            if (bed == null) {
                player.sendMessage(ChatColor.RED + "Nie masz aktywnego lozka.");
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    if (player.isOnline() && isAwaitingChoice(player)) {
                        showDialog(player);
                    }
                }, 1L);
                return;
            }

            long cooldown = plugin.beds().bedRespawnCooldownRemainingMillis(player);
            if (cooldown > 0L) {
                long seconds = Math.max(1L, (cooldown + 999L) / 1000L);
                player.sendMessage(
                        ChatColor.RED + "Lozko ma cooldown jeszcze "
                                + ChatColor.WHITE + formatCooldown(seconds)
                                + ChatColor.RED + "."
                );
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    if (player.isOnline() && isAwaitingChoice(player)) {
                        showDialog(player);
                    }
                }, 1L);
                return;
            }

            plugin.beds().markBedRespawnUsed(player);
            complete(player, bed, true);
            return;
        }

        Location random = plugin.spawns() == null
                ? null
                : plugin.spawns().randomSpawn();

        if (random == null) {
            player.sendMessage(ChatColor.RED + "Nie znaleziono bezpiecznego losowego spawnu.");
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (player.isOnline() && isAwaitingChoice(player)) {
                    showDialog(player);
                }
            }, 1L);
            return;
        }

        complete(player, random, false);
    }

    private void complete(Player player, Location destination, boolean bed) {
        awaitingChoice.remove(player.getUniqueId());
        lastShownBedCooldownSecond.remove(player.getUniqueId());
        player.closeDialog();
        player.removePotionEffect(PotionEffectType.BLINDNESS);
        player.teleport(destination);
        player.setInvulnerable(false);
        restoreFlightState(player);

        player.playSound(
                destination,
                Sound.ENTITY_ENDERMAN_TELEPORT,
                0.9F,
                1.15F
        );

        player.sendMessage(
                ChatColor.GREEN + "Odrodzono: "
                        + ChatColor.WHITE + (bed ? "Lozko" : "Losowy spawn")
        );
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void freeze(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (!isAwaitingChoice(player) || event.getTo() == null) return;

        Location from = event.getFrom();
        Location to = event.getTo();

        if (from.getWorld() != null
                && to.getWorld() != null
                && from.getWorld().equals(to.getWorld())
                && from.getX() == to.getX()
                && from.getY() == to.getY()
                && from.getZ() == to.getZ()) {
            // Pozwalamy obracac kamera.
            return;
        }

        Location locked = from.clone();
        locked.setYaw(to.getYaw());
        locked.setPitch(to.getPitch());
        event.setTo(locked);
    }

    @EventHandler
    public void quit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        lastShownBedCooldownSecond.remove(uuid);
        if (awaitingChoice.remove(uuid)) {
            event.getPlayer().removePotionEffect(PotionEffectType.BLINDNESS);
            event.getPlayer().setInvulnerable(false);
            restoreFlightState(event.getPlayer());
        } else {
            previousAllowFlight.remove(uuid);
            previousFlying.remove(uuid);
        }
    }

    private void refreshCooldownDialogs() {
        for (UUID uuid : new HashSet<UUID>(awaitingChoice)) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !player.isOnline()) continue;

            long cooldown = plugin.beds() == null
                    ? 0L
                    : plugin.beds().bedRespawnCooldownRemainingMillis(player);
            long seconds = cooldown <= 0L
                    ? 0L
                    : Math.max(1L, (cooldown + 999L) / 1000L);

            Long previous = lastShownBedCooldownSecond.get(uuid);
            long previousValue = previous == null ? 0L : previous.longValue();

            if (seconds != previousValue) {
                showDialog(player);
            }
        }
    }

    private void restoreFlightState(Player player) {
        if (player == null) return;

        UUID uuid = player.getUniqueId();
        boolean allow = previousAllowFlight.containsKey(uuid)
                ? previousAllowFlight.remove(uuid)
                : player.getGameMode() == org.bukkit.GameMode.CREATIVE
                        || player.getGameMode() == org.bukkit.GameMode.SPECTATOR;
        boolean flying = previousFlying.containsKey(uuid)
                ? previousFlying.remove(uuid)
                : false;

        // setFlying(false) musi pojsc przed odebraniem allowFlight.
        if (!allow) {
            player.setFlying(false);
            player.setAllowFlight(false);
            return;
        }

        player.setAllowFlight(true);
        player.setFlying(flying);
    }

    private String formatCooldown(long totalSeconds) {
        long minutes = totalSeconds / 60L;
        long seconds = totalSeconds % 60L;
        return String.format(java.util.Locale.ROOT, "%d:%02d", minutes, seconds);
    }

    public void close() {
        if (cooldownRefreshTask != null) {
            cooldownRefreshTask.cancel();
        }

        for (UUID uuid : new HashSet<UUID>(awaitingChoice)) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) {
                player.closeDialog();
                player.removePotionEffect(PotionEffectType.BLINDNESS);
                player.setInvulnerable(false);
                restoreFlightState(player);
            }
        }
        awaitingChoice.clear();
        lastShownBedCooldownSecond.clear();
        previousAllowFlight.clear();
        previousFlying.clear();
    }
}
