package pl.rustbuild.build;

import pl.rustbuild.*;
import pl.rustbuild.listener.*;
import pl.rustbuild.manager.*;
import pl.rustbuild.model.*;
import pl.rustbuild.build.*;
import pl.rustbuild.util.*;
import pl.rustbuild.command.*;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.util.Vector;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

public final class Placer {

    public static final double RANGE = 8.0;

    private static final double SNAP_DIST = 5.5;

    /*
     * Zwiekszone z 3.4.
     * Schody fundamentowe latwiej lapia krawedz fundamentu.
     */
    private static final double SOCKET_TOL = 4.5;

    private static final Set<Material> TERRAIN =
            EnumSet.of(
                    Material.GRASS_BLOCK,
                    Material.DIRT,
                    Material.COARSE_DIRT,
                    Material.PODZOL,
                    Material.ROOTED_DIRT,
                    Material.SAND,
                    Material.RED_SAND,
                    Material.GRAVEL,
                    Material.STONE,
                    Material.GRANITE,
                    Material.DIORITE,
                    Material.ANDESITE,
                    Material.DEEPSLATE,
                    Material.TUFF,
                    Material.CALCITE,
                    Material.SANDSTONE,
                    Material.CLAY,
                    Material.SNOW_BLOCK,
                    Material.MYCELIUM,
                    Material.TERRACOTTA,
                    Material.FARMLAND
            );

    private final RustBuildPlugin plugin;
    private final BuildManager bm;

    /**
     * Powietrze i drobna roslinnosc, ktora vanilla pozwala zastapic blokiem.
     * Tag 1.21 obejmuje m.in. SHORT_GRASS, TALL_GRASS, FERN, kwiaty i snieg.
     * Plynow celowo nie traktujemy jako wolnego miejsca.
     */
    public static boolean isReplaceableDecoration(Material material) {
        return material.isAir()
                || (!isLiquidMaterial(material) && org.bukkit.Tag.REPLACEABLE.isTagged(material));
    }

    private static boolean isLiquidMaterial(Material material) {
        return material == Material.WATER
                || material == Material.LAVA
                || material == Material.BUBBLE_COLUMN;
    }

    public Placer(
            RustBuildPlugin plugin,
            BuildManager bm) {

        this.plugin = plugin;
        this.bm = bm;
    }

    // =========================================================
    // RAYCAST
    // =========================================================

    public static final class Hit {

        public final Block block;

        public final double dist;
        public final double x;
        public final double y;
        public final double z;

        Hit(
                Block block,
                double dist,
                double x,
                double y,
                double z) {

            this.block = block;
            this.dist = dist;
            this.x = x;
            this.y = y;
            this.z = z;
        }
    }

    public static Hit raycast(
            Location eye,
            Vector dir,
            double max) {

        World w = eye.getWorld();

        for (double t = 0.3;
             t <= max;
             t += 0.1) {

            double x =
                    eye.getX()
                            + dir.getX() * t;

            double y =
                    eye.getY()
                            + dir.getY() * t;

            double z =
                    eye.getZ()
                            + dir.getZ() * t;

            Block b =
                    w.getBlockAt(
                            (int) Math.floor(x),
                            (int) Math.floor(y),
                            (int) Math.floor(z)
                    );

            if (b.getType().isSolid()) {

                return new Hit(
                        b,
                        t,
                        x,
                        y,
                        z
                );
            }
        }

        return null;
    }

    // =========================================================
    // RESOLVE
    // =========================================================

    public Placement resolve(
            Player p,
            PlayerState st) {

        st.rot =
                ((int) Math.floor(
                        (p.getLocation().getYaw() + 45.0)
                                / 90.0)
                        & 3);

        Location eye =
                p.getEyeLocation();

        Vector dir =
                eye.getDirection();

        Hit hit =
                raycast(
                        eye,
                        dir,
                        RANGE
                );

        double hitDist =
                hit == null
                        ? RANGE
                        : hit.dist;

        Placement pl =
                st.piece.isGround()

                        ? resolveGround(
                        p,
                        st,
                        hit)

                        : resolveSocket(
                        p,
                        st,
                        eye,
                        dir,
                        hit,
                        hitDist);

        if (pl == null) {
            return null;
        }

        if (pl.type.isGround()) {
            fitFoundation(
                    p.getWorld(),
                    pl
            );
        }

        validate(
                p,
                pl
        );

        /*
         * Rust-style auto raise fundamentu:
         * jezeli footprint fundamentu wpada w teren / inny fizyczny blok,
         * probujemy automatycznie podniesc calosc o kilka blokow zamiast
         * zostawiac czerwony preview. Podpory sa za kazdym razem liczone
         * od nowa przez fitFoundation(), wiec fundament nadal dochodzi do ziemi.
         *
         * Nie podnosimy przy bledach Szafy, skalki, braku surowcow itd.
         */
        if (pl.type == PieceType.FOUNDATION
                && !pl.valid
                && pl.reason != null
                && (pl.reason.startsWith("Miejsce jest zajete")
                    || pl.reason.startsWith("Koliduje z inna konstrukcja"))
                && !hasHardWorldObstacle(p.getWorld(), pl)) {

            Placement original = pl;

            /*
             * Fundamenty na tym samym poziomie celowo uzywaja STEP=4, aby
             * dzielic jedna ramke. Przy ROZNEJ wysokosci nie wolno tego robic:
             * wspolna kolumna LOG powodowala dokladnie sytuacje ze screena -
             * obramowanie wyzszego fundamentu wchodzilo w obramowanie nizszego.
             * Dla auto-raise odsuwamy footprint o 1 blok na zewnatrz (5 zamiast 4).
             */
            int[] raisedXZ = separateRaisedFoundationFootprint(original);

            for (int raise = 1; raise <= 6; raise++) {
                Placement raised = new Placement(
                        original.type,
                        original.tier,
                        original.world,
                        raisedXZ[0],
                        original.y + raise,
                        raisedXZ[1],
                        original.rot
                );

                /*
                 * Na innym poziomie dwa fundamenty nie moga wspoldzielic nawet
                 * jednej kolumny obramowania 5x5. Przy STEP=4 wygladalo to jak
                 * wchodzace w siebie OAK_LOG-i. Odsuwamy podnoszony footprint
                 * tak, aby miedzy poczatkami bylo pelne SIZE=5 blokow.
                 */
                int[] separated = separateFromDifferentHeightFoundations(raised);
                if (separated[0] != raised.x || separated[1] != raised.z) {
                    raised = new Placement(
                            original.type,
                            original.tier,
                            original.world,
                            separated[0],
                            original.y + raise,
                            separated[1],
                            original.rot
                    );
                }

                fitFoundation(p.getWorld(), raised);

                /*
                 * Nie akceptujemy auto-raise na DOKLADNIE ten sam poziom co
                 * sasiedni fundament. Taki kandydat przechodzil przez canShare()
                 * i obramowania LOG laczyly sie w jedna plaska kratke (SS1).
                 * Przy wymuszonym podnoszeniu chcemy taras/schod jak w Rust:
                 * nowy fundament ma znalezc nastepny poziom, a jego bok ma byc
                 * widoczny pionowo (SS2).
                 */
                if (touchesFoundationAtSameLevel(raised)
                        || overlapsFoundationFootprint(raised)
                        || overlapsExistingFoundationBlocks(raised)) {
                    continue;
                }

                // Walidujemy takze podniesiony wariant. Jezeli fitFoundation
                // oznaczyl tylko brak podpory, wyzszy poziom nadal moze byc
                // poprawny po oparciu o teren / istniejaca konstrukcje.
                if (!raised.valid && raised.reason != null
                        && raised.reason.startsWith("Brak podloza pod podpora")) {
                    raised.valid = true;
                    raised.reason = "";
                }
                validate(p, raised);

                if (raised.valid) {
                    return raised;
                }

                // Jezeli wyzszy poziom odpada z powodu ochrony / skalki /
                // surowcow, dalsze podnoszenie nic sensownego nie da.
                if (raised.reason != null
                        && !raised.reason.startsWith("Miejsce jest zajete")
                        && !raised.reason.startsWith("Koliduje z inna konstrukcja")
                        && !raised.reason.startsWith("Brak podloza pod podpora")) {
                    break;
                }
            }
        }

        return pl;
    }

