package pl.rustbuild;

import pl.rustbuild.*;
import pl.rustbuild.listener.*;
import pl.rustbuild.manager.*;
import pl.rustbuild.model.*;
import pl.rustbuild.build.*;
import pl.rustbuild.util.*;
import pl.rustbuild.command.*;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.NamespacedKey;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;

import java.util.*;

public final class RustBuildPlugin extends JavaPlugin {
    public static final String PLAN_NAME = ChatColor.GOLD + "Plan Budowy";
    public static final String HAMMER_NAME = ChatColor.GOLD + "Mlotek";
    private static NamespacedKey itemTypeKey;

    private BuildManager manager;
    private Placer placer;
    private BuildMenus menus;
    private RockManager rocks;
    private RockPlacementManager rockPlacement;
    private CombatManager combat;
    private EscapeManager escape;
    private RaidCharges raidCharges;
    private ToolCupboardManager cupboards;
    private NewPlayerProtectionManager newPlayerProtection;
    private WaypointManager waypoints;
    private GasStationManager gasStation;
    private GasStationGuardManager gasStationGuards;
    private SafeZoneManager safeZone;
    private SpawnManager spawns;
    private CraftingManager crafting;
    private DropManager drops;
    private BlueprintManager blueprints;
    private ResearchTableManager researchTables;
    private BarrelManager barrels;
    private BedManager beds;
    private DeathRespawnDialogManager deathRespawns;
    private RankingManager ranking;
    private SleeperManager sleepers;
    private KitManager kits;
    private AuctionHouseManager auctionHouse;
    private SafeZoneTraderManager safeZoneTrader;
    private PickaxeUpgradeManager pickaxeUpgrader;
    private CommandTabBlocker commandTabBlocker;
    private RuntimeCommandManager runtimeCommands;
    private final Map<UUID, PlayerState> states = new HashMap<UUID, PlayerState>();

