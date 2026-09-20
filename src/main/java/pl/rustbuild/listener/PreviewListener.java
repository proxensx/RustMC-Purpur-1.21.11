package pl.rustbuild.listener;

import pl.rustbuild.*;
import pl.rustbuild.listener.*;
import pl.rustbuild.manager.*;
import pl.rustbuild.model.*;
import pl.rustbuild.build.*;
import pl.rustbuild.util.*;
import pl.rustbuild.command.*;
import org.bukkit.Location;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
public final class PreviewListener implements Listener {
    private final RustBuildPlugin plugin;
    public PreviewListener(RustBuildPlugin plugin){this.plugin=plugin;}
    @EventHandler(ignoreCancelled=true)
    public void move(PlayerMoveEvent e) {
        if(e.getTo()==null) return;
        PlayerState s=plugin.state(e.getPlayer());
        for(Location l:s.ghost) if(!l.getWorld().equals(e.getTo().getWorld()) || PreviewSafety.near(e.getTo(),l.getBlockX(),l.getBlockY(),l.getBlockZ())) {
            plugin.clearGhost(e.getPlayer(),s);s.lastSig="";break;
        }
    }
    @EventHandler public void held(PlayerItemHeldEvent e) {
        PlayerState s=plugin.state(e.getPlayer());plugin.clearGhost(e.getPlayer(),s);s.lastSig="";
    }
}
