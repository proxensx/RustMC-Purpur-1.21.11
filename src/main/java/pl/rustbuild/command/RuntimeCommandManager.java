package pl.rustbuild.command;

import org.bukkit.Bukkit;
import org.bukkit.command.defaults.BukkitCommand;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandMap;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Rejestruje komendy bez sekcji commands: w plugin.yml.
 *
 * Dziala na runtime CommandMap, zachowuje aliasy, permissions i potrafi
 * przejac np. /tp od vanilla bez usuwania /minecraft:tp. Przy wylaczeniu
 * pluginu przywraca poprzednie bare command mappings.
 */
public final class RuntimeCommandManager {
    private final Plugin plugin;
    private final CommandMap commandMap;
    private final Map<String, Command> knownCommands;
    private final List<Command> registered = new ArrayList<Command>();
    private final Map<String, Command> displaced = new LinkedHashMap<String, Command>();
    private final Map<String, RuntimeCommand> byLabel = new HashMap<String, RuntimeCommand>();

    public RuntimeCommandManager(Plugin plugin) {
        this.plugin = plugin;
        this.commandMap = findCommandMap();
        this.knownCommands = findKnownCommands(commandMap);
    }

    public void register(String name,
                         List<String> aliases,
                         String permission,
                         String description,
                         CommandExecutor executor,
                         TabCompleter completer,
                         boolean forceBareName) {
        String canonical = normalize(name);
        List<String> normalizedAliases = new ArrayList<String>();
        if (aliases != null) {
            for (String alias : aliases) {
                String n = normalize(alias);
                if (!n.isEmpty() && !n.equals(canonical)) normalizedAliases.add(n);
            }
        }

        RuntimeCommand command = new RuntimeCommand(
                canonical,
                description == null ? "" : description,
                normalizedAliases,
                permission,
                executor,
                completer
        );

        if (forceBareName) {
            displace(canonical);
            for (String alias : normalizedAliases) displace(alias);
        }

        commandMap.register(plugin.getName().toLowerCase(Locale.ENGLISH), command);
        registered.add(command);
        byLabel.put(canonical, command);
        for (String alias : normalizedAliases) byLabel.put(alias, command);
    }

    public boolean isRegistered(String label) {
        if (label == null) return false;
        String clean = label.startsWith("/") ? label.substring(1) : label;
        int colon = clean.indexOf(':');
        if (colon >= 0 && colon + 1 < clean.length()) clean = clean.substring(colon + 1);
        return byLabel.containsKey(normalize(clean));
    }

    public void close() {
        if (knownCommands != null) {
            for (Map.Entry<String, RuntimeCommand> entry : byLabel.entrySet()) {
                String key = entry.getKey();
                Command current = knownCommands.get(key);
                if (current == entry.getValue()) knownCommands.remove(key);
            }
            for (Command command : registered) {
                String namespaced = plugin.getName().toLowerCase(Locale.ENGLISH) + ":" + command.getName();
                if (knownCommands.get(namespaced) == command) knownCommands.remove(namespaced);
                for (String alias : command.getAliases()) {
                    String aliasNamespaced = plugin.getName().toLowerCase(Locale.ENGLISH) + ":" + alias;
                    if (knownCommands.get(aliasNamespaced) == command) knownCommands.remove(aliasNamespaced);
                }
            }
            for (Map.Entry<String, Command> entry : displaced.entrySet()) {
                if (!knownCommands.containsKey(entry.getKey()) && entry.getValue() != null) {
                    knownCommands.put(entry.getKey(), entry.getValue());
                }
            }
        }

        for (Command command : registered) {
            try { command.unregister(commandMap); } catch (Throwable ignored) {}
        }
        registered.clear();
        byLabel.clear();
        displaced.clear();
    }

    private void displace(String key) {
        if (knownCommands == null) return;
        String normalized = normalize(key);
        Command old = knownCommands.get(normalized);
        if (old != null) {
            if (!displaced.containsKey(normalized)) displaced.put(normalized, old);
            knownCommands.remove(normalized);
        }
    }

    private CommandMap findCommandMap() {
        Object server = Bukkit.getServer();

        try {
            Method method = server.getClass().getMethod("getCommandMap");
            method.setAccessible(true);
            Object result = method.invoke(server);
            if (result instanceof CommandMap) return (CommandMap) result;
        } catch (Throwable ignored) {}

        Class<?> type = server.getClass();
        while (type != null) {
            try {
                Field field = type.getDeclaredField("commandMap");
                field.setAccessible(true);
                Object result = field.get(server);
                if (result instanceof CommandMap) return (CommandMap) result;
            } catch (Throwable ignored) {}
            type = type.getSuperclass();
        }

        throw new IllegalStateException("Nie mozna znalezc Bukkit CommandMap.");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Command> findKnownCommands(CommandMap map) {
        Class<?> type = map.getClass();
        while (type != null) {
            try {
                Field field = type.getDeclaredField("knownCommands");
                field.setAccessible(true);
                Object value = field.get(map);
                if (value instanceof Map) return (Map<String, Command>) value;
            } catch (Throwable ignored) {}
            type = type.getSuperclass();
        }
        return null;
    }

    private String normalize(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ENGLISH);
    }

    private final class RuntimeCommand extends BukkitCommand {
        private final CommandExecutor executor;
        private final TabCompleter completer;

        RuntimeCommand(String name,
                       String description,
                       List<String> aliases,
                       String permission,
                       CommandExecutor executor,
                       TabCompleter completer) {
            super(name, description, "/" + name, aliases == null ? Collections.<String>emptyList() : aliases);
            this.executor = executor;
            this.completer = completer;
            if (permission != null && !permission.trim().isEmpty()) setPermission(permission);
        }

        @Override
        public boolean execute(CommandSender sender, String commandLabel, String[] args) {
            String permission = getPermission();
            if (permission != null && !permission.isEmpty() && !sender.hasPermission(permission)) {
                sender.sendMessage("§8[§6RustMC§8] §cBrak uprawnien.");
                return true;
            }
            try {
                return executor == null || executor.onCommand(sender, this, commandLabel, args);
            } catch (Throwable t) {
                plugin.getLogger().severe("Blad komendy /" + getName() + ": " + t.getMessage());
                t.printStackTrace();
                sender.sendMessage("§8[§6RustMC§8] §cWystapil blad podczas wykonywania komendy.");
                return true;
            }
        }

        @Override
        public List<String> tabComplete(CommandSender sender, String alias, String[] args) throws IllegalArgumentException {
            if (completer == null) return Collections.emptyList();
            List<String> result = completer.onTabComplete(sender, this, alias, args);
            return result == null ? Collections.<String>emptyList() : result;
        }
    }
}
