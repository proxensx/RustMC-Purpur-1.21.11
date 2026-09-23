package pl.rustbuild.manager;

import pl.rustbuild.*;
import pl.rustbuild.listener.*;
import pl.rustbuild.manager.*;
import pl.rustbuild.model.*;
import pl.rustbuild.build.*;
import pl.rustbuild.util.*;
import pl.rustbuild.command.*;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.entity.FallingBlock;
import org.bukkit.util.Vector;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.enchantments.Enchantment;

import java.io.File;
import java.io.IOException;
import java.util.*;

/**
 * Rustowe surowce:
 *
 * SKALKI:
 * - automatycznie wykrywane przy kopaniu STONE
 * - mala skalka: 20000 wspolnego HP
 * - duza skalka: 50000 wspolnego HP
 * - kazdy normalnie wykopany blok = -1 HP
 * - mozna reka albo dowolnym kilofem
 * - blok nie znika po pojedynczym wykopaniu
 *
 * DRZEWA:
 * - automatycznie wykrywane przy kopaniu LOG / LOG_2
 * - 1000 wspolnego HP
 * - kazdy normalnie wykopany blok = -1 HP
 * - mozna reka albo siekiera
 * - za hit 1 LOG + mala szansa na EXP
 *
 * Node znika fizycznie dopiero przy 0 HP.
 */
public final class RockManager implements Listener {

    private static final BlockFace[] FACES = {
            BlockFace.UP,
            BlockFace.DOWN,
            BlockFace.NORTH,
            BlockFace.SOUTH,
            BlockFace.EAST,
            BlockFace.WEST
    };

    private final RustBuildPlugin plugin;

    private final Map<String, Node> at = new HashMap<String, Node>();
    private final Set<Node> nodes = new HashSet<Node>();

    // Bloki postawione przez gracza nie moga zostac automatycznie uznane
    // za naturalna skalke/drzewo.
    private final Set<String> placed = new HashSet<String>();

    private final Map<String, Long> rejected = new HashMap<String, Long>();

    // Jezeli na serwerze jest nasz RustWorldGen, pobieramy z niego DOKLADNA
    // wysokosc proceduralnego terenu. To rozwiazuje wykrywanie resource node'ow
    // na wszystkich biomach (grass/sand/stone/snow/wasteland/rocky patch),
    // nawet kiedy sama podloga jest ze STONE. Refleksja zostawia RustMC
    // niezalezne od generatora na etapie kompilacji.
    private boolean worldGenHeightLookupDone = false;
    private java.lang.reflect.Method worldGenHeightMethod = null;

    private final Random random = new Random();
    private final Set<UUID> fallingTreeBlocks = new HashSet<UUID>();

    private boolean dirty = false;

    private enum NodeType {
        ROCK,
        TREE
    }

    private static final class Node {
        NodeType type;
        int hp;
        int max;

        final List<Location> blocks = new ArrayList<Location>();
    }

    public RockManager(RustBuildPlugin plugin) {
        this.plugin = plugin;

        load();

        Bukkit.getScheduler().runTaskTimer(plugin, new Runnable() {
            @Override
            public void run() {
                if (dirty) {
                    save();
                }

                rejected.clear();
            }
        }, 1200L, 1200L);
    }

    // =========================================================
    // KLUCZE / TYPY BLOKOW
    // =========================================================

    private String key(Location l) {
        return l.getWorld().getUID()
                + ":" + l.getBlockX()
                + ":" + l.getBlockY()
                + ":" + l.getBlockZ();
    }

    private String key(Block b) {
        return key(b.getLocation());
    }

    private boolean isRock(Block b) {
        return b != null && isRockMaterial(b.getType());
    }

    private boolean isRockMaterial(Material type) {
        return type == Material.STONE
                || type == Material.ANDESITE
                || type == Material.GRANITE
                || type == Material.DIORITE
                || type == Material.TUFF
                || type == Material.BLACKSTONE
                || type == Material.BASALT
                || type == Material.SMOOTH_BASALT
                || type == Material.GILDED_BLACKSTONE;
    }

    /**
     * RustWorldGen 2.9 uzywa STONE z domieszka ANDESITE i DIORITE.
     * Proceduralna wysokosc podlogi sprawdzana w discoverRock gwarantuje,
     * ze luzne bloki biomu nie zostana blednie zakwalifikowane jako node.
     */
    private boolean isNaturalRock(Block b) {
        return b != null && (b.getType() == Material.STONE
                || b.getType() == Material.ANDESITE
                || b.getType() == Material.DIORITE);
    }

    private boolean isLog(Block b) {
        if (b == null) return false;

        return Tag.LOGS.isTagged(b.getType());
    }

    private boolean isLeaves(Block b) {
        if (b == null) return false;

        return Tag.LEAVES.isTagged(b.getType());
    }

    /**
     * Materialy, ktore moga byc naturalna podloga pod resource node'em.
     * Lista pokrywa wszystkie powierzchnie z RustWorldGen v2.2 i zostawia
     * zapas pod kolejne rustowe biomy.
     */
    private boolean isNaturalGround(Material type) {
        if (type == null) return false;

        return type == Material.GRASS_BLOCK
                || type == Material.DIRT
                || type == Material.COARSE_DIRT
                || type == Material.PODZOL
                || type == Material.ROOTED_DIRT
                || type == Material.MYCELIUM
                || type == Material.MOSS_BLOCK
                || type == Material.SAND
                || type == Material.RED_SAND
                || type == Material.SNOW_BLOCK
                || type == Material.GRAVEL
                || type == Material.STONE;
    }

