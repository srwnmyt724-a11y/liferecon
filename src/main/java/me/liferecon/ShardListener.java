package me.liferecon;

import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Keyed;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.enchantment.PrepareItemEnchantEvent;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EnchantingInventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

final class ShardListener implements Listener {
    private static final List<PotionEffectType> MANAGED = List.of(PotionEffectType.STRENGTH, PotionEffectType.SPEED,
            PotionEffectType.FIRE_RESISTANCE, PotionEffectType.DOLPHINS_GRACE, PotionEffectType.WATER_BREATHING,
            PotionEffectType.JUMP_BOOST);

    private final LifeRecon plugin;
    private final Items items;
    private final Map<UUID, Long> noFall = new HashMap<>();
    private final Map<UUID, Integer> missing = new HashMap<>();

    ShardListener(LifeRecon plugin) { this.plugin = plugin; this.items = plugin.items; }

    // ---------- passive effects ----------
    void tick() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            var d = plugin.data(p);
            ShardType t = d.rerolling ? null : d.type;
            List<PotionEffectType> wanted = t == null ? List.of() : switch (t) {
                case STRENGTH -> List.of(PotionEffectType.STRENGTH);
                case SPEED, SNAKE -> List.of(PotionEffectType.SPEED);
                case FLAME -> List.of(PotionEffectType.FIRE_RESISTANCE);
                case WATER -> List.of(PotionEffectType.DOLPHINS_GRACE, PotionEffectType.WATER_BREATHING);
                case WIND -> List.of(PotionEffectType.JUMP_BOOST);
            };
            for (PotionEffectType type : MANAGED) {
                PotionEffect now = p.getPotionEffect(type);
                int amp = d.tier - 1;
                if (wanted.contains(type)) {
                    if (now != null && now.isInfinite() && now.getAmplifier() != amp) p.removePotionEffect(type);
                    if (now == null || !now.isInfinite() || now.getAmplifier() != amp)
                        p.addPotionEffect(new PotionEffect(type, PotionEffect.INFINITE_DURATION, amp, true, false, true));
                } else if (now != null && now.isInfinite() && now.isAmbient()) {
                    p.removePotionEffect(type);
                }
            }
            enchants(p, t, d.tier);
            // safety net: exactly one shard must exist, whatever happened to it
            if (p.isDead()) continue;
            int count = countBound(p);
            if (count == 1) missing.remove(p.getUniqueId());
            else if (count > 1 || p.getGameMode() != GameMode.CREATIVE
                    || missing.merge(p.getUniqueId(), 1, Integer::sum) >= 20) {
                missing.remove(p.getUniqueId());
                items.ensure(p);
            }
        }
    }

    private int countBound(Player p) {
        int n = items.bound(p.getItemOnCursor()) ? 1 : 0;
        for (ItemStack it : p.getInventory().getContents()) if (items.bound(it)) n++;
        var top = p.getOpenInventory().getTopInventory();
        if (top.getType() == InventoryType.WORKBENCH)
            for (ItemStack it : top.getContents()) if (items.bound(it)) n++;
        return n;
    }

    /** All matching items in the inventory carry the shard enchant, so there is nothing to wait for. */
    private void enchants(Player p, ShardType t, int tier) {
        String suffix = null;
        Enchantment e = null;
        int level = tier;
        if (t == ShardType.SPEED) { suffix = "_BOOTS"; e = Enchantment.SOUL_SPEED; }
        if (t == ShardType.WIND) { suffix = "_BOOTS"; e = Enchantment.FEATHER_FALLING; }
        if (t == ShardType.WATER) { suffix = "_HELMET"; e = Enchantment.AQUA_AFFINITY; }
        if (t == ShardType.FLAME) { suffix = "_SWORD"; e = Enchantment.FIRE_ASPECT; level = tier + 1; }
        for (ItemStack it : p.getInventory().getContents()) {
            if (it == null || it.isEmpty()) continue;
            if (suffix != null && it.getType().name().endsWith(suffix)) items.boost(it, e, level);
            else items.strip(it);
        }
    }

    private void refresh(Player p) {
        var d = plugin.data(p);
        enchants(p, d.rerolling ? null : d.type, d.tier);
    }

    private void refreshNextTick(Player p) {
        Bukkit.getScheduler().runTask(plugin, () -> { if (p.isOnline()) refresh(p); });
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHeld(PlayerItemHeldEvent e) { refresh(e.getPlayer()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent e) {
        if (e.getEntity() instanceof Player p) refreshNextTick(p);
    }

    /** Anvil, grindstone etc.: take the temporary enchant off the item before it goes in. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onWorkstationClick(InventoryClickEvent e) {
        Player p = (Player) e.getWhoClicked();
        refreshNextTick(p);
        switch (e.getView().getTopInventory().getType()) {
            case ANVIL, GRINDSTONE, SMITHING, ENCHANTING, WORKBENCH -> {
                items.strip(e.getCurrentItem());
                items.strip(e.getCursor());
                if (e.getHotbarButton() >= 0) items.strip(p.getInventory().getItem(e.getHotbarButton()));
                if (e.getClick() == ClickType.SWAP_OFFHAND) items.strip(p.getInventory().getItemInOffHand());
            }
            default -> { }
        }
    }

    @EventHandler
    public void onItemSpawn(ItemSpawnEvent e) {
        ItemStack it = e.getEntity().getItemStack();
        if (items.bound(it)) { e.setCancelled(true); return; }
        items.strip(it);
        e.getEntity().setItemStack(it);
    }

    // ---------- join / death ----------
    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        plugin.data(e.getPlayer());
        plugin.applyHearts(e.getPlayer());
        items.ensure(e.getPlayer());
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> { plugin.applyHearts(p); items.ensure(p); });
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDeath(PlayerDeathEvent e) {
        e.getDrops().removeIf(items::bound);
        e.getDrops().forEach(items::strip);
        // If natural deaths are free, they must not give free fragments either
        Player killer = plugin.killerOf(e.getPlayer());
        if (plugin.getConfig().getBoolean("hearts.lose-on-natural-death")
                || (killer != null && killer != e.getPlayer())) e.getDrops().add(items.fragment());
    }

    // ---------- abilities ----------
    @EventHandler
    public void onUse(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        if (e.getClickedBlock() != null && e.getAction() == Action.RIGHT_CLICK_BLOCK
                && e.getClickedBlock().getType().name().endsWith("_SHELF")) {
            for (int i = 0; i < 9; i++)
                if (items.bound(p.getInventory().getItem(i))) { e.setCancelled(true); break; }
        }
        ItemStack it = e.getItem();
        if (!items.bound(it) || (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK)) return;
        // Off-hand shard: don't fire by accident while eating, blocking or placing with the main hand
        if (e.getHand() == org.bukkit.inventory.EquipmentSlot.OFF_HAND
                && !p.getInventory().getItemInMainHand().isEmpty()) return;
        e.setCancelled(true);
        var d = plugin.data(p);
        if (items.is(it, "reroll")) {
            d.type = LifeRecon.randomType(d.type);
            d.rerolling = false;
            d.tier = 1;
            items.ensure(p);
            plugin.save();
            LifeRecon.msg(p, "Your new shard: " + d.type.title, d.type.color);
            return;
        }
        if (d.type == ShardType.WATER) return;
        long left = d.readyAt - System.currentTimeMillis();
        if (left > 0) {
            p.sendActionBar(Component.text("Cooldown: " + (left / 1000 + 1) + "s", NamedTextColor.RED));
            return;
        }
        var cfg = plugin.getConfig();
        double r = cfg.getDouble("ability.radius");
        List<Player> near = p.getWorld().getPlayers().stream().filter(o -> o != p && !o.isDead()
                && o.getGameMode() != GameMode.SPECTATOR && o.getLocation().distanceSquared(p.getLocation()) <= r * r).toList();
        switch (d.type) {
            case STRENGTH -> debuff(near, PotionEffectType.WEAKNESS, d.tier);
            case SPEED -> debuff(near, PotionEffectType.SLOWNESS, d.tier);
            case FLAME -> {
                LargeFireball ball = p.launchProjectile(LargeFireball.class, p.getEyeLocation().getDirection().multiply(1.5));
                ball.setYield(d.tier);
                boolean breaks = cfg.getBoolean("ability.fireball-breaks-blocks");
                ball.setIsIncendiary(breaks);
                if (!breaks) ball.getPersistentDataContainer().set(new org.bukkit.NamespacedKey(plugin, "safe"),
                        org.bukkit.persistence.PersistentDataType.BOOLEAN, true);
            }
            case SNAKE -> {
                ItemStack potion = new ItemStack(Material.SPLASH_POTION);
                PotionMeta meta = (PotionMeta) potion.getItemMeta();
                meta.addCustomEffect(new PotionEffect(PotionEffectType.POISON,
                        cfg.getInt("ability.poison-seconds") * 20, d.tier - 1), true);
                potion.setItemMeta(meta);
                p.launchProjectile(SplashPotion.class).setItem(potion);
            }
            case WIND -> {
                double height = cfg.getDouble("ability.wind-height") * d.tier;
                noFall.put(p.getUniqueId(), System.currentTimeMillis() + 20_000);
                near.forEach(o -> { plugin.creditLift(o, p); lift(o, height); });
                lift(p, height);
            }
            default -> { }
        }
        d.readyAt = System.currentTimeMillis() + cfg.getInt("cooldown-seconds.tier" + d.tier) * 1000L;
        plugin.save();
    }

    private void debuff(List<Player> targets, PotionEffectType type, int tier) {
        int ticks = plugin.getConfig().getInt("ability.debuff-seconds") * 20;
        targets.forEach(o -> o.addPotionEffect(new PotionEffect(type, ticks, tier - 1)));
    }

    /** Throws the player upwards, about the given number of blocks. */
    private void lift(Player p, double height) {
        double speed = 0.5;
        while (speed < 3.9 && apex(speed) < height) speed += 0.05;
        p.setVelocity(p.getVelocity().setY(speed));
    }

    /** Vanilla jump physics: how high an upward speed carries a player. */
    private static double apex(double speed) {
        double y = 0;
        for (double v = speed; v > 0; v = (v - 0.08) * 0.98) y += v;
        return y;
    }

    @EventHandler
    public void onExplode(EntityExplodeEvent e) {
        if (e.getEntity().getPersistentDataContainer().has(new org.bukkit.NamespacedKey(plugin, "safe")))
            e.blockList().clear();
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        if (e.getCause() == EntityDamageEvent.DamageCause.FALL) {
            Long until = noFall.remove(p.getUniqueId());
            if (until != null && until > System.currentTimeMillis()) { e.setCancelled(true); return; }
        }
        var d = plugin.data(p);
        if (d.rerolling || d.type != ShardType.STRENGTH
                || e.getCause() == EntityDamageEvent.DamageCause.VOID
                || e.getCause() == EntityDamageEvent.DamageCause.KILL) return;
        double dealt = e.getFinalDamage();
        double cut = plugin.getConfig().getDouble("strength-damage-reduction-per-tier") * d.tier;
        if (dealt > 0) e.setDamage(e.getDamage() * Math.max(0, dealt - cut) / dealt);
    }

    // ---------- soulbound ----------
    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent e) {
        if (items.bound(e.getItemDrop().getItemStack())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onClick(InventoryClickEvent e) {
        Player p = (Player) e.getWhoClicked();
        var view = e.getView();
        ItemStack current = e.getCurrentItem(), cursor = e.getCursor();
        ItemStack swapped = null;
        if (e.getHotbarButton() >= 0) swapped = p.getInventory().getItem(e.getHotbarButton());
        if (e.getClick() == ClickType.SWAP_OFFHAND) swapped = p.getInventory().getItemInOffHand();
        if (!items.bound(current) && !items.bound(cursor) && !items.bound(swapped)) return;

        boolean bundle = (current != null && current.getType().name().endsWith("BUNDLE"))
                || cursor.getType().name().endsWith("BUNDLE");
        boolean outside = e.getRawSlot() < 0 || e.getClick() == ClickType.DROP || e.getClick() == ClickType.CONTROL_DROP;
        InventoryType top = view.getTopInventory().getType();
        boolean intoTop = e.getClickedInventory() == view.getTopInventory();
        boolean shiftOut = e.isShiftClick() && top != InventoryType.CRAFTING;
        if (bundle || outside || (top != InventoryType.WORKBENCH && (intoTop || shiftOut))) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrag(InventoryDragEvent e) {
        if (!items.bound(e.getOldCursor())) return;
        var top = e.getView().getTopInventory();
        if (top.getType() != InventoryType.WORKBENCH && e.getRawSlots().stream().anyMatch(s -> s < top.getSize()))
            e.setCancelled(true);
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        Player p = (Player) e.getPlayer();
        var top = e.getInventory();
        refreshNextTick(p);
        boolean had = items.bound(p.getItemOnCursor());
        if (had) p.setItemOnCursor(null);
        for (int i = 0; i < top.getSize(); i++) {
            ItemStack it = top.getItem(i);
            if (items.bound(it)) { top.setItem(i, null); had = true; }
            else if (top.getType() != InventoryType.PLAYER) items.strip(it);
        }
        if (had) Bukkit.getScheduler().runTask(plugin, () -> { if (p.isOnline()) items.ensure(p); });
    }

    @EventHandler
    public void onEntityUse(PlayerInteractEntityEvent e) {
        ItemStack held = e.getPlayer().getInventory().getItem(e.getHand());
        if (items.bound(held)) e.setCancelled(true);
    }

    @EventHandler
    public void onArmorStand(PlayerArmorStandManipulateEvent e) {
        if (items.bound(e.getPlayerItem())) e.setCancelled(true);
    }

    // ---------- crafting ----------
    private String ourRecipe(org.bukkit.inventory.Recipe r) {
        return r instanceof Keyed k && k.getKey().getNamespace().equals("liferecon") ? k.getKey().getKey() : null;
    }

    /** True if every custom item in the grid belongs in this recipe. */
    private boolean valid(String id, ItemStack[] grid, Player p) {
        for (ItemStack it : grid) {
            if (it == null || it.isEmpty()) continue;
            String kind = items.kindOf(it);
            if (id == null) { if (kind != null) return false; continue; }
            String need = switch (it.getType()) {
                case ECHO_SHARD -> "shard";
                case LAPIS_LAZULI -> "fragment";
                case NETHER_STAR -> id.equals("revive") ? "heart" : null;
                default -> null;
            };
            if (!Objects.equals(need, kind)) return false;
        }
        var d = plugin.data(p);
        return !("tier2".equals(id) && d.tier >= 2) && !(("tier2".equals(id) || "reroll".equals(id)) && d.rerolling);
    }

    @EventHandler
    public void onPrepare(PrepareItemCraftEvent e) {
        if (!(e.getView().getPlayer() instanceof Player p)) return;
        if (!valid(ourRecipe(e.getRecipe()), e.getInventory().getMatrix(), p)) e.getInventory().setResult(null);
        else if ("tier2".equals(ourRecipe(e.getRecipe()))) {
            ItemStack preview = new ItemStack(Material.DIAMOND);
            var meta = preview.getItemMeta();
            meta.displayName(Component.text("Tier 2 Upgrade", NamedTextColor.AQUA));
            preview.setItemMeta(meta);
            e.getInventory().setResult(preview);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onCraft(CraftItemEvent e) {
        String id = ourRecipe(e.getRecipe());
        if (!"tier2".equals(id) && !"reroll".equals(id)) return;
        e.setCancelled(true);
        Player p = (Player) e.getWhoClicked();
        if (!valid(id, e.getInventory().getMatrix(), p)) return;
        ItemStack[] grid = e.getInventory().getMatrix();
        for (int i = 0; i < grid.length; i++) {
            if (grid[i] == null) continue;
            if (grid[i].getAmount() > 1) grid[i].setAmount(grid[i].getAmount() - 1);
            else grid[i] = null;
        }
        e.getInventory().setMatrix(grid);
        var d = plugin.data(p);
        if (id.equals("tier2")) d.tier = 2;
        else d.rerolling = true;
        plugin.save();
        Bukkit.getScheduler().runTask(plugin, () -> { items.ensure(p); p.updateInventory(); });
    }

    /** The Crafter block would otherwise skip every check above. */
    @EventHandler(ignoreCancelled = true)
    public void onCrafter(CrafterCraftEvent e) {
        if (ourRecipe(e.getRecipe()) != null) { e.setCancelled(true); return; }
        if (e.getBlock().getState() instanceof org.bukkit.block.Crafter crafter)
            for (ItemStack it : crafter.getInventory().getContents())
                if (items.kindOf(it) != null) { e.setCancelled(true); return; }
    }

    @EventHandler
    public void onEnchant(PrepareItemEnchantEvent e) {
        if (e.getInventory() instanceof EnchantingInventory inv && items.kindOf(inv.getSecondary()) != null)
            e.setCancelled(true);
    }
}
