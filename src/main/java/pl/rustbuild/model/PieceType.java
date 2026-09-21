package pl.rustbuild.model;

import pl.rustbuild.*;
import pl.rustbuild.listener.*;
import pl.rustbuild.manager.*;
import pl.rustbuild.model.*;
import pl.rustbuild.build.*;
import pl.rustbuild.util.*;
import pl.rustbuild.command.*;

import org.bukkit.Material;

import java.util.ArrayList;
import java.util.List;

public enum PieceType {

    FOUNDATION("Fundament", 10, 1.0),
    WALL("Sciana", 5, 1.0),
    HALF_WALL("Half-wall", 3, 0.5),
    DOORWAY("Doorway", 5, 0.6),
    GATEWAY("Przejscie plotkowe", 5, 0.6),
    WINDOW("Sciana z oknem", 5, 0.6),
    TRIPLE_WINDOW("Sciana z potrojnym oknem", 6, 0.7),
    SUPPORT("Podpora", 4, 0.6),
    ROOF("Dach", 5, 0.8),
    STAIRS("Schody", 5, 0.8),
    FOUNDATION_STAIRS("Schody fundamentowe", 5, 0.7),
    TRI_FOUNDATION("Fundament trojkatny", 7, 0.6),
    TRI_WALL("Sciana trojkatna", 4, 0.7),
    TRI_ROOF("Dach trojkatny", 4, 0.5);

    private static final int[][] RING = {
            {0, 0}, {1, 0}, {2, 0}, {2, 1},
            {2, 2}, {1, 2}, {0, 2}, {0, 1}
    };

    public static final int SIZE = 5;
    public static final int HEIGHT = 5;
    public static final int STEP = SIZE - 1;
    public static final int ROOF_OFFSET = HEIGHT - 1;

    public final String label;
    public final int cost;
    private final double hpMul;

    PieceType(String label, int cost, double hpMul) {
        this.label = label;
        this.cost = cost;
        this.hpMul = hpMul;
    }

    public boolean isSlab() {
        return this == FOUNDATION
                || this == ROOF
                || this == TRI_FOUNDATION
                || this == TRI_ROOF;
    }

    public boolean isTriSlab() {
        return this == TRI_FOUNDATION
                || this == TRI_ROOF;
    }

    public boolean isSquareSlab() {
        return this == FOUNDATION
                || this == ROOF;
    }

    public boolean isGround() {
        return this == FOUNDATION
                || this == TRI_FOUNDATION;
    }

    public boolean isEdgePiece() {
        return this == WALL
                || this == HALF_WALL
                || this == DOORWAY
                || this == GATEWAY
                || this == WINDOW
                || this == TRIPLE_WINDOW
                || this == SUPPORT;
    }

    public boolean isWallLike() {
        return isEdgePiece()
                || this == TRI_WALL;
    }

    public boolean isFullWall() {
        return this == WALL
                || this == DOORWAY
                || this == GATEWAY
                || this == WINDOW
                || this == TRIPLE_WINDOW
                || this == TRI_WALL;
    }

    /** Element, ktory konstrukcyjnie moze utrzymac dach/strop. */
    public boolean isRoofSupport() {
        return isFullWall()
                || this == SUPPORT;
    }

    /*
     * HP konstrukcji zalezy tylko od tieru:
     *
     * TWIG   = 100
     * WOOD   = 750
     * COBBLE = 1500
     * STONE  = 2000
     * BRICK  = 3000
     * METAL  = 4000
     * OBSIDIAN = 8000
     */
    public int maxHp(Tier t) {
        return t.baseHp;
    }

    public PieceType next() {
        PieceType[] v = values();
        return v[(ordinal() + 1) % v.length];
    }

    public String edgeKey(int x, int y, int z, int rot) {

        if (isEdgePiece()) {

            switch (rot & 3) {

                case 0:
                    return "H:" + x + ":" + y + ":" + z;

                case 1:
                    return "V:"
                            + (x + STEP)
                            + ":"
                            + y
                            + ":"
                            + z;

                case 2:
                    return "H:"
                            + x
                            + ":"
                            + y
                            + ":"
                            + (z + STEP);

                default:
                    return "V:"
                            + x
                            + ":"
                            + y
                            + ":"
                            + z;
            }
        }

        if (this == FOUNDATION_STAIRS) {

            return "FS:"
                    + x
                    + ":"
                    + y
                    + ":"
                    + z
                    + ":"
                    + (rot & 3);
        }

        if (this == TRI_WALL) {

            return "D"
                    + (rot & 1)
                    + ":"
                    + x
                    + ":"
                    + y
                    + ":"
                    + z;
        }

        return null;
    }

