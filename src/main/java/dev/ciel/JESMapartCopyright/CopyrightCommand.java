package dev.ciel.JESMapartCopyright;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.map.MapView;

import java.text.SimpleDateFormat;
import java.util.*;
import java.util.regex.Pattern;

public class CopyrightCommand implements TabExecutor {

    private static final Pattern MC_NAME = Pattern.compile("^\\.?[A-Za-z0-9_]{3,16}$");
    private static final String ADMIN = "mapartcopyright.admin";

    private record Quote(boolean change, int mapId, Copyright.Type type, Set<UUID> collabs, double price, long until) {
        boolean expired() {
            return System.currentTimeMillis() > until;
        }
    }

    private final JESMapartCopyright pl;
    private final Map<UUID, Quote> quotes = new HashMap<>();

    public CopyrightCommand(JESMapartCopyright pl) {
        this.pl = pl;
    }

    public void forget(UUID uuid) {
        quotes.remove(uuid);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            pl.tellLines(sender, "usage");
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        String[] rest = Arrays.copyOfRange(args, 1, args.length);

        if (sub.equals("help")) {
            help(sender, rest.length > 0 ? rest[0].toLowerCase(Locale.ROOT) : null);
            return true;
        }
        if (sub.equals("reload")) {
            if (!sender.hasPermission(ADMIN)) {
                pl.tell(sender, "no-permission");
                return true;
            }
            pl.reloadConfig();
            pl.checkConfig();
            quotes.clear();
            pl.getStore().saveNow();
            pl.tell(sender, pl.getStore().load() ? "reloaded" : "reload-failed");
            return true;
        }

        if (!(sender instanceof Player p)) {
            pl.tell(sender, "no-console");
            return true;
        }
        if (pl.getStore().isReadOnly() && !sub.equals("info") && !sub.equals("cancel")) {
            pl.tell(p, "reload-failed");
            return true;
        }

        switch (sub) {
            case "add" -> quote(p, rest, false);
            case "change" -> quote(p, rest, true);
            case "confirm" -> confirm(p);
            case "cancel" -> pl.tell(p, quotes.remove(p.getUniqueId()) != null ? "cancelled" : "nothing-pending");
            case "remove" -> remove(p, rest);
            case "info" -> info(p);
            case "license" -> license(p, rest);
            case "invite" -> invite(p, rest);
            case "transfer" -> transfer(p, rest);
            default -> pl.tellLines(p, "usage");
        }
        return true;
    }

    private void help(CommandSender s, String topic) {
        String[] ph = {
                "add-cost", pl.gold(pl.price("add")),
                "change-cost", pl.gold(pl.price("change")),
                "collaborator-cost", pl.gold(pl.price("per-collaborator"))
        };
        ConfigurationSection sec = pl.getConfig().getConfigurationSection("messages.help");
        if (sec == null) {
            pl.tellLines(s, "usage");
            return;
        }
        if (topic != null && sec.isList(topic)) {
            pl.tellLines(s, "help." + topic, ph);
            return;
        }
        for (String k : sec.getKeys(false)) pl.tellLines(s, "help." + k, ph);
    }

    private int handMap(Player p) {
        int id = JESMapartCopyright.mapartId(p.getInventory().getItemInMainHand());
        if (id < 0) pl.tell(p, "hold-map");
        return id;
    }

    private Copyright mustOwn(Player p, int id) {
        Copyright c = pl.getStore().get(id);
        if (c == null) {
            pl.tell(p, "not-copyrighted");
        } else if (!c.owner.equals(p.getUniqueId())) {
            pl.tell(p, "not-owner");
            c = null;
        }
        return c;
    }

    private Copyright mustOwnOrStaff(Player p, int id) {
        if (id < 0) {
            pl.tell(p, "bad-id");
            return null;
        }
        Copyright c = pl.getStore().get(id);
        if (c == null)
            pl.tell(p, "not-copyrighted");
        else if (!c.owner.equals(p.getUniqueId()) && !p.hasPermission(ADMIN)) {
            pl.tell(p, "not-owner");
            return null;
        }
        return c;
    }