    // =========================================================
    // FUNDAMENT
    // =========================================================

    private Placement resolveGround(
            Player p,
            PlayerState st,
            Hit hit) {

        if (hit == null) {

            Location projected =
                    p.getEyeLocation()
                            .add(
                                    p.getEyeLocation()
                                            .getDirection()
                                            .multiply(5)
                            );

            Block floor =
                    p.getWorld().getBlockAt(
                            projected.getBlockX(),
                            p.getLocation().getBlockY(),
                            projected.getBlockZ()
                    );

            for (int i = 0;
                 i < 12
                         && !floor.getType().isSolid();
                 i++) {

                floor =
                        floor.getRelative(
                                0,
                                -1,
                                0
                        );
            }

            if (!floor.getType().isSolid()) {
                return null;
            }

            hit =
                    new Hit(
                            floor,
                            5,
                            projected.getX(),
                            floor.getY(),
                            projected.getZ()
                    );
        }

        String wn =
                p.getWorld().getName();

        Block hb =
                hit.block;

        int rot =
                st.rot;

        // Fundament nie dostaje juz sztucznej wysokosci od kierunku patrzenia.
        // Wysokosc dopasowujemy nizej do faktycznej powierzchni terenu.
        if (st.piece == PieceType.FOUNDATION) {
            rot = 0;
        }

        double bestD =
                SNAP_DIST;

        boolean snapped =
                false;

        int bx = 0;
        int by = 0;
        int bz = 0;

        for (Structure s :
                bm.near(
                        wn,
                        hit.x,
                        hit.z,
                        10)) {

            if (!s.type.isGround()) {
                continue;
            }

            if (Math.abs(
                    s.y
                            - hb.getY())
                    > 10) {

                continue;
            }

            int[][] offs;

            if (st.piece == PieceType.TRI_FOUNDATION) {
                // Trojkat moze lapac nie tylko bok, ale tez naroznik sasiedniego
                // fundamentu. Przy drugim trojkacie dopuszczamy dodatkowo ten
                // sam anchor, zeby dalo sie dopelnic druga polowe pola 5x5.
                offs = s.type == PieceType.TRI_FOUNDATION
                        ? new int[][]{
                        {0, 0},
                        {4, 0}, {-4, 0}, {0, 4}, {0, -4},
                        {4, 4}, {4, -4}, {-4, 4}, {-4, -4}
                }
                        : new int[][]{
                        {4, 0}, {-4, 0}, {0, 4}, {0, -4},
                        {4, 4}, {4, -4}, {-4, 4}, {-4, -4}
                };
            } else {
                // Zwykly kwadratowy fundament trzyma klasyczna siatke RustMC.
                offs = new int[][]{
                        {4, 0}, {-4, 0}, {0, 4}, {0, -4}
                };
            }

            for (int[] o : offs) {

                int cx =
                        s.x + o[0];

                int cz =
                        s.z + o[1];

                double d =
                        Math.hypot(
                                hit.x
                                        - (cx + 2.5),

                                hit.z
                                        - (cz + 2.5)
                        );

                boolean occupied =
                        false;

                for (Structure existing :
                        bm.near(
                                wn,
                                cx + 2.5,
                                cz + 2.5,
                                3)) {

                    if (existing.type
                            == st.piece

                            && existing.x == cx
                            && existing.z == cz
                            && existing.y == s.y

                            && (!existing.type.isTriSlab()
                            || existing.rot == rot)) {

                        occupied = true;
                    }
                }

                if (!occupied
                        && d < bestD) {

                    bestD =
                            d;

                    snapped =
                            true;

                    bx =
                            cx;

                    by =
                            s.y;

                    bz =
                            cz;

                    if (st.piece
                            == PieceType.FOUNDATION

                            && s.type
                            == PieceType.FOUNDATION) {

                        rot =
                                s.rot;
                    }
                }
            }
        }

        if (!snapped) {

            if (bm.getAt(hb) != null) {
                return null;
            }

            bx =
                    hb.getX() - 2;

            by =
                    hb.getY()
                            + (st.piece
                            == PieceType.FOUNDATION

                            ? (rot & 3) + 2
                            : 2);

            bz =
                    hb.getZ() - 2;

            int highest =
                    isFoundationTerrain(hb.getType())
                            ? hb.getY()
                            : hb.getY() - 1;

            for (int dx = 0;
                 dx < PieceType.SIZE;
                 dx++) {

                for (int dz = 0;
                     dz < PieceType.SIZE;
                     dz++) {

                    for (int y =
                         Math.min(
                                 wHeight(p) - 1,
                                 by + 3);

                         y >= hb.getY() - 12
                                 && y > 0;

                         y--) {

                        Block terrain =
                                p.getWorld()
                                        .getBlockAt(
                                                bx + dx,
                                                y,
                                                bz + dz
                                        );

                        if (isFoundationTerrain(
                                terrain.getType())

                                && bm.occupants(
                                        wn,
                                        bx + dx,
                                        y,
                                        bz + dz)
                                .isEmpty()) {

                            highest =
                                    Math.max(
                                            highest,
                                            y
                                    );

                            break;
                        }
                    }
                }
            }

            if (st.piece == PieceType.FOUNDATION) {
                // Na plaskim terenie gorna warstwa fundamentu siedzi tylko 1 blok nad gruntem.
                // fitFoundation() dopisze podpory tylko tam, gdzie teren rzeczywiscie opada.
                by = highest + 1;
                rot = 0;
            } else {
                // Trojkatny fundament ma miec ten sam poziom bazowy co zwykly.
                // Wczesniejsze Math.max(by, ...) zostawialo go sztucznie o blok
                // wyzej przy wolnym stawianiu i powodowalo dziwne czerwone preview.
                by = highest + 1;
            }
        }

        return new Placement(
                st.piece,
                st.tier,
                wn,
                bx,
                by,
                bz,
                rot
        );
    }

    private void fitFoundationStairsToTerrain(World w, Placement pl) {

        if (pl == null || pl.type != PieceType.FOUNDATION_STAIRS) {
            return;
        }

        java.util.List<BlockSpec> template =
                pl.type.blocks(pl.tier, pl.x, pl.y, pl.z, pl.rot);

        if (template.size() < PieceType.SIZE) {
            return;
        }

        java.util.List<BlockSpec> fitted =
                new java.util.ArrayList<BlockSpec>();

        int dx = 0;
        int dz = 0;

        switch (pl.rot & 3) {
            case 0: dz = -1; break;
            case 1: dx = 1; break;
            case 2: dz = 1; break;
            default: dx = -1; break;
        }

        final int maxDepth = 12;

        /*
         * Kazdy kolejny rzad schodzi o 1Y. Nie konczymy schodow tylko dlatego,
         * ze stopien dotknal trawy/dirtu - ten ostatni rzad ma prawo zastapic
         * wierzchnia warstwe terenu. Konczymy dopiero PO dodaniu rzedu, ktory
         * faktycznie osiadl na gruncie. Dzieki temu schody mozna doczepic do
         * fundamentu ze screena, ale nie ryja kilku poziomow pod ziemia.
         */
        for (int depth = 1; depth <= maxDepth; depth++) {
            int shift = depth - 1;
            boolean reachedGround = false;
            boolean blockedByHardBlock = false;

            for (int i = 0; i < PieceType.SIZE; i++) {
                BlockSpec base = template.get(i);
                int bx = base.x + dx * shift;
                int by = base.y - shift;
                int bz = base.z + dz * shift;

                Material here = w.getBlockAt(bx, by, bz).getType();
                Material below = by > 0
                        ? w.getBlockAt(bx, by - 1, bz).getType()
                        : Material.BEDROCK;

                boolean occupiedByStructure =
                        !bm.occupants(pl.world, bx, by, bz).isEmpty();

                if (!occupiedByStructure && here.isSolid()
                        && !isStairTerrain(here)) {
                    blockedByHardBlock = true;
                    break;
                }

                // Rzad osiagnal ziemie, jesli stoi na solidnym gruncie albo
                // sam wchodzi tylko w wymienialna wierzchnia warstwe terenu.
                if (isStairTerrain(here)
                        || (below.isSolid() && !occupiedByStructure)) {
                    reachedGround = true;
                }
            }

            if (blockedByHardBlock) {
                break;
            }

            for (int i = 0; i < PieceType.SIZE; i++) {
                BlockSpec base = template.get(i);
                fitted.add(new BlockSpec(
                        base.x + dx * shift,
                        base.y - shift,
                        base.z + dz * shift,
                        base.mat,
                        base.data));
            }

            if (reachedGround) {
                break;
            }
        }

        if (fitted.isEmpty()) {
            for (int i = 0; i < PieceType.SIZE; i++) {
                fitted.add(template.get(i));
            }
        }

        pl.blocks.clear();
        pl.blocks.addAll(fitted);
    }