    /**
     * Zwraca dokladny Y proceduralnej podlogi z RustWorldGen, jezeli generator
     * jest obecny. Nie dodajemy zaleznosci Maven - metoda jest wywolywana
     * refleksyjnie z classloadera pluginu RustWorldGen.
     */
    private Integer generatorTerrainY(World world, int x, int z) {
        if (world == null) return null;

        if (!worldGenHeightLookupDone) {
            worldGenHeightLookupDone = true;

            try {
                org.bukkit.plugin.Plugin worldGen = Bukkit.getPluginManager().getPlugin("RustWorldGen");
                if (worldGen != null && worldGen.isEnabled()) {
                    Class<?> sampler = Class.forName(
                            "pl.rustmc.worldgen.generator.TerrainSampler",
                            true,
                            worldGen.getClass().getClassLoader()
                    );

                    worldGenHeightMethod = sampler.getMethod(
                            "height",
                            long.class,
                            int.class,
                            int.class
                    );
                }
            } catch (Throwable ignored) {
                worldGenHeightMethod = null;
            }
        }

        if (worldGenHeightMethod == null) return null;

        try {
            Object result = worldGenHeightMethod.invoke(
                    null,
                    world.getSeed(),
                    x,
                    z
            );

            return result instanceof Number
                    ? ((Number) result).intValue()
                    : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private boolean belongsTo(Node node, Block b) {
        if (node == null || b == null) return false;

        if (node.type == NodeType.ROCK) {
            return isRock(b);
        }

        return isLog(b);
    }

    // =========================================================
    // AUTO DISCOVERY
    // =========================================================

    /**
     * Na kamiennym biomie podloga i resource node sa z tego samego STONE.
     * Szukamy wiec typowej wysokosci odkrytej kamiennej powierzchni w pierscieniu
     * wokol kliknietego bloku. Mediana jest odporna na pojedyncza skale/drzewo.
     *
     * Zwraca null poza kamienna powierzchnia (np. grass/sand).
     */
    private Integer estimateStoneSurfaceY(Block start) {
        List<Integer> heights = new ArrayList<Integer>();
        World world = start.getWorld();
        int startY = start.getY();

        for (int dx = -7; dx <= 7; dx++) {
            for (int dz = -7; dz <= 7; dz++) {
                // Nie probkujemy srodka, bo tam znajduje sie sama skala.
                if (Math.abs(dx) <= 3 && Math.abs(dz) <= 3) continue;

                int x = start.getX() + dx;
                int z = start.getZ() + dz;
                if (!world.isChunkLoaded(x >> 4, z >> 4)) continue;

                for (int y = startY + 6; y >= startY - 10; y--) {
                    Block candidate = world.getBlockAt(x, y, z);
                    if (candidate.getType() != Material.STONE) continue;

                    // Liczy sie tylko STONE lezacy na powierzchni. Podziemny stone
                    // pod dirt/sand nie moze udawac kamiennego biomu.
                    Material above = candidate.getRelative(BlockFace.UP).getType();
                    if (!above.isSolid()) {
                        heights.add(y);
                        break;
                    }
                }
            }
        }

        if (heights.size() < 12) return null;

        Collections.sort(heights);
        int median = heights.get(heights.size() / 2);

        // Powierzchnia musi byc spojna wysokosciowo. To odcina przypadkowe
        // pojedyncze kamienie na innych biomach.
        int close = 0;
        for (int y : heights) {
            if (Math.abs(y - median) <= 2) close++;
        }
        if (close < Math.max(8, (heights.size() * 2) / 3)) return null;

        return median;
    }

    private Node discoverRock(Block start) {
        if (!isRock(start)) {
            return null;
        }

        if (rejected.containsKey(key(start))
                && rejected.get(key(start)) > System.currentTimeMillis()) {
            return null;
        }

        // Najpierw probujemy uzyc dokladnej wysokosci z RustWorldGen.
        // Fallback zostaje dla serwerow, ktore odpalaja RustMC bez generatora.
        Integer generatedSurfaceY = generatorTerrainY(
                start.getWorld(),
                start.getX(),
                start.getZ()
        );
        Integer stoneSurfaceY = generatedSurfaceY == null
                ? estimateStoneSurfaceY(start)
                : null;

        // Klikniecie samej podlogi nigdy nie tworzy noda.
        int startFloor = generatedSurfaceY != null
                ? generatedSurfaceY
                : (stoneSurfaceY != null ? stoneSurfaceY : Integer.MIN_VALUE);

        if (startFloor != Integer.MIN_VALUE && start.getY() <= startFloor) {
            rejected.put(key(start), System.currentTimeMillis() + 3000L);
            return null;
        }

        Set<String> visited = new HashSet<String>();
        List<Block> found = new ArrayList<Block>();
        ArrayDeque<Block> todo = new ArrayDeque<Block>();

        todo.add(start);

        int minX = start.getX();
        int maxX = start.getX();
        int minY = start.getY();
        int maxY = start.getY();
        int minZ = start.getZ();
        int maxZ = start.getZ();

        boolean invalid = false;

        while (!todo.isEmpty()) {
            Block b = todo.remove();

            if (!visited.add(key(b))) {
                continue;
            }

            if (!isRock(b)) {
                continue;
            }

            // Nie schodzimy w proceduralna podloge. Przy RustWorldGen mamy
            // dokladny Y osobno dla KAZDEJ kolumny, wiec dziala to rowniez
            // na rocky patchach oraz pochylym terenie.
            Integer exactFloorY = generatorTerrainY(
                    b.getWorld(),
                    b.getX(),
                    b.getZ()
            );

            if (exactFloorY != null) {
                if (b.getY() <= exactFloorY) {
                    continue;
                }
            } else if (stoneSurfaceY != null && b.getY() <= stoneSurfaceY) {
                continue;
            }

            if (placed.contains(key(b))) {
                invalid = true;
                break;
            }

            if (at.containsKey(key(b))) {
                return at.get(key(b));
            }

            // Nie rejestrujemy blokow konstrukcji RustBuild.
            if (plugin.manager().getAt(b) != null) {
                invalid = true;
                break;
            }

            minX = Math.min(minX, b.getX());
            maxX = Math.max(maxX, b.getX());

            minY = Math.min(minY, b.getY());
            maxY = Math.max(maxY, b.getY());

            minZ = Math.min(minZ, b.getZ());
            maxZ = Math.max(maxZ, b.getZ());

            // Chroni przed zlapaniem calego undergroundu.
            // Customowe skalki na mapie sa wieksze niz vanilla skupiska stone.
            // Zostawiamy nadal limit bryly, zeby BFS nie zlapal calego undergroundu,
            // ale pozwalamy na wyraznie wieksze rustowe skalki.
            // RustWorldGen v2.2 generuje skalki do ok. 9x9x6, ale zostawiamy
            // sensowny zapas na wszystkie warianty i kolejne rozmiary generatora.
            // Dzieki odcieciu proceduralnej podlogi wyzej mozemy bezpiecznie
            // zwiekszyc limit bez ryzyka zlapiania calego undergroundu.
            if (found.size() >= 768
                    || maxX - minX > 16
                    || maxZ - minZ > 16
                    || maxY - minY > 18) {
                invalid = true;
                break;
            }

            found.add(b);

            for (BlockFace face : FACES) {
                Block relative = b.getRelative(face);

                if (relative.getWorld().isChunkLoaded(
                        relative.getX() >> 4,
                        relative.getZ() >> 4)) {

                    todo.add(relative);
                }
            }
        }

        boolean touchesGround = false;

        for (Block b : found) {
            if (b.getY() != minY) {
                continue;
            }

            Integer exactFloorY = generatorTerrainY(
                    b.getWorld(),
                    b.getX(),
                    b.getZ()
            );

            // W generatorze resource rock zawsze zaczyna sie nad proceduralnym
            // terenem. Tolerancja +2 obejmuje nierownosci przy krawedzi bryly.
            if (exactFloorY != null
                    && b.getY() >= exactFloorY + 1
                    && b.getY() <= exactFloorY + 2) {
                touchesGround = true;
                break;
            }

            Material under = b.getRelative(BlockFace.DOWN).getType();

            if (isNaturalGround(under)) {
                touchesGround = true;
                break;
            }

            // Fallback dla stone biomu bez RustWorldGen dostepnego refleksyjnie.
            if (stoneSurfaceY != null
                    && under == Material.STONE
                    && b.getY() <= stoneSurfaceY + 2) {
                touchesGround = true;
                break;
            }
        }

        if (invalid || found.size() < 4 || !touchesGround) {
            rejected.put(
                    key(start),
                    System.currentTimeMillis() + 10000L
            );

            return null;
        }

        Node node = new Node();

        node.type = NodeType.ROCK;

        int smallHp = Math.max(
                1,
                plugin.getConfig().getInt("rocks.small-hp", 20000)
        );
        int largeHp = Math.max(
                smallHp,
                plugin.getConfig().getInt("rocks.large-hp", 50000)
        );
        int largeMinBlocks = Math.max(
                16,
                plugin.getConfig().getInt("rocks.large-min-blocks", 120)
        );

        // Naturalne skalki z RustWorldGen maja bardzo rozne ksztalty.
        // Rozmiar noda klasyfikujemy po liczbie polaczonych blokow STONE.
        node.max = found.size() >= largeMinBlocks ? largeHp : smallHp;
        node.hp = node.max;

        for (Block b : found) {
            node.blocks.add(b.getLocation());
            at.put(key(b), node);
        }

        nodes.add(node);

        dirty = true;
        save();

        return node;
    }

    /**
     * Szuka pnia/galezi drzewa.
     *
     * Laczymy LOG-i bezposrednio oraz LOG-i znajdujace sie maksymalnie
     * 2 bloki od aktualnego LOG-a. Dzieki temu customowe galezie moga
     * miec male przerwy, ale nie lapiemy drzew stojacych daleko obok.
     */
    private Node discoverTree(Block start) {
        if (!isLog(start)) {
            return null;
        }

        if (rejected.containsKey(key(start))
                && rejected.get(key(start)) > System.currentTimeMillis()) {
            return null;
        }

        Set<String> visited = new HashSet<String>();
        List<Block> found = new ArrayList<Block>();
        ArrayDeque<Block> todo = new ArrayDeque<Block>();

        todo.add(start);

        int minX = start.getX();
        int maxX = start.getX();
        int minY = start.getY();
        int maxY = start.getY();
        int minZ = start.getZ();
        int maxZ = start.getZ();

        boolean invalid = false;

        while (!todo.isEmpty()) {
            Block b = todo.remove();

            if (!visited.add(key(b))) {
                continue;
            }

            if (!isLog(b)) {
                continue;
            }

            if (placed.contains(key(b))) {
                invalid = true;
                break;
            }

            if (at.containsKey(key(b))) {
                return at.get(key(b));
            }

            if (plugin.manager().getAt(b) != null) {
                invalid = true;
                break;
            }

            minX = Math.min(minX, b.getX());
            maxX = Math.max(maxX, b.getX());

            minY = Math.min(minY, b.getY());
            maxY = Math.max(maxY, b.getY());

            minZ = Math.min(minZ, b.getZ());
            maxZ = Math.max(maxZ, b.getZ());

            // Duze customowe drzewa moga byc spore.
            if (found.size() >= 512
                    || maxX - minX > 18
                    || maxZ - minZ > 18
                    || maxY - minY > 48) {

                invalid = true;
                break;
            }

            found.add(b);

            // Najpierw zwykle sasiednie LOG-i.
            for (BlockFace face : FACES) {
                Block relative = b.getRelative(face);

                if (isLog(relative)) {
                    todo.add(relative);
                }
            }

            /*
             * Customowe galezie czasami maja LOG po skosie.
             * Szukamy wiec rowniez LOG-ow w malym promieniu.
             *
             * Nie uzywamy tutaj lisci jako polaczenia miedzy drzewami,
             * bo korony dwoch drzew moga sie stykac.
             */
            for (int x = -2; x <= 2; x++) {
                for (int y = -2; y <= 2; y++) {
                    for (int z = -2; z <= 2; z++) {
                        if (x == 0 && y == 0 && z == 0) {
                            continue;
                        }

                        // Nie skaczemy poziomo za daleko do sasiedniego drzewa.
                        // Wiekszy promien sluzy glownie do lapia dziur w customowym pniu/galazach.
                        if (Math.abs(x) == 2 && Math.abs(z) == 2) {
                            continue;
                        }

                        Block nearby = b.getRelative(x, y, z);

                        if (isLog(nearby)) {
                            todo.add(nearby);
                        }
                    }
                }
            }
        }

        /*
         * Naturalne/customowe drzewo powinno miec podstawe przy ziemi.
         */
        boolean touchesGround = false;

        for (Block b : found) {
            Integer exactFloorY = generatorTerrainY(
                    b.getWorld(),
                    b.getX(),
                    b.getZ()
            );

            // RustWorldGen stawia pierwszy LOG dokladnie na terrainY + 1.
            // To pozwala wykrywac drzewa na grass, sand, stone, snow i wasteland.
            if (exactFloorY != null && b.getY() == exactFloorY + 1) {
                touchesGround = true;
                break;
            }

            Material below = b.getRelative(BlockFace.DOWN).getType();

            if (isNaturalGround(below)
                    || below == Material.FARMLAND) {

                touchesGround = true;
                break;
            }
        }

        /*
         * Dodatkowo wymagamy lisci gdzies obok pnia.
         * Chroni to przed automatycznym rejestrowaniem drewnianych budowli.
         */
        boolean hasLeaves = false;

        outer:
        for (Block b : found) {
            for (int x = -2; x <= 2; x++) {
                for (int y = -2; y <= 2; y++) {
                    for (int z = -2; z <= 2; z++) {
                        if (isLeaves(b.getRelative(x, y, z))) {
                            hasLeaves = true;
                            break outer;
                        }
                    }
                }
            }
        }

        if (invalid
                || found.size() < 3
                || !touchesGround
                || !hasLeaves) {

            rejected.put(
                    key(start),
                    System.currentTimeMillis() + 10000L
            );

            return null;
        }

        Node node = new Node();

        node.type = NodeType.TREE;
        node.max = Math.max(
                1,
                plugin.getConfig().getInt("trees.hp", 1000)
        );
        node.hp = node.max;

        for (Block b : found) {
            node.blocks.add(b.getLocation());
            at.put(key(b), node);
        }

        nodes.add(node);

        dirty = true;
        save();

        return node;
    }

    private Node node(Block b, boolean discover) {
        if (b == null) {
            return null;
        }

        Node existing = at.get(key(b));

        if (existing != null) {
            return existing;
        }

        if (!discover) {
            return null;
        }

        if (isNaturalRock(b)
                && plugin.getConfig().getBoolean(
                "rocks.auto-detect",
                true)) {

            return discoverRock(b);
        }

        if (isLog(b)
                && plugin.getConfig().getBoolean(
                "trees.auto-detect",
                true)) {

            return discoverTree(b);
        }

        return null;
    }

    /** Sprawdza, czy konkretny blok nalezy do naturalnej skalki-resource node. */
    public boolean isRockNodeBlock(Block block) {
        if (block == null || !isRock(block)) {
            return false;
        }

        Node found = node(block, true);
        return found != null && found.type == NodeType.ROCK;
    }

    /**
     * Rejestruje regularna skalke postawiona przez gracza przez RockPlacementManager.
     * Bloki sa ustawiane recznie jako STONE, wiec nie trafiaja do listy "placed"
     * i od razu dostaja wlasny resource-node z poprawnym HP.
     */
    public boolean registerPlacedRock(Collection<Location> locations, boolean large) {
        if (locations == null || locations.isEmpty()) return false;

        Map<Location, Material> blocks = new LinkedHashMap<Location, Material>();
        for (Location location : locations) {
            if (location != null) blocks.put(location, Material.STONE);
        }
        return registerPlacedRock(blocks, large);
    }

    /**
     * Wersja uzywana przez crafted skalki. Material kazdego bloku pochodzi
     * dokladnie z preview, wiec po PPM gracz dostaje 1:1 ten sam model.
     */
    public boolean registerPlacedRock(Map<Location, Material> blocks, boolean large) {
        if (blocks == null || blocks.isEmpty()) return false;

        int smallHp = Math.max(
                1,
                plugin.getConfig().getInt("rocks.small-hp", 20000)
        );
        int largeHp = Math.max(
                smallHp,
                plugin.getConfig().getInt("rocks.large-hp", 50000)
        );

        Node node = new Node();
        node.type = NodeType.ROCK;
        node.max = large ? largeHp : smallHp;
        node.hp = node.max;

        for (Map.Entry<Location, Material> entry : blocks.entrySet()) {
            Location location = entry.getKey();
            if (location == null || location.getWorld() == null) continue;

            Material material = entry.getValue();
            if (!isRockMaterial(material)) material = Material.STONE;

            Block block = location.getBlock();
            block.setType(material, false);

            Location stored = block.getLocation();
            node.blocks.add(stored);
            at.put(key(stored), node);

            // Legalna crafted skalka ma pierwszenstwo przed zwyklym
            // player-placed kamieniem w tym samym miejscu.
            placed.remove(key(stored));
            rejected.remove(key(stored));
        }

        if (node.blocks.isEmpty()) return false;

        nodes.add(node);
        dirty = true;
        save();
        return true;
    }

    /** Admin test helper: ustawia HP skalki/drzewa, na ktore gracz patrzy. */
    public String setLookedAtHealth(Player player, String value) {
        Location eye = player.getEyeLocation();
        org.bukkit.util.Vector dir = eye.getDirection().normalize();
        Node found = null;

        for (double d = 0.0; d <= 8.0; d += 0.20) {
            Location point = eye.clone().add(dir.clone().multiply(d));
            Block block = point.getBlock();
            if (!isRock(block) && !isLog(block)) continue;
            found = node(block, true);
            if (found != null) break;
        }

        if (found == null) return null;

        int newHp;
        if (value.equalsIgnoreCase("max")) {
            newHp = found.max;
        } else {
            try {
                newHp = Integer.parseInt(value);
            } catch (NumberFormatException ex) {
                return "INVALID";
            }
            if (newHp < 1) newHp = 1;
            if (newHp > found.max) newHp = found.max;
        }

        found.hp = newHp;
        dirty = true;
        save();
        showHealth(player, found);
        return (found.type == NodeType.ROCK ? "Skalka" : "Drzewo") + ":" + found.hp + ":" + found.max;
    }

    // =========================================================
    // HP NODE - TYLKO PPM
    // =========================================================

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void inspectNode(PlayerInteractEvent e) {
        // PPM jest wysylany osobno dla main/off hand. Przy mlotku nie pokazujemy
        // zadnego HP node'a - mlotek ma wlasne GUI budowli.
        if (e.getHand() == EquipmentSlot.OFF_HAND) return;
        if (RustBuildPlugin.isHammer(e.getPlayer().getInventory().getItemInMainHand())) return;

        if (e.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }

        Block block = e.getClickedBlock();
        if (block == null || (!isRock(block) && !isLog(block))) {
            return;
        }

        Node node = node(block, true);
        if (node == null) {
            return;
        }

        e.setCancelled(true);
        showHealth(e.getPlayer(), node);
    }

    // =========================================================
    // KOPANIE
    // =========================================================

    /**
     * Nie anulujemy BlockDamageEvent.
     *
     * Dzieki temu Minecraft sam pokazuje pekanie bloku i sam liczy
     * szybkosc zalezna od reki/kilofa/siekiery/enchantow.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void damage(BlockDamageEvent e) {
        Block b = e.getBlock();

        if (!isRock(b) && !isLog(b)) {
            return;
        }

        Node node = node(b, true);

        if (node == null) {
            return;
        }

    }

    /**
     * Minecraft pozwala graczowi "dokonczyc" normalne kopanie,
     * ale my anulujemy prawdziwe zniszczenie bloku.
     *
     * Wlasnie tutaj odejmujemy 1 HP.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void breakBlock(BlockBreakEvent e) {
        Block block = e.getBlock();

        if (!isRock(block) && !isLog(block)) {
            return;
        }

        Node node = node(block, true);

        if (node == null) {
            // Naturalnego STONE/LOG poza poprawnym nodem tez nie pozwalamy niszczyc.
            // Dzieki temu gracz nie przekopie zwyklej mapy.
            e.setCancelled(true);
            e.setExpToDrop(0);
            return;
        }

        e.setCancelled(true);
        e.setExpToDrop(0);

        // Jezeli typ bloku nie zgadza sie z nodem, nic nie robimy.
        if (!belongsTo(node, block)) {
            return;
        }

        Player player = e.getPlayer();

        if (node.type == NodeType.ROCK) {
            damageRock(player, node, block);
        } else {
            damageTree(player, node, block);
        }
    }

    private void damageRock(Player player, Node node, Block block) {
        int damage = Math.max(
                1,
                plugin.getConfig().getInt(
                        "rocks.damage-per-break",
                        1)
        );

        node.hp -= damage;

        if (node.hp < 0) {
            node.hp = 0;
        }

        dirty = true;

        block.getWorld().playSound(
                block.getLocation(),
                Sound.BLOCK_STONE_BREAK,
                0.8F,
                1.0F
        );

        String hit = null;
        if (player.getGameMode() != GameMode.CREATIVE) {
            hit = plugin.drops().handleRockDrop(player);
            damageMiningTool(player, NodeType.ROCK);
        }

        if (node.hp <= 0) {
            showHealth(player, node, combineExtra(
                    hit,
                    ChatColor.GOLD + "✦ ZLOZE WYCZERPANE ✦"
            ));
            destroyNode(node);
        } else {
            showHealth(player, node, hit);
        }
    }

    private void damageTree(Player player, Node node, Block block) {
        int damage = Math.max(
                1,
                plugin.getConfig().getInt(
                        "trees.damage-per-break",
                        1)
        );

        node.hp -= damage;

        if (node.hp < 0) {
            node.hp = 0;
        }

        dirty = true;

        block.getWorld().playSound(
                block.getLocation(),
                Sound.BLOCK_WOOD_BREAK,
                0.8F,
                1.0F
        );

        String hit = null;
        if (player.getGameMode() != GameMode.CREATIVE) {
            hit = plugin.drops().handleTreeDrop(player);
            damageMiningTool(player, NodeType.TREE);
        }

        if (node.hp <= 0) {
            showHealth(player, node, combineExtra(
                    hit,
                    ChatColor.GREEN + "DRZEWO SCIETE"
            ));
            destroyTreeAnimated(node);
        } else {
            showHealth(player, node, hit);
        }
    }

    /**
     * BlockBreakEvent noda jest anulowany, wiec vanilla nie zuzywa narzedzia.
     * Replikujemy tu durability dla poprawnego narzedzia:
     * kilof -> skala, siekiera -> drzewo. Unbreaking zachowuje vanilla szanse.
     */
    private void damageMiningTool(Player player, NodeType nodeType) {
        if (player == null || player.getGameMode() == GameMode.CREATIVE) return;

        ItemStack item = player.getInventory().getItemInMainHand();
        if (item == null || item.getType() == Material.AIR) return;

        String name = item.getType().name();
        boolean correctTool;

        if (nodeType == NodeType.ROCK) {
            correctTool = name.endsWith("_PICKAXE");
        } else {
            correctTool = name.endsWith("_AXE") && !name.endsWith("_PICKAXE");
        }

        if (!correctTool) return;

        ItemMeta meta = item.getItemMeta();
        if (!(meta instanceof Damageable damageable)) return;
        if (meta.isUnbreakable()) return;

        int unbreaking = Math.max(0, item.getEnchantmentLevel(Enchantment.UNBREAKING));

        // Dla narzedzi vanilla: szansa na zuzycie 1/(poziom Unbreaking + 1).
        if (unbreaking > 0 && random.nextInt(unbreaking + 1) != 0) {
            return;
        }

        int maxDurability = item.getType().getMaxDurability();
        if (maxDurability <= 0) return;

        int nextDamage = damageable.getDamage() + 1;

        if (nextDamage >= maxDurability) {
            if (plugin.safeZoneTrader() != null
                    && plugin.safeZoneTrader().isMagicPickaxe(item)) {
                plugin.safeZoneTrader().breakMagicPickaxe(player, item);
            } else if (plugin.safeZoneTrader() != null
                    && plugin.safeZoneTrader().isMagicAxe(item)) {
                plugin.safeZoneTrader().breakMagicAxe(player, item);
            } else {
                player.getInventory().setItemInMainHand(new ItemStack(Material.AIR));
                player.playSound(player.getLocation(), Sound.ENTITY_ITEM_BREAK, 0.9F, 1.0F);
                player.updateInventory();
            }
            return;
        }

        damageable.setDamage(nextDamage);
        item.setItemMeta(meta);
        player.getInventory().setItemInMainHand(item);
    }

    // =========================================================
    // DROP SKALKI
    // =========================================================

    private void giveRockDrops(Player player) {
        ConfigurationSection drops =
                plugin.getConfig()
                        .getConfigurationSection("rocks.drops");

        if (drops == null) {
            return;
        }

        for (String name : drops.getKeys(false)) {
            Material material = Material.matchMaterial(name);

            if (material == null || material == Material.AIR) {
                continue;
            }

            double chance = drops.getDouble(
                    name + ".chance",
                    0D
            );

            chance = Math.max(0D, Math.min(1D, chance));

            if (random.nextDouble() > chance) {
                continue;
            }

            int amount = drops.getInt(
                    name + ".amount",
                    1
            );

            amount = Math.max(1, Math.min(64, amount));

            giveItem(
                    player,
                    new ItemStack(material, amount)
            );
        }

        double expChance = plugin.getConfig().getDouble(
                "rocks.exp-chance",
                0.10D
        );

        expChance = Math.max(0D, Math.min(1D, expChance));

        if (random.nextDouble() < expChance) {
            player.giveExp(
                    Math.max(
                            1,
                            plugin.getConfig().getInt(
                                    "rocks.exp-amount",
                                    1)
                    )
            );
        }
    }

    private void giveItem(Player player, ItemStack item) {
        Map<Integer, ItemStack> leftover =
                player.getInventory().addItem(item);

        for (ItemStack left : leftover.values()) {
            player.getWorld().dropItemNaturally(
                    player.getLocation(),
                    left
            );
        }
    }

    // =========================================================
    // ACTIONBAR
    // =========================================================

    private void showHealth(Player player, Node node) {
        showHealth(player, node, null);
    }

    private String combineExtra(String first, String second) {
        if (first == null || first.isEmpty()) return second;
        if (second == null || second.isEmpty()) return first;
        return first + ChatColor.DARK_GRAY + " | " + second;
    }

    private void showHealth(Player player, Node node, String extra) {
        int bars = 20;

        int filled = (int) Math.ceil(
                bars * ((double) node.hp / (double) node.max)
        );

        filled = Math.max(0, Math.min(bars, filled));

        StringBuilder bar = new StringBuilder();

        for (int i = 0; i < bars; i++) {
            if (i < filled) {
                // Skalka i drzewo: pozostale HP jest zielone, utracone HP szare.
                bar.append(ChatColor.GREEN);
            } else {
                bar.append(ChatColor.DARK_GRAY);
            }

            bar.append("▌");
        }

        String name;

        if (node.type == NodeType.ROCK) {
            int largeHp = Math.max(
                    plugin.getConfig().getInt("rocks.small-hp", 20000),
                    plugin.getConfig().getInt("rocks.large-hp", 50000)
            );
            name = node.max >= largeHp
                    ? ChatColor.GOLD + "DUZA SKALKA"
                    : ChatColor.GOLD + "MALA SKALKA";
        } else {
            name = ChatColor.GREEN + "DRZEWO";
        }

        String message = name
                + ChatColor.DARK_GRAY
                + " ["
                + bar
                + ChatColor.DARK_GRAY
                + "] "
                + ChatColor.WHITE
                + node.hp
                + "/"
                + node.max
                + " HP";

        if (extra != null && !extra.isEmpty()) {
            message += ChatColor.DARK_GRAY + " | " + extra;
        }

        ActionBar.send(player, message);
    }

    // =========================================================
    // USUWANIE NODE
    // =========================================================

    /**
     * Przy 0 HP drzewo faktycznie "opada": kolejne warstwy pnia
     * zamieniaja sie w FallingBlock i spadaja z dzwiekiem drewna.
     */
    private void destroyTreeAnimated(final Node node) {
        for (Location location : node.blocks) at.remove(key(location));
        nodes.remove(node);
        dirty = true;
        save();

        final List<Location> logs = new ArrayList<Location>(node.blocks);
        Collections.sort(logs, new Comparator<Location>() {
            @Override public int compare(Location a, Location b) {
                return Integer.compare(a.getBlockY(), b.getBlockY());
            }
        });
        if (logs.isEmpty()) { removeTreeLeaves(node); return; }

        final int minY = logs.get(0).getBlockY();
        final int maxY = logs.get(logs.size() - 1).getBlockY();
        long lastDelay = 0L;

        // Od dolu do gory: drzewo traci podparcie i cala bryla wizualnie opada.
        for (int y = minY; y <= maxY; y++) {
            final int layerY = y;
            final long delay = (y - minY) * 2L;
            lastDelay = delay;
            Bukkit.getScheduler().runTaskLater(plugin, new Runnable() {
                @Override public void run() {
                    for (Location location : logs) {
                        if (location.getBlockY() != layerY) continue;
                        final Block block = location.getBlock();
                        if (!isLog(block)) continue;
                        final org.bukkit.block.data.BlockData blockData = block.getBlockData().clone();
                        Location spawn = block.getLocation().add(0.5D, 0.05D, 0.5D);
                        block.getWorld().playEffect(block.getLocation(), Effect.STEP_SOUND, block.getType());
                        block.getWorld().playSound(block.getLocation(), Sound.BLOCK_WOOD_BREAK, 1.15F, 0.65F + random.nextFloat() * 0.20F);
                        block.setType(Material.AIR);
                        final FallingBlock falling = block.getWorld().spawnFallingBlock(spawn, blockData);
                        falling.setDropItem(false);
                        fallingTreeBlocks.add(falling.getUniqueId());
                        falling.setVelocity(new Vector(0.0D, -0.18D, 0.0D));
                        Bukkit.getScheduler().runTaskLater(plugin, new Runnable() {
                            @Override public void run() { fallingTreeBlocks.remove(falling.getUniqueId()); if (!falling.isDead()) falling.remove(); }
                        }, 30L);
                    }
                }
            }, delay);
        }

        Bukkit.getScheduler().runTaskLater(plugin, new Runnable() {
            @Override public void run() {
                removeTreeLeaves(node);
                Location base = logs.get(0);
                base.getWorld().playSound(base, Sound.BLOCK_WOOD_BREAK, 1.4F, 0.55F);
            }
        }, lastDelay + 8L);
    }

    private void destroyNode(Node node) {
        for (Location location : node.blocks) {
            at.remove(key(location));

            Block block = location.getBlock();

            if (belongsTo(node, block)) {
                if (node.type == NodeType.ROCK) {
                    block.getWorld().playEffect(block.getLocation(), Effect.STEP_SOUND, block.getType());
                    if (random.nextInt(4) == 0) {
                        block.getWorld().playSound(block.getLocation(), Sound.BLOCK_STONE_BREAK, 1.0F, 0.65F + random.nextFloat() * 0.25F);
                    }
                }
                block.setType(Material.AIR);
            }
        }

        /*
         * Przy drzewie usuwamy tez liscie blisko pnia,
         * zeby po scieciu nie zostala wiszaca korona.
         *
         * Tylko niewielki promien wokol logow tego konkretnego drzewa.
         */
        if (node.type == NodeType.TREE) {
            removeTreeLeaves(node);
        }

        nodes.remove(node);

        dirty = true;
        save();
    }

    private void removeTreeLeaves(Node node) {
        Set<String> checked = new HashSet<String>();

        for (Location location : node.blocks) {
            Block center = location.getBlock();

            for (int x = -5; x <= 5; x++) {
                for (int y = -5; y <= 5; y++) {
                    for (int z = -5; z <= 5; z++) {

                        Block block = center.getRelative(x, y, z);

                        if (!checked.add(key(block))) {
                            continue;
                        }

                        if (isLeaves(block)) {
                            block.setType(Material.AIR);
                        }
                    }
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void fallingTreeLand(EntityChangeBlockEvent e) {
        if (fallingTreeBlocks.remove(e.getEntity().getUniqueId())) {
            e.setCancelled(true);
            e.getEntity().remove();
        }
    }

    // =========================================================
    // OCHRONA NODE
    // =========================================================

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void place(BlockPlaceEvent e) {
        Block block = e.getBlockPlaced();

        if (isRock(block)
                || isLog(block)
                || isLeaves(block)) {

            placed.add(key(block));
            dirty = true;
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void explode(EntityExplodeEvent e) {
        Iterator<Block> iterator = e.blockList().iterator();

        while (iterator.hasNext()) {
            Block b = iterator.next();

            if (at.containsKey(key(b))) {
                iterator.remove();
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void blockExplode(BlockExplodeEvent e) {
        Iterator<Block> iterator = e.blockList().iterator();

        while (iterator.hasNext()) {
            Block b = iterator.next();

            if (at.containsKey(key(b))) {
                iterator.remove();
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void piston(BlockPistonExtendEvent e) {
        for (Block b : e.getBlocks()) {
            if (at.containsKey(key(b))) {
                e.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void retract(BlockPistonRetractEvent e) {
        for (Block b : e.getBlocks()) {
            if (at.containsKey(key(b))) {
                e.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler
    public void quit(PlayerQuitEvent e) {
        // Zostawione celowo na przyszle per-player cooldowny.
    }

    // =========================================================
    // SAVE / LOAD
    // =========================================================

    private File file() {
        return new File(
                plugin.getDataFolder(),
                "rocks.yml"
        );
    }

    public void save() {
        YamlConfiguration yaml = new YamlConfiguration();

        int i = 0;

        for (Node node : nodes) {
            String root = "nodes." + i++;

            yaml.set(
                    root + ".type",
                    node.type.name()
            );

            yaml.set(
                    root + ".hp",
                    node.hp
            );

            yaml.set(
                    root + ".max",
                    node.max
            );

            List<String> blocks = new ArrayList<String>();

            for (Location location : node.blocks) {
                blocks.add(key(location));
            }

            yaml.set(
                    root + ".blocks",
                    blocks
            );
        }

        yaml.set(
                "placed",
                new ArrayList<String>(placed)
        );

        try {
            yaml.save(file());
            dirty = false;
        } catch (IOException ex) {
            plugin.getLogger().warning(
                    "Nie mozna zapisac rocks.yml: "
                            + ex.getMessage()
            );
        }
    }

    private void load() {
        File file = file();

        if (!file.exists()) {
            return;
        }

        YamlConfiguration yaml =
                YamlConfiguration.loadConfiguration(file);

        placed.addAll(
                yaml.getStringList("placed")
        );

        ConfigurationSection section =
                yaml.getConfigurationSection("nodes");

        if (section == null) {
            return;
        }

        for (String id : section.getKeys(false)) {
            try {
                Node node = new Node();

                String typeName = section.getString(
                        id + ".type",
                        "ROCK"
                );

                try {
                    node.type = NodeType.valueOf(typeName);
                } catch (Exception ignored) {
                    /*
                     * Stary rocks.yml nie posiadal type,
                     * wiec stare nody traktujemy jako skalki.
                     */
                    node.type = NodeType.ROCK;
                }

                int defaultMax =
                        node.type == NodeType.TREE
                                ? 1000
                                : Math.max(1, plugin.getConfig().getInt("rocks.small-hp", 20000));

                node.max = Math.max(
                        1,
                        section.getInt(
                                id + ".max",
                                defaultMax)
                );

                node.hp = Math.max(
                        1,
                        Math.min(
                                node.max,
                                section.getInt(
                                        id + ".hp",
                                        node.max)
                        )
                );

                for (String value :
                        section.getStringList(
                                id + ".blocks")) {

                    String[] split = value.split(":");

                    if (split.length != 4) {
                        continue;
                    }

                    World world = Bukkit.getWorld(
                            UUID.fromString(split[0])
                    );

                    if (world == null) {
                        continue;
                    }

                    Location location = new Location(
                            world,
                            Integer.parseInt(split[1]),
                            Integer.parseInt(split[2]),
                            Integer.parseInt(split[3])
                    );

                    node.blocks.add(location);
                }

                if (!node.blocks.isEmpty()) {
                    nodes.add(node);

                    for (Location location : node.blocks) {
                        at.put(key(location), node);
                    }
                }

            } catch (Exception ex) {
                plugin.getLogger().warning(
                        "Pominieto node "
                                + id
                                + ": "
                                + ex.getMessage()
                );
            }
        }
    }
}
