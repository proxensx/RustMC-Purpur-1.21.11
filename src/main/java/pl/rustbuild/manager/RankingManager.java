package pl.rustbuild.manager;

import io.papermc.paper.scoreboard.numbers.NumberFormat;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.Style;
import pl.rustbuild.RustBuildPlugin;
import pl.rustbuild.build.Placer;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.projectiles.ProjectileSource;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;

import java.io.File;
import java.io.IOException;
import java.util.*;
import pl.rustbuild.util.Text;

public final class RankingManager implements Listener, CommandExecutor, TabCompleter {
    private static final int START_RATING = 1000;
    private static final long ASSIST_WINDOW = 15000L;
    private static final long GUARD_DEATH_WINDOW = 5000L;
    private final RustBuildPlugin plugin;
    private final File file;
    private final YamlConfiguration data;
    private final Map<UUID, Stat> stats = new HashMap<UUID, Stat>();
    private final Map<UUID, Map<UUID, Long>> attackers = new HashMap<UUID, Map<UUID, Long>>();
    private final Set<UUID> forcedSelfKills = new HashSet<UUID>();
    private final Map<UUID, Long> guardHits = new HashMap<UUID, Long>();
    private final Map<UUID, Scoreboard> personalBoards = new HashMap<UUID, Scoreboard>();

