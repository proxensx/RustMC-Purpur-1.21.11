package pl.rustbuild.build;

import pl.rustbuild.*;
import pl.rustbuild.listener.*;
import pl.rustbuild.manager.*;
import pl.rustbuild.model.*;
import pl.rustbuild.build.*;
import pl.rustbuild.util.*;
import pl.rustbuild.command.*;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;

/** Ghost preview: co 2 ticki pokazuje graczowi z Building Plan zielone/czerwone szklane bloki. */
public final class PreviewTask extends BukkitRunnable {
    private final RustBuildPlugin plugin;
    private int actionBarTick = 0;

    public PreviewTask(RustBuildPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public void run() {
        actionBarTick++;
        for (Player p : Bukkit.getOnlinePlayers()) {
            PlayerState st = plugin.state(p);

            if (!RustBuildPlugin.isPlan(p.getInventory().getItemInMainHand())) {
                if (!st.ghost.isEmpty()) plugin.clearGhost(p, st);
                st.lastSig = "";
                // Czyscimy actionbar TYLKO raz, jezeli to nasz HUD planu byl widoczny.
                // Wczesniej wysylalismy pusty actionbar co 2 ticki, przez co kasowalismy
                // m.in. pasek HP konstrukcji wysylany podczas uderzania.
                if (st.buildHudVisible) {
                    ActionBar.send(p, "");
                    st.buildHudVisible = false;
                }
                continue;
            }

            // Staly HUD planu budowy. Odswiezamy co 10 tickow, zeby napis
            // byl caly czas widoczny, ale nie nadpisywal natychmiast komunikatow
            // o dropie / bledach budowania.
            if (actionBarTick % 5 == 0) {
                ActionBar.send(p,
                        ChatColor.GOLD + "Budujesz "
                                + ChatColor.YELLOW + st.piece.label.toUpperCase()
                                + ChatColor.DARK_GRAY + " | "
                                + ChatColor.GRAY + "Koszt: "
                                + ChatColor.WHITE + st.piece.cost + "x "
                                + ChatColor.GOLD + "DREWNO");
                st.buildHudVisible = true;
            }

            Placement pl = plugin.placer().resolve(p, st);
            long now = System.currentTimeMillis();

            if (pl == null) {
                // Przy przejezdzaniu celownikiem przez krawedz raycast moze
                // zgubic socket na pojedynczy update. Zostawiamy stary preview
                // przez 300ms zamiast robic remove/spawn i efekt stroboskopu.
                if (!st.ghostDisplays.isEmpty()
                        && now - st.lastGhostTargetAt <= 300L) {
                    continue;
                }

                if (!st.ghostDisplays.isEmpty()) {
                    plugin.clearGhost(p, st);
                }
                st.lastSig = "none";
                continue;
            }

            st.lastGhostTargetAt = now;
            String sig = pl.signature();

            if (sig.equals(st.lastSig)) continue;

            st.age = 0;
            st.lastSig = sig;
            plugin.showGhost(p, st, pl);
        }
    }
}