    private boolean isStairTerrain(Material m) {
        return isFoundationTerrain(m)
                || m == Material.TALL_GRASS
                || m == Material.LARGE_FERN
                || m == Material.SHORT_GRASS
                || m == Material.FERN
                || m == Material.SNOW;
    }

    /** Naturalny grunt, po ktorym system moze dopasowac fundament. */
    private static boolean isFoundationTerrain(Material material) {
        return TERRAIN.contains(material);
    }

    /**
     * Twarde bloki gracza (crafting table, chest, furnace itd.) nie sa terenem.
     * Fundament ma wtedy zostac czerwony i pokazac kolizje zamiast automatycznie
     * podnosic sie i stawiac konstrukcje NA takim bloku.
     */
    private boolean hasHardWorldObstacle(World world, Placement placement) {
        if (world == null || placement == null) return false;

        for (BlockSpec spec : placement.blocks) {
            if (!bm.occupants(placement.world, spec.x, spec.y, spec.z).isEmpty()) {
                continue;
            }

            Material material = world.getBlockAt(spec.x, spec.y, spec.z).getType();
            if (isReplaceableDecoration(material) || isFoundationTerrain(material)) {
                continue;
            }

            return true;
        }
        return false;
    }

    private int wHeight(Player p) {
        return p.getWorld()
                .getMaxHeight();
    }

    // =========================================================
    // SOCKETY
    // =========================================================

    private Placement resolveSocket(
            Player p,
            PlayerState st,
            Location eye,
            Vector dir,
            Hit hit,
            double hitDist) {

        PieceType t =
                st.piece;

        String wn =
                p.getWorld().getName();

        double bestD =
                SOCKET_TOL;

        Placement best =
                null;

        /*
         * Przy wielopoziomowej bazie ray potrafi trafic jednoczesnie socket
         * dolnego stropu i dachu nad glowa. Wczesniej wybieralismy po prostu
         * najblizszy geometrycznie kandydat, nawet gdy byl niepoprawny, przez
         * co poprawna sciana miedzy dwoma stropami byla "nie do postawienia".
         *
         * Od teraz poprawny kandydat ZAWSZE ma pierwszenstwo przed czerwonym.
         */
        boolean bestIsValid =
                false;

        Structure directlyHitStructure =
                hit == null ? null : bm.getAt(hit.block);

        for (Structure s :
                bm.near(
                        wn,
                        eye.getX(),
                        eye.getZ(),
                        RANGE + 4)) {

            // =================================================
            // SCHODY FUNDAMENTOWE
            // =================================================

            if (t == PieceType.FOUNDATION_STAIRS) {

                /*
                 * TYLKO normalny fundament.
                 */
                if (s.type != PieceType.FOUNDATION) {
                    continue;
                }

                for (int edge = 0;
                     edge < 4;
                     edge++) {

                    Placement candidate =
                            new Placement(
                                    t,
                                    st.tier,
                                    wn,
                                    s.x,
                                    s.y,
                                    s.z,
                                    edge
                            );

                    // Dopasuj dlugosc schodow do faktycznej wysokosci terenu.
                    // Gorny stopien zostaje przy fundamencie, a kolejne sa
                    // dodawane tylko do momentu, w ktorym nastepny stopien
                    // wszedlby w naturalny grunt. Dzieki temu na wysokim
                    // terenie schody sa krotsze, a nad obnizeniem wydluzaja sie.
                    fitFoundationStairsToTerrain(p.getWorld(), candidate);

                    if (candidate.edgeKey != null
                            && bm.edgeOwner(
                            wn,
                            candidate.edgeKey)
                            != null) {

                        continue;
                    }

                    double[] mid =
                            edgeMid(
                                    s.x,
                                    s.z,
                                    edge
                            );

                    /*
                     * Celowanie jest bardziej liberalne.
                     *
                     * Nie musisz patrzec idealnie w jeden punkt.
                     */
                    double d =
                            rayDist(
                                    eye,
                                    dir,
                                    mid[0],
                                    s.y,
                                    mid[1],
                                    hitDist + 4.0D
                            );

                    /*
                     * Jesli ray faktycznie trafil sciane/doorway przy tym
                     * fundamencie, to TA krawedz ma absolutny priorytet.
                     * Rozwiazuje przypadek wejscia ze screena, gdzie sasiedni
                     * socket byl minimalnie blizej geometrycznie i wygrywal.
                     */
                    if (directlyHitStructure != null
                            && directlyHitStructure.type.isWallLike()
                            && directlyHitStructure.y == s.y
                            && directlyHitStructure.edgeKey != null
                            && directlyHitStructure.edgeKey.equals(
                                    foundationEdgeKey(s.x, s.y, s.z, edge))) {
                        d = 0.01D;
                    }

                    if (d < SOCKET_TOL + 1.5D) {
                        validate(p, candidate);

                        if (candidate.valid) {
                            if (!bestIsValid || d < bestD) {
                                bestD = d;
                                best = candidate;
                                bestIsValid = true;
                            }
                        } else if (!bestIsValid && d < bestD) {
                            bestD = d;
                            best = candidate;
                        }
                    }
                }

                continue;
            }

            // =================================================
            // NORMALNE SOCKETY
            // =================================================

            java.util.List<Placement> candidates =
                    new java.util.ArrayList<Placement>();

            /*
             * Pionowy socket: pelna sciana sama daje punkt snapa na kolejna
             * sciane nad soba. To naprawia pietra, gdzie slab jest zasloniety.
             */
            if (t.isEdgePiece()
                    && s.type.isFullWall()) {

                candidates.add(
                        new Placement(
                                t,
                                st.tier,
                                wn,
                                s.x,
                                s.y + PieceType.ROOF_OFFSET,
                                s.z,
                                s.rot
                        )
                );
            }

            /*
             * Dach/strop mozna tez snapnac bezposrednio z pelnej sciany.
             */
            if (t == PieceType.ROOF
                    && s.type.isRoofSupport()) {

                // Sciana jest wspolna krawedzia DWU potencjalnych pol stropu.
                // Stary kod dodawal tylko pole po stronie anchora sciany, przez
                // co "prawa" strona sciany nigdy nie dostawala poprawnego socketa.
                candidates.add(
                        new Placement(
                                t,
                                st.tier,
                                wn,
                                s.x,
                                s.y + PieceType.ROOF_OFFSET,
                                s.z,
                                s.rot
                        )
                );

                int oppositeX = s.x;
                int oppositeZ = s.z;

                switch (s.rot & 3) {
                    case 0:
                        oppositeZ -= PieceType.STEP;
                        break;
                    case 1:
                        oppositeX += PieceType.STEP;
                        break;
                    case 2:
                        oppositeZ += PieceType.STEP;
                        break;
                    default:
                        oppositeX -= PieceType.STEP;
                        break;
                }

                candidates.add(
                        new Placement(
                                t,
                                st.tier,
                                wn,
                                oppositeX,
                                s.y + PieceType.ROOF_OFFSET,
                                oppositeZ,
                                s.rot
                        )
                );
            }

            if (t == PieceType.TRI_WALL
                    && s.type == PieceType.TRI_WALL) {

                candidates.add(
                        new Placement(
                                t,
                                st.tier,
                                wn,
                                s.x,
                                s.y + PieceType.ROOF_OFFSET,
                                s.z,
                                s.rot
                        )
                );
            }

            if (t == PieceType.TRI_ROOF
                    && s.type == PieceType.TRI_WALL) {

                candidates.add(
                        new Placement(
                                t,
                                st.tier,
                                wn,
                                s.x,
                                s.y + PieceType.ROOF_OFFSET,
                                s.z,
                                s.rot
                        )
                );
            }

            if (s.type.isSlab() && t.isEdgePiece()) {

                for (int e :
                        s.type.isTriSlab()

                                ? legEdges(s.rot)

                                : new int[]{
                                0,
                                1,
                                2,
                                3
                        }) {

                    candidates.add(
                            new Placement(
                                    t,
                                    st.tier,
                                    wn,
                                    s.x,
                                    s.y,
                                    s.z,
                                    e
                            )
                    );
                }

            } else if (
                    s.type.isSlab()
                            && t == PieceType.TRI_WALL
                            && s.type.isTriSlab()) {

                candidates.add(
                        new Placement(
                                t,
                                st.tier,
                                wn,
                                s.x,
                                s.y,
                                s.z,
                                s.rot
                        )
                );

            } else if (
                    s.type.isSlab()
                            && ((t == PieceType.ROOF
                            && s.type.isSquareSlab())

                            ||

                            (t == PieceType.TRI_ROOF
                                    && s.type.isTriSlab()))) {

                candidates.add(
                        new Placement(
                                t,
                                st.tier,
                                wn,
                                s.x,
                                s.y
                                        + PieceType.ROOF_OFFSET,
                                s.z,
                                s.rot
                        )
                );

            } else if (
                    s.type.isSlab()
                            && t == PieceType.STAIRS
                            && s.type.isSquareSlab()) {

                candidates.add(
                        new Placement(
                                t,
                                st.tier,
                                wn,
                                s.x,
                                s.y + 1,
                                s.z,
                                st.rot
                        )
                );
            }

            for (Placement candidate :
                    candidates) {

                if (PreviewSafety.near(
                        p.getLocation(),
                        candidate.blocks)) {

                    continue;
                }

                if (candidate.edgeKey != null
                        && bm.edgeOwner(
                        wn,
                        candidate.edgeKey)
                        != null) {

                    continue;
                }

                double cx = 0;
                double cy = 0;
                double cz = 0;

                for (BlockSpec b :
                        candidate.blocks) {

                    cx +=
                            b.x + .5;

                    cy +=
                            b.y + .5;

                    cz +=
                            b.z + .5;
                }

                int count =
                        candidate.blocks.size();

                double d =
                        rayDist(
                                eye,
                                dir,
                                cx / count,
                                cy / count,
                                cz / count,
                                hitDist + 4.0D
                        );

                if (d < SOCKET_TOL) {
                    /*
                     * Kluczowy fix dla scian na pietrach:
                     * walidujemy wszystkie sensowne sockety i wybieramy
                     * poprawny, zamiast czerwonego socketa z dachu nad glowa.
                     */
                    validate(p, candidate);

                    if (candidate.valid) {
                        if (!bestIsValid || d < bestD) {
                            bestD = d;
                            best = candidate;
                            bestIsValid = true;
                        }
                    } else if (!bestIsValid && d < bestD) {
                        bestD = d;
                        best = candidate;
                    }
                }
            }
        }

        return best;
    }

