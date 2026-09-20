package pl.rustbuild.model;

import pl.rustbuild.*;
import pl.rustbuild.listener.*;
import pl.rustbuild.manager.*;
import pl.rustbuild.model.*;
import pl.rustbuild.build.*;
import pl.rustbuild.util.*;
import pl.rustbuild.command.*;

import java.util.List;

/** Wynik rozwiazania "gdzie i jak postawilby sie element" - uzywane przez ghost i przez stawianie. */
public final class Placement {
    public final PieceType type;
    public final Tier tier;
    public final String world;
    public final int x, y, z, rot;
    public final List<BlockSpec> blocks;
    public final String edgeKey;
    public boolean valid = true;
    public String reason = "";

    public Placement(PieceType type, Tier tier, String world, int x, int y, int z, int rot) {
        this.type = type;
        this.tier = tier;
        this.world = world;
        this.x = x;
        this.y = y;
        this.z = z;
        this.rot = rot;
        this.blocks = type.blocks(tier, x, y, z, rot);
        this.edgeKey = type.edgeKey(x, y, z, rot);
    }

    public void fail(String why) {
        valid = false;
        reason = why;
    }

    public String signature() {
        return type + ":" + tier + ":" + x + "," + y + "," + z + "," + rot + ":" + valid + ":" + reason;
    }
}