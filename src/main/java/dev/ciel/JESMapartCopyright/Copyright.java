package dev.ciel.JESMapartCopyright;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

public class Copyright {

    public enum Type {
        PRIVATE, CREDIT, COLLABORATORS;

        public static Type parse(String s) {
            switch (s.toLowerCase(Locale.ROOT)) {
                case "private", "priv" -> { return PRIVATE; }
                case "credit", "credits" -> { return CREDIT; }
                case "collaborators", "collaborator", "collabs", "collab" -> { return COLLABORATORS; }
                default -> { return null; }
            }
        }

        public String key() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public final int mapId;
    public UUID owner;
    public Type type;
    public final long created;

    public final Set<UUID> collabs = new HashSet<>();
    public final Set<UUID> invited = new HashSet<>();
    public final Set<UUID> licensed = new HashSet<>();

    public Copyright(int mapId, UUID owner, Type type, long created) {
        this.mapId = mapId;
        this.owner = owner;
        this.type = type;
        this.created = created;
    }

    public boolean isCollab(UUID uuid) {
        return type == Type.COLLABORATORS && collabs.contains(uuid);
    }

    public boolean canCopy(UUID uuid) {
        if (type == Type.CREDIT) return true;
        return owner.equals(uuid) || licensed.contains(uuid) || isCollab(uuid);
    }
}
