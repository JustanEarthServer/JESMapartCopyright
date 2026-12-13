package dev.ciel.JESMapartCopyright;

import com.destroystokyo.paper.event.inventory.PrepareResultEvent;
import org.bukkit.Material;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.CartographyInventory;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public class CopyListener implements Listener {

    private final JESMapartCopyright pl;
    private final CopyrightCommand cmd;
    private final Map<UUID, Long> lastWarn = new HashMap<>();

    public CopyListener(JESMapartCopyright pl, CopyrightCommand cmd) {
        this.pl = pl;
        this.cmd = cmd;
    }

    private boolean mayCopy(HumanEntity h, Copyright c) {
        return h.hasPermission("mapartcopyright.admin") || c.canCopy(h.getUniqueId());
    }

    private void warn(HumanEntity h, String key, Copyright c) {
        if (!(h instanceof Player p)) return;
        long now = System.currentTimeMillis();
        Long last = lastWarn.get(p.getUniqueId());
        if (last != null && now - last < 2000) return;
        lastWarn.put(p.getUniqueId(), now);
        p.sendActionBar(pl.lang(key, "owner", JESMapartCopyright.ownerName(c.owner)));
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepareCraft(PrepareItemCraftEvent e) {
        ItemStack out = e.getInventory().getResult();
        Copyright c = pl.copyrightOf(out);
        if (c == null) return;

        HumanEntity h = e.getView().getPlayer();
        if (mayCopy(h, c)) {
            out = out.clone();
            pl.stampLore(out, c);
            e.getInventory().setResult(out);
        } else {
            e.getInventory().setResult(null);
            warn(h, "copy-blocked", c);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCraft(CraftItemEvent e) {
        Copyright c = pl.copyrightOf(e.getInventory().getResult());
        if (c == null || mayCopy(e.getWhoClicked(), c)) return;
        e.setCancelled(true);
        warn(e.getWhoClicked(), "copy-blocked", c);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepareCartography(PrepareResultEvent e) {
        if (!(e.getInventory() instanceof CartographyInventory inv) || e.getResult() == null) return;
        Copyright c = pl.copyrightOf(inv.getItem(0));
        if (c == null) return;

        HumanEntity h = e.getView().getPlayer();
        String why = whyBlocked(h, c, inv.getItem(1));
        if (why != null) {
            e.setResult(null);
            warn(h, why, c);
            return;
        }
        ItemStack res = e.getResult().clone();
        pl.stampLore(res, c);
        e.setResult(res);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCartographyTake(InventoryClickEvent e) {
        if (e.getRawSlot() != 2 || !(e.getInventory() instanceof CartographyInventory inv)) return;
        Copyright c = pl.copyrightOf(inv.getItem(0));
        if (c == null) return;
        String why = whyBlocked(e.getWhoClicked(), c, inv.getItem(1));
        if (why == null) return;
        e.setCancelled(true);
        warn(e.getWhoClicked(), why, c);
    }

    private String whyBlocked(HumanEntity h, Copyright c, ItemStack slot2) {
        if (h.hasPermission("mapartcopyright.admin")) return null;
        if (slot2 == null || slot2.getType() != Material.MAP) return "modify-blocked";
        return mayCopy(h, c) ? null : "copy-blocked";
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCrafter(CrafterCraftEvent e) {
        Copyright c = pl.copyrightOf(e.getResult());
        if (c == null) return;
        if (c.type != Copyright.Type.CREDIT) {
            e.setCancelled(true);
        } else {
            ItemStack res = e.getResult().clone();
            pl.stampLore(res, c);
            e.setResult(res);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        cmd.forget(e.getPlayer().getUniqueId());
        lastWarn.remove(e.getPlayer().getUniqueId());
    }
}