    private static int[] legEdges(
            int rot) {

        switch (rot & 3) {

            case 0:
                return new int[]{
                        0,
                        3
                };

            case 1:
                return new int[]{
                        0,
                        1
                };

            case 2:
                return new int[]{
                        2,
                        1
                };

            default:
                return new int[]{
                        2,
                        3
                };
        }
    }

    private static double[] edgeMid(
            int x,
            int z,
            int e) {

        switch (e) {

            case 0:
                return new double[]{
                        x + 2.5,
                        z + 0.5
                };

            case 1:
                return new double[]{
                        x + 4.5,
                        z + 2.5
                };

            case 2:
                return new double[]{
                        x + 2.5,
                        z + 4.5
                };

            default:
                return new double[]{
                        x + 0.5,
                        z + 2.5
                };
        }
    }

    private static double rayDist(
            Location eye,
            Vector dir,
            double px,
            double py,
            double pz,
            double hitDist) {

        double vx =
                px - eye.getX();

        double vy =
                py - eye.getY();

        double vz =
                pz - eye.getZ();

        double t =
                vx * dir.getX()
                        + vy * dir.getY()
                        + vz * dir.getZ();

        if (t < 0.3
                || t > RANGE + 3
                || t > hitDist + 2.5) {

            return Double.MAX_VALUE;
        }

        double cx =
                vx - dir.getX() * t;

        double cy =
                vy - dir.getY() * t;

        double cz =
                vz - dir.getZ() * t;

        return Math.sqrt(
                cx * cx
                        + cy * cy
                        + cz * cz
        );
    }

    // =========================================================
    // KOLIZJE
    // =========================================================

    private static String foundationEdgeKey(
            int x,
            int y,
            int z,
            int edge) {

        switch (edge & 3) {
            case 0:
                return "H:" + x + ":" + y + ":" + z;
            case 1:
                return "V:" + (x + PieceType.STEP) + ":" + y + ":" + z;
            case 2:
                return "H:" + x + ":" + y + ":" + (z + PieceType.STEP);
            default:
                return "V:" + x + ":" + y + ":" + z;
        }
    }

