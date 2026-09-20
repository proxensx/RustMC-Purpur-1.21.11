package pl.rustbuild.build;

import pl.rustbuild.*;
import pl.rustbuild.listener.*;
import pl.rustbuild.manager.*;
import pl.rustbuild.model.*;
import pl.rustbuild.build.*;
import pl.rustbuild.util.*;
import pl.rustbuild.command.*;
import org.bukkit.Location;
import java.util.List;
public final class PreviewSafety {
    private PreviewSafety() {}
    public static boolean near(Location feet,int x,int y,int z) {
        return feet.getY()+2.5>y && feet.getY()-.5<y+1
            && feet.getX()>x-1.4 && feet.getX()<x+2.4
            && feet.getZ()>z-1.4 && feet.getZ()<z+2.4;
    }
    public static boolean near(Location feet,List<BlockSpec> blocks) {
        for(BlockSpec b:blocks) if(near(feet,b.x,b.y,b.z)) return true;
        return false;
    }
}
