package pl.rustbuild.model;

import pl.rustbuild.*;
import pl.rustbuild.listener.*;
import pl.rustbuild.manager.*;
import pl.rustbuild.model.*;
import pl.rustbuild.build.*;
import pl.rustbuild.util.*;
import pl.rustbuild.command.*;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Postawiony element budowli. Tu zyje HP; pozniej dojdzie tu m.in. przypisanie do TC. */
public final class Structure {
    public final int id;
    public final PieceType type;
    public Tier tier;
    public final String world;
    public final int x, y, z, rot;
    public final UUID owner;
    public final String edgeKey;
    public int hp;
    public int refundBase;
    public int maxHp;
    /** klucz pozycji -> blok */
    public final Map<Long, BlockSpec> blocks = new LinkedHashMap<Long, BlockSpec>();

    public Structure(int id, PieceType type, Tier tier, String world, int x, int y, int z, int rot,
                     UUID owner, String edgeKey) {
        this.id = id;
        this.type = type;
        this.tier = tier;
        this.world = world;
        this.x = x;
        this.y = y;
        this.z = z;
        this.rot = rot;
        this.owner = owner;
        this.edgeKey = edgeKey;
    }
}
