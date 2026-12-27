package me.liferecon;

import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;

final class HeartListener implements Listener {
    private static final class ReviveMenu implements InventoryHolder {
        Inventory inv;
        public Inventory getInventory() { return inv; }
    }

    private final LifeRecon plugin;
    private static final Component BANNED =
            Component.text("You ran out of hearts. You are banned until someone revives you.", NamedTextColor.RED);

    HeartListener(LifeRecon plugin) { this.plugin = plugin; }

    @EventHandler
    public void onLogin(AsyncPlayerPreLoginEvent e) {
        if (plugin.eliminated.contains(e.getUniqueId()))
            e.disallow(AsyncPlayerPreLoginEvent.Result.KICK_BANNED, BANNED);
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        Player victim = e.getPlayer();
        Player killer = plugin.killerOf(victim);
        boolean byPlayer = killer != null && killer != victim;
        if (!byPlayer && !plugin.getConfig().getBoolean("hearts.lose-on-natural-death")) return;

        var d = plugin.data(victim);
        d.hearts--;
        if (byPlayer) {
            var k = plugin.data(killer);
            if (k.hearts < plugin.getConfig().getInt("hearts.max")) {
                k.hearts++;
                plugin.applyHearts(killer);
            } else {
                e.getDrops().add(plugin.items.heart());
            }
        }
        if (d.hearts <= 0) {
            d.hearts = 0;
            plugin.eliminated.add(victim.getUniqueId());
            Bukkit.broadcast(Component.text(victim.getName() + " has been eliminated!", NamedTextColor.RED));
            Bukkit.getScheduler().runTask(plugin, () -> victim.kick(BANNED));
        }
        plugin.save();
    }

    @EventHandler
    public void onUse(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        ItemStack item = e.getItem();
        Player p = e.getPlayer();
        if (plugin.items.is(item, "heart")) {
            e.setCancelled(true);
            var d = plugin.data(p);
            if (d.hearts >= plugin.getConfig().getInt("hearts.max")) {
                LifeRecon.msg(p, "You already have the maximum hearts.", NamedTextColor.RED);
                return;
            }
            item.setAmount(item.getAmount() - 1);
            d.hearts++;
            plugin.applyHearts(p);
            plugin.save();
        } else if (plugin.items.is(item, "revive")) {
            e.setCancelled(true);
            openMenu(p);
        }
    }

    @EventHandler
    public void onPlace(BlockPlaceEvent e) {
        if (plugin.items.kindOf(e.getItemInHand()) != null) e.setCancelled(true);
    }

    private void openMenu(Player p) {
        if (plugin.eliminated.isEmpty()) {
            LifeRecon.msg(p, "Nobody is eliminated.", NamedTextColor.YELLOW);
            return;
        }
        ReviveMenu menu = new ReviveMenu();
        menu.inv = Bukkit.createInventory(menu, 54, Component.text("Revive a player"));
        plugin.eliminated.stream().limit(54).forEach(id -> {
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            SkullMeta meta = (SkullMeta) head.getItemMeta();
            meta.setOwningPlayer(Bukkit.getOfflinePlayer(id));
            meta.displayName(Component.text(plugin.nameOf(id), NamedTextColor.GREEN));
            head.setItemMeta(meta);
            menu.inv.addItem(head);
        });
        p.openInventory(menu.inv);
    }

    @EventHandler
    public void onMenuClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof ReviveMenu)) return;
        e.setCancelled(true);
        if (e.getClickedInventory() != e.getView().getTopInventory()) return;
        if (e.getCurrentItem() == null || !(e.getCurrentItem().getItemMeta() instanceof SkullMeta meta)) return;
        Player p = (Player) e.getWhoClicked();
        UUID id = meta.getOwningPlayer().getUniqueId();
        for (ItemStack it : p.getInventory().getContents()) {
            if (!plugin.items.is(it, "revive")) continue;
            if (plugin.revive(id)) {
                it.setAmount(it.getAmount() - 1);
                Bukkit.broadcast(Component.text(plugin.nameOf(id) + " has been revived!", NamedTextColor.GREEN));
            }
            break;
        }
        Bukkit.getScheduler().runTask(plugin, () -> p.closeInventory());
    }

    @EventHandler
    public void onMenuDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof ReviveMenu) e.setCancelled(true);
    }
}
