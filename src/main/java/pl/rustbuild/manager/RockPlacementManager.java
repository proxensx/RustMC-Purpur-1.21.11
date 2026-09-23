package pl.rustbuild.manager;

import pl.rustbuild.RustBuildPlugin;
import pl.rustbuild.model.Structure;
import pl.rustbuild.util.ActionBar;

import org.bukkit.ChatColor;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.RayTraceResult;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Crafted resource rocks:
 * - POLISHED_GRANITE = Mala Skalka
 * - POLISHED_ANDESITE = Duza Skalka
 * - po wzieciu do reki gracz widzi prywatny holograficzny preview 1:1,
 * - PPM stawia dokladnie ten sam model i te same materialy co preview,
 * - kazda sztuka losuje jeden z 3 spojnych typow zloza,
 * - uzywamy glownie blokow o zblizonym czasie kopania do zwyklego STONE.
 */
public final class RockPlacementManager implements Listener {

    public static final String SMALL_NAME = ChatColor.GOLD + "Mala Skalka";
    public static final String LARGE_NAME = ChatColor.GOLD + "Duza Skalka";

    // Mala: 7x5 footprint, maksymalnie 3 bloki wysokosci.
    // Duza: 9x7 footprint, maksymalnie 4 bloki wysokosci.
    private static final List<int[]> SMALL_SHAPE = buildShape(false);
    private static final List<int[]> LARGE_SHAPE = buildShape(true);

    private enum DepositStyle {
        BLACK("Czarne zloze"),
        GRANITE("Kamienno-granitowe"),
        DIORITE("Kamienno-diorytowe");

        final String label;

        DepositStyle(String label) {
            this.label = label;
        }
    }

    private final RustBuildPlugin plugin;
    private final Map<UUID, List<BlockDisplay>> previews = new HashMap<UUID, List<BlockDisplay>>();
    private final Map<UUID, String> previewSignatures = new HashMap<UUID, String>();
    private final Map<UUID, Long> previewSeeds = new HashMap<UUID, Long>();
    private final Map<UUID, Boolean> previewKinds = new HashMap<UUID, Boolean>();
    private final Map<UUID, Long> lastTargetSeenAt = new HashMap<UUID, Long>();
    private final BukkitTask task;

    public RockPlacementManager(RustBuildPlugin plugin) {
        this.plugin = plugin;

        this.task = plugin.getServer().getScheduler().runTaskTimer(
                plugin,
                this::tick,
                2L,
                4L
        );
    }

    public static ItemStack createSmallRockItem() {
        return named(Material.POLISHED_GRANITE, SMALL_NAME,
                ChatColor.GRAY + "PPM - postaw mala skalke",
                ChatColor.GRAY + "Podglad pokazuje dokladny wyglad 1:1",
                ChatColor.DARK_GRAY + "HP po postawieniu: 20000");
    }

    public static ItemStack createLargeRockItem() {
        return named(Material.POLISHED_ANDESITE, LARGE_NAME,
                ChatColor.GRAY + "PPM - postaw duza skalke",
                ChatColor.GRAY + "Podglad pokazuje dokladny wyglad 1:1",
                ChatColor.DARK_GRAY + "HP po postawieniu: 50000");
    }

    public static boolean isSmallRockItem(ItemStack item) {
        return hasName(item, Material.POLISHED_GRANITE, SMALL_NAME);
    }

    public static boolean isLargeRockItem(ItemStack item) {
        return hasName(item, Material.POLISHED_ANDESITE, LARGE_NAME);
    }

    public static boolean isRockItem(ItemStack item) {
        return isSmallRockItem(item) || isLargeRockItem(item);
    }

    private static boolean hasName(ItemStack item, Material material, String expected) {
        if (item == null || item.getType() != material || !item.hasItemMeta()) return false;
        ItemMeta meta = item.getItemMeta();
        return meta != null && meta.hasDisplayName()
                && expected.equals(meta.getDisplayName());
    }