    @Override
    public void onLoad() {
        itemTypeKey = new NamespacedKey(this, "item_type");
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getConfig().options().copyDefaults(true);
        saveConfig();
        manager = new BuildManager(this);
        manager.load();

        // Safe Zone musi byc gotowe przed systemem budowania i HUD-em TC,
        // zeby kazdy placement/territory update mogl je od razu respektowac.
        safeZone = new SafeZoneManager(this);
        getServer().getPluginManager().registerEvents(safeZone, this);
        safeZone.startHud();

        spawns = new SpawnManager(this);

        placer = new Placer(this, manager);
        menus = new BuildMenus(this);
        cupboards = new ToolCupboardManager(this);
        cupboards.load();
        cupboards.startTerritoryHud();
        getServer().getPluginManager().registerEvents(cupboards, this);

        newPlayerProtection = new NewPlayerProtectionManager(this);
        getServer().getPluginManager().registerEvents(newPlayerProtection, this);

        // Jedna stacja per seed; cztery cooldowny loot chests sa zapisywane.
        gasStation = new GasStationManager(this);
        getServer().getPluginManager().registerEvents(gasStation, this);

        // Lekki, per-player system waypointow. SAFE ZONE jest widoczny zawsze,
        // a waypoint Szafy gracz ustawia klikajac ja w /szafy.
        waypoints = new WaypointManager(this);
        getServer().getPluginManager().registerEvents(waypoints, this);
        waypoints.start();

        blueprints = new BlueprintManager(this);
        getServer().getPluginManager().registerEvents(blueprints, this);

        researchTables = new ResearchTableManager(this, blueprints);
        researchTables.load();
        getServer().getPluginManager().registerEvents(researchTables, this);

        getServer().getPluginManager().registerEvents(new EnchantingManager(this), this);
        beds = new BedManager(this);
        getServer().getPluginManager().registerEvents(beds, this);

        deathRespawns = new DeathRespawnDialogManager(this);
        getServer().getPluginManager().registerEvents(deathRespawns, this);

        escape = new EscapeManager(this);
        getServer().getPluginManager().registerEvents(escape, this);

        crafting = new CraftingManager(this);
        crafting.registerWorkbenchRecipe();
        getServer().getPluginManager().registerEvents(new CraftingListener(this), this);

        combat = new CombatManager(this);
        getServer().getPluginManager().registerEvents(combat, this);

        drops = new DropManager(this);
        getServer().getPluginManager().registerEvents(drops, this);

        kits = new KitManager(this);
        getServer().getPluginManager().registerEvents(kits, this);

        auctionHouse = new AuctionHouseManager(this);
        getServer().getPluginManager().registerEvents(auctionHouse, this);

        safeZoneTrader = new SafeZoneTraderManager(this);
        getServer().getPluginManager().registerEvents(safeZoneTrader, this);

        pickaxeUpgrader = new PickaxeUpgradeManager(this);
        getServer().getPluginManager().registerEvents(pickaxeUpgrader, this);

        gasStationGuards = new GasStationGuardManager(this);
        getServer().getPluginManager().registerEvents(gasStationGuards, this);

        NoMobSpawnListener noMobs = new NoMobSpawnListener(this);
        getServer().getPluginManager().registerEvents(noMobs, this);
        Bukkit.getScheduler().runTask(this, noMobs::purgeExisting);
        getServer().getPluginManager().registerEvents(new VanillaCleanupListener(), this);
        safeZoneTrader.start();
        pickaxeUpgrader.start();
        gasStationGuards.start();

        AdminCommands adminCommands = new AdminCommands(this);

        barrels = new BarrelManager(this, blueprints);
        getServer().getPluginManager().registerEvents(barrels, this);

        rocks = new RockManager(this);
        getServer().getPluginManager().registerEvents(rocks, this);

        rockPlacement = new RockPlacementManager(this);
        getServer().getPluginManager().registerEvents(rockPlacement, this);

        getServer().getPluginManager().registerEvents(new PreviewListener(this), this);
        getServer().getPluginManager().registerEvents(new DoorListener(this), this);
        raidCharges = new RaidCharges(this);
        getServer().getPluginManager().registerEvents(raidCharges, this);
        new TerritoryPreview(this).runTaskTimer(this, 10L, 10L);

        getServer().getPluginManager().registerEvents(new BuildListener(this), this);
        getServer().getPluginManager().registerEvents(new FirstJoinListener(this), this);
        getServer().getPluginManager().registerEvents(new ChatListener(this), this);
        ranking = new RankingManager(this);
        getServer().getPluginManager().registerEvents(ranking, this);

        sleepers = new SleeperManager(this);
        getServer().getPluginManager().registerEvents(sleepers, this);

        // Wlasny runtime command registry: od tej wersji nie trzeba dopisywac
        // kolejnych komend do plugin.yml. Bare /tp, /gm itd. sa przejmowane
        // przez RustMC, a namespaced vanilla dalej zostaja dostepne dla konsoli/admina.
        runtimeCommands = new RuntimeCommandManager(this);
        PrivateMessageCommand privateMessages = new PrivateMessageCommand();
        runtimeCommands.register("msg", Collections.<String>emptyList(), null, "Prywatna wiadomosc do gracza", privateMessages, privateMessages, true);
        runtimeCommands.register("r", Collections.<String>emptyList(), null, "Szybka odpowiedz na ostatnie /msg", privateMessages, privateMessages, true);
        runtimeCommands.register("escape", Collections.<String>emptyList(), null, "30 sekund do ucieczki", escape, null, true);
        KillCommand killCommand = new KillCommand(this);
        runtimeCommands.register("kill", Collections.<String>emptyList(), null, "Samobojstwo za -10 rankingu", killCommand, null, true);
        runtimeCommands.register("plan", Arrays.asList("rb"), "rustbuild.admin", "Narzędzia budowania/admin", this, null, true);
        runtimeCommands.register("drop", Collections.<String>emptyList(), null, "Ustawienia dropu", drops, null, true);
        runtimeCommands.register("pomoc", Collections.<String>emptyList(), null, "Pomoc RustMC", drops, null, true);
        runtimeCommands.register("schematy", Collections.<String>emptyList(), null, "Postep schematow", blueprints, null, true);
        runtimeCommands.register("schemat", Collections.<String>emptyList(), "rustbuild.admin", "Administracja schematami", blueprints, blueprints, true);
        runtimeCommands.register("gamemode", Arrays.asList("gm"), "rustbuild.admin", "Zmiana trybu gry", adminCommands, adminCommands, true);
        runtimeCommands.register("enchant", Collections.<String>emptyList(), "rustbuild.admin", "Enchant administracyjny", adminCommands, adminCommands, true);
        runtimeCommands.register("sethp", Collections.<String>emptyList(), "rustbuild.admin", "Ustawia HP", adminCommands, adminCommands, true);
        runtimeCommands.register("setdurability", Collections.<String>emptyList(), "rustbuild.admin", "Ustawia durability itemu", adminCommands, adminCommands, true);
        runtimeCommands.register("barylki", Collections.<String>emptyList(), "rustbuild.admin", "Administracja barylkami", adminCommands, adminCommands, true);
        runtimeCommands.register("szafatime", Collections.<String>emptyList(), "rustbuild.admin", "Ustawia czas Szafy", adminCommands, adminCommands, true);
        runtimeCommands.register("tp", Collections.<String>emptyList(), "rustbuild.admin", "Teleport administracyjny", adminCommands, adminCommands, true);
        runtimeCommands.register("day", Collections.<String>emptyList(), "rustbuild.admin", "Ustawia dzien", adminCommands, adminCommands, true);
        runtimeCommands.register("gamma", Collections.<String>emptyList(), "rustbuild.admin", "Przelacza night vision", adminCommands, adminCommands, true);
        runtimeCommands.register("naprawkilof", Collections.<String>emptyList(), null, "Naprawia zniszczony Magiczny Kilof", safeZoneTrader, null, true);
        runtimeCommands.register("naprawsiekiere", Collections.<String>emptyList(), null, "Naprawia zniszczona Magiczna Siekiere", safeZoneTrader, null, true);
        runtimeCommands.register("ranking", Collections.<String>emptyList(), null, "Ranking PvP", ranking, ranking, true);
        runtimeCommands.register("kit", Arrays.asList("kits", "zestawy"), null, "Zestawy", kits, null, true);
        runtimeCommands.register("ah", Arrays.asList("bazar"), null, "Bazar graczy", auctionHouse, null, true);
        runtimeCommands.register("sprzedaj", Collections.<String>emptyList(), null, "Wystaw trzymany item na bazarze", auctionHouse, null, true);
        runtimeCommands.register("szafy", Arrays.asList("szafa"), null, "Lista autoryzowanych szaf", cupboards, null, true);
        runtimeCommands.register("waypoint", Arrays.asList("waypoints"), null, "Ustawienia waypointow", waypoints, null, true);
        runtimeCommands.register("ochrona", Collections.<String>emptyList(), null, "Ochrona nowego gracza", newPlayerProtection, null, true);

        getServer().getPluginManager().registerEvents(new UnknownCommandListener(this), this);
        getServer().getPluginManager().registerEvents(new ServerCommandListener(this), this);
        commandTabBlocker = new CommandTabBlocker(this);
        getServer().getPluginManager().registerEvents(commandTabBlocker, this);
        commandTabBlocker.injectOnlinePlayers();
        new PreviewTask(this).runTaskTimer(this, 20L, 2L);

        long period = 20L * 60L * Math.max(1, getConfig().getInt("autosave-minutes", 5));
        new BukkitRunnable() {
            @Override
            public void run() {
                manager.save();
            }
        }.runTaskTimer(this, period, period);

        getLogger().info("Zaladowano " + manager.count() + " konstrukcji.");
    }

