package pl.rustbuild.model;

import pl.rustbuild.*;
import pl.rustbuild.listener.*;
import pl.rustbuild.manager.*;
import pl.rustbuild.model.*;
import pl.rustbuild.build.*;
import pl.rustbuild.util.*;
import pl.rustbuild.command.*;

import org.bukkit.Material;
import org.bukkit.block.data.BlockData;
import pl.rustbuild.util.BlockDataUtil;

/** Pojedynczy blok nalezacy do konstrukcji (wspolrzedne swiata). */
public final class BlockSpec {
    public final int x, y, z;
    public final Material mat;
    public final byte data;

    public BlockSpec(int x, int y, int z, Material mat, byte data) {
        this.x = x;
        this.y = y;
        this.z = z;
        this.mat = mat;
        this.data = data;
    }

    public BlockData blockData() {
        return BlockDataUtil.fromLegacy(mat, data);
    }
}
