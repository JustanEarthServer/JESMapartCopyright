package dev.ciel.JESMapartCopyright;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.MapMeta;
import org.bukkit.map.MapView;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class JESMapartCopyright extends JavaPlugin {

    private static final MiniMessage MINI = MiniMessage.miniMessage();

    private CopyrightStore store;
    private Economy econ;
    private boolean warnedNoEcon;
    NamespacedKey loreKey;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        checkConfig();
        loreKey = new NamespacedKey(this, "lore");
        store = new CopyrightStore(this);
        store.load();

        CopyrightCommand cmd = new CopyrightCommand(this);
        getCommand("copyright").setExecutor(cmd);
        getCommand("copyright").setTabCompleter(cmd);
        getServer().getPluginManager().registerEvents(new CopyListener(this, cmd), this);

        getServer().getScheduler().runTaskTimer(this, store::flushAsync, 600L, 600L);
        getLogger().info(store.all().size() + " copyrighted maps loaded");
    }

    @Override
    public void onDisable() {
        if (store != null) store.saveNow();
    }

    void checkConfig() {
        for (String k : List.of("add", "change", "per-collaborator"))
            if (getConfig().getDouble("costs." + k) < 0) getLogger().warning("costs." + k + " is negative, using 0");
        if (getConfig().getInt("max-collaborators", 10) < 1)
            getLogger().warning("max-collaborators is below 1, nobody will be able to use the collaborators type");
        if (getConfig().getLong("confirm-timeout-seconds", 30) < 5)
            getLogger().warning("confirm-timeout-seconds is under 5, people wont have time to click confirm");
    }

    public CopyrightStore getStore() {
        return store;
    }

    public Economy getEcon() {
        if (econ != null) return econ;
        if (getServer().getPluginManager().getPlugin("Vault") != null) {
            RegisteredServiceProvider<Economy> rsp = getServer().getServicesManager().getRegistration(Economy.class);
            if (rsp != null) econ = rsp.getProvider();
        }
        if (econ == null && !warnedNoEcon) {
            warnedNoEcon = true;
            getLogger().warning("No economy hooked through Vault, copyrights are free right now");
        }
        return econ;
    }

    public double price(String what) {
        return Math.max(0, getConfig().getDouble("costs." + what));
    }

    public String gold(double amt) {
        String n = BigDecimal.valueOf(amt).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
        return n + getConfig().getString("currency-symbol", "");
    }

    public String typeName(Copyright.Type t) {
        return getConfig().getString("types." + t.key(), t.key());
    }

    public Component mini(String raw, String... ph) {
        for (int i = 0; i + 1 < ph.length; i += 2)
            raw = raw.replace("<" + ph[i] + ">", MINI.escapeTags(ph[i + 1]));
        return MINI.deserialize(raw);
    }

    public Component lang(String key, String... ph) {
        String prefix = getConfig().getString("messages.prefix", "");
        return mini(prefix + getConfig().getString("messages." + key, key), ph);
    }

    public void tell(CommandSender who, String key, String... ph) {
        who.sendMessage(lang(key, ph));
    }

    public void tellLines(CommandSender who, String key, String... ph) {
        for (String line : getConfig().getStringList("messages." + key)) who.sendMessage(mini(line, ph));
    }

    public static String ownerName(UUID id) {
        OfflinePlayer op = Bukkit.getOfflinePlayer(id);
        String n = op.getName();
        return n != null ? n : id.toString().substring(0, 8);
    }

    public static MapView mapView(ItemStack it) {
        if (it == null || it.getType() != Material.FILLED_MAP) return null;
        return it.getItemMeta() instanceof MapMeta mm && mm.hasMapView() ? mm.getMapView() : null;
    }

    public static int mapartId(ItemStack it) {
        MapView v = mapView(it);
        return v == null ? -1 : v.getId();
    }

    public Copyright copyrightOf(ItemStack it) {
        int id = mapartId(it);
        return id < 0 ? null : store.get(id);
    }

    public void stampLore(ItemStack it, Copyright c) {
        if (it == null || c == null) return;
        Component line = mini(getConfig().getString("lore", "© <owner>"), "owner", ownerName(c.owner));
        it.editMeta(meta -> {
            List<Component> lore = stripOldCopyrightLine(meta.lore(), meta.getPersistentDataContainer().get(loreKey, PersistentDataType.STRING));
            lore.add(line);
            meta.lore(lore);
            meta.getPersistentDataContainer().set(loreKey, PersistentDataType.STRING, plain(line));
        });
    }

    public void unstampLore(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return;
        it.editMeta(meta -> {
            String old = meta.getPersistentDataContainer().get(loreKey, PersistentDataType.STRING);
            if (old == null) return;
            List<Component> lore = stripOldCopyrightLine(meta.lore(), old);
            meta.lore(lore.isEmpty() ? null : lore);
            meta.getPersistentDataContainer().remove(loreKey);
        });
    }

    private List<Component> stripOldCopyrightLine(List<Component> lore, String ours) {
        List<Component> out = new ArrayList<>();
        if (lore == null) return out;
        boolean removed = false;
        for (Component line : lore) {
            if (!removed && ours != null && plain(line).equals(ours)) {
                removed = true;
                continue;
            }
            out.add(line);
        }
        return out;
    }

    private static String plain(Component c) {
        return PlainTextComponentSerializer.plainText().serialize(c);
    }
}