    @Override
    public void onDisable() {
        if (rocks != null) rocks.save();
        if (rockPlacement != null) rockPlacement.close();
        if (combat != null) combat.close();
        if (escape != null) escape.close();
        if (raidCharges != null) raidCharges.close();
        if (crafting != null) crafting.close();
        if (drops != null) drops.save();
        if (blueprints != null) blueprints.save();
        if (researchTables != null) researchTables.close();
        if (deathRespawns != null) deathRespawns.close();
        if (beds != null) beds.save();
        if (ranking != null) ranking.save();
        if (sleepers != null) sleepers.close();
        if (kits != null) kits.save();
        if (auctionHouse != null) auctionHouse.close();
        if (safeZoneTrader != null) safeZoneTrader.close();
        if (pickaxeUpgrader != null) pickaxeUpgrader.close();
        if (newPlayerProtection != null) newPlayerProtection.close();
        if (runtimeCommands != null) runtimeCommands.close();
        if (commandTabBlocker != null) commandTabBlocker.removeOnlinePlayers();
        if (waypoints != null) waypoints.close();
        if (gasStationGuards != null) gasStationGuards.close();
        if (gasStation != null) gasStation.close();
        if (safeZone != null) safeZone.close();
        for (Player p : Bukkit.getOnlinePlayers()) {
            PlayerState st = states.get(p.getUniqueId());
            if (st != null) clearGhost(p, st);
        }
        manager.save();
        if (cupboards != null) {
            cupboards.save();
            cupboards.close();
        }
    }