    public static int[] edgeCell(int rot, int i) {

        switch (rot & 3) {

            case 0:
                return new int[]{
                        i,
                        0
                };

            case 1:
                return new int[]{
                        SIZE - 1,
                        i
                };

            case 2:
                return new int[]{
                        i,
                        SIZE - 1
                };

            default:
                return new int[]{
                        0,
                        i
                };
        }
    }

    public static int[] triCell(
            int rot,
            int a,
            int b) {

        switch (rot & 3) {

            case 0:
                return new int[]{
                        a,
                        b
                };

            case 1:
                return new int[]{
                        SIZE - 1 - a,
                        b
                };

            case 2:
                return new int[]{
                        SIZE - 1 - a,
                        SIZE - 1 - b
                };

            default:
                return new int[]{
                        a,
                        SIZE - 1 - b
                };
        }
    }

    public static int[][] hypotenuse(int rot) {

        if ((rot & 1) == 0) {

            return new int[][]{
                    {0, 4},
                    {1, 3},
                    {2, 2},
                    {3, 1},
                    {4, 0}
            };
        }

        return new int[][]{
                {0, 0},
                {1, 1},
                {2, 2},
                {3, 3},
                {4, 4}
        };
    }

    /*
     * =========================================================
     * BLOKI
     * =========================================================
     */

    private static BlockSpec full(
            Tier t,
            int x,
            int y,
            int z) {

        return new BlockSpec(
                x,
                y,
                z,
                t.block,
                t.blockData
        );
    }

    private static BlockSpec frame(
            Tier t,
            int x,
            int y,
            int z) {

        return new BlockSpec(
                x,
                y,
                z,
                t.frame,
                t.frameData
        );
    }

    /*
     * NIEZNISZCZALNA OSLONA POD FUNDAMENTEM.
     *
     * Zawsze COBBLE_WALL niezaleznie od tieru.
     */
    private static BlockSpec foundationWall(
            int x,
            int y,
            int z) {

        return new BlockSpec(
                x,
                y,
                z,
                Material.COBBLESTONE_WALL,
                (byte) 0
        );
    }

    private static BlockSpec slab(
            Tier t,
            int x,
            int y,
            int z) {

        return new BlockSpec(
                x,
                y,
                z,
                t.slab,
                t.slabData
        );
    }

    private static BlockSpec upperSlab(
            Tier t,
            int x,
            int y,
            int z) {

        // W starym API Bukkit bit 0x8 oznacza gorna polowe slaba.
        // Jezeli dany tier nie ma prawdziwego slaba (np. OBSIDIAN),
        // zachowujemy jego material zgodnie z konfiguracja tieru.
        return new BlockSpec(
                x,
                y,
                z,
                t.slab,
                (byte) (t.slabData | 0x8)
        );
    }

    private static BlockSpec stair(
            Tier t,
            int x,
            int y,
            int z,
            int rot) {

        Material material;

        switch (t) {

            case COBBLESTONE:
                material =
                        Material.COBBLESTONE_STAIRS;
                break;

            case STONE:
                material =
                        Material.STONE_BRICK_STAIRS;
                break;

            case BRICK:
                material =
                        Material.BRICK_STAIRS;
                break;

            case METAL:
                material =
                        Material.QUARTZ_STAIRS;
                break;

            case OBSIDIAN:
                // MC 1.8 nie ma obsydianowych schodow, wiec najwyzszy tier
                // zachowuje geometrie schodow jako pelne bloki obsydianu.
                material =
                        Material.OBSIDIAN;
                break;

            default:
                material =
                        Material.OAK_STAIRS;
                break;
        }

        byte data;

        switch (rot & 3) {

            case 0:
                data = 2;
                break;

            case 1:
                data = 1;
                break;

            case 2:
                data = 3;
                break;

            default:
                data = 0;
                break;
        }

        return new BlockSpec(
                x,
                y,
                z,
                material,
                data
        );
    }

