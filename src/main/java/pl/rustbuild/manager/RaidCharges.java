package pl.rustbuild.manager;

import pl.rustbuild.*;
import pl.rustbuild.listener.*;
import pl.rustbuild.manager.*;
import pl.rustbuild.model.*;
import pl.rustbuild.build.*;
import pl.rustbuild.util.*;
import pl.rustbuild.command.*;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Effect;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitRunnable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class RaidCharges implements Listener {

    private static final double ACTIONBAR_RADIUS = 20.0D;
    private static final double ACTIONBAR_RADIUS_SQ =
            ACTIONBAR_RADIUS * ACTIONBAR_RADIUS;

    private final RustBuildPlugin plugin;

    /**
     * Kazdy TNT w RustMC jest traktowany jak C4 niezaleznie od nazwy.
     * Ta metoda odpowiada tylko za wyglad/nazwe itemu.
     */
    public static ItemStack createC4Item() {
        ItemStack item = new ItemStack(Material.TNT);
        normalizeC4Name(item);
        return item;
    }

    private static void normalizeC4Name(ItemStack item) {
        if (item == null || item.getType() != Material.TNT) {
            return;
        }

        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return;
        }

        meta.displayName(Text.mini("<bold><gradient:#AA0000:#FF5555>C4</gradient></bold>"));
        item.setItemMeta(meta);
    }

    private static void normalizePlayerTnt(Player player) {
        if (player == null) {
            return;
        }

        for (ItemStack item : player.getInventory().getContents()) {
            normalizeC4Name(item);
        }
    }

    /*
     * Location -> liczba tickow do wybuchu.
     */
    private final Map<Location, Integer> charges =
            new HashMap<Location, Integer>();

    public RaidCharges(RustBuildPlugin plugin) {

        this.plugin = plugin;

        /*
         * Aktualizacja co 5 tickow = 0.25 sekundy.
         */
        new BukkitRunnable() {

            @Override
            public void run() {
                tick();
            }

        }.runTaskTimer(
                plugin,
                5L,
                5L
        );

        /*
         * TNT moze trafic do gracza z roznych zrodel (/give, loot, pluginy).
         * Mechanika C4 i tak sprawdza tylko Material.TNT, wiec nazwa nie jest
         * wymagana do dzialania. Co sekunde jedynie ujednolicamy wyglad itemu.
         */
        new BukkitRunnable() {
            @Override
            public void run() {
                for (Player player : Bukkit.getOnlinePlayers()) {
                    normalizePlayerTnt(player);
                }
            }
        }.runTaskTimer(plugin, 1L, 20L);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void normalizeDroppedTnt(ItemSpawnEvent e) {
        normalizeC4Name(e.getEntity().getItemStack());
    }

    // =========================================================
    // STAWIANIE C4
    // =========================================================

    @EventHandler(priority = EventPriority.HIGHEST)
    public void attach(PlayerInteractEvent e) {

        if (e.getAction()
                != Action.RIGHT_CLICK_BLOCK) {

            return;
        }

        if (e.getItem() == null
                || e.getItem().getType()
                != Material.TNT) {

            return;
        }

        Block clicked =
                e.getClickedBlock();

        if (clicked == null) {
            return;
        }

        /*
         * Stol Badawczy przejmuje PPM z C4. Bez tego checka listener C4
         * wysylal jednoczesnie komunikat "C4 mozesz przykleic..." podczas
         * proby rozpoczecia badania TNT/C4 na lecternie.
         */
        if (plugin.researchTables() != null
                && plugin.researchTables().isResearchTable(clicked)) {
            return;
        }

        /*
         * =====================================================
         * NAJWAZNIEJSZY CHECK
         * =====================================================
         *
         * TNT mozna przykleic WYLACZNIE do bloku,
         * przez ktory da sie uszkodzic konstrukcje.
         *
         * HAY_BLOCK     -> TAK
         * WOOD          -> TAK
         * COBBLESTONE   -> TAK
         * STONE         -> TAK
         * IRON_BLOCK    -> TAK
         *
         * LOG           -> NIE
         * COBBLE_WALL   -> NIE
         * dol foundation -> NIE
         */
        Structure target =
                plugin.manager()
                        .getDamageableAt(
                                clicked
                        );

        if (target == null) {

            e.setCancelled(true);

            e.getPlayer().sendMessage(
                    ChatColor.RED
                            + "C4 mozesz przykleic tylko do raidowalnej czesci konstrukcji."
            );

            return;
        }

        /*
         * TNT pojawia sie po stronie bloku,
         * w ktora kliknal gracz.
         */
        Block spot =
                clicked.getRelative(
                        e.getBlockFace()
                );

        e.setCancelled(true);

        /*
         * Musi byc wolne miejsce.
         */
        if (spot.getType()
                != Material.AIR) {

            e.getPlayer().sendMessage(
                    ChatColor.RED
                            + "Nie ma miejsca na C4."
            );

            return;
        }

        Location location =
                spot.getLocation();

        /*
         * Nie mozna nakladac C4 na C4.
         */
        if (charges.containsKey(
                location)) {

            e.getPlayer().sendMessage(
                    ChatColor.RED
                            + "W tym miejscu jest juz C4."
            );

            return;
        }

        Player player =
                e.getPlayer();

        /*
         * Zabieramy TNT z reki.
         */
        if (player.getGameMode()
                != GameMode.CREATIVE) {

            Placer.take(
                    player,
                    Material.TNT,
                    1
            );
        }

        /*
         * Fuse z configu.
         *
         * Domyslnie 8 sekund.
         */
        int fuseSeconds =
                Math.max(
                        1,
                        plugin.getConfig()
                                .getInt(
                                        "raid.fuse-seconds",
                                        8
                                )
                );

        int fuseTicks =
                fuseSeconds * 20;

        charges.put(
                location,
                fuseTicks
        );

        /*
         * Pokazujemy TNT.
         */
        display(
                location
        );

        /*
         * Od razu pokaz timer.
         */
        showCountdown(
                location,
                fuseTicks
        );

        player.playSound(
                location,
                Sound.UI_BUTTON_CLICK,
                1f,
                1f
        );
    }

    // =========================================================
    // BLOKOWANIE NORMALNEGO STAWIANIA TNT
    // =========================================================

    @EventHandler(
            priority = EventPriority.HIGHEST,
            ignoreCancelled = true
    )
    public void protectSpace(
            BlockPlaceEvent e) {

        /*
         * TNT obslugujemy WYLACZNIE przez
         * PlayerInteractEvent powyzej.
         *
         * Vanilla placement jest blokowany.
         */
        if (e.getItemInHand() != null
                && e.getItemInHand()
                .getType()
                == Material.TNT) {

            e.setCancelled(true);
            return;
        }

        /*
         * Nie mozna postawic bloku w miejscu,
         * gdzie znajduje sie client-side C4.
         */
        if (charges.containsKey(
                e.getBlockPlaced()
                        .getLocation())) {

            e.setCancelled(true);
        }
    }

    // =========================================================
    // ACTIONBAR COUNTDOWN
    // =========================================================

    private void showCountdown(
            Location location,
            int ticks) {

        World world =
                location.getWorld();

        if (world == null) {
            return;
        }

        /*
         * 5 tickow = 0.25 sekundy.
         *
         * Dzieki temu zobaczymy:
         *
         * 8.0
         * 7.8
         * 7.5
         * 7.3
         * ...
         */
        double seconds =
                Math.max(
                        0.0D,
                        ticks / 20.0D
                );

        String time =
                String.format(
                        java.util.Locale.US,
                        "%.1f",
                        seconds
                );

        String message =
                ChatColor.RED
                        + "C4 "
                        + ChatColor.GRAY
                        + "wybucha za "
                        + ChatColor.WHITE
                        + time
                        + "s";

        for (Player player :
                Bukkit.getOnlinePlayers()) {

            if (!player.getWorld()
                    .equals(world)) {

                continue;
            }

            /*
             * Timer widza tylko gracze do 20 blokow.
             */
            if (player.getLocation()
                    .distanceSquared(location)
                    > ACTIONBAR_RADIUS_SQ) {

                continue;
            }

            ActionBar.send(
                    player,
                    message
            );
        }
    }

    // =========================================================
    // ACTIONBAR BOOM
    // =========================================================

    private void showBoom(
            Location location) {

        World world =
                location.getWorld();

        if (world == null) {
            return;
        }

        for (Player player :
                Bukkit.getOnlinePlayers()) {

            if (!player.getWorld()
                    .equals(world)) {

                continue;
            }

            if (player.getLocation()
                    .distanceSquared(location)
                    > ACTIONBAR_RADIUS_SQ) {

                continue;
            }

            ActionBar.send(
                    player,

                    ChatColor.DARK_RED
                            + "C4 "
                            + ChatColor.RED
                            + "BOOM!"
            );
        }
    }

    // =========================================================
    // CLIENT-SIDE TNT
    // =========================================================

    @SuppressWarnings("deprecation")
    private void display(
            Location location) {

        World world =
                location.getWorld();

        if (world == null) {
            return;
        }

        for (Player player :
                Bukkit.getOnlinePlayers()) {

            if (!player.getWorld()
                    .equals(world)) {

                continue;
            }

            player.sendBlockChange(
                    location,
                    Material.TNT.createBlockData()
            );
        }
    }

    private void restore(
            Location location) {

        World world =
                location.getWorld();

        if (world == null) {
            return;
        }

        Block realBlock =
                location.getBlock();

        for (Player player :
                Bukkit.getOnlinePlayers()) {

            if (!player.getWorld()
                    .equals(world)) {

                continue;
            }

            player.sendBlockChange(
                    location,
                    realBlock.getBlockData()
            );
        }
    }

    // =========================================================
    // RAIDOWALNY BLOK W PROMIENIU
    // =========================================================

    private boolean hasDamageableBlockInRadius(
            Structure structure,
            Location explosion,
            double radius) {

        if (structure == null) {
            return false;
        }

        double radiusSquared =
                radius * radius;

        double explosionX =
                explosion.getX()
                        + 0.5D;

        double explosionY =
                explosion.getY()
                        + 0.5D;

        double explosionZ =
                explosion.getZ()
                        + 0.5D;

        for (BlockSpec spec :
                structure.blocks.values()) {

            /*
             * LOG oraz dol fundamentu sa tutaj
             * calkowicie pomijane.
             */
            if (!plugin.manager()
                    .isDamageableBlock(
                            structure,
                            spec.x,
                            spec.y,
                            spec.z)) {

                continue;
            }

            double dx =
                    (spec.x + 0.5D)
                            - explosionX;

            double dy =
                    (spec.y + 0.5D)
                            - explosionY;

            double dz =
                    (spec.z + 0.5D)
                            - explosionZ;

            double distanceSquared =
                    dx * dx
                            + dy * dy
                            + dz * dz;

            if (distanceSquared
                    <= radiusSquared) {

                return true;
            }
        }

        return false;
    }

    // =========================================================
    // TIMER
    // =========================================================

    private void tick() {

        Iterator<Map.Entry<Location, Integer>> iterator =
                charges.entrySet()
                        .iterator();

        while (iterator.hasNext()) {

            Map.Entry<Location, Integer> entry =
                    iterator.next();

            Location location =
                    entry.getKey();

            int ticks =
                    entry.getValue() - 5;

            /*
             * =================================================
             * JESZCZE NIE WYBUCHA
             * =================================================
             */
            if (ticks > 0) {

                entry.setValue(
                        ticks
                );

                /*
                 * Odswiez client-side TNT.
                 */
                display(
                        location
                );

                /*
                 * ACTIONBAR:
                 *
                 * aktualizacja co 0.25 sekundy.
                 */
                showCountdown(
                        location,
                        ticks
                );

                /*
                 * BEEP.
                 *
                 * Pod koniec zaczyna pikac szybciej.
                 */
                if (ticks <= 40) {

                    /*
                     * Ostatnie 2 sekundy:
                     * beep co 0.25s.
                     */
                    location.getWorld()
                            .playSound(
                                    location,
                                    Sound.UI_BUTTON_CLICK,
                                    1f,
                                    1.8f
                            );

                } else if (
                        ticks % 20 == 0) {

                    /*
                     * Wczesniej:
                     * beep co sekunde.
                     */
                    location.getWorld()
                            .playSound(
                                    location,
                                    Sound.UI_BUTTON_CLICK,
                                    1f,
                                    1.1f
                            );
                }

                continue;
            }

            /*
             * =================================================
             * BOOM
             * =================================================
             */

            iterator.remove();

            restore(
                    location
            );

            World world =
                    location.getWorld();

            if (world == null) {
                continue;
            }

            /*
             * Actionbar przed eksplozja.
             */
            showBoom(
                    location
            );

            /*
             * Efekty.
             */
            world.playSound(
                    location,
                    Sound.ENTITY_GENERIC_EXPLODE,
                    2f,
                    1f
            );

            world.spawnParticle(org.bukkit.Particle.EXPLOSION_EMITTER, location, 1);

            /*
             * =================================================
             * RAID CONFIG
             * =================================================
             */

            double radius =
                    Math.max(
                            1.0D,

                            Math.min(
                                    16.0D,

                                    plugin.getConfig()
                                            .getDouble(
                                                    "raid.radius",
                                                    4.0D
                                            )
                            )
                    );

            int damage =
                    Math.max(
                            0,

                            plugin.getConfig()
                                    .getInt(
                                            "raid.damage",
                                            350
                                    )
                    );

            if (damage <= 0) {
                continue;
            }

            /*
             * Szukamy pobliskich konstrukcji.
             */
            List<Structure> nearby =
                    plugin.manager()
                            .near(
                                    world.getName(),
                                    location.getX(),
                                    location.getZ(),
                                    radius
                                            + PieceType.SIZE
                            );

            Set<Structure> damaged =
                    new HashSet<Structure>();

            for (Structure structure :
                    nearby) {

                if (damaged.contains(
                        structure)) {

                    continue;
                }

                /*
                 * C4 musi znajdowac sie wystarczajaco
                 * blisko PRAWDZIWEGO raidowalnego bloku.
                 *
                 * Nie liczymy:
                 *
                 * - LOG
                 * - COBBLE_WALL pod foundation
                 * - innych protected elementow
                 */
                if (!hasDamageableBlockInRadius(
                        structure,
                        location,
                        radius)) {

                    continue;
                }

                damaged.add(
                        structure
                );

                plugin.manager()
                        .damage(
                                structure,
                                damage
                        );
            }

            /*
             * Zapis po raidzie.
             */
            plugin.manager()
                    .save();
        }
    }

    // =========================================================
    // SHUTDOWN
    // =========================================================

    public void close() {

        for (Location location :
                charges.keySet()) {

            restore(
                    location
            );
        }

        charges.clear();
    }
}