    public BuildManager manager() {
        return manager;
    }

    public Placer placer() {
        return placer;
    }

    public BuildMenus menus() {
        return menus;
    }

    public ToolCupboardManager cupboards() {
        return cupboards;
    }

    public NewPlayerProtectionManager newPlayerProtection() {
        return newPlayerProtection;
    }

    public WaypointManager waypoints() {
        return waypoints;
    }

    public GasStationManager gasStation() {
        return gasStation;
    }

    public GasStationGuardManager gasStationGuards() {
        return gasStationGuards;
    }

    public SafeZoneManager safeZone() {
        return safeZone;
    }

    public SpawnManager spawns() {
        return spawns;
    }

    public CraftingManager crafting() {
        return crafting;
    }

    public DropManager drops() {
        return drops;
    }

    public BlueprintManager blueprints() { return blueprints; }

    public ResearchTableManager researchTables() { return researchTables; }

    public BarrelManager barrels() { return barrels; }

    public RockManager rocks() {
        return rocks;
    }

    public RockPlacementManager rockPlacement() {
        return rockPlacement;
    }

    public CombatManager combat() {
        return combat;
    }

    public EscapeManager escape() {
        return escape;
    }

    public BedManager beds() {
        return beds;
    }

    public DeathRespawnDialogManager deathRespawns() {
        return deathRespawns;
    }

    public SafeZoneTraderManager safeZoneTrader() {
        return safeZoneTrader;
    }

    public PickaxeUpgradeManager pickaxeUpgrader() {
        return pickaxeUpgrader;
    }

    public RankingManager ranking() {
        return ranking;
    }

    public SleeperManager sleepers() {
        return sleepers;
    }

    public RuntimeCommandManager runtimeCommands() {
        return runtimeCommands;
    }

    public PlayerState state(Player p) {
        PlayerState st = states.get(p.getUniqueId());
        if (st == null) {
            st = new PlayerState();
            states.put(p.getUniqueId(), st);
        }
        return st;
    }

    public void forget(Player p) {
        PlayerState st = states.remove(p.getUniqueId());
        if (st != null) {
            clearGhost(p, st);
        }
    }

    // ---------------------------------------------------------------- item

    public static ItemStack createPlan() {
        ItemStack it = new ItemStack(Material.PAPER);
        ItemMeta m = it.getItemMeta();
        m.displayName(Text.mini("<gradient:#f59e0b:#fde047><bold>Plan Budowy</bold></gradient>"));
        m.getPersistentDataContainer().set(itemTypeKey, PersistentDataType.STRING, "building_plan");
        it.setItemMeta(m);
        return it;
    }

    public static ItemStack createHammer() {
        ItemStack it = new ItemStack(Material.GOLDEN_AXE);
        ItemMeta m = it.getItemMeta();
        m.displayName(Text.mini("<gradient:#fb923c:#facc15><bold>Mlotek</bold></gradient>"));
        m.getPersistentDataContainer().set(itemTypeKey, PersistentDataType.STRING, "hammer");
        it.setItemMeta(m);
        return it;
    }

    public static boolean isHammer(ItemStack it) {
        if (it == null || it.getType() != Material.GOLDEN_AXE || !it.hasItemMeta()) return false;
        ItemMeta m = it.getItemMeta();
        String type = m.getPersistentDataContainer().get(itemTypeKey, PersistentDataType.STRING);
        return "hammer".equals(type)
                || java.util.Objects.equals(m.displayName(), Text.legacy(HAMMER_NAME));
    }