    private static int parseId(String s) {
        if (s.startsWith("#")) s = s.substring(1);
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private void quote(Player p, String[] args, boolean change) {
        String sub = change ? "change" : "add";
        if (args.length == 0) {
            help(p, sub);
            return;
        }
        int id = handMap(p);
        if (id < 0) return;

        Copyright old = pl.getStore().get(id);
        if (change) {
            if (mustOwn(p, id) == null) return;
        } else if (old != null) {
            pl.tell(p, "already-copyrighted", "owner", JESMapartCopyright.ownerName(old.owner));
            return;
        } else if (pl.getConfig().getBoolean("require-locked", true)) {
            MapView v = JESMapartCopyright.mapView(p.getInventory().getItemInMainHand());
            if (v != null && !v.isLocked()) {
                pl.tell(p, "not-locked");
                return;
            }
        }

        Copyright.Type type = Copyright.Type.parse(args[0]);
        if (type == null) {
            pl.tell(p, "unknown-type", "type", args[0]);
            return;
        }

        Set<UUID> collabs = new LinkedHashSet<>();
        if (type == Copyright.Type.COLLABORATORS) {
            for (int i = 1; i < args.length; i++) {
                for (String n : args[i].split(",")) {
                    n = n.trim();
                    if (n.isEmpty()) continue;
                    UUID u = lookup(n);
                    if (u == null) {
                        pl.tell(p, "unknown-player", "player", n);
                        return;
                    }
                    if (u.equals(p.getUniqueId())) {
                        pl.tell(p, "self-collaborator");
                        return;
                    }
                    collabs.add(u);
                }
            }
            int max = pl.getConfig().getInt("max-collaborators", 10);
            if (collabs.isEmpty()) {
                pl.tell(p, "need-collaborators", "sub", sub);
                return;
            } else if (collabs.size() > max) {
                pl.tell(p, "too-many-collaborators", "max", String.valueOf(max));
                return;
            }
        } else if (args.length > 1) {
            pl.tell(p, "names-ignored", "type", pl.typeName(type));
            return;
        }

        double price;
        if (change) {
            Set<UUID> already = new HashSet<>(old.collabs);
            already.addAll(old.invited);
            if (type == old.type && already.equals(collabs)) {
                pl.tell(p, "same-type");
                return;
            }
            int fresh = 0;
            for (UUID u : collabs) if (!already.contains(u)) fresh++;
            price = pl.price("change") + fresh * pl.price("per-collaborator");
        } else {
            price = pl.price("add") + collabs.size() * pl.price("per-collaborator");
        }

        Economy eco = pl.getEcon();
        if (eco != null && price > 0 && !eco.has(p, price)) {
            pl.tell(p, "not-enough-money", "cost", pl.gold(price), "balance", pl.gold(eco.getBalance(p)));
            return;
        }

        long until = System.currentTimeMillis() + pl.getConfig().getLong("confirm-timeout-seconds", 30) * 1000L;
        quotes.put(p.getUniqueId(), new Quote(change, id, type, collabs, price, until));
        pl.tell(p, "confirm", "cost", pl.gold(price));
    }

    private void confirm(Player p) {
        Quote q = quotes.remove(p.getUniqueId());
        if (q == null) {
            pl.tell(p, "nothing-pending");
            return;
        }
        if (q.expired()) {
            pl.tell(p, "expired");
            return;
        }
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (JESMapartCopyright.mapartId(hand) != q.mapId()) {
            pl.tell(p, "map-changed");
            return;
        }

        Copyright c = pl.getStore().get(q.mapId());
        if (q.change()) {
            if (mustOwn(p, q.mapId()) == null) return;
        } else if (c != null) {
            pl.tell(p, "already-copyrighted", "owner", JESMapartCopyright.ownerName(c.owner));
            return;
        }

        Economy eco = pl.getEcon();
        if (eco != null && q.price() > 0) {
            if (!eco.has(p, q.price())) {
                pl.tell(p, "not-enough-money", "cost", pl.gold(q.price()), "balance", pl.gold(eco.getBalance(p)));
                return;
            }
            EconomyResponse r = eco.withdrawPlayer(p, q.price());
            if (!r.transactionSuccess()) {
                pl.tell(p, "payment-failed", "error", r.errorMessage == null ? "?" : r.errorMessage);
                return;
            }
        }

        if (c == null) c = new Copyright(q.mapId(), p.getUniqueId(), q.type(), System.currentTimeMillis());
        c.type = q.type();

        List<UUID> newInvites = new ArrayList<>();
        if (q.type() != Copyright.Type.COLLABORATORS) {
            c.collabs.clear();
            c.invited.clear();
        } else {
            c.collabs.retainAll(q.collabs());
            c.invited.retainAll(q.collabs());
            for (UUID u : q.collabs())
                if (!c.collabs.contains(u) && c.invited.add(u)) newInvites.add(u);
        }
        if (q.type() == Copyright.Type.CREDIT) c.licensed.clear();

        pl.getStore().put(c);
        pl.stampLore(hand, c);
        String id = String.valueOf(c.mapId);
        pl.tell(p, q.change() ? "changed" : "added", "id", id, "type", pl.typeName(q.type()));

        if (newInvites.isEmpty()) return;
        pl.tell(p, "invited", "players", names(newInvites));
        for (UUID u : newInvites) {
            Player t = Bukkit.getPlayer(u);
            if (t != null) pl.tell(t, "invite-received", "owner", p.getName(), "id", id);
        }
    }

    private void remove(Player p, String[] args) {
        int id;
        if (args.length > 0) {
            if (!p.hasPermission(ADMIN)) {
                pl.tell(p, "no-permission");
                return;
            }
            id = parseId(args[0]);
        } else {
            id = handMap(p);
            if (id < 0) return;
        }
        if (mustOwnOrStaff(p, id) == null) return;
        pl.getStore().remove(id);
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (JESMapartCopyright.mapartId(hand) == id) pl.unstampLore(hand);
        pl.tell(p, "removed", "id", String.valueOf(id));
    }

    private void transfer(Player p, String[] args) {
        boolean admin = p.hasPermission(ADMIN);
        if (args.length == 0 || (args.length > 1 && !admin)) {
            pl.tell(p, "transfer-usage");
            return;
        }
        int id;
        if (args.length > 1) {
            id = parseId(args[0]);
        } else if ((id = handMap(p)) < 0) {
            return;
        }
        Copyright c = mustOwnOrStaff(p, id);
        if (c == null) return;
        String targetName = args[args.length - 1];
        UUID to = lookup(targetName);
        if (to == null) {
            pl.tell(p, "unknown-player", "player", targetName);
            return;
        }
        if (to.equals(c.owner)) {
            pl.tell(p, "same-type");
            return;
        }
        UUID from = c.owner;
        c.owner = to;
        c.collabs.remove(to);
        c.invited.remove(to);
        c.licensed.remove(to);
        if (c.type != Copyright.Type.CREDIT) c.licensed.add(from);
        pl.getStore().put(c);

        ItemStack hand = p.getInventory().getItemInMainHand();
        if (JESMapartCopyright.mapartId(hand) == id) pl.stampLore(hand, c);
        pl.tell(p, "transferred", "id", String.valueOf(id), "player", JESMapartCopyright.ownerName(to));
        Player t = Bukkit.getPlayer(to);
        if (t != null) pl.tell(t, "transfer-received", "id", String.valueOf(id), "owner", JESMapartCopyright.ownerName(from));
    }

    private void info(Player p) {
        int id = handMap(p);
        if (id < 0) return;
        Copyright c = pl.getStore().get(id);
        if (c == null) {
            pl.tell(p, "not-copyrighted");
            return;
        }
        pl.tellLines(p, "info",
                "id", String.valueOf(id),
                "owner", JESMapartCopyright.ownerName(c.owner),
                "type", pl.typeName(c.type),
                "collaborators", names(c.collabs),
                "invited", names(c.invited),
                "licensed", names(c.licensed),
                "date", c.created > 0 ? new SimpleDateFormat("dd/MM/yyyy").format(new Date(c.created)) : "?");
    }

    private void license(Player p, String[] args) {
        if (args.length == 0) {
            pl.tell(p, "license-usage");
            return;
        }
        int id = handMap(p);
        if (id < 0) return;
        Copyright c = mustOwn(p, id);
        if (c == null) return;
        if (c.type == Copyright.Type.CREDIT) {
            pl.tell(p, "license-credit");
            return;
        }
        UUID t = lookup(args[0]);
        if (t == null) {
            pl.tell(p, "unknown-player", "player", args[0]);
            return;
        } else if (t.equals(p.getUniqueId())) {
            pl.tell(p, "license-self");
            return;
        }

        String who = JESMapartCopyright.ownerName(t);
        if (c.licensed.remove(t)) {
            pl.getStore().markDirty();
            pl.tell(p, "license-taken", "player", who, "id", String.valueOf(id));
            return;
        }
        c.licensed.add(t);
        pl.getStore().markDirty();
        pl.tell(p, "license-given", "player", who, "id", String.valueOf(id));
        Player online = Bukkit.getPlayer(t);
        if (online != null) pl.tell(online, "license-received", "owner", p.getName(), "id", String.valueOf(id));
    }

    private void invite(Player p, String[] args) {
        String act = args.length == 0 ? "manage" : args[0].toLowerCase(Locale.ROOT);
        switch (act) {
            case "accept":
                answerInvite(p, true, args.length > 1 ? args[1] : null);
                break;
            case "reject":
                answerInvite(p, false, args.length > 1 ? args[1] : null);
                break;
            case "revoke":
                revoke(p, args);
                break;
            case "manage":
                manage(p);
                break;
            default:
                help(p, "invite");
        }
    }

    private List<Copyright> invitesOf(UUID uuid) {
        List<Copyright> list = new ArrayList<>();
        for (Copyright c : pl.getStore().all())
            if (c.invited.contains(uuid)) list.add(c);
        list.sort(Comparator.comparingInt(c -> c.mapId));
        return list;
    }

    private void answerInvite(Player p, boolean accept, String idArg) {
        List<Copyright> invs = invitesOf(p.getUniqueId());
        if (invs.isEmpty()) {
            pl.tell(p, "no-invites");
            return;
        }

        Copyright c = null;
        if (idArg != null) {
            int want = parseId(idArg);
            for (Copyright i : invs) if (i.mapId == want) c = i;
            if (c == null) {
                pl.tell(p, "invite-not-found", "id", idArg);
                return;
            }
        } else if (invs.size() == 1) {
            c = invs.get(0);
        } else {
            pl.tell(p, "pick-invite", "action", accept ? "accept" : "reject");
            manage(p);
            return;
        }

        String id = String.valueOf(c.mapId);
        c.invited.remove(p.getUniqueId());
        if (accept) c.collabs.add(p.getUniqueId());
        pl.getStore().markDirty();

        pl.tell(p, accept ? "invite-accepted" : "invite-rejected", "id", id);
        Player owner = Bukkit.getPlayer(c.owner);
        if (owner != null) pl.tell(owner, accept ? "invite-accepted-owner" : "invite-rejected-owner", "player", p.getName(), "id", id);
    }

    private void revoke(Player p, String[] args) {
        if (args.length < 3) {
            help(p, "invite");
            return;
        }
        Copyright c = mustOwnOrStaff(p, parseId(args[1]));
        if (c == null) return;
        UUID t = lookup(args[2]);
        if (t == null) {
            pl.tell(p, "unknown-player", "player", args[2]);
            return;
        }
        if (!(c.invited.remove(t) | c.collabs.remove(t))) {
            pl.tell(p, "not-invited", "player", args[2], "id", String.valueOf(c.mapId));
            return;
        }
        pl.getStore().markDirty();
        pl.tell(p, "invite-revoked", "player", JESMapartCopyright.ownerName(t), "id", String.valueOf(c.mapId));
    }

    private void manage(Player p) {
        List<Copyright> got = invitesOf(p.getUniqueId());
        Copyright held = pl.copyrightOf(p.getInventory().getItemInMainHand());
        boolean mine = held != null && held.owner.equals(p.getUniqueId());

        if (got.isEmpty() && !mine) {
            pl.tell(p, "no-invites");
            return;
        }
        if (!got.isEmpty()) {
            p.sendMessage(pl.lang("invites-received-header"));
            String fmt = pl.getConfig().getString("messages.invites-received-line", "");
            for (Copyright c : got)
                p.sendMessage(pl.mini(fmt, "id", String.valueOf(c.mapId), "owner", JESMapartCopyright.ownerName(c.owner)));
        }
        if (!mine) return;

        String id = String.valueOf(held.mapId);
        if (held.invited.isEmpty()) {
            pl.tell(p, "invites-sent-none", "id", id);
            return;
        }
        pl.tell(p, "invites-sent-header", "id", id);
        String fmt = pl.getConfig().getString("messages.invites-sent-line", "");
        for (UUID u : held.invited) p.sendMessage(pl.mini(fmt, "id", id, "player", JESMapartCopyright.ownerName(u)));
    }

    private UUID lookup(String name) {
        if (!MC_NAME.matcher(name).matches()) return null;
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) return online.getUniqueId();
        OfflinePlayer op = Bukkit.getOfflinePlayerIfCached(name);
        return op != null && op.hasPlayedBefore() ? op.getUniqueId() : null;
    }

