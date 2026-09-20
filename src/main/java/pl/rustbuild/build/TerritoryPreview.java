package pl.rustbuild.build;

import pl.rustbuild.*;
import pl.rustbuild.listener.*;
import pl.rustbuild.manager.*;
import pl.rustbuild.model.*;
import pl.rustbuild.build.*;
import pl.rustbuild.util.*;
import pl.rustbuild.command.*;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;
import java.util.*;

/** Private particles: no world blocks or collision changes. */
public final class TerritoryPreview extends BukkitRunnable {
    private final RustBuildPlugin plugin;
    public TerritoryPreview(RustBuildPlugin plugin) { this.plugin=plugin; }
    public void run() {
        int radius=Math.max(1,Math.min(128,plugin.getConfig().getInt("tool-cupboard.radius",30)));
        for(Player p:Bukkit.getOnlinePlayers()) {
            if(!RustBuildPlugin.isHammer(p.getInventory().getItemInMainHand())) continue;
            for(Location c:plugin.cupboards().locations()) {
                if(!c.getWorld().equals(p.getWorld()) || c.distanceSquared(p.getLocation())>(radius+24)*(radius+24)) continue;
                // Horizontal cross-section of the spherical TC region at the player's feet.
                double dy=p.getLocation().getY()-c.getY();
                if(Math.abs(dy)>=radius) continue;
                double r=Math.sqrt(radius*radius-dy*dy);
                for(int i=0;i<120;i++) {
                    double a=Math.PI*2*i/120;
                    Location point=new Location(c.getWorld(),c.getX()+Math.cos(a)*r,p.getLocation().getY()+.15,c.getZ()+Math.sin(a)*r);
                    if(point.distanceSquared(p.getLocation())<48*48) p.spawnParticle(Particle.HAPPY_VILLAGER, point, 1, 0, 0, 0, 0);
                }
            }
        }
    }
}