    public static boolean isPlan(ItemStack it) {
        if (it == null || it.getType() != Material.PAPER || !it.hasItemMeta()) return false;
        ItemMeta m = it.getItemMeta();
        String type = m.getPersistentDataContainer().get(itemTypeKey, PersistentDataType.STRING);
        return "building_plan".equals(type)
                || java.util.Objects.equals(m.displayName(), Text.legacy(PLAN_NAME));
    }

    public String describe(PlayerState st) {
        return ChatColor.GOLD + "Budujesz " + ChatColor.YELLOW + st.piece.label.toUpperCase()
                + ChatColor.DARK_GRAY + " | " + ChatColor.GRAY + "Koszt: "
                + ChatColor.WHITE + st.piece.cost + "x " + ChatColor.GOLD + "DREWNO";
    }

    // ---------------------------------------------------------------- budowanie

    public void tryPlace(Player p, PlayerState st) {
        long now = System.currentTimeMillis();
        if (now < st.nextPlaceAt) return;
        st.nextPlaceAt = now + 450;
        Placement pl = placer.resolve(p, st);
        if (pl == null) {
            buildError(p, st, "Wyceluj w miejsce, w ktorym chcesz budowac.");
            return;
        }
        if (!pl.valid) {
            buildError(p, st, pl.reason);
            return;
        }
        if (!placer.freeBuild(p)) {
            Placer.takeOakLogs(p, pl.type.cost);
        }
        clearGhost(p, st);
        Structure built = manager.add(p.getWorld(), pl.type, pl.tier, pl.x, pl.y, pl.z, pl.rot, p.getUniqueId(), 0, true, pl.blocks);
        built.refundBase = placer.freeBuild(p) ? 0 : pl.type.cost;
        st.lastSig = "";
        // Jeden, charakterystyczny dzwiek po postawieniu dowolnej konstrukcji.
        p.getWorld().playSound(p.getLocation(), Sound.BLOCK_BAMBOO_WOOD_PLACE, 1f, 1f);
    }

    private void buildError(Player p, PlayerState st, String reason) {
        long now = System.currentTimeMillis();
        if (now < st.nextMessageAt) return;
        st.nextMessageAt = now + 1500;
        // Bledy budowania wysylamy na chat. Staly HUD "Budujesz..." korzysta
        // z actionbara, wiec komunikaty o bledach byly przez niego nadpisywane.
        p.sendMessage(ChatColor.RED + reason);
    }

    // ---------------------------------------------------------------- ghost

    public void clearGhost(Player p, PlayerState st) {
        // BlockDisplay nie podmienia prawdziwych blokow klientowi, wiec przy
        // czyszczeniu wystarczy usunac encje preview.
        for (BlockDisplay display : st.ghostDisplays) {
            if (display != null && display.isValid()) {
                display.remove();
            }
        }
        st.ghostDisplays.clear();
        st.ghost.clear();
    }