    public RankingManager(RustBuildPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "ranking.yml");
        this.data = YamlConfiguration.loadConfiguration(file);
        load();
        new BukkitRunnable() {
            @Override public void run() { refreshTab(); }
        }.runTaskTimer(plugin, 20L, 40L);
    }

    private void load() {
        if (!data.isConfigurationSection("players")) return;
        for (String key : data.getConfigurationSection("players").getKeys(false)) {
            try {
                UUID id = UUID.fromString(key);
                String base = "players." + key + ".";
                Stat s = new Stat();
                s.name = data.getString(base + "name", "?");
                s.kills = data.getInt(base + "kills", 0);
                s.deaths = data.getInt(base + "deaths", 0);
                s.assists = data.getInt(base + "assists", 0);
                s.rating = data.getInt(base + "rating", START_RATING);
                stats.put(id, s);
            } catch (Exception ignored) {}
        }
    }

    public void save() {
        for (Map.Entry<UUID, Stat> e : stats.entrySet()) {
            String base = "players." + e.getKey().toString() + ".";
            Stat s = e.getValue();
            data.set(base + "name", s.name);
            data.set(base + "kills", s.kills);
            data.set(base + "deaths", s.deaths);
            data.set(base + "assists", s.assists);
            data.set(base + "rating", s.rating);
        }
        try { data.save(file); } catch (IOException ex) { plugin.getLogger().warning("Nie mozna zapisac ranking.yml: " + ex.getMessage()); }
    }

    private Stat stat(Player p) {
        return stat(p.getUniqueId(), p.getName());
    }

    private Stat stat(UUID id, String name) {
        Stat s = stats.get(id);
        if (s == null) { s = new Stat(); stats.put(id, s); }
        if (name != null && !name.isEmpty()) s.name = name;
        return s;
    }

    @EventHandler public void onJoin(PlayerJoinEvent e) {
        stat(e.getPlayer());
        Bukkit.getScheduler().runTaskLater(
                plugin,
                new Runnable() {
                    public void run() {
                        ensurePersonalBoard(e.getPlayer());
                        refreshTab();
                    }
                },
                5L
        );
    }
    @EventHandler public void onQuit(PlayerQuitEvent e) {
        attackers.remove(e.getPlayer().getUniqueId());
        forcedSelfKills.remove(e.getPlayer().getUniqueId());
        guardHits.remove(e.getPlayer().getUniqueId());
        personalBoards.remove(e.getPlayer().getUniqueId());
        save();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof Player)) return;
        Player victim = (Player)e.getEntity();
        Player damager = resolvePlayer(e.getDamager());
        if (damager == null || damager.getUniqueId().equals(victim.getUniqueId())) return;

        // A real player hit takes ownership away from a station guard so a
        // later fall/environmental death is not incorrectly charged to the NPC.
        guardHits.remove(victim.getUniqueId());
        Map<UUID, Long> map = attackers.get(victim.getUniqueId());
        if (map == null) { map = new HashMap<UUID, Long>(); attackers.put(victim.getUniqueId(), map); }
        map.put(damager.getUniqueId(), System.currentTimeMillis());
    }

    private Player resolvePlayer(Entity e) {
        if (e instanceof Player) return (Player)e;
        if (e instanceof Arrow) {
            ProjectileSource src = ((Arrow)e).getShooter();
            if (src instanceof Player) return (Player)src;
        }
        return null;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDeath(PlayerDeathEvent e) {
        Player victim = e.getEntity();

        // Gdy sleeper został zabity podczas nieobecności gracza, ranking i drop
        // zostały już rozliczone przy zniszczeniu offline body. Ta śmierć po
        // ponownym wejściu służy tylko do normalnego ekranu respawnu.
        if (plugin.sleepers() != null && plugin.sleepers().consumeJoinDeath(victim.getUniqueId())) {
            e.setDeathMessage(null);
            attackers.remove(victim.getUniqueId());
            guardHits.remove(victim.getUniqueId());
            save();
            refreshTab();
            return;
        }

        Stat vs = stat(victim);
        vs.deaths++;

        // Wlasne /kill zawsze liczy sie jako samobojstwo z kara -10,
        // nawet jesli gracz byl chwile wczesniej trafiony przez innego gracza.
        if (forcedSelfKills.remove(victim.getUniqueId())) {
            int oldRating = vs.rating;
            vs.rating = Math.max(0, vs.rating - 10);
            int lost = oldRating - vs.rating;

            e.setDeathMessage(
                    ChatColor.DARK_GRAY + "[" + ChatColor.RED + "KILL" + ChatColor.DARK_GRAY + "] "
                            + ChatColor.WHITE + victim.getName()
                            + ChatColor.GRAY + " uzyl /kill "
                            + ChatColor.RED + "-" + lost + " rankingu"
            );

            attackers.remove(victim.getUniqueId());
            guardHits.remove(victim.getUniqueId());
            save();
            refreshTab();
            return;
        }

        Player killer = victim.getKiller();
        Long lastGuardHit = guardHits.remove(victim.getUniqueId());
        long latestPlayerHit = latestAttackerHit(victim.getUniqueId());
        if (lastGuardHit != null
                && System.currentTimeMillis() - lastGuardHit <= GUARD_DEATH_WINDOW
                && lastGuardHit >= latestPlayerHit) {
            int oldRating = vs.rating;
            vs.rating = Math.max(0, vs.rating - 16);
            int lost = oldRating - vs.rating;

            e.setDeathMessage(
                    ChatColor.DARK_GRAY + "[" + ChatColor.RED + "KILL" + ChatColor.DARK_GRAY + "] "
                            + ChatColor.WHITE + "Gracz " + victim.getName()
                            + ChatColor.GRAY + " zginal od ochroniarza "
                            + ChatColor.RED + "-" + lost + " rankingu"
            );

            attackers.remove(victim.getUniqueId());
            save();
            refreshTab();
            return;
        }

        if (killer == null || killer.getUniqueId().equals(victim.getUniqueId())) {
            e.setDeathMessage(ChatColor.DARK_GRAY + "[" + ChatColor.RED + "X" + ChatColor.DARK_GRAY + "] " + ChatColor.GRAY + victim.getName() + " zginal.");
            attackers.remove(victim.getUniqueId()); save(); refreshTab(); return;
        }

        Stat ks = stat(killer); ks.kills++;
        int oldK = ks.rating, oldV = vs.rating;
        double expectedK = 1.0 / (1.0 + Math.pow(10.0, (oldV - oldK) / 400.0));
        int delta = Math.max(8, (int)Math.round(32.0 * (1.0 - expectedK)));
        ks.rating += delta;
        vs.rating = Math.max(0, vs.rating - delta);

        Player assist = findAssist(victim, killer);
        String assistText = "";
        if (assist != null) {
            stat(assist).assists++;
            assistText = ChatColor.DARK_GRAY + " | " + ChatColor.YELLOW + "Asysta: " + ChatColor.WHITE + assist.getName();
        }
        e.setDeathMessage(ChatColor.DARK_GRAY + "[" + ChatColor.RED + "KILL" + ChatColor.DARK_GRAY + "] "
                + ChatColor.WHITE + killer.getName() + " " + ChatColor.GREEN + "+" + delta
                + ChatColor.GRAY + " zabil "
                + ChatColor.WHITE + victim.getName() + " " + ChatColor.RED + "-" + delta
                + assistText);
        attackers.remove(victim.getUniqueId()); save(); refreshTab();
    }

    /**
     * Zapamietuje ostatnie trafienie przez ochroniarza Stacji Benzynowej.
     * Jesli gracz umrze w ciagu kilku sekund bez player-killera, dostaje
     * osobny komunikat i kare -16 rankingu.
     */
    public void markGuardHit(Player player) {
        if (player == null) return;
        guardHits.put(player.getUniqueId(), System.currentTimeMillis());
    }

    /**
     * Oznacza nastepna smierc gracza jako wykonana przez nasze /kill.
     * RankingManager rozliczy wtedy -10 i nie przyzna killa ostatniemu attackerowi.
     */
    public void markSelfKill(Player player) {
        if (player == null) return;
        forcedSelfKills.add(player.getUniqueId());
    }

    /** Rozlicza zabicie gracza, który był offline jako sleeper. */
    public void recordOfflineKill(UUID victimId, String victimName, Player killer) {
        if (victimId == null || killer == null) return;

        Stat vs = stat(victimId, victimName);
        Stat ks = stat(killer);
        vs.deaths++;
        ks.kills++;

        int oldK = ks.rating, oldV = vs.rating;
        double expectedK = 1.0 / (1.0 + Math.pow(10.0, (oldV - oldK) / 400.0));
        int delta = Math.max(8, (int)Math.round(32.0 * (1.0 - expectedK)));
        ks.rating += delta;
        vs.rating = Math.max(0, vs.rating - delta);

        String victimDisplay = (victimName == null || victimName.isEmpty())
                ? victimId.toString().substring(0, 8) : victimName;
        String message = ChatColor.DARK_GRAY + "[" + ChatColor.RED + "KILL" + ChatColor.DARK_GRAY + "] "
                + ChatColor.WHITE + killer.getName() + " " + ChatColor.GREEN + "+" + delta
                + ChatColor.GRAY + " zabil "
                + ChatColor.WHITE + victimDisplay + " " + ChatColor.RED + "OFFLINE " + ChatColor.RED + "-" + delta;

        for (Player online : Bukkit.getOnlinePlayers()) online.sendMessage(message);
        Bukkit.getConsoleSender().sendMessage(message);
        attackers.remove(victimId);
        save();
        refreshTab();
    }

    private long latestAttackerHit(UUID victimId) {
        Map<UUID, Long> map = attackers.get(victimId);
        if (map == null || map.isEmpty()) return -1L;

        long latest = -1L;
        for (Long timestamp : map.values()) {
            if (timestamp != null && timestamp > latest) latest = timestamp;
        }
        return latest;
    }

    private Player findAssist(Player victim, Player killer) {
        Map<UUID, Long> map = attackers.get(victim.getUniqueId());
        if (map == null) return null;
        long now = System.currentTimeMillis(), best = -1L; Player result = null;
        for (Map.Entry<UUID, Long> en : map.entrySet()) {
            if (en.getKey().equals(killer.getUniqueId()) || now - en.getValue() > ASSIST_WINDOW) continue;
            Player p = Bukkit.getPlayer(en.getKey());
            if (p != null && en.getValue() > best) { best = en.getValue(); result = p; }
        }
        return result;
    }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length > 0 && args[0].equalsIgnoreCase("reset")) {
            if (!(sender instanceof Player)) {
                sender.sendMessage(ChatColor.RED + "Ta opcja jest tylko dla graczy.");
                return true;
            }

            Player player = (Player) sender;
            final int price = 64;
            if (Placer.count(player, Material.EMERALD) < price) {
                player.sendMessage(ChatColor.RED + "Reset statystyk kosztuje 64x EMERALD.");
                return true;
            }

            Placer.take(player, Material.EMERALD, price);
            Stat own = stat(player);
            own.kills = 0;
            own.deaths = 0;
            own.assists = 0;
            own.rating = START_RATING;
            // K/D automatycznie wraca do 0.00, a ranking do wartosci startowej.
            save();
            refreshTab();
            player.sendMessage(ChatColor.GREEN + "Zresetowano K/D, zabojstwa, smierci, asysty i ranking do 1000 za 64x EMERALD.");
            return true;
        }

        Stat s;
        String displayName;
        if (args.length == 0) {
            if (!(sender instanceof Player)) {
                sender.sendMessage("Uzycie: /ranking <nick|reset>");
                return true;
            }
            Player self = (Player) sender;
            s = stat(self);
            displayName = self.getName();
        } else {
            // Ranking jest trzymany po UUID w ranking.yml, wiec mozna sprawdzic
            // takze gracza offline. Brak wpisu oznacza, ze gracz nigdy nie
            // wszedl na serwer od czasu dzialania systemu rankingu.
            s = findStatByName(args[0]);
            if (s == null) {
                sender.sendMessage(ChatColor.RED + "Ten gracz nigdy nie byl na serwerze.");
                return true;
            }
            displayName = (s.name == null || s.name.isEmpty() || "?".equals(s.name))
                    ? args[0] : s.name;
        }

        double kd = s.deaths == 0 ? s.kills : ((double)s.kills / (double)s.deaths);
        sender.sendMessage(ChatColor.DARK_GRAY + "----------------------------");
        sender.sendMessage(ChatColor.GOLD + "Ranking " + ChatColor.WHITE + displayName);
        sender.sendMessage(ChatColor.GRAY + "Ranking: " + ChatColor.YELLOW + s.rating);
        sender.sendMessage(ChatColor.GRAY + "Zabojstwa: " + ChatColor.GREEN + s.kills + ChatColor.DARK_GRAY + " | " + ChatColor.GRAY + "Smierci: " + ChatColor.RED + s.deaths);
        sender.sendMessage(ChatColor.GRAY + "Asysty: " + ChatColor.AQUA + s.assists + ChatColor.DARK_GRAY + " | " + ChatColor.GRAY + "K/D: " + ChatColor.WHITE + String.format(Locale.US, "%.2f", kd));
        sender.sendMessage(ChatColor.DARK_GRAY + "----------------------------");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length != 1) return Collections.emptyList();
        String prefix = args[0].toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<String>();
        if ("reset".startsWith(prefix)) out.add("reset");
        Set<String> names = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        for (Stat s : stats.values()) {
            if (s.name != null && !s.name.isEmpty() && !"?".equals(s.name)
                    && s.name.toLowerCase(Locale.ROOT).startsWith(prefix)) {
                names.add(s.name);
            }
        }
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (online.getName().toLowerCase(Locale.ROOT).startsWith(prefix)) names.add(online.getName());
        }
        out.addAll(names);
        return out;
    }

    private Stat findStatByName(String name) {
        if (name == null || name.isEmpty()) return null;

        // Najpierw sprawdz online, zeby od razu odswiezyc aktualna nazwe.
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) return stat(online);

        for (Stat s : stats.values()) {
            if (s.name != null && s.name.equalsIgnoreCase(name)) return s;
        }

        // Fallback na dane serwera: jesli ktos gral jeszcze zanim ranking.yml
        // zdazyl dostac jego wpis, nadal mozna sprawdzic jego ranking offline.
        // Bukkit.getOfflinePlayers() zwraca tylko graczy znanych temu serwerowi.
        for (OfflinePlayer offline : Bukkit.getOfflinePlayers()) {
            String offlineName = offline.getName();
            if (offlineName != null && offlineName.equalsIgnoreCase(name)) {
                return stat(offline.getUniqueId(), offlineName);
            }
        }
        return null;
    }

    /**
     * Native BELOW_NAME: liczba rankingu pod nickiem + szary napis "Ranking".
     * Metoda jest publiczna, bo CraftingManager ma osobny sidebar-scoreboard
     * i musi dostac ten sam objective, zeby ranking nie znikal podczas craftu.
     */
    public void applyBelowName(Scoreboard board) {
        applyBelowName(board, null);
    }

    /**
     * Native BELOW_NAME musi miec prawdziwy score kazdego gracza rowniez
     * na jego wlasnym scoreboardzie. Samo resetScores(viewer) powodowalo,
     * ze klient w F5 wyswietlal falszywe "0 Ranking" nad swoim nickiem.
     * Wlasny wynik jest zawsze widoczny rowniez w /ranking i TAB.
     */
    public void applyBelowName(Scoreboard board, Player viewer) {
        if (board == null) return;

        Objective objective = board.getObjective("rustrank");
        if (objective == null) {
            objective = board.registerNewObjective("rustrank", "dummy");
        }

        objective.setDisplayName(ChatColor.GRAY + "Ranking");
        objective.setDisplaySlot(DisplaySlot.BELOW_NAME);
        objective.numberFormat(NumberFormat.styled(Style.style(NamedTextColor.WHITE)));

        for (Player target : Bukkit.getOnlinePlayers()) {
            Stat targetStat = stat(target);
            objective.getScore(target.getName()).setScore(targetStat.rating);
        }
    }

    private Scoreboard ensurePersonalBoard(Player viewer) {
        if (viewer == null) return null;

        Scoreboard current = viewer.getScoreboard();

        // Crafting ma swoj tymczasowy sidebar-scoreboard. Nie nadpisujemy go.
        if (current != null && current.getObjective("rustcraft") != null) {
            applyBelowName(current, viewer);
            return current;
        }

        Scoreboard board = personalBoards.get(viewer.getUniqueId());
        if (board == null) {
            board = Bukkit.getScoreboardManager().getNewScoreboard();
            personalBoards.put(viewer.getUniqueId(), board);
        }

        if (viewer.getScoreboard() != board) {
            viewer.setScoreboard(board);
        }

        applyBelowName(board, viewer);
        return board;
    }

    private void refreshBelowName() {
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            Scoreboard current = viewer.getScoreboard();

            if (current != null && current.getObjective("rustcraft") != null) {
                applyBelowName(current, viewer);
            } else {
                ensurePersonalBoard(viewer);
            }
        }
    }

    private void refreshTab() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            Stat s = stat(p);
            double kd = s.deaths == 0 ? s.kills : ((double)s.kills / (double)s.deaths);
            p.playerListName(Text.mini("<gold>[" + s.rating + "]</gold> <white>" + p.getName() + "</white>"));
            p.sendPlayerListHeaderAndFooter(
                    Text.mini("<gradient:#f97316:#facc15><bold>RustMC</bold></gradient>\n"),
                    Text.legacy(
                    "\n" + ChatColor.GRAY + "K: " + ChatColor.GREEN + s.kills + ChatColor.DARK_GRAY + " | " + ChatColor.GRAY + "D: " + ChatColor.RED + s.deaths
                            + ChatColor.DARK_GRAY + " | " + ChatColor.GRAY + "A: " + ChatColor.AQUA + s.assists
                            + ChatColor.DARK_GRAY + " | " + ChatColor.GRAY + "K/D: " + ChatColor.WHITE + String.format(Locale.US, "%.2f", kd)
                            + "\n" + ChatColor.GRAY + "Ranking: " + ChatColor.YELLOW + s.rating));
        }

        refreshBelowName();
    }

    private static final class Stat { String name = "?"; int kills, deaths, assists, rating = START_RATING; }
}