    static boolean canShare(
            Placement pl,
            Structure o) {

        /*
         * Schody fundamentowe moga wspoldzielic techniczna rame/podpore z
         * fundamentem, do ktorego sa doczepione, oraz z fundamentem obok.
         * To naprawia czerwony preview przy zabudowanej krawedzi bazy.
         */
        if (pl.type == PieceType.FOUNDATION_STAIRS
                && o.type == PieceType.FOUNDATION
                && pl.y == o.y
                && pl.x == o.x
                && pl.z == o.z) {
            // Tylko fundament, do ktorego schody sa faktycznie przypiete.
            // Sasiedni fundament po stronie wyjscia NIE moze byc ignorowany,
            // bo wtedy schody da sie wcisnac do srodka siatki fundamentow.
            return true;
        }

        /*
         * Schody fundamentowe przy wejsciu moga dzielic techniczny styk
         * z WALL / DOORWAY / WINDOW / SUPPORT znajdujacym sie DOKLADNIE
         * na krawedzi fundamentu, do ktorej schody sa przypiete.
         *
         * Wczesniej doorway potrafil sam blokowac schody przed drzwiami.
         * Nie luzujemy pozostalych kolizji - tylko matching attachment edge.
         */
        if (pl.type == PieceType.FOUNDATION_STAIRS
                && o.type.isWallLike()
                && o.y == pl.y) {

            /*
             * Schody sa szerokie na cala krawedz 5 blokow i ich boczne LOG-i
             * potrafia dotknac nie tylko doorwaya docelowej krawedzi, ale tez
             * prostopadlej sciany w narozniku. To nadal jest ten sam socket
             * fundamentu, wiec takie techniczne styki sa legalne.
             */
            int dx = Math.abs(o.x - pl.x);
            int dz = Math.abs(o.z - pl.z);

            if (dx <= PieceType.STEP && dz <= PieceType.STEP) {
                return true;
            }
        }

        /*
         * Sasiednie schody fundamentowe moga wspoldzielic boczny LOG.
         * Dzieki temu mozna wypelnic schodami kolejne segmenty wzdluz
         * tej samej krawedzi kilku sasiadujacych fundamentow.
         */
        if (pl.type == PieceType.FOUNDATION_STAIRS
                && o.type == PieceType.FOUNDATION_STAIRS
                && pl.y == o.y
                && (pl.rot & 3) == (o.rot & 3)) {

            int dx = Math.abs(pl.x - o.x);
            int dz = Math.abs(pl.z - o.z);
            int rot = pl.rot & 3;

            if ((rot == 0 || rot == 2)
                    && dx == PieceType.STEP && dz == 0) {
                return true;
            }

            if ((rot == 1 || rot == 3)
                    && dz == PieceType.STEP && dx == 0) {
                return true;
            }
        }

        /*
         * Fundament trojkatny <-> zwykly fundament.
         * Dwa segmenty snapowane co STEP=4 maja wspolna tylko krawedz
         * i powinny moc sie laczyc. Wczesniej square/triangle nie wchodzily
         * w zadna regule canShare(), wiec podglad robil sie czerwony mimo
         * poprawnego polaczenia przy boku zwyklego fundamentu.
         */
        if (pl.type.isGround()
                && o.type.isGround()
                && pl.y == o.y
                && (pl.type.isTriSlab() || o.type.isTriSlab())) {

            int dx = Math.abs(pl.x - o.x);
            int dz = Math.abs(pl.z - o.z);

            if ((dx == PieceType.STEP && dz <= PieceType.STEP)
                    || (dz == PieceType.STEP && dx <= PieceType.STEP)) {
                return true;
            }
        }

        /*
         * Sasiednie kwadratowe plyty.
         */
        if (pl.type.isSquareSlab()
                && o.type.isSquareSlab()
                && pl.y == o.y) {

            int dx =
                    Math.abs(
                            pl.x - o.x);

            int dz =
                    Math.abs(
                            pl.z - o.z);

            return (dx == PieceType.STEP
                    && (dz == 0
                    || dz == PieceType.STEP))

                    ||

                    (dz == PieceType.STEP
                            && dx == 0);
        }

        /*
         * FIX:
         * sciana moze byc postawiona,
         * kiedy dach juz istnieje.
         */
        if (pl.type.isWallLike()
                && o.type.isSlab()) {

            /*
             * HALF_WALL tez moze dzielic dolna/gorna ramke ze slabem.
             * Wczesniej isFullWall() blokowalo poprawny half-wall pod sufitem.
             */
            return pl.y == o.y

                    ||

                    o.y
                            == pl.y
                            + PieceType.HEIGHT
                            - 1;
        }

        /*
         * Dach po scianie.
         */
        if (pl.type.isSlab()
                && o.type.isWallLike()) {

            return pl.y == o.y

                    ||

                    pl.y
                            == o.y
                            + PieceType.HEIGHT
                            - 1;
        }

        /*
         * Narozniki scian.
         */
        if (pl.type.isWallLike()
                && o.type.isWallLike()) {

            return true;
        }

        return pl.type.isTriSlab()
                && o.type == pl.type
                && o.y == pl.y
                && ((o.rot
                - pl.rot
                + 4)
                % 4)
                == 2;
    }

    // =========================================================
    // VALIDATE
    // =========================================================

