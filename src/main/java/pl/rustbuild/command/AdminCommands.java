package pl.rustbuild.command;

import pl.rustbuild.*;
import pl.rustbuild.listener.*;
import pl.rustbuild.manager.*;
import pl.rustbuild.model.*;
import pl.rustbuild.build.*;
import pl.rustbuild.util.*;
import pl.rustbuild.command.*;

import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public final class AdminCommands implements CommandExecutor, TabCompleter {
    private final RustBuildPlugin plugin;

    public AdminCommands(RustBuildPlugin plugin) {
        this.plugin = plugin;
    }
    private static final String PREFIX = ChatColor.DARK_GRAY + "[" + ChatColor.GOLD + "RustMC" + ChatColor.DARK_GRAY + "] " + ChatColor.RESET;

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage("Ta komenda jest tylko dla graczy.");
            return true;
        }
        Player p = (Player) sender;
        if (!p.hasPermission("rustbuild.admin")) {
            p.sendMessage(PREFIX + ChatColor.RED + "Brak uprawnien.");
            return true;
        }

        if (command.getName().equalsIgnoreCase("gamemode")) return gamemode(p, args);
        if (command.getName().equalsIgnoreCase("enchant")) return enchant(p, args);
        if (command.getName().equalsIgnoreCase("sethp")) return sethp(p, args);
        if (command.getName().equalsIgnoreCase("setdurability")) return setDurability(p, args);
        if (command.getName().equalsIgnoreCase("barylki")) return barrels(p, args);
        if (command.getName().equalsIgnoreCase("szafatime")) return cupboardTime(p, args);
        if (command.getName().equalsIgnoreCase("tp")) return teleport(p, args);
        if (command.getName().equalsIgnoreCase("day")) return day(p);
        if (command.getName().equalsIgnoreCase("gamma")) return gamma(p);
        return true;
    }

    private boolean gamma(Player p) {
        if (p.hasPotionEffect(PotionEffectType.NIGHT_VISION)) {
            p.removePotionEffect(PotionEffectType.NIGHT_VISION);
            p.sendMessage(PREFIX + ChatColor.YELLOW + "Gamma wylaczona.");
            return true;
        }

        p.addPotionEffect(new PotionEffect(
                PotionEffectType.NIGHT_VISION,
                PotionEffect.INFINITE_DURATION,
                0,
                true,
                false,
                false
        ), true);
        p.sendMessage(PREFIX + ChatColor.GREEN + "Gamma wlaczona " + ChatColor.GRAY + "(night vision bez limitu)." );
        return true;
    }

    private boolean day(Player p) {
        p.getWorld().setTime(1000L);
        p.sendMessage(PREFIX + ChatColor.GREEN + "Ustawiono dzien.");
        return true;
    }

    private boolean teleport(Player p, String[] args) {
        if (args.length == 1) {
            Player target = Bukkit.getPlayerExact(args[0]);
            if (target == null) target = Bukkit.getPlayer(args[0]);
            if (target == null) {
                p.sendMessage(PREFIX + ChatColor.RED + "Gracz jest offline lub nie istnieje.");
                return true;
            }
            p.teleport(target.getLocation());
            p.sendMessage(PREFIX + ChatColor.GREEN + "Teleportowano do " + ChatColor.GOLD + target.getName() + ChatColor.GREEN + ".");
            return true;
        }

        if (args.length == 3) {
            Location base = p.getLocation();
            Double x = parseCoordinate(args[0], base.getX());
            Double y = parseCoordinate(args[1], base.getY());
            Double z = parseCoordinate(args[2], base.getZ());
            if (x == null || y == null || z == null) {
                p.sendMessage(PREFIX + ChatColor.RED + "Uzycie: /tp <gracz> lub /tp <x> <y> <z>. Mozesz uzyc ~.");
                return true;
            }
            if (y < p.getWorld().getMinHeight() || y >= p.getWorld().getMaxHeight()) {
                p.sendMessage(PREFIX + ChatColor.RED + "Y musi byc w zakresie " + p.getWorld().getMinHeight() + " - " + (p.getWorld().getMaxHeight() - 1) + ".");
                return true;
            }
            Location destination = new Location(p.getWorld(), x, y, z, base.getYaw(), base.getPitch());
            p.teleport(destination);
            p.sendMessage(PREFIX + ChatColor.GREEN + "Teleportowano na " + ChatColor.GOLD
                    + formatCoord(x) + " " + formatCoord(y) + " " + formatCoord(z) + ChatColor.GREEN + ".");
            return true;
        }

        p.sendMessage(PREFIX + ChatColor.RED + "Uzycie: /tp <gracz> lub /tp <x> <y> <z>");
        return true;
    }

    private Double parseCoordinate(String raw, double base) {
        if (raw == null || raw.isEmpty()) return null;
        try {
            if (raw.charAt(0) == '~') {
                if (raw.length() == 1) return base;
                return base + Double.parseDouble(raw.substring(1));
            }
            return Double.parseDouble(raw);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private String formatCoord(double value) {
        if (Math.abs(value - Math.rint(value)) < 0.00001D) return String.valueOf((long) Math.rint(value));
        return String.format(Locale.US, "%.2f", value);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("rustbuild.admin")) return Collections.emptyList();
        if (command.getName().equalsIgnoreCase("tp") && args.length == 1) {
            String start = args[0].toLowerCase(Locale.ENGLISH);
            List<String> result = new ArrayList<String>();
            for (Player online : Bukkit.getOnlinePlayers()) {
                if (online.getName().toLowerCase(Locale.ENGLISH).startsWith(start)) result.add(online.getName());
            }
            return result;
        }
        if (command.getName().equalsIgnoreCase("gamemode") && args.length == 1) {
            String start = args[0].toLowerCase(Locale.ENGLISH);
            String[] values = {"0", "1", "2", "3", "survival", "creative", "adventure", "spectator"};
            List<String> result = new ArrayList<String>();
            for (String value : values) if (value.startsWith(start)) result.add(value);
            return result;
        }
        if (command.getName().equalsIgnoreCase("setdurability") && args.length == 1) {
            String start = args[0].toLowerCase(Locale.ENGLISH);
            String[] values = {"1", "10", "100", "500", "max"};
            List<String> result = new ArrayList<String>();
            for (String value : values) if (value.startsWith(start)) result.add(value);
            return result;
        }
        if (command.getName().equalsIgnoreCase("szafatime") && args.length == 1) {
            String start = args[0].toLowerCase(Locale.ENGLISH);
            String[] values = {"0s", "5s", "10s", "30s", "1m", "5m", "1h30m"};
            List<String> result = new ArrayList<String>();
            for (String value : values) if (value.startsWith(start)) result.add(value);
            return result;
        }
        return Collections.emptyList();
    }

    private boolean setDurability(Player p, String[] args) {
        if (args.length != 1) {
            p.sendMessage(PREFIX + ChatColor.RED + "Uzycie: /setdurability <pozostala|max>");
            return true;
        }

        ItemStack item = p.getInventory().getItemInMainHand();
        if (item == null || item.getType().isAir()) {
            p.sendMessage(PREFIX + ChatColor.RED + "Musisz trzymac item w rece.");
            return true;
        }

        ItemMeta meta = item.getItemMeta();
        if (!(meta instanceof Damageable damageable)) {
            p.sendMessage(PREFIX + ChatColor.RED + "Ten item nie posiada durability.");
            return true;
        }

        int max = item.getType().getMaxDurability();
        if (max <= 0) {
            p.sendMessage(PREFIX + ChatColor.RED + "Ten item nie posiada durability.");
            return true;
        }

        int remaining;
        if (args[0].equalsIgnoreCase("max")) {
            remaining = max;
        } else {
            try {
                remaining = Integer.parseInt(args[0]);
            } catch (NumberFormatException ex) {
                p.sendMessage(PREFIX + ChatColor.RED + "Durability musi byc liczba 0-" + max + " albo 'max'.");
                return true;
            }
            if (remaining < 0 || remaining > max) {
                p.sendMessage(PREFIX + ChatColor.RED + "Pozostala durability musi byc w zakresie 0-" + max + ".");
                return true;
            }
        }

        if (plugin.safeZoneTrader() != null && plugin.safeZoneTrader().isMagicPickaxe(item)) {
            plugin.safeZoneTrader().setMagicPickaxeDurabilityAdmin(p, item, remaining);
        } else {
            damageable.setDamage(Math.max(0, max - remaining));
            item.setItemMeta(meta);
            p.getInventory().setItemInMainHand(item);
            p.updateInventory();
        }

        p.sendMessage(PREFIX + ChatColor.GREEN + "Ustawiono pozostala durability: "
                + ChatColor.GOLD + remaining + ChatColor.GRAY + "/" + max + ChatColor.GREEN + ".");
        return true;
    }

    private boolean cupboardTime(Player p, String[] args) {
        if (args.length != 1) {
            p.sendMessage(PREFIX + ChatColor.RED + "Uzycie: /szafatime <czas> "
                    + ChatColor.GRAY + "np. 10s, 2m, 1h30m, 0s");
            return true;
        }

        Long millis = parseDurationMillis(args[0]);
        if (millis == null) {
            p.sendMessage(PREFIX + ChatColor.RED + "Nieprawidlowy czas. "
                    + ChatColor.GRAY + "Przyklady: 10s, 2m, 1h30m, 0s");
            return true;
        }

        if (plugin.cupboards() == null) {
            p.sendMessage(PREFIX + ChatColor.RED + "System Szaf nie jest gotowy.");
            return true;
        }

        long actual = plugin.cupboards().setLookedAtUpkeep(p, millis);
        if (actual < 0L) {
            p.sendMessage(PREFIX + ChatColor.RED
                    + "Musisz patrzec bezposrednio na aktywna Szafe (max 8 blokow).");
            return true;
        }

        if (actual == 0L) {
            p.sendMessage(PREFIX + ChatColor.GREEN
                    + "Ustawiono czas Szafy na " + ChatColor.GOLD + "0s"
                    + ChatColor.GRAY + " - powinna wygasnac przy najblizszym ticku systemu.");
        } else {
            p.sendMessage(PREFIX + ChatColor.GREEN
                    + "Ustawiono pozostaly czas Szafy na "
                    + ChatColor.GOLD + formatDurationShort(actual) + ChatColor.GREEN + ".");
        }
        return true;
    }

    private Long parseDurationMillis(String raw) {
        if (raw == null) return null;
        String s = raw.trim().toLowerCase(Locale.ENGLISH).replace(" ", "");
        if (s.isEmpty()) return null;

        // Sama liczba = sekundy, wygodne do szybkich testow.
        if (s.matches("\\d+")) {
            try {
                return Math.multiplyExact(Long.parseLong(s), 1000L);
            } catch (Exception ex) {
                return null;
            }
        }

        long total = 0L;
        int i = 0;
        boolean found = false;

        while (i < s.length()) {
            int start = i;
            while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
            if (start == i || i >= s.length()) return null;

            long value;
            try {
                value = Long.parseLong(s.substring(start, i));
            } catch (NumberFormatException ex) {
                return null;
            }

            char unit = s.charAt(i++);
            long multiplier;
            if (unit == 's') multiplier = 1000L;
            else if (unit == 'm') multiplier = 60_000L;
            else if (unit == 'h') multiplier = 3_600_000L;
            else if (unit == 'd') multiplier = 86_400_000L;
            else return null;

            try {
                total = Math.addExact(total, Math.multiplyExact(value, multiplier));
            } catch (ArithmeticException ex) {
                return null;
            }
            found = true;
        }

        return found ? total : null;
    }

    private String formatDurationShort(long millis) {
        long seconds = Math.max(0L, (millis + 999L) / 1000L);
        long days = seconds / 86400L;
        seconds %= 86400L;
        long hours = seconds / 3600L;
        seconds %= 3600L;
        long minutes = seconds / 60L;
        seconds %= 60L;

        StringBuilder out = new StringBuilder();
        if (days > 0L) out.append(days).append("d ");
        if (hours > 0L) out.append(hours).append("h ");
        if (minutes > 0L) out.append(minutes).append("m ");
        if (seconds > 0L || out.length() == 0) out.append(seconds).append("s");
        return out.toString().trim();
    }


    private boolean barrels(Player p, String[] args) {
        if (args.length != 1 || !args[0].equalsIgnoreCase("clear")) {
            p.sendMessage(PREFIX + ChatColor.RED + "Uzycie: /barylki clear");
            return true;
        }
        if (plugin.barrels() == null) {
            p.sendMessage(PREFIX + ChatColor.RED + "System barylek nie jest gotowy.");
            return true;
        }
        int removed = plugin.barrels().clearAllBarrels();
        p.sendMessage(PREFIX + ChatColor.GREEN + "Usunieto wszystkie barylki z zaladowanej mapy. " + ChatColor.GRAY + "(" + removed + ")");
        return true;
    }

    private boolean gamemode(Player p, String[] args) {
        if (args.length != 1) {
            p.sendMessage(PREFIX + ChatColor.RED + "Uzycie: /gm <0|1|2|3>" + ChatColor.GRAY);
            return true;
        }
        GameMode mode = parseMode(args[0]);
        if (mode == null) {
            p.sendMessage(PREFIX + ChatColor.RED + "Nieznany tryb gry. " + ChatColor.GRAY + "Dostepne: 0, 1, 2, 3.");
            return true;
        }
        p.setGameMode(mode);
        p.sendMessage(PREFIX + ChatColor.GREEN + "Tryb gry ustawiony na " + ChatColor.GOLD + prettyMode(mode) + ChatColor.GREEN + ".");
        return true;
    }

    private GameMode parseMode(String raw) {
        String s = raw.toLowerCase(Locale.ENGLISH);
        if (s.equals("0") || s.equals("s") || s.equals("survival")) return GameMode.SURVIVAL;
        if (s.equals("1") || s.equals("c") || s.equals("creative")) return GameMode.CREATIVE;
        if (s.equals("2") || s.equals("a") || s.equals("adventure")) return GameMode.ADVENTURE;
        if (s.equals("3") || s.equals("sp") || s.equals("spectator")) return GameMode.SPECTATOR;
        return null;
    }

    private String prettyMode(GameMode mode) {
        if (mode == GameMode.SURVIVAL) return "Survival";
        if (mode == GameMode.CREATIVE) return "Creative";
        if (mode == GameMode.ADVENTURE) return "Adventure";
        return "Spectator";
    }

    private boolean sethp(Player p, String[] args) {
        if (args.length != 1) {
            p.sendMessage(PREFIX + ChatColor.RED + "Uzycie: /sethp <hp|max>");
            return true;
        }
        if (plugin.rocks() == null) {
            p.sendMessage(PREFIX + ChatColor.RED + "System surowcow nie jest gotowy.");
            return true;
        }
        String result = setLookedAtStructureHealth(p, args[0]);
        if (result == null) {
            result = plugin.rocks().setLookedAtHealth(p, args[0]);
        }
        if (result == null) {
            p.sendMessage(PREFIX + ChatColor.RED + "Musisz patrzec na strukture, skalke albo drzewo (max 8 blokow)." );
            return true;
        }
        if (result.equals("INVALID")) {
            p.sendMessage(PREFIX + ChatColor.RED + "HP musi byc liczba albo 'max'.");
            return true;
        }
        String[] parts = result.split(":");
        p.sendMessage(PREFIX + ChatColor.GREEN + "Ustawiono HP: " + ChatColor.GOLD + parts[0] + ChatColor.GRAY + " -> " + ChatColor.WHITE + parts[1] + "/" + parts[2] + " HP");
        return true;
    }

    private String setLookedAtStructureHealth(Player player, String value) {
        org.bukkit.Location eye = player.getEyeLocation();
        org.bukkit.util.Vector dir = eye.getDirection().normalize();
        Structure found = null;

        for (double d = 0.0D; d <= 8.0D; d += 0.20D) {
            org.bukkit.block.Block block = eye.clone().add(dir.clone().multiply(d)).getBlock();
            found = plugin.manager().getAt(block);
            if (found != null) break;
        }
        if (found == null) return null;

        int max = found.maxHp > 0 ? found.maxHp : found.type.maxHp(found.tier);
        int hp;
        if (value.equalsIgnoreCase("max")) {
            hp = max;
        } else {
            try { hp = Integer.parseInt(value); }
            catch (NumberFormatException ex) { return "INVALID"; }
            if (hp < 1) hp = 1;
            if (hp > max) hp = max;
        }
        found.maxHp = max;
        found.hp = hp;
        plugin.manager().save();
        return "Struktura:" + hp + ":" + max;
    }

    private boolean enchant(Player p, String[] args) {
        if (args.length != 2) {
            p.sendMessage(PREFIX + ChatColor.RED + "Uzycie: /enchant <nazwa_enchantu> <poziom>" );
            return true;
        }
        ItemStack item = p.getInventory().getItemInMainHand();
        if (item == null || item.getType().name().equals("AIR")) {
            p.sendMessage(PREFIX + ChatColor.RED + "Musisz trzymac item w rece.");
            return true;
        }
        Enchantment ench = findEnchant(args[0]);
        if (ench == null) {
            p.sendMessage(PREFIX + ChatColor.RED + "Nieznany enchant: " + ChatColor.WHITE + args[0]);
            return true;
        }
        int level;
        try { level = Integer.parseInt(args[1]); }
        catch (NumberFormatException ex) {
            p.sendMessage(PREFIX + ChatColor.RED + "Poziom enchantu musi byc liczba.");
            return true;
        }
        if (level < 1 || level > 100) {
            p.sendMessage(PREFIX + ChatColor.RED + "Poziom musi byc w zakresie 1-100.");
            return true;
        }
        try {
            item.addUnsafeEnchantment(ench, level);
            p.getInventory().setItemInMainHand(item);
            p.updateInventory();
            p.sendMessage(PREFIX + ChatColor.GREEN + "Dodano " + ChatColor.GOLD + niceEnchant(ench) + " " + level + ChatColor.GREEN + " do trzymanego itemu.");
        } catch (Exception ex) {
            p.sendMessage(PREFIX + ChatColor.RED + "Nie udalo sie dodac enchantu do tego itemu.");
        }
        return true;
    }

    private Enchantment findEnchant(String raw) {
        String s = raw.toLowerCase(Locale.ENGLISH).replace('-', '_').replace(' ', '_');
        if (s.equals("eff") || s.equals("efficiency") || s.equals("dig_speed")) return Enchantment.EFFICIENCY;
        if (s.equals("fortune") || s.equals("loot_bonus_blocks")) return Enchantment.FORTUNE;
        if (s.equals("silk") || s.equals("silk_touch")) return Enchantment.SILK_TOUCH;
        if (s.equals("unbreaking") || s.equals("durability")) return Enchantment.UNBREAKING;
        if (s.equals("sharp") || s.equals("sharpness") || s.equals("damage_all")) return Enchantment.SHARPNESS;
        if (s.equals("smite") || s.equals("damage_undead")) return Enchantment.SMITE;
        if (s.equals("bane") || s.equals("bane_of_arthropods") || s.equals("damage_arthropods")) return Enchantment.BANE_OF_ARTHROPODS;
        if (s.equals("knockback")) return Enchantment.KNOCKBACK;
        if (s.equals("fire_aspect") || s.equals("fire")) return Enchantment.FIRE_ASPECT;
        if (s.equals("looting") || s.equals("loot_bonus_mobs")) return Enchantment.LOOTING;
        if (s.equals("power") || s.equals("arrow_damage")) return Enchantment.POWER;
        if (s.equals("punch") || s.equals("arrow_knockback")) return Enchantment.PUNCH;
        if (s.equals("flame") || s.equals("arrow_fire")) return Enchantment.FLAME;
        if (s.equals("infinity") || s.equals("arrow_infinite")) return Enchantment.INFINITY;
        if (s.equals("protection") || s.equals("protection_environmental")) return Enchantment.PROTECTION;
        if (s.equals("fire_protection") || s.equals("protection_fire")) return Enchantment.FIRE_PROTECTION;
        if (s.equals("feather_falling") || s.equals("protection_fall")) return Enchantment.FEATHER_FALLING;
        if (s.equals("blast_protection") || s.equals("protection_explosions")) return Enchantment.BLAST_PROTECTION;
        if (s.equals("projectile_protection") || s.equals("protection_projectile")) return Enchantment.PROJECTILE_PROTECTION;
        if (s.equals("respiration") || s.equals("oxygen")) return Enchantment.RESPIRATION;
        if (s.equals("aqua_affinity") || s.equals("water_worker")) return Enchantment.AQUA_AFFINITY;
        if (s.equals("thorns")) return Enchantment.THORNS;
        NamespacedKey key = NamespacedKey.fromString(s);
        if (key == null) return null;
        return RegistryAccess.registryAccess()
                .getRegistry(RegistryKey.ENCHANTMENT)
                .get(key);
    }

    private String niceEnchant(Enchantment e) {
        if (e == Enchantment.EFFICIENCY) return "Efficiency";
        if (e == Enchantment.FORTUNE) return "Fortune";
        if (e == Enchantment.SILK_TOUCH) return "Silk Touch";
        if (e == Enchantment.UNBREAKING) return "Unbreaking";
        if (e == Enchantment.SHARPNESS) return "Sharpness";
        return prettyEnchant(e);
    }

    private String prettyEnchant(Enchantment e) {
        if (e == null) return "Unknown";
        String raw = e.getKey().value().replace('_', ' ');
        StringBuilder out = new StringBuilder(raw.length());
        boolean upper = true;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (upper && Character.isLetter(c)) {
                out.append(Character.toUpperCase(c));
                upper = false;
            } else {
                out.append(c);
                if (c == ' ') upper = true;
            }
        }
        return out.toString();
    }
}
