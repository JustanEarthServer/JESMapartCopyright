package dev.ciel.JESMapartCopyright;

import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

public class CopyrightStore {

    private final JESMapartCopyright pl;
    private final File file;
    private final Map<Integer, Copyright> byMapId = new HashMap<>();

    private volatile boolean dirty;
    private boolean loadFailed;
    private final AtomicLong snapshotNo = new AtomicLong();
    private long lastWritten = -1;

    public CopyrightStore(JESMapartCopyright pl) {
        this.pl = pl;
        file = new File(pl.getDataFolder(), "data.yml");
    }

    public boolean isReadOnly() {
        return loadFailed;
    }

    public boolean load() {
        Map<Integer, Copyright> loaded = new HashMap<>();
        if (file.exists()) {
            YamlConfiguration yml = new YamlConfiguration();
            try {
                yml.load(file);
            } catch (IOException | InvalidConfigurationException e) {
                loadFailed = true;
                pl.getLogger().severe("data.yml is broken (" + e.getMessage() + "), NOT saving anything until it's fixed. copy at " + backup());
                return false;
            }

            ConfigurationSection maps = yml.getConfigurationSection("maps");
            int skipped = 0;
            if (maps != null) for (String key : maps.getKeys(false)) {
                Copyright c = readEntry(key, maps.getConfigurationSection(key));
                if (c == null) skipped++;
                else loaded.put(c.mapId, c);
            }
            if (skipped > 0)
                pl.getLogger().warning("Skipped " + skipped + " broken entries in data.yml, original kept as " + backup());
        }
        loadFailed = false;
        byMapId.clear();
        byMapId.putAll(loaded);
        return true;
    }

    private String backup() {
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss").format(new Date());
        File to = new File(pl.getDataFolder(), "data.yml.broken-" + stamp);
        try {
            Files.copy(file.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            return "(backup failed: " + e.getMessage() + ")";
        }
        return to.getName();
    }

    private Copyright readEntry(String key, ConfigurationSection s) {
        if (s == null) return null;
        Copyright.Type type = Copyright.Type.parse(s.getString("type", ""));
        try {
            UUID owner = UUID.fromString(s.getString("owner", ""));
            if (type == null) return null;
            Copyright c = new Copyright(Integer.parseInt(key), owner, type, s.getLong("created"));
            readUuidList(s.getStringList("collaborators"), c.collabs);
            readUuidList(s.getStringList("invited"), c.invited);
            readUuidList(s.getStringList("licensed"), c.licensed);
            return c;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private void readUuidList(List<String> in, Set<UUID> out) {
        for (String s : in) {
            try { out.add(UUID.fromString(s)); } catch (IllegalArgumentException ignored) { }
        }
    }

    private static List<String> uuidStrings(Set<UUID> set) {
        List<String> l = new ArrayList<>();
        for (UUID u : set) l.add(u.toString());
        return l;
    }

    private String dump() {
        YamlConfiguration yml = new YamlConfiguration();
        for (Copyright c : byMapId.values()) {
            ConfigurationSection s = yml.createSection("maps." + c.mapId);
            s.set("owner", c.owner.toString());
            s.set("type", c.type.key());
            s.set("created", c.created);
            if (!c.collabs.isEmpty()) s.set("collaborators", uuidStrings(c.collabs));
            if (!c.invited.isEmpty()) s.set("invited", uuidStrings(c.invited));
            if (!c.licensed.isEmpty()) s.set("licensed", uuidStrings(c.licensed));
        }
        return yml.saveToString();
    }

    public void markDirty() {
        dirty = true;
    }

    public void flushAsync() {
        if (!dirty || loadFailed) return;
        dirty = false;
        String data = dump();
        long no = snapshotNo.incrementAndGet();
        Bukkit.getScheduler().runTaskAsynchronously(pl, () -> write(data, no));
    }

    public void saveNow() {
        if (loadFailed) return;
        dirty = false;
        write(dump(), snapshotNo.incrementAndGet());
    }

    private synchronized void write(String data, long no) {
        if (no < lastWritten) return;
        File tmp = new File(pl.getDataFolder(), "data.yml.tmp");
        try {
            Files.writeString(tmp.toPath(), data, StandardCharsets.UTF_8);
            try {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            lastWritten = no;
        } catch (IOException e) {
            pl.getLogger().severe("Couldnt save data.yml: " + e.getMessage());
            dirty = true;
        }
    }

    public Copyright get(int id) {
        return byMapId.get(id);
    }

    public void put(Copyright c) {
        byMapId.put(c.mapId, c);
        dirty = true;
    }

    public Copyright remove(int id) {
        Copyright c = byMapId.remove(id);
        if (c != null) dirty = true;
        return c;
    }

    public Collection<Copyright> all() {
        return byMapId.values();
    }
}