    public void showGhost(Player p, PlayerState st, Placement pl) {
        List<BlockSpec> visibleBlocks = new ArrayList<BlockSpec>();
        List<Material> previewMaterials = new ArrayList<Material>();

        for (BlockSpec b : pl.blocks) {
            if (b.mat == Material.AIR) continue;
            if (!manager.occupants(p.getWorld().getName(), b.x, b.y, b.z).isEmpty()) continue;
            if (PreviewSafety.near(p.getLocation(), b.x, b.y, b.z)) continue;

            Material preview;
            if (!pl.valid) {
                preview = Material.RED_STAINED_GLASS;
            } else if (isFunctionalPreviewBlock(pl, b)) {
                preview = Material.LIGHT_BLUE_STAINED_GLASS;
            } else {
                preview = Material.LIME_STAINED_GLASS;
            }

            visibleBlocks.add(b);
            previewMaterials.add(preview);
        }

        boolean reusable =
                st.ghostDisplays.size() == visibleBlocks.size();

        if (reusable) {
            for (BlockDisplay display : st.ghostDisplays) {
                if (display == null || !display.isValid()) {
                    reusable = false;
                    break;
                }
            }
        }

        if (!reusable) {
            clearGhost(p, st);

            for (int i = 0; i < visibleBlocks.size(); i++) {
                BlockSpec b = visibleBlocks.get(i);
                Material preview = previewMaterials.get(i);
                Location location =
                        new Location(p.getWorld(), b.x, b.y, b.z);

                BlockDisplay display = p.getWorld().spawn(
                        location,
                        BlockDisplay.class,
                        entity -> {
                            entity.setBlock(preview.createBlockData());
                            entity.setPersistent(false);
                            entity.setInvulnerable(true);
                            entity.setVisibleByDefault(false);
                            entity.setBrightness(
                                    new org.bukkit.entity.Display.Brightness(15, 15)
                            );
                            entity.setShadowRadius(0.0F);
                            entity.setShadowStrength(0.0F);
                            entity.setTeleportDuration(3);
                        }
                );

                p.showEntity(this, display);
                st.ghostDisplays.add(display);
                st.ghost.add(location);
            }
            return;
        }

        /*
         * Smooth preview: zamiast remove -> spawn przy kazdym socketcie
         * przesuwamy te same BlockDisplay. Klient interpoluje ruch przez 3 ticki,
         * wiec nie ma juz bialego/czerwonego flashowania.
         */
        st.ghost.clear();

        for (int i = 0; i < visibleBlocks.size(); i++) {
            BlockSpec b = visibleBlocks.get(i);
            Material preview = previewMaterials.get(i);
            BlockDisplay display = st.ghostDisplays.get(i);
            Location destination =
                    new Location(p.getWorld(), b.x, b.y, b.z);

            if (display.getBlock().getMaterial() != preview) {
                display.setBlock(preview.createBlockData());
            }

            display.setTeleportDuration(3);
            display.teleport(destination);
            st.ghost.add(destination);
        }
    }

    /**
     * W poprawnym preview niebieski kolor pokazuje czesc, z ktorej gracz
     * faktycznie bedzie korzystal:
     * - FOUNDATION / ROOF: wewnetrzne 3x3,
     * - DOORWAY / GATEWAY: same drzwi albo brama,
     * - STAIRS: cala geometria schodow,
     * - FOUNDATION_STAIRS: tylko stopnie, bez bocznego obramowania.
     *
     * Sciany i pozostale elementy zostaja zielone.
     */
    private boolean isFunctionalPreviewBlock(Placement pl, BlockSpec b) {
        switch (pl.type) {
            case FOUNDATION:
            case ROOF:
                return b.y == pl.y
                        && b.x > pl.x
                        && b.x < pl.x + PieceType.SIZE - 1
                        && b.z > pl.z
                        && b.z < pl.z + PieceType.SIZE - 1;

            case DOORWAY:
                return false;

            case GATEWAY:
                return b.mat == Material.OAK_FENCE_GATE;

            case STAIRS:
                return true;

            case FOUNDATION_STAIRS:
                return b.mat.name().endsWith("_STAIRS");

            default:
                return false;
        }
    }

    // ---------------------------------------------------------------- komendy

    private Structure aimed(Player p) {
        Location eye = p.getEyeLocation();
        Placer.Hit h = Placer.raycast(eye, eye.getDirection(), Placer.RANGE);
        return h == null ? null : manager.getAt(h.block);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage("Ta komenda jest tylko dla graczy.");
            return true;
        }
        Player p = (Player) sender;
        PlayerState st = state(p);
        String sub = args.length == 0 ? "give" : args[0].toLowerCase();