    private void validate(
            Player p,
            Placement pl) {

        World w =
                p.getWorld();

        String wn =
                w.getName();

        PieceType t =
                pl.type;

        // =====================================================
        // SAFE ZONE - ZERO KONSTRUKCJI (ROWNIEZ CREATIVE/ADMIN)
        // =====================================================

        if (plugin.safeZone() != null) {
            for (BlockSpec block : pl.blocks) {
                if (plugin.safeZone().isInsideBuildBuffer(w, block.x, block.z)) {
                    pl.fail("Nie mozesz budowac tak blisko Safe Zone.");
                    return;
                }
            }
        }

        // =====================================================
        // MONUMENT - NIE STAWIAMY KONSTRUKCJI W OTOCZENIU STACJI
        // =====================================================
        if (plugin.gasStation() != null) {
            for (BlockSpec block : pl.blocks) {
                if (plugin.gasStation().isNearMonument(w, block.x, block.z)) {
                    pl.fail("Nie mozesz stawiac struktur blisko monumentu.");
                    return;
                }
            }
        }

        // =====================================================
        // SCHODY MUSZA MIEC FUNDAMENT
        // =====================================================

        if (t == PieceType.FOUNDATION_STAIRS
                && !hasMatchingFoundation(
                wn,
                pl)) {

            pl.fail(
                    "Schody fundamentowe mozna postawic tylko przy fundamencie."
            );

            return;
        }

        // =====================================================
        // SCHODY FUNDAMENTOWE TYLKO NA ZEWN. KRAWEDZI
        // =====================================================

        if (t == PieceType.FOUNDATION_STAIRS
                && hasFoundationOutsideStairEdge(pl)) {

            pl.fail(
                    "Schody fundamentowe mozna stawiac tylko na zewnetrznej krawedzi fundamentu."
            );
            return;
        }

        // =====================================================
        // FUNDAMENT NIE MOZE PRZYKRYWAC SKALKI RESOURCE NODE
        // =====================================================

        if (t == PieceType.FOUNDATION && plugin.rocks() != null) {
            boolean overRock = false;

            // Sprawdzamy tylko kolumny X/Z nalezace do footprintu fundamentu.
            // Skalka stojaca tuz OBOK nie blokuje budowania - mozna ja obudowac.
            for (int fx = pl.x; fx < pl.x + PieceType.SIZE && !overRock; fx++) {
                for (int fz = pl.z; fz < pl.z + PieceType.SIZE && !overRock; fz++) {
                    for (int fy = Math.min(w.getMaxHeight() - 1, pl.y + 8);
                         fy >= Math.max(1, pl.y - 16); fy--) {
                        Block worldBlock = w.getBlockAt(fx, fy, fz);
                        if (plugin.rocks().isRockNodeBlock(worldBlock)) {
                            overRock = true;
                            break;
                        }
                    }
                }
            }

            if (overRock) {
                pl.fail("Nie mozesz postawic fundamentu nad skalka.");
                return;
            }
        }

        // =====================================================
        // TOOL CUPBOARD
        // =====================================================

        if (!plugin.cupboards()
                .canBuild(
                        p,
                        new Location(
                                w,
                                pl.x + 2.5D,
                                pl.y,
                                pl.z + 2.5D))) {

            pl.fail(
                    "Ten teren jest chroniony przez cudza Szafe."
            );

            return;
        }

        for (BlockSpec block :
                pl.blocks) {

            Location blockLocation = new Location(
                    w,
                    block.x + 0.5D,
                    block.y + 0.5D,
                    block.z + 0.5D
            );

            /*
             * Podczas aktywnego raidu na terenie Szafy nie wolno stawiac
             * zadnych struktur - rowniez osobom autoryzowanym/wlascicielowi.
             */
            if (plugin.cupboards().hasTerritory(blockLocation)
                    && plugin.cupboards().isRaidActive(blockLocation)) {
                pl.fail("Nie mozesz budowac na terenie Szafy podczas raidu.");
                return;
            }

            if (block.y < 1
                    || block.y
                    >= w.getMaxHeight()) {

                pl.fail(
                        "Poza wysokoscia swiata."
                );

                return;
            }

            if (!plugin.cupboards()
                    .canBuild(
                            p,
                            new Location(
                                    w,
                                    block.x,
                                    block.y,
                                    block.z))) {

                pl.fail(
                        "Fragment budowli wchodzi na teren cudzej Szafy."
                );

                return;
            }
        }

        // =====================================================
        // KOLIZJE Z KONSTRUKCJAMI
        // =====================================================

        /*
         * Fundament nie moze przykryc istniejacych schodow fundamentowych.
         * Sama kolizja blok-po-bloku tego nie lapala, bo powierzchnia
         * fundamentu potrafila byc 1-3 bloki NAD stopniami. Sprawdzamy wiec
         * footprint X/Z calego fundamentu wzgledem realnych blokow schodow.
         */
        if (t == PieceType.FOUNDATION
                && overlapsFoundationStairsFootprint(pl)) {
            pl.fail("Nie mozesz postawic fundamentu na schodach fundamentowych.");
            return;
        }

        /*
         * Zwykle fundamenty na TYM SAMYM poziomie nadal lacza sie normalnie
         * przez STEP=4. Ale fundamentu nie wolno polozyc NAD / POD innym
         * fundamentem, jesli ich footprinty 5x5 przecinaja sie w X/Z.
         * To blokuje stackowanie fundamentu na fundamencie ze screena.
         */
        if (t == PieceType.FOUNDATION
                && overlapsFoundationOnDifferentLevel(pl)) {
            pl.fail("Nie mozesz stawiac fundamentu na innym fundamencie.");
            return;
        }

        for (BlockSpec b :
                pl.blocks) {

            for (Structure o :
                    bm.occupants(
                            wn,
                            b.x,
                            b.y,
                            b.z)) {

                if (!canShare(
                        pl,
                        o)) {

                    pl.fail(
                            "Koliduje z inna konstrukcja: "
                                    + o.type.label
                                    + "."
                    );

                    return;
                }
            }
        }

        if (pl.edgeKey != null
                && bm.edgeOwner(
                wn,
                pl.edgeKey)
                != null) {

            pl.fail(
                    "Ta krawedz jest juz zajeta."
            );

            return;
        }

        // =====================================================
        // BLOKI SWIATA
        // =====================================================

        for (BlockSpec b :
                pl.blocks) {

            /*
             * Jezeli miejsce nalezy juz do konstrukcji
             * i sharing jest dozwolony, nie sprawdzamy
             * fizycznego bloku.
             */
            if (!bm.occupants(
                            wn,
                            b.x,
                            b.y,
                            b.z)
                    .isEmpty()) {

                continue;
            }

            Material m =
                    w.getBlockAt(
                                    b.x,
                                    b.y,
                                    b.z)
                            .getType();

            boolean ok =
                    isReplaceableDecoration(m);

            // =================================================
            // SCHODY MOGA WEJSC W TEREN
            // =================================================

            if (t == PieceType.FOUNDATION_STAIRS) {

                /*
                 * Rustowe schody czesto czesciowo wchodza
                 * w ziemie przy fundamencie.
                 *
                 * Taki teren moze zostac zastapiony.
                 */
                if (isStairTerrain(m)
                        || isReplaceableDecoration(m)) {

                    ok = true;
                }
            }

            if (!ok) {

                if (t.isGround() && !isFoundationTerrain(m)) {
                    pl.fail(
                            "Koliduje z blokiem: "
                                    + m.name().toLowerCase()
                                    + "."
                    );
                } else {
                    pl.fail(
                            "Miejsce jest zajete ("
                                    + m.name()
                                    .toLowerCase()
                                    + ")."
                    );
                }

                return;
            }
        }

        if (t.isGround()
                && !pl.valid) {

            return;
        }

        // =====================================================
        // SUPPORT DACHU
        // =====================================================

        if (t == PieceType.ROOF
                || t == PieceType.TRI_ROOF) {

            int slabY =
                    pl.y
                            - PieceType.ROOF_OFFSET;

            /*
             * Dach/strop musi miec PRAWDZIWA podpore konstrukcyjna.
             * Wczesniej pojedynczy podparty dach pozwalal lancuchowo doklejac
             * kolejne stropy bez zadnej sciany pod nimi. To robilo latajace
             * sufity i rozwalalo logike pietrow.
             */
            if (!bm.hasRoofSupport(
                    wn,
                    pl.x,
                    slabY,
                    pl.z)
                    && !canFillRoofGap(pl)) {

                pl.fail(
                        "Dach wymaga sciany/podpory albo polaczenia z dwoma sasiednimi stropami."
                );

                return;
            }
        }

        // =====================================================
        // SUROWCE
        // =====================================================

        if (!freeBuild(p)) {

            int have =
                    countOakLogs(p);

            if (have < t.cost) {

                pl.fail(
                        "Brak surowcow: "
                                + t.cost
                                + "x "
                                + "OAK_LOG"
                                + " (masz "
                                + have
                                + ")."
                );
            }
        }
    }

    /**
     * Pozwala DOMKNAC dziure w suficie bez tworzenia nieskonczonego
     * lancucha latajacych dachow.
     *
     * Kandydat bez sciany pod soba jest legalny tylko wtedy, gdy ma co
     * najmniej dwa istniejace ROOF-y na SASIEDNICH, prostopadlych bokach.
     * N+E / E+S / S+W / W+N = OK.
     * N+S albo E+W nie wystarcza, wiec nadal nie mozna ciagnac mostu
     * z samych stropow w nieskonczonosc.
     */
    private boolean canFillRoofGap(Placement pl) {
        if (pl == null || pl.type != PieceType.ROOF) {
            return false;
        }

        boolean north = false;
        boolean east = false;
        boolean south = false;
        boolean west = false;

        for (Structure s : bm.near(
                pl.world,
                pl.x + PieceType.SIZE / 2.0D,
                pl.z + PieceType.SIZE / 2.0D,
                PieceType.STEP + 2.0D)) {

            if (s.type != PieceType.ROOF || s.y != pl.y) {
                continue;
            }

            int dx = s.x - pl.x;
            int dz = s.z - pl.z;

            if (dx == 0 && dz == -PieceType.STEP) north = true;
            else if (dx == PieceType.STEP && dz == 0) east = true;
            else if (dx == 0 && dz == PieceType.STEP) south = true;
            else if (dx == -PieceType.STEP && dz == 0) west = true;
        }

        return (north && east)
                || (east && south)
                || (south && west)
                || (west && north);
    }

    // =========================================================
    // SCHODY -> FUNDAMENT
    // =========================================================

    /**
     * Sprawdza pole bezposrednio PO ZEWN. stronie wybranej krawedzi.
     * STEP=4 to odstep anchorow sasiednich fundamentow 5x5.
     * Jezeli stoi tam kolejny fundament, ta krawedz jest wewnetrzna
     * i Foundation Stairs nie maja prawa sie tam pojawic.
     */
    private boolean hasFoundationOutsideStairEdge(Placement pl) {
        if (pl == null || pl.type != PieceType.FOUNDATION_STAIRS) {
            return false;
        }

        int targetX = pl.x;
        int targetZ = pl.z;

        switch (pl.rot & 3) {
            case 0:
                targetZ -= PieceType.STEP;
                break;
            case 1:
                targetX += PieceType.STEP;
                break;
            case 2:
                targetZ += PieceType.STEP;
                break;
            default:
                targetX -= PieceType.STEP;
                break;
        }

        for (Structure structure : bm.near(
                pl.world,
                targetX + PieceType.SIZE / 2.0D,
                targetZ + PieceType.SIZE / 2.0D,
                PieceType.SIZE + 1.0D)) {

            if (structure.type != PieceType.FOUNDATION) continue;
            if (structure.y != pl.y) continue;

            if (structure.x == targetX
                    && structure.z == targetZ) {
                return true;
            }
        }

        return false;
    }