    private String names(Collection<UUID> ids) {
        if (ids.isEmpty()) return "-";
        StringJoiner sj = new StringJoiner(", ");
        for (UUID u : ids) sj.add(JESMapartCopyright.ownerName(u));
        return sj.toString();
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1)
            return match(List.of("add", "cancel", "change", "confirm", "help", "info", "invite", "license", "remove", "transfer"), args[0]);

        String sub = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 2) {
            switch (sub) {
                case "add":
                case "change":
                    return match(List.of("collaborators", "credit", "private"), args[1]);
                case "help":
                    ConfigurationSection sec = pl.getConfig().getConfigurationSection("messages.help");
                    return sec == null ? List.of() : match(sec.getKeys(false), args[1]);
                case "invite":
                    return match(List.of("accept", "manage", "reject"), args[1]);
                case "license":
                case "transfer":
                    return onlinePlayers(sender, args[1]);
                default:
                    return List.of();
            }
        }

        if ((sub.equals("add") || sub.equals("change")) && Copyright.Type.parse(args[1]) == Copyright.Type.COLLABORATORS)
            return onlinePlayers(sender, args[args.length - 1]);

        if (!sub.equals("invite") || !(sender instanceof Player p)) return List.of();
        String act = args[1].toLowerCase(Locale.ROOT);
        List<String> ids = new ArrayList<>();
        if (args.length == 3 && (act.equals("accept") || act.equals("reject"))) {
            for (Copyright c : invitesOf(p.getUniqueId())) ids.add(String.valueOf(c.mapId));
        } else if (act.equals("revoke")) {
            if (args.length == 3) {
                for (Copyright c : pl.getStore().all())
                    if (c.owner.equals(p.getUniqueId()) && !(c.invited.isEmpty() && c.collabs.isEmpty())) ids.add(String.valueOf(c.mapId));
            } else if (args.length == 4) {
                Copyright c = pl.getStore().get(parseId(args[2]));
                if (c != null) {
                    for (UUID u : c.invited) ids.add(JESMapartCopyright.ownerName(u));
                    for (UUID u : c.collabs) ids.add(JESMapartCopyright.ownerName(u));
                }
            }
        }
        return match(ids, args[args.length - 1]);
    }

    private List<String> onlinePlayers(CommandSender sender, String typed) {
        List<String> out = new ArrayList<>();
        for (Player o : Bukkit.getOnlinePlayers()) {
            if (o == sender) continue;
            if (sender instanceof Player s && !s.canSee(o)) continue;
            out.add(o.getName());
        }
        return match(out, typed);
    }

    private static List<String> match(Collection<String> opts, String typed) {
        String t = typed.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String o : opts) if (o.toLowerCase(Locale.ROOT).startsWith(t)) out.add(o);
        return out;
    }
}