        switch (sub) {
            case "give":
                p.getInventory().addItem(createPlan());
                p.getInventory().addItem(createHammer());
                p.getInventory().addItem(ToolCupboardManager.createItem());
                if (researchTables != null) {
                    p.getInventory().addItem(researchTables.createItem());
                }
                p.getInventory().addItem(DoorListener.createDoorItem());
                p.getInventory().addItem(RockPlacementManager.createSmallRockItem());
                p.getInventory().addItem(RockPlacementManager.createLargeRockItem());
                if (pickaxeUpgrader != null) {
                    p.getInventory().addItem(pickaxeUpgrader.createShardItem(64));
                }
                p.sendMessage(ChatColor.GREEN
                        + "Otrzymales: Plan Budowy, Mlotek, Szafe, Stol Badawczy, Drzwi, obie Skalki i testowe Odlamki.");
                return true;

            case "guards":
                if (!p.hasPermission("rustbuild.admin")) {
                    p.sendMessage(ChatColor.RED + "Brak uprawnien.");
                    return true;
                }
                if (gasStationGuards == null) {
                    p.sendMessage(ChatColor.RED + "System ochroniarzy nie zostal zainicjalizowany.");
                    return true;
                }
                if (args.length >= 2 && args[1].equalsIgnoreCase("respawn")) {
                    gasStationGuards.forceRespawn();
                    p.sendMessage(ChatColor.YELLOW + "Reset NPC zakonczony. Ochroniarze pojawia sie"
                            + " przy nastepnym ticku, gdy bedziesz w strefie stacji.");
                }
                gasStationGuards.sendDiagnostics(p);
                return true;

            case "piece":
                if (args.length < 2) {
                    p.sendMessage(ChatColor.RED + "Uzycie: /plan piece <" + Arrays.toString(PieceType.values()) + ">");
                    return true;
                }
                try {
                    st.piece = PieceType.valueOf(args[1].toUpperCase());
                    st.lastSig = "";
                    p.sendMessage(describe(st));
                } catch (IllegalArgumentException ex) {
                    p.sendMessage(ChatColor.RED + "Nieznany element. Dostepne: " + Arrays.toString(PieceType.values()));
                }
                return true;

            case "tier":
                if (args.length < 2) {
                    p.sendMessage(ChatColor.RED + "Uzycie: /plan tier <WOOD|COBBLESTONE|STONE|BRICK|METAL|OBSIDIAN>");
                    return true;
                }
                try {
                    st.tier = Tier.valueOf(args[1].toUpperCase());
                    st.lastSig = "";
                    p.sendMessage(describe(st));
                } catch (IllegalArgumentException ex) {
                    p.sendMessage(ChatColor.RED + "Nieznany tier. Dostepne: WOOD, COBBLESTONE, STONE, BRICK, METAL, OBSIDIAN");
                }
                return true;

            case "info": {
                Structure s = aimed(p);
                if (s == null) {
                    p.sendMessage(ChatColor.RED + "Nie patrzysz na zadna konstrukcje.");
                } else {
                    p.sendMessage(ChatColor.YELLOW + s.type.label + " [" + s.tier.label + "] "
                            + ChatColor.WHITE + "HP: " + s.hp + "/" + s.maxHp
                            + ChatColor.GRAY + " (id " + s.id + ")");
                }
                return true;
            }

            case "damage":
            case "remove":
            case "save": {
                if (!p.hasPermission("rustbuild.admin")) {
                    p.sendMessage(ChatColor.RED + "Brak uprawnien.");
                    return true;
                }
                if (sub.equals("save")) {
                    manager.save();
                    p.sendMessage(ChatColor.GREEN + "Zapisano " + manager.count() + " konstrukcji.");
                    return true;
                }
                Structure s = aimed(p);
                if (s == null) {
                    p.sendMessage(ChatColor.RED + "Nie patrzysz na zadna konstrukcje.");
                    return true;
                }
                if (sub.equals("remove")) {
                    manager.remove(s);
                    p.sendMessage(ChatColor.GREEN + "Usunieto konstrukcje.");
                    return true;
                }
                int dmg = 50;
                if (args.length > 1) {
                    try {
                        dmg = Integer.parseInt(args[1]);
                    } catch (NumberFormatException ex) {
                        p.sendMessage(ChatColor.RED + "Podaj liczbe.");
                        return true;
                    }
                }
                String name = s.type.label;
                int max = s.maxHp;
                if (manager.damage(s, dmg)) {
                    p.sendMessage(ChatColor.RED + name + " zniszczona.");
                } else {
                    p.sendMessage(ChatColor.YELLOW + name + " HP: " + s.hp + "/" + max);
                }
                return true;
            }

            default:
                p.sendMessage(ChatColor.RED + "Uzycie: /plan [give|piece|tier|info|damage|remove|save]");
                return true;
        }
    }
}
