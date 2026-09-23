package pl.rustbuild.manager;

import pl.rustbuild.*;
import pl.rustbuild.listener.*;
import pl.rustbuild.manager.*;
import pl.rustbuild.model.*;
import pl.rustbuild.build.*;
import pl.rustbuild.util.*;
import pl.rustbuild.command.*;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class BuildManager {

    private final RustBuildPlugin plugin;

    private final Map<String, List<Structure>> byWorld =
            new HashMap<String, List<Structure>>();

    private final Map<String, Map<Long, List<Structure>>> blockMap =
            new HashMap<String, Map<Long, List<Structure>>>();

    private final Map<String, Map<String, Structure>> edges =
            new HashMap<String, Map<String, Structure>>();

    private int nextId = 1;
    private final Set<Integer> unsupportedCollapsePending = new HashSet<Integer>();

    public BuildManager(RustBuildPlugin plugin) {
        this.plugin = plugin;
    }

    public static long key(int x, int y, int z) {

        return ((long) (x & 0x3FFFFFF) << 38)
                | ((long) (z & 0x3FFFFFF) << 12)
                | (long) (y & 0xFFF);
    }

    // =========================================================
    // QUERY
    // =========================================================

    public int count() {

        int n = 0;

        for (List<Structure> l : byWorld.values()) {
            n += l.size();
        }

        return n;
    }

    /** Kopia wszystkich struktur do bezpiecznych okresowych systemow typu decay. */
    public List<Structure> structuresSnapshot() {
        List<Structure> out = new ArrayList<Structure>();
        for (List<Structure> list : byWorld.values()) {
            out.addAll(list);
        }
        return out;
    }

    public List<Structure> occupants(
            String world,
            int x,
            int y,
            int z) {

        Map<Long, List<Structure>> map =
                blockMap.get(world);

        if (map == null) {
            return java.util.Collections.emptyList();
        }

        List<Structure> list =
                map.get(key(x, y, z));

        if (list == null) {
            return java.util.Collections.emptyList();
        }

        return list;
    }

    public Structure getAt(Block block) {

        List<Structure> list =
                occupants(
                        block.getWorld().getName(),
                        block.getX(),
                        block.getY(),
                        block.getZ()
                );

        return list.isEmpty()
                ? null
                : list.get(0);
    }

    // =========================================================
    // RAID
    // =========================================================

    public Structure getDamageableAt(Block block) {

        List<Structure> list =
                occupants(
                        block.getWorld().getName(),
                        block.getX(),
                        block.getY(),
                        block.getZ()
                );

        for (Structure structure : list) {

            if (isDamageableBlock(
                    structure,
                    block.getX(),
                    block.getY(),
                    block.getZ())) {

                return structure;
            }
        }

        return null;
    }

    public boolean isDamageableBlock(
            Structure structure,
            int x,
            int y,
            int z) {

        if (structure == null) {
            return false;
        }

        BlockSpec spec =
                structure.blocks.get(
                        key(x, y, z)
                );

        if (spec == null) {
            return false;
        }

        /*
         * LOG jest tylko rama.
         * Nie mozna przez niego zadawac damage.
         */
        if (spec.mat == Material.OAK_LOG
                || spec.mat == Material.ACACIA_LOG) {

            return false;
        }

        /*
         * Zelazne drzwi sa tylko wypelnieniem Doorwaya. Nie mozna przez ich
         * kopanie zadawac obrazen calej konstrukcji. Sam Doorway nadal mozna
         * raidowac przez jego normalne bloki/sciane.
         */
        if ((structure.type == PieceType.DOORWAY
                && (spec.mat == Material.IRON_DOOR || spec.mat == Material.AIR))
                || (structure.type == PieceType.GATEWAY
                && spec.mat == Material.OAK_FENCE_GATE)
                || ((structure.type == PieceType.WINDOW
                || structure.type == PieceType.TRIPLE_WINDOW)
                && (spec.mat == Material.GLASS
                || spec.mat == Material.GLASS_PANE))) {

            /*
             * Drzwi/brama/szklo sa funkcjonalnym wypelnieniem konstrukcji.
             * Nie wolno przez nie przekazywac recznego damage calej scianie.
             * Sam blok szkła nadal fizycznie zatrzymuje ataki i pociski.
             */
            return false;
        }

        /*
         * Wszystko pod powierzchnia fundamentu
         * jest technicznym elementem konstrukcji.
         *
         * COBBLE_WALL itd. sa niezniszczalne.
         */
        if (structure.type == PieceType.FOUNDATION
                && y < structure.y) {

            return false;
        }

        return true;
    }

    // =========================================================
    // EDGE
    // =========================================================

    public Structure edgeOwner(
            String world,
            String edgeKey) {

        Map<String, Structure> map =
                edges.get(world);

        return map == null
                ? null
                : map.get(edgeKey);
    }

    public List<Structure> near(
            String world,
            double x,
            double z,
            double radius) {

        List<Structure> result =
                new ArrayList<Structure>();

        List<Structure> structures =
                byWorld.get(world);

        if (structures == null) {
            return result;
        }

        for (Structure s : structures) {

            double half =
                    PieceType.SIZE / 2.0D;

            if (Math.abs(s.x + half - x) <= radius
                    && Math.abs(s.z + half - z) <= radius) {

                result.add(s);
            }
        }

        return result;
    }

    public boolean hasFullWall(
            String world,
            int x,
            int y,
            int z) {

        String[] keys = {

                "H:" + x + ":" + y + ":" + z,

                "H:" + x + ":" + y + ":"
                        + (z + PieceType.STEP),

                "V:" + x + ":" + y + ":" + z,

                "V:" + (x + PieceType.STEP)
                        + ":" + y + ":" + z,

                "D0:" + x + ":" + y + ":" + z,

                "D1:" + x + ":" + y + ":" + z
        };

        for (String k : keys) {

            Structure s =
                    edgeOwner(world, k);

            if (s != null
                    && s.type.isFullWall()) {

                return true;
            }
        }

        return false;
    }

    /** To samo co hasFullWall, ale dopuszcza rowniez specjalna Podpore. */
    public boolean hasRoofSupport(
            String world,
            int x,
            int y,
            int z) {

        String[] keys = {
                "H:" + x + ":" + y + ":" + z,
                "H:" + x + ":" + y + ":" + (z + PieceType.STEP),
                "V:" + x + ":" + y + ":" + z,
                "V:" + (x + PieceType.STEP) + ":" + y + ":" + z,
                "D0:" + x + ":" + y + ":" + z,
                "D1:" + x + ":" + y + ":" + z
        };

        for (String k : keys) {
            Structure s = edgeOwner(world, k);
            if (s != null && s.type.isRoofSupport()) {
                return true;
            }
        }

        return false;
    }

    public boolean hasSlabNeighbor(
            String world,
            int x,
            int y,
            int z) {

        List<Structure> structures =
                byWorld.get(world);

        if (structures == null) {
            return false;
        }

        for (Structure s : structures) {

            if (!s.type.isSlab()
                    || s.y != y) {

                continue;
            }

            if ((Math.abs(s.x - x)
                    == PieceType.STEP
                    && s.z == z)

                    ||

                    (s.x == x
                            && Math.abs(s.z - z)
                            == PieceType.STEP)) {

                return true;
            }
        }

        return false;
    }

    // =========================================================
    // ADD
    // =========================================================

    public Structure add(
            World world,
            PieceType type,
            Tier tier,
            int x,
            int y,
            int z,
            int rot,
            UUID owner,
            int hp,
            boolean place) {

        return add(
                world,
                type,
                tier,
                x,
                y,
                z,
                rot,
                owner,
                hp,
                place,
                type.blocks(
                        tier,
                        x,
                        y,
                        z,
                        rot)
        );
    }

    public Structure add(
            World world,
            PieceType type,
            Tier tier,
            int x,
            int y,
            int z,
            int rot,
            UUID owner,
            int hp,
            boolean place,
            List<BlockSpec> specs) {

        String worldName =
                world.getName();

        Structure structure =
                new Structure(
                        nextId++,
                        type,
                        tier,
                        worldName,
                        x,
                        y,
                        z,
                        rot,
                        owner,
                        type.edgeKey(
                                x,
                                y,
                                z,
                                rot)
                );

        structure.maxHp =
                type.maxHp(tier);

        structure.refundBase =
                type.cost;

        structure.hp =
                hp > 0

                        ? Math.min(
                        hp,
                        structure.maxHp)

                        : structure.maxHp;

        for (BlockSpec block : specs) {

            structure.blocks.put(
                    key(
                            block.x,
                            block.y,
                            block.z),
                    block
            );
        }

        List<Structure> structures =
                byWorld.get(worldName);

        if (structures == null) {

            structures =
                    new ArrayList<Structure>();

            byWorld.put(
                    worldName,
                    structures
            );
        }

        structures.add(structure);

        Map<Long, List<Structure>> index =
                blockMap.get(worldName);

        if (index == null) {

            index =
                    new HashMap<Long, List<Structure>>();

            blockMap.put(
                    worldName,
                    index
            );
        }

        for (Map.Entry<Long, BlockSpec> entry :
                structure.blocks.entrySet()) {

            List<Structure> owners =
                    index.get(entry.getKey());

            if (owners == null) {

                owners =
                        new ArrayList<Structure>(2);

                index.put(
                        entry.getKey(),
                        owners
                );
            }

            owners.add(structure);

            if (place
                    && owners.size() == 1) {

                BlockSpec placedSpec = entry.getValue();

                if (type == PieceType.DOORWAY
                        && placedSpec.mat == Material.AIR) {
                    // Logiczny slot drzwi ma byc pusty przy pierwszym stawianiu
                    // Doorwaya. Pozniej refresh/upgrade nie moze juz kasowac
                    // recznie postawionych crafted drzwi.
                    world.getBlockAt(
                            placedSpec.x,
                            placedSpec.y,
                            placedSpec.z
                    ).setType(Material.AIR, false);
                } else {
                    render(
                            world,
                            placedSpec
                    );
                }
            }
        }

        if (structure.edgeKey != null) {

            Map<String, Structure> edgeMap =
                    edges.get(worldName);

            if (edgeMap == null) {

                edgeMap =
                        new HashMap<String, Structure>();

                edges.put(
                        worldName,
                        edgeMap
                );
            }

            edgeMap.put(
                    structure.edgeKey,
                    structure
            );
        }

        if (place) {

            refresh(
                    worldName,
                    x,
                    z
            );
        }

        return structure;
    }

    // =========================================================
    // REMOVE
    // =========================================================

    public void remove(Structure structure) {

        World world =
                Bukkit.getWorld(
                        structure.world
                );

        /*
         * Bloki, ktore naleza tylko do niszczonej konstrukcji, zamieniamy
         * na chwilowe BlockDisplay. Faktyczny blok znika od razu z kolizji,
         * a display "osuwa sie" przez kilka tickow.
         */
        List<BlockDisplay> collapseDisplays =
                new ArrayList<BlockDisplay>();

        List<Structure> structures =
                byWorld.get(
                        structure.world
                );

        if (structures != null) {
            structures.remove(structure);
        }

        Map<Long, List<Structure>> index =
                blockMap.get(
                        structure.world
                );

        if (index != null) {

            for (Map.Entry<Long, BlockSpec> entry :
                    structure.blocks.entrySet()) {

                List<Structure> owners =
                        index.get(
                                entry.getKey()
                        );

                if (owners == null) {
                    continue;
                }

                owners.remove(structure);

                BlockSpec block =
                        entry.getValue();

                if (owners.isEmpty()) {

                    index.remove(
                            entry.getKey()
                    );

                    if (world != null) {

                        Block physical =
                                world.getBlockAt(
                                        block.x,
                                        block.y,
                                        block.z
                                );

                        if (!physical.getType().isAir()) {
                            org.bukkit.block.data.BlockData visualData =
                                    physical.getBlockData().clone();

                            BlockDisplay display = world.spawn(
                                    physical.getLocation(),
                                    BlockDisplay.class,
                                    entity -> {
                                        entity.setBlock(visualData);
                                        entity.setPersistent(false);
                                        entity.setInvulnerable(true);
                                        entity.setTeleportDuration(14);
                                        entity.setInterpolationDuration(14);
                                        entity.setBrightness(
                                                new Display.Brightness(15, 15)
                                        );
                                        entity.setShadowRadius(0.15F);
                                        entity.setShadowStrength(0.35F);
                                    }
                            );

                            collapseDisplays.add(display);
                        }

                        physical.setType(Material.AIR, false);
                    }

                } else if (world != null) {

                    BlockSpec remaining =
                            owners.get(0)
                                    .blocks
                                    .get(
                                            entry.getKey()
                                    );

                    if (remaining != null) {

                        render(
                                world,
                                remaining
                        );
                    }
                }
            }
        }

        if (structure.edgeKey != null) {

            Map<String, Structure> edgeMap =
                    edges.get(
                            structure.world
                    );

            if (edgeMap != null
                    && edgeMap.get(
                    structure.edgeKey)
                    == structure) {

                edgeMap.remove(
                        structure.edgeKey
                );
            }
        }

        animateCollapse(
                structure,
                collapseDisplays
        );

        if (structure.type.isRoofSupport()
                || structure.type == PieceType.ROOF
                || structure.type == PieceType.TRI_ROOF) {
            scheduleUnsupportedRoofCollapse(
                    structure.world,
                    structure.x,
                    structure.z
            );
        }

        refresh(
                structure.world,
                structure.x,
                structure.z
        );
    }

    private void animateCollapse(
            Structure structure,
            List<BlockDisplay> displays) {

        if (structure == null
                || displays == null
                || displays.isEmpty()) {
            return;
        }

        final double centerX =
                structure.x + PieceType.SIZE / 2.0D;

        final double centerZ =
                structure.z + PieceType.SIZE / 2.0D;

        /*
         * Start ruchu tick pozniej, zeby klient najpierw zobaczyl display
         * dokladnie w miejscu starego bloku. Potem cala konstrukcja osuwa sie
         * w dol i lekko "rozchodzi" od srodka.
         */
        Bukkit.getScheduler().runTask(
                plugin,
                () -> {
                    int index = 0;

                    for (BlockDisplay display : displays) {
                        if (display == null || !display.isValid()) {
                            index++;
                            continue;
                        }

                        Location from =
                                display.getLocation();

                        double dx =
                                from.getX() + 0.5D - centerX;

                        double dz =
                                from.getZ() + 0.5D - centerZ;

                        double length =
                                Math.max(
                                        1.0D,
                                        Math.hypot(dx, dz)
                                );

                        double outward =
                                0.18D
                                        + (Math.abs(
                                                (from.getBlockX() * 31
                                                        + from.getBlockY() * 17
                                                        + from.getBlockZ() * 13
                                                        + index)
                                        ) % 7) * 0.025D;

                        double fall =
                                2.0D
                                        + (Math.abs(
                                                (from.getBlockX() * 11
                                                        + from.getBlockY() * 7
                                                        + from.getBlockZ() * 5
                                                        + index)
                                        ) % 9) * 0.16D;

                        Location target =
                                from.clone().add(
                                        (dx / length) * outward,
                                        -fall,
                                        (dz / length) * outward
                                );

                        display.teleport(target);
                        index++;
                    }
                }
        );

        Bukkit.getScheduler().runTaskLater(
                plugin,
                () -> {
                    for (BlockDisplay display : displays) {
                        if (display != null && display.isValid()) {
                            display.remove();
                        }
                    }
                },
                22L
        );
    }

    /**
     * Rustowy stability-lite: po zniszczeniu sciany/podpory sprawdzamy pobliskie
     * sufity. Jesli po usunieciu krawedzi nie maja juz ANI JEDNEJ prawdziwej
     * sciany/podpory pod swoim obwodem, same sie zawalaja.
     */
    private void scheduleUnsupportedRoofCollapse(
            String worldName,
            int x,
            int z) {

        Bukkit.getScheduler().runTaskLater(
                plugin,
                () -> {
                    List<Structure> candidates =
                            new ArrayList<Structure>(
                                    near(
                                            worldName,
                                            x + PieceType.SIZE / 2.0D,
                                            z + PieceType.SIZE / 2.0D,
                                            PieceType.SIZE * 3.0D
                                    )
                            );

                    for (Structure roof : candidates) {
                        if (roof.type != PieceType.ROOF
                                && roof.type != PieceType.TRI_ROOF) {
                            continue;
                        }

                        int supportY =
                                roof.y - PieceType.ROOF_OFFSET;

                        if (hasRoofSupport(
                                roof.world,
                                roof.x,
                                supportY,
                                roof.z)) {
                            continue;
                        }

                        if (!unsupportedCollapsePending.add(roof.id)) {
                            continue;
                        }

                        Bukkit.getScheduler().runTaskLater(
                                plugin,
                                () -> {
                                    try {
                                        Structure current = getById(roof.id);
                                        if (current != roof) return;

                                        int currentSupportY =
                                                roof.y - PieceType.ROOF_OFFSET;

                                        if (!hasRoofSupport(
                                                roof.world,
                                                roof.x,
                                                currentSupportY,
                                                roof.z)) {
                                            remove(roof);
                                        }
                                    } finally {
                                        unsupportedCollapsePending.remove(roof.id);
                                    }
                                },
                                2L
                        );
                    }
                },
                1L
        );
    }

    // =========================================================
    // REFRESH
    // =========================================================

    public void refresh(
            String worldName,
            int x,
            int z) {

        World world =
                Bukkit.getWorld(
                        worldName
                );

        if (world == null) {
            return;
        }

        for (Structure structure :
                near(
                        worldName,
                        x + 2.5,
                        z + 2.5,
                        12)) {

            for (BlockSpec block :
                    structure.blocks.values()) {

                render(
                        world,
                        block
                );
            }
        }
    }

    // =========================================================
    // DAMAGE
    // =========================================================

    public boolean damage(
            Structure structure,
            int damage) {

        if (structure == null
                || damage <= 0) {

            return false;
        }

        World world =
                Bukkit.getWorld(
                        structure.world
                );

        structure.hp -= damage;

        // Kazde faktyczne trafienie konstrukcji odnawia 60-sekundowy raid
        // Szafy obejmujacej ten teren. Dziala rowniez dla C4/explozji, bo
        // wszystkie drogi damage przechodza przez te metode.
        if (world != null && plugin.cupboards() != null) {
            double half = PieceType.SIZE / 2.0D;
            plugin.cupboards().triggerRaid(
                    new Location(world, structure.x + half, structure.y + 1.0D, structure.z + half)
            );
        }

        /*
         * Delikatne "dobijanie sie zombie do drzwi" przy kazdym trafieniu.
         * Celowo niska glosnosc, aby kilka pobliskich konstrukcji nie robilo halasu.
         */
        if (world != null
                && plugin.getConfig().getBoolean("sounds.structure-hit.enabled", true)) {

            double half = PieceType.SIZE / 2.0D;
            float volume = (float) Math.max(0.0D, Math.min(2.0D,
                    plugin.getConfig().getDouble("sounds.structure-hit.volume", 0.35D)));
            float pitch = (float) Math.max(0.5D, Math.min(2.0D,
                    plugin.getConfig().getDouble("sounds.structure-hit.pitch", 1.15D)));

            world.playSound(
                    new Location(world, structure.x + half, structure.y + 1.0D, structure.z + half),
                    Sound.ENTITY_ZOMBIE_ATTACK_WOODEN_DOOR,
                    org.bukkit.SoundCategory.BLOCKS,
                    volume,
                    pitch
            );
        }

        if (structure.hp > 0) {
            return false;
        }

        remove(structure);

        if (world != null) {

            double half =
                    PieceType.SIZE / 2.0D;

            world.playSound(
                    new Location(
                            world,
                            structure.x + half,
                            structure.y,
                            structure.z + half),

                    Sound.ENTITY_GENERIC_EXPLODE,
                    1f,
                    1f
            );
        }

        return true;
    }

    /**
     * Damage od decay. Celowo NIE odpala raidu, hit soundu ani efektu ataku.
     * Zwraca true, gdy konstrukcja zostala zniszczona.
     */
    public boolean decay(Structure structure, int damage) {
        if (structure == null || damage <= 0) return false;

        structure.hp -= damage;
        if (structure.hp > 0) return false;

        remove(structure);
        return true;
    }

    public Structure getById(int id) {

        for (List<Structure> structures :
                byWorld.values()) {

            for (Structure structure :
                    structures) {

                if (structure.id == id) {
                    return structure;
                }
            }
        }

        return null;
    }

    // =========================================================
    // CZY MOZNA POSTAWIC DOL FUNDAMENTU
    // =========================================================

    /**
     * Ta metoda jest najwazniejszym fixem.
     *
     * Element pod fundamentem mozna dodac tylko gdy:
     *
     * - jest tam AIR / roslina / snieg itd.
     * - ALBO ten blok juz nalezal do tej konstrukcji.
     *
     * Nie wolno zastepiac:
     * grass
     * dirt
     * stone
     * skal
     * itd.
     */
    private boolean canPlaceFoundationSkirt(
            World world,
            Structure structure,
            BlockSpec spec,
            Map<Long, BlockSpec> oldBlocks) {

        /*
         * Bloki na poziomie fundamentu i wyzej
         * nie sa czescia tego fixa.
         */
        if (spec.y >= structure.y) {
            return true;
        }

        long position =
                key(
                        spec.x,
                        spec.y,
                        spec.z
                );

        /*
         * Jezeli blok juz nalezal do tego fundamentu,
         * mozna go spokojnie zmienic.
         *
         * Przyklad:
         * stary LOG -> nowy LOG.
         */
        if (oldBlocks.containsKey(position)) {
            return true;
        }

        Block worldBlock =
                world.getBlockAt(
                        spec.x,
                        spec.y,
                        spec.z
                );

        Material material =
                worldBlock.getType();

        /*
         * Powietrze.
         */
        if (material == Material.AIR) {
            return true;
        }

        /*
         * Roslinnosc / drobne rzeczy, ktore nie sa
         * wlasciwym terenem.
         */
        if (pl.rustbuild.build.Placer.isReplaceableDecoration(material)) {

            return true;
        }

        /*
         * Wszystko inne traktujemy jako teren
         * i NIE NADPISUJEMY.
         */
        return false;
    }

    /**
     * Upgrade schodow fundamentowych bez zmiany ich geometrii.
     * Dynamiczna dlugosc zostala ustalona przy placement i od tej chwili
     * jest stala dla calego zycia konstrukcji.
     */
    private List<BlockSpec> upgradeFoundationStairsBlocks(
            Map<Long, BlockSpec> oldBlocks,
            Tier target,
            int rot) {

        List<BlockSpec> out = new ArrayList<BlockSpec>();

        Material stairMaterial;
        switch (target) {
            case COBBLESTONE:
                stairMaterial = Material.COBBLESTONE_STAIRS;
                break;
            case STONE:
                stairMaterial = Material.STONE_BRICK_STAIRS;
                break;
            case BRICK:
                stairMaterial = Material.BRICK_STAIRS;
                break;
            case METAL:
                stairMaterial = Material.QUARTZ_STAIRS;
                break;
            case OBSIDIAN:
                stairMaterial = Material.OBSIDIAN;
                break;
            default:
                stairMaterial = Material.OAK_STAIRS;
                break;
        }

        byte stairData;
        switch (rot & 3) {
            case 0: stairData = 2; break;
            case 1: stairData = 1; break;
            case 2: stairData = 3; break;
            default: stairData = 0; break;
        }

        for (BlockSpec old : oldBlocks.values()) {
            boolean isStair = old.mat == Material.OAK_STAIRS
                    || old.mat == Material.COBBLESTONE_STAIRS
                    || old.mat == Material.STONE_BRICK_STAIRS
                    || old.mat == Material.BRICK_STAIRS
                    || old.mat == Material.QUARTZ_STAIRS;

            if (isStair) {
                out.add(new BlockSpec(
                        old.x, old.y, old.z,
                        stairMaterial, stairData
                ));
            } else {
                // Boczna rama schodow zmienia sie razem z tierem.
                out.add(new BlockSpec(
                        old.x, old.y, old.z,
                        target.frame, target.frameData
                ));
            }
        }

        return out;
    }

    // =========================================================
    // UPGRADE
    // =========================================================

    public boolean upgrade(
            Structure structure,
            Tier target) {

        if (structure == null
                || target == null
                || target.ordinal()
                <= structure.tier.ordinal()) {

            return false;
        }

        World world =
                Bukkit.getWorld(
                        structure.world
                );

        if (world == null) {
            return false;
        }

        double healthRatio =
                structure.maxHp <= 0

                        ? 1.0D

                        : (double) structure.hp
                        / (double) structure.maxHp;

        /*
         * Stara geometria.
         */
        Map<Long, BlockSpec> oldBlocks =
                new HashMap<Long, BlockSpec>(
                        structure.blocks
                );

        /*
         * Generujemy nowa geometrie.
         */
        List<BlockSpec> generated;

        /*
         * FOUNDATION_STAIRS sa dopasowywane do terenu tylko podczas
         * PIERWSZEGO stawiania. Upgrade nie moze ponownie generowac
         * geometrii, bo wtedy schody zmieniaja dlugosc i wchodza w ziemie.
         * Zachowujemy dokladnie te same wspolrzedne 1:1 i zmieniamy tylko
         * material/data na odpowiedni dla nowego tieru.
         */
        if (structure.type == PieceType.FOUNDATION_STAIRS) {
            generated = upgradeFoundationStairsBlocks(
                    oldBlocks,
                    target,
                    structure.rot
            );
        } else {
            generated = structure.type.blocks(
                    target,
                    structure.x,
                    structure.y,
                    structure.z,
                    structure.rot
            );
        }

        /*
         * =====================================================
         * FIX WBIJANIA COBBLE_WALL W ZIEMIE
         * =====================================================
         *
         * PieceType generuje potencjalne bloki pod
         * fundamentem.
         *
         * Tutaj dopiero patrzymy na PRAWDZIWY teren.
         */
        List<BlockSpec> replacement =
                new ArrayList<BlockSpec>();

        for (BlockSpec spec : generated) {

            /*
             * Specjalne filtrowanie tylko dla
             * normalnego FOUNDATION.
             */
            if (structure.type == PieceType.FOUNDATION
                    && spec.y < structure.y) {

                if (!canPlaceFoundationSkirt(
                        world,
                        structure,
                        spec,
                        oldBlocks)) {

                    /*
                     * Tutaj jest ziemia.
                     *
                     * NIE stawiamy COBBLE_WALL.
                     * NIE usuwamy ziemi.
                     */
                    continue;
                }
            }

            replacement.add(spec);
        }

        Map<Long, List<Structure>> index =
                blockMap.get(
                        structure.world
                );

        if (index == null) {

            index =
                    new HashMap<Long, List<Structure>>();

            blockMap.put(
                    structure.world,
                    index
            );
        }

        /*
         * Usuwamy stara strukture z indeksu.
         */
        for (Long position :
                oldBlocks.keySet()) {

            List<Structure> owners =
                    index.get(position);

            if (owners == null) {
                continue;
            }

            owners.remove(structure);

            if (owners.isEmpty()) {
                index.remove(position);
            }
        }

        /*
         * Tier + nowe HP.
         */
        structure.tier =
                target;

        structure.maxHp =
                structure.type.maxHp(
                        target
                );

        structure.hp =
                Math.max(
                        1,

                        Math.min(
                                structure.maxHp,

                                (int) Math.ceil(
                                        structure.maxHp
                                                * healthRatio)
                        )
                );

        structure.blocks.clear();

        /*
         * Rejestrujemy nowa geometrie.
         */
        for (BlockSpec block :
                replacement) {

            long position =
                    key(
                            block.x,
                            block.y,
                            block.z
                    );

            List<Structure> owners =
                    index.get(position);

            if (owners == null) {

                owners =
                        new ArrayList<Structure>();

                index.put(
                        position,
                        owners
                );
            }

            owners.add(structure);

            structure.blocks.put(
                    position,
                    block
            );
        }

        /*
         * =====================================================
         * SPRZATANIE STAREJ GEOMETRII
         * =====================================================
         */

        for (Map.Entry<Long, BlockSpec> entry :
                oldBlocks.entrySet()) {

            /*
             * Nadal istnieje w nowej konstrukcji.
             */
            if (structure.blocks.containsKey(
                    entry.getKey())) {

                continue;
            }

            List<Structure> owners =
                    index.get(
                            entry.getKey()
                    );

            BlockSpec old =
                    entry.getValue();

            /*
             * UWAGA:
             *
             * Nie usuwamy naturalnego terenu.
             *
             * Usuwamy tylko blok, ktory rzeczywiscie
             * nalezal wczesniej do konstrukcji.
             */
            if (owners == null
                    || owners.isEmpty()) {

                Block physical =
                        world.getBlockAt(
                                old.x,
                                old.y,
                                old.z
                        );

                /*
                 * Jezeli fizycznie nadal wyglada jak
                 * stary blok konstrukcji, mozemy go usunac.
                 */
                if (physical.getType()
                        == old.mat) {

                    physical.setType(Material.AIR, false);
                }

            } else {

                BlockSpec remaining =
                        owners.get(0)
                                .blocks
                                .get(
                                        entry.getKey()
                                );

                if (remaining != null) {

                    render(
                            world,
                            remaining
                    );
                }
            }
        }

        /*
         * Renderujemy nowa wersje.
         */
        for (BlockSpec block :
                structure.blocks.values()) {

            render(
                    world,
                    block
            );
        }

        refresh(
                structure.world,
                structure.x,
                structure.z
        );

        return true;
    }

    // =========================================================
    // RENDER
    // =========================================================

    private void render(
            World world,
            BlockSpec block) {

        BlockSpec visible =
                block;

        /*
         * LOG ma priorytet wizualny.
         */
        for (Structure structure :
                occupants(
                        world.getName(),
                        block.x,
                        block.y,
                        block.z)) {

            BlockSpec candidate =
                    structure.blocks.get(
                            key(
                                    block.x,
                                    block.y,
                                    block.z)
                    );

            if (candidate != null
                    && (candidate.mat == Material.OAK_LOG
                    || candidate.mat == Material.ACACIA_LOG)) {

                visible =
                        candidate;

                break;
            }
        }

        // AIR w Doorwayu jest tylko logicznym slotem na osobno craftowane drzwi.
        // Nie renderujemy go podczas refresh/upgrade, bo skasowalby drzwi,
        // ktore gracz legalnie postawil w tym slocie.
        if (visible.mat == Material.AIR) {
            return;
        }

        pl.rustbuild.util.BlockDataUtil.set(
                world.getBlockAt(block.x, block.y, block.z),
                visible.mat,
                visible.data,
                false
        );
    }

    // =========================================================
    // SAVE
    // =========================================================

    private File file() {

        return new File(
                plugin.getDataFolder(),
                "structures.yml"
        );
    }

    public void save() {

        YamlConfiguration yaml =
                new YamlConfiguration();

        for (List<Structure> structures :
                byWorld.values()) {

            for (Structure structure :
                    structures) {

                String path =
                        "s."
                                + structure.id
                                + ".";

                yaml.set(
                        path + "world",
                        structure.world
                );

                yaml.set(
                        path + "type",
                        structure.type.name()
                );

                yaml.set(
                        path + "tier",
                        structure.tier.name()
                );

                yaml.set(
                        path + "x",
                        structure.x
                );

                yaml.set(
                        path + "y",
                        structure.y
                );

                yaml.set(
                        path + "z",
                        structure.z
                );

                yaml.set(
                        path + "rot",
                        structure.rot
                );

                yaml.set(
                        path + "hp",
                        structure.hp
                );

                yaml.set(
                        path + "refund-base",
                        structure.refundBase
                );

                List<String> blocks =
                        new ArrayList<String>();

                for (BlockSpec block :
                        structure.blocks.values()) {

                    blocks.add(
                            block.x
                                    + ","
                                    + block.y
                                    + ","
                                    + block.z
                                    + ","
                                    + block.mat.name()
                                    + ","
                                    + block.data
                    );
                }

                yaml.set(
                        path + "blocks",
                        blocks
                );

                yaml.set(
                        path + "owner",

                        structure.owner == null
                                ? null
                                : structure.owner.toString()
                );
            }
        }

        try {

            plugin.getDataFolder()
                    .mkdirs();

            yaml.save(
                    file()
            );

        } catch (IOException ex) {

            plugin.getLogger()
                    .warning(
                            "Nie udalo sie zapisac structures.yml: "
                                    + ex.getMessage()
                    );
        }
    }

    // =========================================================
    // LOAD
    // =========================================================

    public void load() {

        File file =
                file();

        if (!file.exists()) {
            return;
        }

        YamlConfiguration yaml =
                YamlConfiguration
                        .loadConfiguration(
                                file
                        );

        ConfigurationSection section =
                yaml.getConfigurationSection(
                        "s"
                );

        if (section == null) {
            return;
        }

        for (String id :
                section.getKeys(false)) {

            ConfigurationSection data =
                    section.getConfigurationSection(
                            id
                    );

            if (data == null) {
                continue;
            }

            World world =
                    Bukkit.getWorld(
                            data.getString(
                                    "world",
                                    "")
                    );

            if (world == null) {
                continue;
            }

            try {

                PieceType type =
                        PieceType.valueOf(
                                data.getString(
                                        "type")
                        );

                Tier tier =
                        Tier.valueOf(
                                data.getString(
                                        "tier")
                        );

                String ownerString =
                        data.getString(
                                "owner"
                        );

                List<BlockSpec> saved =
                        new ArrayList<BlockSpec>();

                for (String row :
                        data.getStringList(
                                "blocks")) {

                    String[] split =
                            row.split(",");

                    if (split.length != 5) {

                        throw new IllegalArgumentException(
                                "blocks"
                        );
                    }

                    int blockX = Integer.parseInt(split[0]);
                    int blockY = Integer.parseInt(split[1]);
                    int blockZ = Integer.parseInt(split[2]);
                    byte blockData = Byte.parseByte(split[4]);
                    Material savedMaterial =
                            pl.rustbuild.util.MaterialCompat.fromSavedName(
                                    split[3],
                                    blockData
                            );

                    /*
                     * Migracja starego Doorwaya: dawniej IRON_DOOR byl czescia
                     * samej konstrukcji. Od teraz to osobny crafted item, wiec
                     * stare automatyczne drzwi zmieniamy na logiczny AIR slot
                     * i usuwamy fizyczny blok ze swiata tylko podczas migracji.
                     */
                    if (type == PieceType.DOORWAY
                            && savedMaterial == Material.IRON_DOOR) {
                        savedMaterial = Material.AIR;
                        blockData = 0;
                        world.getBlockAt(blockX, blockY, blockZ)
                                .setType(Material.AIR, false);
                    }

                    /*
                     * Migracja starego TRIPLE_WINDOW: w starszym zapisie
                     * gorny rzad byl materialem tieru zamiast OAK_LOG.
                     * Przy pierwszym starcie po aktualizacji poprawiamy zarowno
                     * zapis struktury, jak i juz istniejacy blok w swiecie.
                     */
                    if (type == PieceType.TRIPLE_WINDOW
                            && blockY == data.getInt("y") + PieceType.HEIGHT - 1) {
                        savedMaterial = tier.frame;
                        blockData = tier.frameData;
                        pl.rustbuild.util.BlockDataUtil.set(
                                world.getBlockAt(blockX, blockY, blockZ),
                                savedMaterial,
                                blockData,
                                false
                        );
                    }

                    saved.add(
                            new BlockSpec(
                                    blockX,
                                    blockY,
                                    blockZ,
                                    savedMaterial,
                                    blockData
                            )
                    );
                }

                if (saved.isEmpty()) {

                    saved =
                            type.blocks(
                                    tier,
                                    data.getInt("x"),
                                    data.getInt("y"),
                                    data.getInt("z"),
                                    data.getInt("rot")
                            );
                }

                Structure loaded =
                        add(
                                world,
                                type,
                                tier,

                                data.getInt("x"),
                                data.getInt("y"),
                                data.getInt("z"),
                                data.getInt("rot"),

                                ownerString == null
                                        ? null
                                        : UUID.fromString(
                                        ownerString),

                                data.getInt("hp"),

                                false,

                                saved
                        );

                loaded.refundBase =
                        data.getInt(
                                "refund-base",
                                type.cost
                        );

            } catch (IllegalArgumentException ex) {

                plugin.getLogger()
                        .warning(
                                "Pominieto uszkodzony wpis konstrukcji "
                                        + id
                        );
            }
        }
    }
}