    private boolean hasMatchingFoundation(
            String world,
            Placement pl) {

        for (Structure s :
                bm.near(
                        world,
                        pl.x + 2.5D,
                        pl.z + 2.5D,
                        4.0D)) {

            if (s.type
                    == PieceType.FOUNDATION

                    && s.x == pl.x
                    && s.y == pl.y
                    && s.z == pl.z) {

                return true;
            }
        }

        return false;
    }

    private boolean overlapsFoundationStairsFootprint(Placement pl) {
        if (pl == null || pl.type != PieceType.FOUNDATION) return false;

        int minX = pl.x;
        int maxX = pl.x + PieceType.SIZE - 1;
        int minZ = pl.z;
        int maxZ = pl.z + PieceType.SIZE - 1;

        for (Structure structure : bm.near(
                pl.world,
                pl.x + PieceType.SIZE / 2.0D,
                pl.z + PieceType.SIZE / 2.0D,
                PieceType.SIZE * 4.0D)) {

            if (structure.type != PieceType.FOUNDATION_STAIRS) continue;

            for (BlockSpec block : structure.blocks.values()) {
                if (block.x < minX || block.x > maxX
                        || block.z < minZ || block.z > maxZ) {
                    continue;
                }

                // Schody pod/na wysokosci nowego fundamentu sa zajetym
                // footprintem. Bardzo wysoko/nisko polozone inne pietro
                // nie blokuje budowania.
                if (block.y <= pl.y + 1
                        && block.y >= pl.y - 12) {
                    return true;
                }
            }
        }

        return false;
    }

    /**
     * Blokuje fundament nad/pod innym fundamentem przy nakladajacym sie
     * footprintcie X/Z. Same-level snap pozostaje legalny.
     */
    private boolean overlapsFoundationOnDifferentLevel(Placement pl) {
        if (pl == null || pl.type != PieceType.FOUNDATION) return false;

        int aMinX = pl.x;
        int aMaxX = pl.x + PieceType.SIZE - 1;
        int aMinZ = pl.z;
        int aMaxZ = pl.z + PieceType.SIZE - 1;

        for (Structure s : bm.near(
                pl.world,
                pl.x + PieceType.SIZE / 2.0D,
                pl.z + PieceType.SIZE / 2.0D,
                PieceType.SIZE * 3.0D)) {

            if (s.type != PieceType.FOUNDATION || s.y == pl.y) continue;

            int bMinX = s.x;
            int bMaxX = s.x + PieceType.SIZE - 1;
            int bMinZ = s.z;
            int bMaxZ = s.z + PieceType.SIZE - 1;

            int overlapX =
                    Math.min(aMaxX, bMaxX)
                            - Math.max(aMinX, bMinX)
                            + 1;

            int overlapZ =
                    Math.min(aMaxZ, bMaxZ)
                            - Math.max(aMinZ, bMinZ)
                            + 1;

            if (overlapX > 0 && overlapZ > 0) {
                return true;
            }
        }

        return false;
    }

    /**
     * Auto-raise: na roznych poziomach fundamenty NIE moga dzielic tej samej
     * kolumny obramowania. Normalny snap ma STEP=4 dla 5x5, czyli jedna linia
     * jest wspolna. Tutaj przesuwamy podnoszony fundament o jeden blok od
     * fundamentu, do ktorego byl snapowany, uzyskujac pelne 5 blokow odstepu
     * miedzy poczatkami footprintow. Na tym samym poziomie niczego nie zmieniamy.
     */
    private int[] separateRaisedFoundationFootprint(Placement pl) {
        int nx = pl.x;
        int nz = pl.z;

        Structure best = null;
        int bestDist = Integer.MAX_VALUE;
        for (Structure s : bm.near(pl.world, pl.x + 2.5D, pl.z + 2.5D, 12.0D)) {
            if (s.type != PieceType.FOUNDATION) continue;
            int dx = pl.x - s.x;
            int dz = pl.z - s.z;
            if (!((Math.abs(dx) == PieceType.STEP && dz == 0)
                    || (Math.abs(dz) == PieceType.STEP && dx == 0))) continue;
            int d = Math.abs(dx) + Math.abs(dz);
            if (d < bestDist) { best = s; bestDist = d; }
        }

        if (best != null) {
            int dx = pl.x - best.x;
            int dz = pl.z - best.z;
            if (dx == PieceType.STEP) nx++;
            else if (dx == -PieceType.STEP) nx--;
            if (dz == PieceType.STEP) nz++;
            else if (dz == -PieceType.STEP) nz--;
        }
        return new int[]{nx, nz};
    }

    /**
     * Dodatkowe zabezpieczenie dla podniesionych fundamentow. Normalna siatka
     * ma STEP=4 przy footprintcie 5x5, wiec sasiednie segmenty na tym samym Y
     * celowo dziela jedna linie ramy. Na ROZNYCH wysokosciach taka wspolna
     * linia wyglada jednak jak nachodzace na siebie OAK_LOG-i.
     *
     * Metoda wielokrotnie odsuwa kandydat o jeden blok na zewnatrz, az jego
     * footprint 5x5 nie przecina footprintu zadnego fundamentu na innym Y.
     */
    private int[] separateFromDifferentHeightFoundations(Placement pl) {
        if (pl == null || pl.type != PieceType.FOUNDATION) {
            return new int[]{pl == null ? 0 : pl.x, pl == null ? 0 : pl.z};
        }

        int nx = pl.x;
        int nz = pl.z;

        for (int pass = 0; pass < 8; pass++) {
            boolean moved = false;

            for (Structure s : bm.near(
                    pl.world,
                    nx + PieceType.SIZE / 2.0D,
                    nz + PieceType.SIZE / 2.0D,
                    14.0D)) {

                if (s.type != PieceType.FOUNDATION || s.y == pl.y) {
                    continue;
                }

                int aMinX = nx;
                int aMaxX = nx + PieceType.SIZE - 1;
                int aMinZ = nz;
                int aMaxZ = nz + PieceType.SIZE - 1;
                int bMinX = s.x;
                int bMaxX = s.x + PieceType.SIZE - 1;
                int bMinZ = s.z;
                int bMaxZ = s.z + PieceType.SIZE - 1;

                int overlapX = Math.min(aMaxX, bMaxX) - Math.max(aMinX, bMinX) + 1;
                int overlapZ = Math.min(aMaxZ, bMaxZ) - Math.max(aMinZ, bMinZ) + 1;

                if (overlapX <= 0 || overlapZ <= 0) {
                    continue;
                }

                int dx = nx - s.x;
                int dz = nz - s.z;

                if (Math.abs(dx) >= Math.abs(dz)) {
                    int dir = dx < 0 ? -1 : 1;
                    nx = s.x + dir * PieceType.SIZE;
                } else {
                    int dir = dz < 0 ? -1 : 1;
                    nz = s.z + dir * PieceType.SIZE;
                }

                moved = true;
                break;
            }

            if (!moved) {
                break;
            }
        }

        return new int[]{nx, nz};
    }

    /**
     * Auto-raise only: sprawdza czy kwadratowy fundament dotyka / nachodzi
     * na istniejacy fundament na identycznym Y. Normalne budowanie obok siebie
     * nadal moze laczyc fundamenty; blokujemy to tylko podczas szukania
     * podniesionej pozycji.
     */
    private boolean touchesFoundationAtSameLevel(Placement pl) {
        if (pl == null || pl.type != PieceType.FOUNDATION) {
            return false;
        }

        List<Structure> nearby = bm.near(
                pl.world,
                pl.x + PieceType.SIZE / 2.0D,
                pl.z + PieceType.SIZE / 2.0D,
                PieceType.SIZE * 2.0D);

        for (Structure s : nearby) {
            if (s.type != PieceType.FOUNDATION || s.y != pl.y) {
                continue;
            }

            int dx = Math.abs(s.x - pl.x);
            int dz = Math.abs(s.z - pl.z);

            // STEP=4: fundamenty stykaja sie wspolna krawedzia.
            // Uwzgledniamy tez przekatna i ewentualne nalozenie footprintu.
            if (dx <= PieceType.STEP && dz <= PieceType.STEP) {
                return true;
            }
        }

        return false;
    }

