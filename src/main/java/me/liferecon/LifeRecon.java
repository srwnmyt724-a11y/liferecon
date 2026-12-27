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
    private record Lift(UUID caster, long until) {}
    private final Map<UUID, Lift> lifted = new HashMap<>();

    void creditLift(Player victim, Player caster) {
        lifted.put(victim.getUniqueId(), new Lift(caster.getUniqueId(), System.currentTimeMillis() + 10_000));
    }

    /** The vanilla killer, or the Wind user who launched a player that then fell to death. */
    Player killerOf(Player victim) {
        if (victim.getKiller() != null) return victim.getKiller();
        Lift lift = lifted.get(victim.getUniqueId());
        var cause = victim.getLastDamageCause();
        if (lift == null || lift.until() < System.currentTimeMillis() || cause == null
                || cause.getCause() != org.bukkit.event.entity.EntityDamageEvent.DamageCause.FALL) return null;
        return Bukkit.getPlayer(lift.caster());
    }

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
            String name = cmd.getName();
            if (name.equals("ls")) return admin(sender, args);
            if (name.equals("reroll") || name.equals("setshard") || name.equals("cooldownreset")) {
                String[] full = new String[args.length + 1];
                full[0] = name;
                System.arraycopy(args, 0, full, 1, args.length);
                return admin(sender, full);
            }
            if (name.equals("reload")) {
                reloadConfig();
                items.registerRecipes();
                msg(sender, "config.yml reloaded.", NamedTextColor.GREEN);
                return true;
            }
            if (!(sender instanceof Player p)) return true;
            Data d = data(p);
            if (name.equals("info")) { info(p, d); return true; }
            if (name.equals("withdraw")) {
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

    /** Gives a different random shard at level 1. Works for offline players too. */
    private void reroll(UUID id) {
        Data d = players.get(id);
        d.type = randomType(d.type);
        d.tier = 1;
        d.rerolling = false;
        Player online = Bukkit.getPlayer(id);
        if (online != null) {
            items.ensure(online);
            msg(online, "Your new shard: " + d.type.title, d.type.color);
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        String name = cmd.getName();
        if (name.equals("reroll") || name.equals("setshard") || name.equals("cooldownreset")) {
            String[] full = new String[args.length + 1];
            full[0] = name;
            System.arraycopy(args, 0, full, 1, args.length);
            args = full;
        } else if (!name.equals("ls")) return List.of();
        List<String> options = new ArrayList<>();
        if (args.length == 1) options.addAll(List.of("reroll", "setshard", "sethearts", "revive"));
        else if (args.length == 2) {
            players.values().forEach(d -> options.add(d.name));
            if (args[0].equalsIgnoreCase("reroll") || args[0].equalsIgnoreCase("cooldownreset")) options.add("all");
        } else if (args[0].equalsIgnoreCase("setshard")) {
            if (args.length == 3) for (ShardType t : ShardType.values()) options.add(t.name().toLowerCase(Locale.ROOT));
            if (args.length == 4) options.addAll(List.of("1", "2"));
        }
        String typed = args[args.length - 1].toLowerCase(Locale.ROOT);
        return options.stream().filter(o -> o != null && o.toLowerCase(Locale.ROOT).startsWith(typed)).toList();
    }

    private void info(Player p, Data d) {
        if (d.rerolling) { msg(p, "Right click your Reroll Shard to get a new shard.", NamedTextColor.YELLOW); return; }
        msg(p, "Recon Shard (" + d.type.title + ") level " + d.tier, d.type.color);
        String text = switch (d.type) {
            case STRENGTH -> "Permanent Strength. Right click: Weakness to players nearby. You take less damage.";
            case SPEED -> "Permanent Speed. Right click: Slowness to players nearby. Your boots get Soul Speed.";
            case FLAME -> "Permanent Fire Resistance. Right click: shoot a fireball. Your sword gets Fire Aspect.";
            case SNAKE -> "Permanent Speed. Right click: throw a Poison potion.";
            case WATER -> "Permanent Dolphin's Grace and Water Breathing. Your helmet gets Aqua Affinity.";
            case WIND -> "Permanent Jump Boost. Right click: launch yourself and players nearby into the air, "
                    + "only you take no fall damage. Your boots get Feather Falling.";
        };
        msg(p, text, NamedTextColor.WHITE);
        if (d.type == ShardType.WATER) return;
        long left = Math.max(0, (d.readyAt - System.currentTimeMillis() + 999) / 1000);
        msg(p, "Cooldown: " + getConfig().getInt("cooldown-seconds.tier" + d.tier) + "s (" 
                + (left == 0 ? "ready" : left + "s left") + ")", NamedTextColor.GRAY);
    }

    private boolean admin(CommandSender sender, String[] args) {
        if (args.length < 2) return false;
        if (args[0].equalsIgnoreCase("cooldownreset")) {
            boolean all = args[1].equalsIgnoreCase("all");
            var targets = players.values().stream().filter(x -> all || args[1].equalsIgnoreCase(x.name)).toList();
            targets.forEach(x -> x.readyAt = 0);
            save();
            msg(sender, "Cooldown reset for " + targets.size() + " players.", NamedTextColor.GREEN);
            return true;
        }
        if (args[0].equalsIgnoreCase("reroll") && args[1].equalsIgnoreCase("all")) {
            players.keySet().forEach(this::reroll);
            save();
            msg(sender, "Rerolled " + players.size() + " players.", NamedTextColor.GREEN);
            return true;
        }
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
            case "reroll" -> reroll(id);
            case "setshard" -> {
                if (args.length < 3) return false;
                int tier = args.length > 3 ? Integer.parseInt(args[3]) : 1;
                if (tier < 1 || tier > 2) { msg(sender, "Level must be 1 or 2.", NamedTextColor.RED); return true; }
                d.type = ShardType.valueOf(args[2].toUpperCase(Locale.ROOT));
                d.tier = tier;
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