    private static ItemStack named(Material material, String name, String... lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            if (lore != null && lore.length > 0) {
                meta.setLore(java.util.Arrays.asList(lore));
            }
            item.setItemMeta(meta);
        }
        return item;
    }

    private void tick() {
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            ItemStack held = player.getInventory().getItemInMainHand();
            boolean large = isLargeRockItem(held);
            boolean small = isSmallRockItem(held);

            if (!large && !small) {
                clearPreview(player, true);
                continue;
            }

            long seed = ensurePreviewSeed(player, large);
            PlacementTarget target = target(player, large);

            if (target == null) {
                // Przy przesuwaniu celownika przez krawedz bloku raytrace potrafi
                // zgubic target na pojedynczy tick. Nie kasujemy wtedy preview,
                // bo powodowalo to mocne miganie. Dajemy krotki grace period.
                Long lastSeen = lastTargetSeenAt.get(player.getUniqueId());
                long now = System.currentTimeMillis();
                if (lastSeen != null && now - lastSeen.longValue() <= 300L) {
                    continue;
                }

                clearDisplays(player);
                continue;
            }

            lastTargetSeenAt.put(player.getUniqueId(), System.currentTimeMillis());

            String signature = player.getWorld().getUID()
                    + ":" + target.base.getBlockX()
                    + ":" + target.base.getBlockY()
                    + ":" + target.base.getBlockZ()
                    + ":" + large
                    + ":" + target.valid
                    + ":" + seed;

            if (signature.equals(previewSignatures.get(player.getUniqueId()))) {
                continue;
            }

            previewSignatures.put(player.getUniqueId(), signature);

            Map<Location, Material> model = modelAt(target.base, large, seed);
            updatePreviewDisplays(player, model, target.valid);

            DepositStyle style = styleFor(seed);
            ActionBar.send(
                    player,
                    (target.valid ? ChatColor.GREEN : ChatColor.RED)
                            + "Podglad: "
                            + ChatColor.WHITE + style.label
                            + ChatColor.DARK_GRAY + " | "
                            + (target.valid
                            ? ChatColor.YELLOW + "PPM - postaw"
                            : ChatColor.RED + "brak miejsca")
            );
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void place(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) return;

        ItemStack held = event.getItem();
        boolean large = isLargeRockItem(held);
        if (!large && !isSmallRockItem(held)) return;

        event.setCancelled(true);
        event.setUseInteractedBlock(Event.Result.DENY);
        event.setUseItemInHand(Event.Result.DENY);

        Player player = event.getPlayer();
        long seed = ensurePreviewSeed(player, large);
        PlacementTarget target = target(player, large);

        if (target == null || !target.valid) {
            if (target != null && plugin.gasStation() != null
                    && plugin.gasStation().isNearMonument(target.base)) {
                player.sendMessage(ChatColor.RED
                        + "Nie mozesz stawiac struktur blisko monumentu.");
            }
            ActionBar.send(player, ChatColor.RED + "Nie mozesz postawic tutaj tej skalki.");
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.7F, 0.75F);
            return;
        }

        Map<Location, Material> model = modelAt(target.base, large, seed);

        if (!plugin.rocks().registerPlacedRock(model, large)) {
            ActionBar.send(player, ChatColor.RED + "Nie udalo sie postawic skalki.");
            return;
        }

        if (player.getGameMode() != GameMode.CREATIVE) {
            ItemStack main = player.getInventory().getItemInMainHand();
            if (main.getAmount() <= 1) {
                player.getInventory().setItemInMainHand(new ItemStack(Material.AIR));
            } else {
                main.setAmount(main.getAmount() - 1);
                player.getInventory().setItemInMainHand(main);
            }
        }

        // Nastepna sztuka z tego samego stacka dostanie nowa mieszanke materialow.
        clearPreview(player, true);
        player.playSound(target.base, Sound.BLOCK_STONE_PLACE, 1.0F, large ? 0.72F : 0.92F);
        DepositStyle placedStyle = styleFor(seed);
        ActionBar.send(
                player,
                ChatColor.GREEN + (large
                        ? "Postawiono DUZA SKALKE - 50000 HP"
                        : "Postawiono MALA SKALKE - 20000 HP")
                        + ChatColor.DARK_GRAY + " | "
                        + ChatColor.WHITE + placedStyle.label
        );
    }

    private PlacementTarget target(Player player, boolean large) {
        RayTraceResult trace = player.rayTraceBlocks(7.0D);
        // Skalka jest obiektem NA ziemi, a nie dekoracja sufitu lub sciany.
        // Wymagamy trafienia w GORNA powierzchnie bloku (rowniez dla preview).
        if (trace == null || trace.getHitBlock() == null
                || trace.getHitBlockFace() != BlockFace.UP) {
            return null;
        }

        Block baseBlock = trace.getHitBlock().getRelative(BlockFace.UP);
        Location base = baseBlock.getLocation();
        boolean valid = validate(player, base, large);

        return new PlacementTarget(base, valid);
    }

    private boolean validate(Player player, Location base, boolean large) {
        if (base == null || base.getWorld() == null) return false;

        if (plugin.gasStation() != null
                && plugin.gasStation().isNearMonument(base)) return false;

        if (plugin.safeZone() != null
                && plugin.safeZone().isInsideBuildBuffer(base)) {
            return false;
        }

        if (!plugin.cupboards().canBuild(player, base)) {
            return false;
        }

        for (int[] offset : shape(large)) {
            Location location = base.clone().add(offset[0], offset[1], offset[2]);
            // Check ALL model blocks, not only the aimed centre:
            // a rock cannot hang over the monument build exclusion boundary.
            if (plugin.gasStation() != null
                    && plugin.gasStation().isNearMonument(location)) return false;
            Block block = location.getBlock();
            Material type = block.getType();

            if (!(type.isAir()
                    || type == Material.SHORT_GRASS
                    || type == Material.TALL_GRASS
                    || type == Material.FERN
                    || type == Material.LARGE_FERN
                    || type == Material.SNOW
                    || type == Material.DEAD_BUSH)) {
                return false;
            }

            Structure structure = plugin.manager().getAt(block);
            if (structure != null) {
                return false;
            }

            if (offset[1] == 0) {
                Block support = block.getRelative(0, -1, 0);

                // Bez skalek na fundamentach, dachach i innych elementach
                // bazy. Caly dolny footprint musi opierac sie na terenie.
                Structure supportStructure = plugin.manager().getAt(support);
                if (supportStructure != null) {
                    return false;
                }

                // Caly dolny footprint musi miec ziemie pod soba, zeby szeroka
                // skala nie wisiala w powietrzu na zboczu.
                if (!support.getType().isSolid()) {
                    return false;
                }
            }
        }

        return true;
    }

    private long ensurePreviewSeed(Player player, boolean large) {
        UUID uuid = player.getUniqueId();
        Boolean previousKind = previewKinds.get(uuid);
        Long current = previewSeeds.get(uuid);

        if (current == null || previousKind == null || previousKind.booleanValue() != large) {
            current = ThreadLocalRandom.current().nextLong();
            previewSeeds.put(uuid, current);
            previewKinds.put(uuid, large);
            clearDisplays(player);
        }

        return current.longValue();
    }

    private Map<Location, Material> modelAt(Location base, boolean large, long seed) {
        Map<Location, Material> model = new LinkedHashMap<Location, Material>();

        for (int[] offset : shape(large)) {
            Location location = base.clone().add(offset[0], offset[1], offset[2]);
            model.put(location, materialFor(seed, offset[0], offset[1], offset[2], large));
        }

        return model;
    }

    private DepositStyle styleFor(long seed) {
        long mixed = mix(seed ^ 0xD1B54A32D192ED03L);
        DepositStyle[] values = DepositStyle.values();
        return values[(int) Math.floorMod(mixed, values.length)];
    }

    private Material materialFor(long seed, int x, int y, int z, boolean large) {
        DepositStyle style = styleFor(seed);

        long value = seed
                ^ ((long) x * 0x9E3779B97F4A7C15L)
                ^ ((long) y * 0xC2B2AE3D27D4EB4FL)
                ^ ((long) z * 0x165667B19E3779F9L)
                ^ (large ? 0x6A09E667F3BCC909L : 0xBB67AE8584CAA73BL);

        int roll = (int) Math.floorMod(mix(value), 100L);

        switch (style) {
            case BLACK:
                // Ciemne zloze: wszystkie bloki kopia sie bardzo podobnie
                // do stone; brak cobbla/deepslate'a, ktore psuly tempo.
                if (roll < 52) return Material.BLACKSTONE;
                if (roll < 75) return Material.BASALT;
                if (roll < 94) return Material.SMOOTH_BASALT;
                return Material.GILDED_BLACKSTONE;

            case GRANITE:
                if (roll < 48) return Material.STONE;
                if (roll < 76) return Material.GRANITE;
                if (roll < 91) return Material.ANDESITE;
                return Material.TUFF;

            case DIORITE:
            default:
                if (roll < 48) return Material.STONE;
                if (roll < 76) return Material.DIORITE;
                if (roll < 91) return Material.ANDESITE;
                return Material.TUFF;
        }
    }

    private long mix(long value) {
        value ^= value >>> 30;
        value *= 0xBF58476D1CE4E5B9L;
        value ^= value >>> 27;
        value *= 0x94D049BB133111EBL;
        value ^= value >>> 31;
        return value;
    }

    private static List<int[]> shape(boolean large) {
        return large ? LARGE_SHAPE : SMALL_SHAPE;
    }

    private static List<int[]> buildShape(boolean large) {
        List<int[]> out = new ArrayList<int[]>();

        int maxX = large ? 4 : 3;
        int maxZ = large ? 3 : 2;
        int maxY = large ? 3 : 2;

        for (int y = 0; y <= maxY; y++) {
            for (int x = -maxX; x <= maxX; x++) {
                for (int z = -maxZ; z <= maxZ; z++) {
                    double nx = x / (double) maxX;
                    double nz = z / (double) maxZ;
                    double radial = nx * nx + nz * nz;

                    double limit;
                    if (large) {
                        limit = y == 0 ? 1.18D
                                : (y == 1 ? 0.93D
                                : (y == 2 ? 0.56D : 0.22D));
                    } else {
                        limit = y == 0 ? 1.18D
                                : (y == 1 ? 0.76D : 0.25D);
                    }

                    if (radial > limit) continue;

                    // Kilka stalych "odgryzien" krawedzi, zeby model byl szeroki
                    // i skalisty zamiast wygladac jak idealna polkula.
                    int notch = Math.floorMod(x * 17 + z * 31 + y * 13 + (large ? 7 : 3), 19);
                    if (y > 0 && radial > limit * 0.72D && notch <= 2) continue;

                    out.add(new int[]{x, y, z});
                }
            }
        }

        return out;
    }

    /**
     * Najwazniejszy fix migania preview:
     * zamiast REMOVE -> SPAWN przy kazdym przesunieciu celownika zachowujemy
     * te same BlockDisplay i tylko teleportujemy je do nowych pozycji.
     * setTeleportDuration daje klientowi plynna interpolacje miedzy punktami.
     */
    private void updatePreviewDisplays(
            Player player,
            Map<Location, Material> model,
            boolean valid) {

        UUID uuid = player.getUniqueId();
        List<BlockDisplay> list = previews.get(uuid);

        boolean reusable = list != null && list.size() == model.size();
        if (reusable) {
            for (BlockDisplay display : list) {
                if (display == null || !display.isValid()) {
                    reusable = false;
                    break;
                }
            }
        }

        if (!reusable) {
            clearDisplays(player);
            list = new ArrayList<BlockDisplay>(model.size());

            for (Map.Entry<Location, Material> entry : model.entrySet()) {
                Location location = entry.getKey();
                Material material = entry.getValue();

                BlockDisplay display = location.getWorld().spawn(location, BlockDisplay.class, entity -> {
                    entity.setBlock(material.createBlockData());
                    entity.setPersistent(false);
                    entity.setInvulnerable(true);
                    entity.setVisibleByDefault(false);
                    entity.setBrightness(new org.bukkit.entity.Display.Brightness(15, 15));
                    entity.setShadowRadius(0.0F);
                    entity.setShadowStrength(0.0F);
                    entity.setGlowing(true);
                    entity.setGlowColorOverride(valid ? Color.LIME : Color.RED);
                    entity.setTeleportDuration(3);
                });

                player.showEntity(plugin, display);
                list.add(display);
            }

            previews.put(uuid, list);
            return;
        }

        int index = 0;
        for (Map.Entry<Location, Material> entry : model.entrySet()) {
            BlockDisplay display = list.get(index++);
            Location destination = entry.getKey();
            Material material = entry.getValue();

            if (!display.getBlock().getMaterial().equals(material)) {
                display.setBlock(material.createBlockData());
            }

            display.setGlowing(true);
            display.setGlowColorOverride(valid ? Color.LIME : Color.RED);
            display.setTeleportDuration(3);
            display.teleport(destination);
        }
    }

    private void clearDisplays(Player player) {
        if (player == null) return;

        List<BlockDisplay> list = previews.remove(player.getUniqueId());
        if (list != null) {
            for (BlockDisplay display : list) {
                if (display != null && display.isValid()) {
                    display.remove();
                }
            }
        }

        previewSignatures.remove(player.getUniqueId());
    }

    private void clearPreview(Player player, boolean resetModel) {
        if (player == null) return;
        clearDisplays(player);

        if (resetModel) {
            UUID uuid = player.getUniqueId();
            previewSeeds.remove(uuid);
            previewKinds.remove(uuid);
            lastTargetSeenAt.remove(uuid);
        }
    }

    @EventHandler
    public void quit(PlayerQuitEvent event) {
        clearPreview(event.getPlayer(), true);
    }

    public void close() {
        if (task != null) task.cancel();

        for (List<BlockDisplay> list : previews.values()) {
            for (BlockDisplay display : list) {
                if (display != null && display.isValid()) {
                    display.remove();
                }
            }
        }

        previews.clear();
        previewSignatures.clear();
        previewSeeds.clear();
        previewKinds.clear();
        lastTargetSeenAt.clear();
    }

    private static final class PlacementTarget {
        final Location base;
        final boolean valid;

        PlacementTarget(Location base, boolean valid) {
            this.base = base;
            this.valid = valid;
        }
    }
}
