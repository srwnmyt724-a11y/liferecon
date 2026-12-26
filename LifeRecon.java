package me.liferecon;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.attribute.Attribute;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

public final class LifeRecon extends JavaPlugin {
    static final class Data {
        String name;
        ShardType type;
        int tier = 1, hearts;
        boolean rerolling;
        long readyAt;
    }

    private final Map<UUID, Data> players = new HashMap<>();
    final Set<UUID> eliminated = ConcurrentHashMap.newKeySet();
    Items items;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        load();
        items = new Items(this);
        items.registerRecipes();
        var pm = getServer().getPluginManager();
        pm.registerEvents(new HeartListener(this), this);
        ShardListener shards = new ShardListener(this);
        pm.registerEvents(shards, this);
        getServer().getScheduler().runTaskTimer(this, shards::tick, 20L, 10L);
        for (Player p : Bukkit.getOnlinePlayers()) { data(p); applyHearts(p); items.ensure(p); }
    }

    @Override
    public void onDisable() {
        Bukkit.getOnlinePlayers().forEach(items::stripAll);
        save();
    }

    Data data(Player p) {
        Data d = players.computeIfAbsent(p.getUniqueId(), id -> {
            Data n = new Data();
            n.type = randomType(null);
            n.hearts = getConfig().getInt("hearts.start");
            return n;
        });
        if (!p.getName().equals(d.name)) { d.name = p.getName(); save(); }
        return d;
    }

    static ShardType randomType(ShardType not) {
        ShardType t;
        do t = ShardType.values()[ThreadLocalRandom.current().nextInt(ShardType.values().length)];
        while (t == not);
        return t;
    }

    void applyHearts(Player p) {
        var attr = p.getAttribute(Attribute.MAX_HEALTH);
        if (attr == null) return;
        attr.setBaseValue(Math.max(1, data(p).hearts) * 2.0);
        if (p.getHealth() > attr.getValue()) p.setHealth(attr.getValue());
    }

    boolean revive(UUID id) {
        if (!eliminated.remove(id)) return false;
        players.get(id).hearts = getConfig().getInt("hearts.revive");
        save();
        return true;
    }

    String nameOf(UUID id) { return players.get(id).name; }

    private void load() {
        var y = YamlConfiguration.loadConfiguration(new File(getDataFolder(), "data.yml"));
        for (String key : y.getKeys(false)) {
            var s = y.getConfigurationSection(key);
            Data d = new Data();
            d.name = s.getString("name");
            d.type = ShardType.valueOf(s.getString("type"));
            d.tier = s.getInt("tier", 1);
            d.hearts = s.getInt("hearts");
            d.rerolling = s.getBoolean("rerolling");
            d.readyAt = s.getLong("readyAt");
            UUID id = UUID.fromString(key);
            players.put(id, d);
            if (s.getBoolean("eliminated")) eliminated.add(id);
        }
    }

    void save() {
        var y = new YamlConfiguration();
        players.forEach((id, d) -> {
            var s = y.createSection(id.toString());
            s.set("name", d.name);
            s.set("type", d.type.name());
            s.set("tier", d.tier);
            s.set("hearts", d.hearts);
            s.set("rerolling", d.rerolling);
            s.set("readyAt", d.readyAt);
            s.set("eliminated", eliminated.contains(id));
        });
        try { y.save(new File(getDataFolder(), "data.yml")); }
        catch (IOException e) { getLogger().severe("Could not save data.yml: " + e.getMessage()); }
    }

    static void msg(CommandSender to, String text, NamedTextColor color) {
        to.sendMessage(Component.text(text, color));
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        try {
            if (cmd.getName().equals("ls")) return admin(sender, args);
            if (!(sender instanceof Player p)) return true;
            Data d = data(p);
            if (cmd.getName().equals("withdraw")) {
                int n = args.length > 0 ? Integer.parseInt(args[0]) : 1;
                if (n < 1 || n >= d.hearts) { msg(p, "You can't withdraw that many hearts.", NamedTextColor.RED); return true; }
                d.hearts -= n;
                applyHearts(p);
                for (int i = 0; i < n; i++) items.giveOrDrop(p, items.heart());
                save();
            }
            msg(p, "Hearts: " + d.hearts, NamedTextColor.RED);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private boolean admin(CommandSender sender, String[] args) {
        if (args.length < 2) return false;
        UUID id = players.entrySet().stream().filter(e -> args[1].equalsIgnoreCase(e.getValue().name))
                .map(Map.Entry::getKey).findFirst().orElse(null);
        if (id == null) { msg(sender, "Unknown player.", NamedTextColor.RED); return true; }
        Data d = players.get(id);
        Player online = Bukkit.getPlayer(id);
        switch (args[0].toLowerCase()) {
            case "revive" -> { if (!revive(id)) msg(sender, "That player is not eliminated.", NamedTextColor.RED); }
            case "sethearts" -> {
                if (args.length < 3) return false;
                d.hearts = Math.clamp(Integer.parseInt(args[2]), 1, getConfig().getInt("hearts.max"));
                eliminated.remove(id);
                if (online != null) applyHearts(online);
            }
            case "setshard" -> {
                if (args.length < 3) return false;
                d.type = ShardType.valueOf(args[2].toUpperCase());
                d.rerolling = false;
                if (online != null) items.ensure(online);
            }
            default -> { return false; }
        }
        save();
        msg(sender, "Done.", NamedTextColor.GREEN);
        return true;
    }
}
