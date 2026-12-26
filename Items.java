package me.liferecon;

import java.util.Map;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.persistence.PersistentDataType;

final class Items {
    private final LifeRecon plugin;
    private final NamespacedKey kind, boost, original;

    Items(LifeRecon plugin) {
        this.plugin = plugin;
        kind = new NamespacedKey(plugin, "kind");
        boost = new NamespacedKey(plugin, "boost");
        original = new NamespacedKey(plugin, "original");
    }

    private boolean textures() { return plugin.getConfig().getBoolean("custom-textures", true); }

    private ItemStack make(Material m, String id, Component name) {
        ItemStack it = new ItemStack(m);
        var meta = it.getItemMeta();
        meta.displayName(name.decoration(TextDecoration.ITALIC, false));
        meta.getPersistentDataContainer().set(kind, PersistentDataType.STRING, id);
        if (id.equals("shard") || id.equals("reroll")) meta.setMaxStackSize(1);
        if (textures()) meta.setItemModel(new NamespacedKey("liferecon", id));
        it.setItemMeta(meta);
        return it;
    }

    String kindOf(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return null;
        return it.getItemMeta().getPersistentDataContainer().get(kind, PersistentDataType.STRING);
    }

    boolean is(ItemStack it, String id) { return id.equals(kindOf(it)); }

    boolean bound(ItemStack it) { return is(it, "shard") || is(it, "reroll"); }

    ItemStack shard(ShardType t, int tier) {
        ItemStack it = make(Material.ECHO_SHARD, "shard",
                Component.text("Recon Shard (" + t.title + ")" + (tier == 2 ? " II" : ""), t.color));
        if (!textures()) return it;
        var meta = it.getItemMeta();
        meta.setItemModel(new NamespacedKey("liferecon",
                "shard_" + t.name().toLowerCase(java.util.Locale.ROOT) + (tier == 2 ? "_2" : "")));
        it.setItemMeta(meta);
        return it;
    }

    ItemStack fragment() {
        return make(Material.LAPIS_LAZULI, "fragment",
                Component.text("Recon Fragment", NamedTextColor.BLUE).decorate(TextDecoration.ITALIC));
    }

    ItemStack reroll() {
        Component noise = Component.text("abcd", NamedTextColor.DARK_RED).decorate(TextDecoration.OBFUSCATED);
        return make(Material.AMETHYST_SHARD, "reroll", Component.empty().append(noise)
                .append(Component.text(" Reroll Shard ", NamedTextColor.RED)).append(noise));
    }

    ItemStack heart() { return make(Material.NETHER_STAR, "heart", Component.text("Heart", NamedTextColor.RED)); }

    ItemStack beacon() { return make(Material.BEACON, "revive", Component.text("Revive Beacon", NamedTextColor.LIGHT_PURPLE)); }

    /** Exactly one bound item, matching the player's saved data. */
    void ensure(Player p) {
        var d = plugin.data(p);
        var inv = p.getInventory();
        ItemStack want = d.rerolling ? reroll() : shard(d.type, d.tier);
        if (bound(p.getItemOnCursor())) p.setItemOnCursor(null);
        int slot = -1;
        for (int i = 0; i < inv.getSize(); i++) {
            if (!bound(inv.getItem(i))) continue;
            if (slot == -1) slot = i;
            else inv.setItem(i, null);
        }
        if (slot == -1) slot = inv.firstEmpty();
        if (slot == -1) {
            slot = 9;
            p.getWorld().dropItemNaturally(p.getLocation(), inv.getItem(slot));
        }
        inv.setItem(slot, want);
    }

    void giveOrDrop(Player p, ItemStack it) {
        p.getInventory().addItem(it).values().forEach(rest -> p.getWorld().dropItemNaturally(p.getLocation(), rest));
    }

    /** Adds a temporary shard enchant and remembers the level the item had before. */
    void boost(ItemStack it, Enchantment e, int level) {
        var meta = it.getItemMeta();
        String current = meta.getPersistentDataContainer().get(boost, PersistentDataType.STRING);
        if (current != null) {
            if (current.equals(e.getKey().getKey()) && meta.getEnchantLevel(e) == level) return;
            strip(it); // left over from a previous shard or level
            meta = it.getItemMeta();
        }
        if (meta.getEnchantLevel(e) >= level) return;
        meta.getPersistentDataContainer().set(boost, PersistentDataType.STRING, e.getKey().getKey());
        meta.getPersistentDataContainer().set(original, PersistentDataType.INTEGER, meta.getEnchantLevel(e));
        meta.addEnchant(e, level, true);
        it.setItemMeta(meta);
    }

    void strip(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return;
        var meta = it.getItemMeta();
        var pdc = meta.getPersistentDataContainer();
        String id = pdc.get(boost, PersistentDataType.STRING);
        if (id == null) return;
        Enchantment e = Map.of("soul_speed", Enchantment.SOUL_SPEED, "fire_aspect", Enchantment.FIRE_ASPECT,
                "aqua_affinity", Enchantment.AQUA_AFFINITY, "feather_falling", Enchantment.FEATHER_FALLING).get(id);
        int before = pdc.getOrDefault(original, PersistentDataType.INTEGER, 0);
        meta.removeEnchant(e);
        if (before > 0) meta.addEnchant(e, before, true);
        pdc.remove(boost);
        pdc.remove(original);
        it.setItemMeta(meta);
    }

    void stripAll(Player p) {
        for (ItemStack it : p.getInventory().getContents()) strip(it);
    }

    void registerRecipes() {
        add("tier2", new ItemStack(Material.DIAMOND), " F ", "FSF", " F ",
                Map.of('F', Material.LAPIS_LAZULI, 'S', Material.ECHO_SHARD));
        add("reroll", reroll(), "BTB", "TST", "BTB",
                Map.of('B', Material.DIAMOND_BLOCK, 'T', Material.TOTEM_OF_UNDYING, 'S', Material.ECHO_SHARD));
        add("heart", heart(), "GDG", "DND", "GDG",
                Map.of('G', Material.GOLD_BLOCK, 'D', Material.DIAMOND_BLOCK, 'N', Material.NETHER_STAR));
        add("revive", beacon(), "HOH", "OBO", "HOH",
                Map.of('H', Material.NETHER_STAR, 'O', Material.OBSIDIAN, 'B', Material.BEACON));
    }

    private void add(String id, ItemStack result, String a, String b, String c, Map<Character, Material> in) {
        NamespacedKey key = new NamespacedKey(plugin, id);
        ShapedRecipe r = new ShapedRecipe(key, result);
        r.shape(a, b, c);
        in.forEach((ch, m) -> r.setIngredient(ch, new RecipeChoice.MaterialChoice(m)));
        Bukkit.removeRecipe(key);
        Bukkit.addRecipe(r);
    }
}