    /**
     * Schodek wspornika Podpory.
     *
     * Lewa i prawa strona sa lustrzane i zawsze patrza DO SRODKA otworu:
     * - wall rot 0/2 biegnie po X: lewy EAST, prawy WEST,
     * - wall rot 1/3 biegnie po Z: lewy SOUTH, prawy NORTH.
     *
     * Gorny schodek jest upside-down, dolny normalny. Daje to dokladnie
     * taki nawias/wspornik jak na referencyjnym screenie.
     */
    private static BlockSpec supportStair(
            Tier t,
            int x,
            int y,
            int z,
            int wallRot,
            boolean left,
            boolean topHalf) {

        BlockSpec base = stair(t, x, y, z, 0);

        byte facing;
        if ((wallRot & 1) == 0) {
            facing = (byte) (left ? 0 : 1); // EAST / WEST
        } else {
            facing = (byte) (left ? 2 : 3); // SOUTH / NORTH
        }

        if (topHalf) {
            facing = (byte) (facing | 0x4);
        }

        return new BlockSpec(
                x,
                y,
                z,
                base.mat,
                facing
        );
    }

    /*
     * =========================================================
     * GENEROWANIE KONSTRUKCJI
     * =========================================================
     */

    public List<BlockSpec> blocks(
            Tier t,
            int x,
            int y,
            int z,
            int rot) {

        List<BlockSpec> out =
                new ArrayList<BlockSpec>();

        switch (this) {

            /*
             * =================================================
             * FUNDAMENT / DACH
             * =================================================
             */

            case FOUNDATION:
            case ROOF:

                /*
                 * Gorna powierzchnia 5x5.
                 */
                for (int dx = 0;
                     dx < SIZE;
                     dx++) {

                    for (int dz = 0;
                         dz < SIZE;
                         dz++) {

                        boolean border =
                                dx == 0
                                        || dz == 0
                                        || dx == SIZE - 1
                                        || dz == SIZE - 1;

                        out.add(
                                border

                                        ? frame(
                                        t,
                                        x + dx,
                                        y,
                                        z + dz)

                                        : full(
                                        t,
                                        x + dx,
                                        y,
                                        z + dz)
                        );
                    }
                }

                /*
                 * Dol tylko dla fundamentu.
                 */
                if (this == FOUNDATION) {

                    int foundationHeight =
                            (rot & 3) + 2;

                    /*
                     * =========================================
                     * TWIG / HAY
                     * =========================================
                     *
                     * Nie ma COBBLE_WALL.
                     * Sa tylko narozne LOG-i.
                     */
                    if (t == Tier.TWIG) {

                        for (int dy = 1;
                             dy <= foundationHeight;
                             dy++) {

                            int yy =
                                    y - dy;

                            out.add(
                                    frame(
                                            t,
                                            x,
                                            yy,
                                            z)
                            );

                            out.add(
                                    frame(
                                            t,
                                            x + SIZE - 1,
                                            yy,
                                            z)
                            );

                            out.add(
                                    frame(
                                            t,
                                            x,
                                            yy,
                                            z + SIZE - 1)
                            );

                            out.add(
                                    frame(
                                            t,
                                            x + SIZE - 1,
                                            yy,
                                            z + SIZE - 1)
                            );
                        }

                    } else {

                        /*
                         * =====================================
                         * WOOD+
                         * =====================================
                         *
                         * Narozniki:
                         * LOG
                         *
                         * Pomiedzy naroznikami:
                         * COBBLE_WALL
                         *
                         * COBBLE_WALL pozostaje taki sam
                         * dla WOOD / COBBLE / STONE / METAL.
                         */
                        for (int dy = 1;
                             dy <= foundationHeight;
                             dy++) {

                            int yy =
                                    y - dy;

                            for (int i = 0;
                                 i < SIZE;
                                 i++) {

                                /*
                                 * NORTH
                                 */
                                out.add(
                                        (i == 0
                                                || i == SIZE - 1)

                                                ? frame(
                                                t,
                                                x + i,
                                                yy,
                                                z)

                                                : foundationWall(
                                                x + i,
                                                yy,
                                                z)
                                );

                                /*
                                 * SOUTH
                                 */
                                out.add(
                                        (i == 0
                                                || i == SIZE - 1)

                                                ? frame(
                                                t,
                                                x + i,
                                                yy,
                                                z + SIZE - 1)

                                                : foundationWall(
                                                x + i,
                                                yy,
                                                z + SIZE - 1)
                                );

                                /*
                                 * WEST + EAST
                                 *
                                 * Naroznikow tutaj drugi raz
                                 * nie dodajemy.
                                 */
                                if (i > 0
                                        && i < SIZE - 1) {

                                    out.add(
                                            foundationWall(
                                                    x,
                                                    yy,
                                                    z + i)
                                    );

                                    out.add(
                                            foundationWall(
                                                    x + SIZE - 1,
                                                    yy,
                                                    z + i)
                                    );
                                }
                            }
                        }
                    }
                }

                break;

            /*
             * =================================================
             * TROJKATNE FUNDAMENTY / DACHY
             * =================================================
             */

            case TRI_FOUNDATION:
            case TRI_ROOF:

                for (int a = 0;
                     a < SIZE;
                     a++) {

                    for (int b = 0;
                         a + b <= SIZE - 1;
                         b++) {

                        int[] c =
                                triCell(
                                        rot,
                                        a,
                                        b
                                );

                        boolean border =
                                a == 0
                                        || b == 0
                                        || a + b == SIZE - 1;

                        out.add(
                                border

                                        ? frame(
                                        t,
                                        x + c[0],
                                        y,
                                        z + c[1])

                                        : full(
                                        t,
                                        x + c[0],
                                        y,
                                        z + c[1])
                        );
                    }
                }

                break;

            /*
             * =================================================
             * SCIANY
             * =================================================
             */

            case WALL:
            case HALF_WALL:
            case DOORWAY:
            case GATEWAY:
            case WINDOW:
            case TRIPLE_WINDOW:
            case SUPPORT:

                for (int i = 0;
                     i < SIZE;
                     i++) {

                    int[] c =
                            edgeCell(
                                    rot,
                                    i
                            );

                    int wx =
                            x + c[0];

                    int wz =
                            z + c[1];

                    /*
                     * =========================================
                     * FULL WALL
                     * =========================================
                     */
                    if (this == SUPPORT) {

                        /*
                         * Podpora 1:1 jak na screenie:
                         * - dwa pionowe slupy LOG po bokach,
                         * - pelna belka u gory,
                         * - po LEWEJ dwa schody skierowane do srodka,
                         * - po PRAWEJ dwa lustrzane schody skierowane do srodka,
                         * - dolny schodek normalny, gorny upside-down.
                         *
                         * Same schody sa normalnymi blokami konstrukcji, wiec
                         * bicie/kopanie SCHODOW zadaje damage calej Podporze.
                         * LOG-i dalej sa tylko rama i nie przekazuja damage.
                         */
                        if (i == 0 || i == SIZE - 1) {
                            for (int l = 0; l < HEIGHT; l++) {
                                out.add(frame(t, wx, y + l, wz));
                            }
                        } else {
                            // Pelna gorna belka miedzy slupami.
                            out.add(full(t, wx, y + HEIGHT - 1, wz));

                            if (i == 1) {
                                out.add(
                                        supportStair(
                                                t,
                                                wx,
                                                y + 2,
                                                wz,
                                                rot,
                                                true,
                                                false)
                                );
                                out.add(
                                        supportStair(
                                                t,
                                                wx,
                                                y + 3,
                                                wz,
                                                rot,
                                                true,
                                                true)
                                );
                            } else if (i == SIZE - 2) {
                                out.add(
                                        supportStair(
                                                t,
                                                wx,
                                                y + 2,
                                                wz,
                                                rot,
                                                false,
                                                false)
                                );
                                out.add(
                                        supportStair(
                                                t,
                                                wx,
                                                y + 3,
                                                wz,
                                                rot,
                                                false,
                                                true)
                                );
                            }
                        }

                    } else if (this == WALL) {

                        for (int l = 0;
                             l < HEIGHT;
                             l++) {

                            boolean border =
                                    i == 0
                                            || i == SIZE - 1
                                            || l == 0
                                            || l == HEIGHT - 1;

                            out.add(
                                    border

                                            ? frame(
                                            t,
                                            wx,
                                            y + l,
                                            wz)

                                            : full(
                                            t,
                                            wx,
                                            y + l,
                                            wz)
                            );
                        }

                        /*
                         * =========================================
                         * HALF WALL
                         * =========================================
                         */
                    } else if (
                            this == HALF_WALL) {

                        /*
                         * Rust-style half wall / embrasure:
                         * - pionowe LOG-i po bokach na cala wysokosc,
                         * - pozioma belka LOG u gory,
                         * - dolna czesc z materialu aktualnego tieru,
                         * - szczelina na srodku,
                         * - gorna wypelniona czesc pod belka.
                         *
                         * Geometria jest identyczna dla kazdego tieru;
                         * upgrade zmienia tylko wypelnienie przez full(t,...).
                         */
                        if (i == 0 || i == SIZE - 1) {
                            for (int l = 0; l < HEIGHT; l++) {
                                out.add(frame(t, wx, y + l, wz));
                            }
                        } else {
                            // Dolna czesc sciany.
                            out.add(full(t, wx, y, wz));
                            out.add(full(t, wx, y + 1, wz));

                            /*
                             * Slab jest tylko na srodkowej krawedzi szczeliny.
                             * Gorna czesc Half-walla pozostaje normalnym, pelnym
                             * blokiem aktualnego tieru - nie robimy tam slaba.
                             */
                            out.add(slab(t, wx, y + 2, wz));
                            out.add(full(t, wx, y + 3, wz));

                            // Gorna rama jak na pozostalych konstrukcjach.
                            out.add(frame(t, wx, y + 4, wz));
                        }

                        /*
                         * =========================================
                         * DOORWAY
                         * =========================================
                         */
                    } else if (
                            this == DOORWAY || this == GATEWAY) {

                        for (int l = 0;
                             l < HEIGHT;
                             l++) {

                            if (i == SIZE / 2
                                    && (l == 1
                                    || l == 2)) {

                                if (this == DOORWAY) {
                                    byte doorData = (byte) (((rot + 3) & 3) | (l == 2 ? 8 : 0));

                                    out.add(
                                            new BlockSpec(
                                                    wx,
                                                    y + l,
                                                    wz,
                                                    Material.IRON_DOOR,
                                                    doorData)
                                    );
                                } else {
                                    // Dwa plotki jeden nad drugim, identyczny otwor jak Doorway.
                                    // Kierunek jest taki sam jak dla drzwi, dzieki czemu oba gate'y
                                    // otwieraja przejscie prostopadle do sciany.
                                    byte gateData = (byte) ((rot + 3) & 3);
                                    out.add(
                                            new BlockSpec(
                                                    wx,
                                                    y + l,
                                                    wz,
                                                    Material.OAK_FENCE_GATE,
                                                    gateData)
                                    );
                                }

                            } else {

                                boolean border =
                                        i == 0
                                                || i == SIZE - 1
                                                || l == 0
                                                || l == HEIGHT - 1;

                                out.add(
                                        border

                                                ? frame(
                                                t,
                                                wx,
                                                y + l,
                                                wz)

                                                : full(
                                                t,
                                                wx,
                                                y + l,
                                                wz)
                                );
                            }
                        }

                        /*
                         * =========================================
                         * WINDOW
                         * =========================================
                         */
                    } else if (this == WINDOW) {

                        /*
                         * Sciana z pojedynczym oknem:
                         * rama 5x5, srodek wypelniony tierem i jedno szklo
                         * dokladnie w centrum.
                         */
                        for (int l = 0;
                             l < HEIGHT;
                             l++) {

                            boolean border =
                                    i == 0
                                            || i == SIZE - 1
                                            || l == 0
                                            || l == HEIGHT - 1;

                            if (border) {
                                out.add(frame(t, wx, y + l, wz));
                            } else if (i == SIZE / 2
                                    && l == HEIGHT / 2) {
                                out.add(
                                        new BlockSpec(
                                                wx,
                                                y + l,
                                                wz,
                                                Material.GLASS,
                                                (byte) 0)
                                );
                            } else {
                                out.add(full(t, wx, y + l, wz));
                            }
                        }

                    } else {

                        /*
                         * Sciana z potrojnym oknem jak na screenie:
                         * - boczne pionowe LOG-i,
                         * - material tieru nad i pod oknem,
                         * - trzy szyby obok siebie w srodkowym rzedzie,
                         * - gorna/dolna krawedz dalej zamknieta normalna sciana.
                         */
                        for (int l = 0;
                             l < HEIGHT;
                             l++) {

                            boolean sideFrame =
                                    i == 0 || i == SIZE - 1;

                            if (sideFrame) {
                                out.add(frame(t, wx, y + l, wz));
                            } else if (l == HEIGHT / 2) {
                                out.add(
                                        new BlockSpec(
                                                wx,
                                                y + l,
                                                wz,
                                                Material.GLASS,
                                                (byte) 0)
                                );
                            } else {
                                out.add(full(t, wx, y + l, wz));
                            }
                        }
                    }
                }

                break;

            /*
             * =================================================
             * TRI WALL
             * =================================================
             */

            case TRI_WALL:

                for (int[] c :
                        hypotenuse(rot)) {

                    for (int l = 0;
                         l < HEIGHT;
                         l++) {

                        boolean border =
                                l == 0
                                        || l == HEIGHT - 1
                                        || c[0] == 0
                                        || c[0] == SIZE - 1;

                        out.add(
                                border

                                        ? frame(
                                        t,
                                        x + c[0],
                                        y + l,
                                        z + c[1])

                                        : full(
                                        t,
                                        x + c[0],
                                        y + l,
                                        z + c[1])
                        );
                    }
                }

                break;

            /*
             * =================================================
             * SCHODY FUNDAMENTOWE
             * =================================================
             */

            case FOUNDATION_STAIRS:

                for (int depth = 1;
                     depth <= 3;
                     depth++) {

                    /*
                     * Gorny stopien ma byc DOKLADNIE na wysokosci
                     * gornej powierzchni fundamentu. Kolejne stopnie
                     * schodza w dol od jego krawedzi. Nie przesuwamy
                     * calego modelu wzgledem wysokosci terenu.
                     */
                    int sy =
                            y - (depth - 1);

                    for (int i = 0;
                         i < SIZE;
                         i++) {

                        int sx;
                        int sz;

                        switch (rot & 3) {

                            case 0:

                                sx =
                                        x + i;

                                sz =
                                        z - depth;

                                break;

                            case 1:

                                sx =
                                        x
                                                + SIZE
                                                - 1
                                                + depth;

                                sz =
                                        z + i;

                                break;

                            case 2:

                                sx =
                                        x + i;

                                sz =
                                        z
                                                + SIZE
                                                - 1
                                                + depth;

                                break;

                            default:

                                sx =
                                        x - depth;

                                sz =
                                        z + i;

                                break;
                        }

                        /*
                         * Boki schodow = LOG.
                         */
                        if (i == 0
                                || i == SIZE - 1) {

                            out.add(
                                    frame(
                                            t,
                                            sx,
                                            sy,
                                            sz)
                            );

                        } else {

                            out.add(
                                    stair(
                                            t,
                                            sx,
                                            sy,
                                            sz,
                                            rot)
                            );
                        }
                    }
                }

                break;

            /*
             * =================================================
             * STARE SCHODY
             * =================================================
             */

            case STAIRS:

                /*
                 * Zwykle schody zajmuja srodkowe 3x3 fundamentu 5x5.
                 * Start spirali jest przesuniety na LEWA strone wzgledem
                 * wejscia/doorwaya. Srodek wejscia zostaje wolny, dzieki czemu
                 * po otwarciu drzwi gracz moze normalnie wejsc do srodka i dopiero
                 * potem wejsc na schody. Calosc nadal miesci sie w wewnetrznym 3x3.
                 */
                for (int l = 0;
                     l < 4;
                     l++) {

                    out.add(
                            full(
                                    t,
                                    x + 2,
                                    y + l,
                                    z + 2)
                    );
                }

                /*
                 * Ostatnie pole spirali wypada dokladnie na srodku krawedzi
                 * wejscia (dla kazdej rotacji). Wczesniej bylo wypelniane
                 * pelnymi blokami do wysokosci 4 i robilo z hay bale sciane
                 * zaraz za doorwayem. Zostawiamy to pole calkowicie puste:
                 * gracz wchodzi przez doorway i ma wolny blok, po czym moze
                 * od razu skrecic w lewo na pierwszy stopien schodow.
                 *
                 * k=0..6 zachowuje cala spirale i najwyzszy pol-stopien,
                 * ktory nadal pozwala wejsc na poziom wyzej.
                 */
                for (int k = 0;
                     k < 7;
                     k++) {

                    int[] c =
                            RING[
                                    (rot * 2 + 2 + k)
                                            % 8
                                    ];

                    int n =
                            (k + 1) / 2;

                    int stairX = x + 1 + c[0];
                    int stairZ = z + 1 + c[1];

                    /*
                     * Wczesniej kazdy wyzszy stopien byl wypelniany pelna
                     * kolumna od ziemi, przez co prawa/dolna strona schodow
                     * robila sie wielkim blokiem i marnowala miejsce.
                     *
                     * Zostawiamy tylko najwyzszy potrzebny blok pod stopniem.
                     * Geometria chodzenia zostaje taka sama, ale przestrzen pod
                     * wyzszymi stopniami jest otwarta.
                     */
                    if (n > 0) {
                        out.add(
                                full(
                                        t,
                                        stairX,
                                        y + n - 1,
                                        stairZ)
                        );
                    }

                    if ((k + 1) % 2 == 1) {

                        out.add(
                                slab(
                                        t,
                                        stairX,
                                        y + n,
                                        stairZ)
                        );
                    }
                }

                break;

            default:
                break;
        }

        return out;
    }
}