    /**
     * Auto-raise: podniesiony fundament nie moze wejsc swoim polem 5x5
     * nad / pod pole innego fundamentu. To blokuje sytuacje, w ktorej
     * narozne podpory i obramowanie wyzszego fundamentu przechodza przez
     * nizszy fundament (SS1). Fundamenty moga nadal stykac sie krawedzia
     * jak normalne segmenty siatki - blokujemy tylko faktyczne nalozenie
     * powierzchni, nie samo sasiedztwo.
     */
    private boolean overlapsFoundationFootprint(Placement pl) {
        if (pl == null || pl.type != PieceType.FOUNDATION) {
            return false;
        }

        List<Structure> nearby = bm.near(
                pl.world,
                pl.x + PieceType.SIZE / 2.0D,
                pl.z + PieceType.SIZE / 2.0D,
                PieceType.SIZE * 2.5D);

        int aMinX = pl.x;
        int aMaxX = pl.x + PieceType.SIZE - 1;
        int aMinZ = pl.z;
        int aMaxZ = pl.z + PieceType.SIZE - 1;

        for (Structure s : nearby) {
            if (s.type != PieceType.FOUNDATION) {
                continue;
            }

            int bMinX = s.x;
            int bMaxX = s.x + PieceType.SIZE - 1;
            int bMinZ = s.z;
            int bMaxZ = s.z + PieceType.SIZE - 1;

            int overlapX = Math.min(aMaxX, bMaxX) - Math.max(aMinX, bMinX) + 1;
            int overlapZ = Math.min(aMaxZ, bMaxZ) - Math.max(aMinZ, bMinZ) + 1;

            // Jedna wspolna linia (overlap == 1) to zwykle sasiednia krawedz.
            // Problem zaczyna sie, gdy footprint wchodzi co najmniej o 2 bloki.
            if (overlapX >= 2 && overlapZ >= 2) {
                return true;
            }
        }

        return false;
    }

    /**
     * Auto-raise: zaden blok podniesionego fundamentu nie moze wejsc w blok
     * nalezacy juz do innego fundamentu. To jest celowo ostrzejsze niz
     * normalne canShare(): podczas auto-raise nie chcemy laczenia ramek ani
     * pionowych LOG-ow z istniejacym poziomem. Szukamy kolejnego czystego Y.
     */
    private boolean overlapsExistingFoundationBlocks(Placement pl) {
        if (pl == null || pl.type != PieceType.FOUNDATION) return false;

        for (BlockSpec b : pl.blocks) {
            for (Structure s : bm.occupants(pl.world, b.x, b.y, b.z)) {
                if (s.type == PieceType.FOUNDATION) {
                    return true;
                }
            }
        }
        return false;
    }

    // =========================================================
    // FOUNDATION TERRAIN FIT
    // =========================================================

    private void fitFoundation(
            World w,
            Placement pl) {

        pl.blocks.removeIf(
                b -> b.y < pl.y
        );

        int[][] corners =
                pl.type
                        == PieceType.TRI_FOUNDATION

                        ? new int[][]{
                        PieceType.triCell(
                                pl.rot,
                                0,
                                0),

                        PieceType.triCell(
                                pl.rot,
                                4,
                                0),

                        PieceType.triCell(
                                pl.rot,
                                0,
                                4)
                }

                        : new int[][]{
                        {0, 0},
                        {4, 0},
                        {0, 4},
                        {4, 4}
                };

        for (int[] c :
                corners) {

            boolean supported =
                    false;

            for (int depth = 1;
                 depth <= 12
                         && pl.y - depth > 0;
                 depth++) {

                int x =
                        pl.x + c[0];

                int y =
                        pl.y - depth;

                int z =
                        pl.z + c[1];

                Block b =
                        w.getBlockAt(
                                x,
                                y,
                                z
                        );

                // Podpora moze oprzec sie zarowno o naturalny teren, jak i o
                // istniejaca konstrukcje (np. sasiedni fundament). Wczesniej
                // wymaganie pustego occupants powodowalo, ze auto-raise nie
                // potrafil znalezc poprawnej wysokosci obok juz postawionej bazy.
                if (isFoundationTerrain(b.getType())
                        || !bm.occupants(
                        w.getName(),
                        x,
                        y,
                        z).isEmpty()) {
                    supported = true;
                    break;
                }

                if (!isReplaceableDecoration(
                        b.getType())

                        && bm.occupants(
                                w.getName(),
                                x,
                                y,
                                z)
                        .isEmpty()) {

                    break;
                }

                pl.blocks.add(
                        new BlockSpec(
                                x,
                                y,
                                z,
                                Material.OAK_LOG,
                                (byte) 0)
                );
            }

            if (!supported) {

                pl.fail(
                        "Brak podloza pod podpora (maks. 12 blokow)."
                );
            }
        }
    }

    // =========================================================
    // SUROWCE
    // =========================================================

    public boolean freeBuild(
            Player p) {

        return p.getGameMode()
                == GameMode.CREATIVE

                && plugin.getConfig()
                .getBoolean(
                        "creative-free",
                        true
                );
    }

    @SuppressWarnings("deprecation")
    public static int countOakLogs(Player p) {
        int n = 0;
        for (ItemStack s : p.getInventory().getContents()) {
            if (s != null && s.getType() == Material.OAK_LOG && (s.getDurability() & 0x3) == 0) {
                n += s.getAmount();
            }
        }
        return n;
    }

    @SuppressWarnings("deprecation")
    public static void takeOakLogs(Player p, int amount) {
        PlayerInventory inv = p.getInventory();
        ItemStack[] c = inv.getContents();
        for (int i = 0; i < c.length && amount > 0; i++) {
            ItemStack item = c[i];
            if (item == null || item.getType() != Material.OAK_LOG || (item.getDurability() & 0x3) != 0) continue;
            int take = Math.min(amount, item.getAmount());
            if (take == item.getAmount()) inv.setItem(i, null);
            else {
                ItemStack left = item.clone();
                left.setAmount(item.getAmount() - take);
                inv.setItem(i, left);
            }
            amount -= take;
        }
        p.updateInventory();
    }

    public static int count(
            Player p,
            Material m) {

        int n = 0;

        for (ItemStack s :
                p.getInventory()
                        .getContents()) {

            if (s != null
                    && s.getType() == m) {

                n += s.getAmount();
            }
        }

        return n;
    }

    @SuppressWarnings("deprecation")
    public static void take(
            Player p,
            Material m,
            int amount) {

        PlayerInventory inv =
                p.getInventory();

        ItemStack[] c =
                inv.getContents();

        for (int i = 0;
             i < c.length
                     && amount > 0;
             i++) {

            if (c[i] == null
                    || c[i].getType() != m) {

                continue;
            }

            int take =
                    Math.min(
                            amount,
                            c[i].getAmount()
                    );

            if (take
                    == c[i].getAmount()) {

                inv.setItem(
                        i,
                        null
                );

            } else {

                ItemStack left =
                        c[i].clone();

                left.setAmount(
                        c[i].getAmount()
                                - take
                );

                inv.setItem(
                        i,
                        left
                );
            }

            amount -= take;
        }

        p.updateInventory();
    }

    public List<Structure> nearby(
            Player p,
            double r) {

        return bm.near(
                p.getWorld().getName(),
                p.getLocation().getX(),
                p.getLocation().getZ(),
                r
        );
    }
}
