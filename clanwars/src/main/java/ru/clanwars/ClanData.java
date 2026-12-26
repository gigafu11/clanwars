package ru.clanwars;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.*;

/** Всё, что сохраняется в мире. */
public class ClanData extends SavedData {
    public static class Mark {
        int id, x, z;
        String by;
    }

    public static class Clan {
        int id, pattern, color1, color2;
        String name;
        UUID king;
        BlockPos base; // null = базы нет
        final LinkedHashMap<UUID, String> members = new LinkedHashMap<>();
        final List<Mark> marks = new ArrayList<>();
    }

    /** Отношения двух кланов: союз или война. a всегда меньше b. */
    public static class Relation {
        int a, b, scoreA, scoreB;
        boolean war;
    }

    final Map<Integer, Clan> clans = new LinkedHashMap<>();
    final Map<Long, Integer> claims = new HashMap<>();      // чанк -> id клана
    final Map<String, Relation> relations = new HashMap<>();
    final Set<String> offers = new HashSet<>();             // "от:кому:ally|peace"
    final List<CompoundTag> news = new ArrayList<>();
    int nextClan = 1, nextMark = 1;

    static ClanData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(ClanData::load, ClanData::new, "clanwars");
    }

    static String pair(int a, int b) {
        return Math.min(a, b) + ":" + Math.max(a, b);
    }

    Clan clanOf(UUID player) {
        for (Clan c : clans.values()) if (c.members.containsKey(player)) return c;
        return null;
    }

    Relation relation(int a, int b) {
        return relations.get(pair(a, b));
    }

    boolean allied(int a, int b) {
        Relation r = relation(a, b);
        return a == b || (r != null && !r.war);
    }

    int chunks(int clan) {
        int n = 0;
        for (int owner : claims.values()) if (owner == clan) n++;
        return n;
    }

    static ClanData load(CompoundTag t) {
        ClanData d = new ClanData();
        d.nextClan = t.getInt("nextClan");
        d.nextMark = t.getInt("nextMark");
        for (Tag raw : t.getList("clans", Tag.TAG_COMPOUND)) {
            CompoundTag x = (CompoundTag) raw;
            Clan c = new Clan();
            c.id = x.getInt("id");
            c.name = x.getString("name");
            c.pattern = x.getInt("pattern");
            c.color1 = x.getInt("c1");
            c.color2 = x.getInt("c2");
            c.king = x.getUUID("king");
            if (x.contains("base")) c.base = BlockPos.of(x.getLong("base"));
            for (Tag m : x.getList("members", Tag.TAG_COMPOUND))
                c.members.put(((CompoundTag) m).getUUID("uuid"), ((CompoundTag) m).getString("name"));
            for (Tag m : x.getList("marks", Tag.TAG_COMPOUND)) {
                CompoundTag mt = (CompoundTag) m;
                Mark mark = new Mark();
                mark.id = mt.getInt("id");
                mark.x = mt.getInt("x");
                mark.z = mt.getInt("z");
                mark.by = mt.getString("by");
                c.marks.add(mark);
            }
            d.clans.put(c.id, c);
        }
        long[] keys = t.getLongArray("claimKeys");
        int[] owners = t.getIntArray("claimOwners");
        for (int i = 0; i < Math.min(keys.length, owners.length); i++) d.claims.put(keys[i], owners[i]);
        for (Tag raw : t.getList("relations", Tag.TAG_COMPOUND)) {
            CompoundTag x = (CompoundTag) raw;
            Relation r = new Relation();
            r.a = x.getInt("a");
            r.b = x.getInt("b");
            r.war = x.getBoolean("war");
            r.scoreA = x.getInt("sa");
            r.scoreB = x.getInt("sb");
            d.relations.put(pair(r.a, r.b), r);
        }
        for (Tag raw : t.getList("offers", Tag.TAG_STRING)) d.offers.add(raw.getAsString());
        for (Tag raw : t.getList("news", Tag.TAG_COMPOUND)) d.news.add((CompoundTag) raw);
        return d;
    }

    @Override
    public CompoundTag save(CompoundTag t) {
        t.putInt("nextClan", nextClan);
        t.putInt("nextMark", nextMark);
        ListTag list = new ListTag();
        for (Clan c : clans.values()) {
            CompoundTag x = new CompoundTag();
            x.putInt("id", c.id);
            x.putString("name", c.name);
            x.putInt("pattern", c.pattern);
            x.putInt("c1", c.color1);
            x.putInt("c2", c.color2);
            x.putUUID("king", c.king);
            if (c.base != null) x.putLong("base", c.base.asLong());
            ListTag members = new ListTag();
            c.members.forEach((uuid, name) -> {
                CompoundTag m = new CompoundTag();
                m.putUUID("uuid", uuid);
                m.putString("name", name);
                members.add(m);
            });
            x.put("members", members);
            ListTag marks = new ListTag();
            for (Mark mark : c.marks) {
                CompoundTag m = new CompoundTag();
                m.putInt("id", mark.id);
                m.putInt("x", mark.x);
                m.putInt("z", mark.z);
                m.putString("by", mark.by);
                marks.add(m);
            }
            x.put("marks", marks);
            list.add(x);
        }
        t.put("clans", list);
        long[] keys = new long[claims.size()];
        int[] owners = new int[claims.size()];
        int i = 0;
        for (Map.Entry<Long, Integer> e : claims.entrySet()) {
            keys[i] = e.getKey();
            owners[i++] = e.getValue();
        }
        t.putLongArray("claimKeys", keys);
        t.putIntArray("claimOwners", owners);
        ListTag rel = new ListTag();
        for (Relation r : relations.values()) {
            CompoundTag x = new CompoundTag();
            x.putInt("a", r.a);
            x.putInt("b", r.b);
            x.putBoolean("war", r.war);
            x.putInt("sa", r.scoreA);
            x.putInt("sb", r.scoreB);
            rel.add(x);
        }
        t.put("relations", rel);
        ListTag off = new ListTag();
        for (String s : offers) off.add(net.minecraft.nbt.StringTag.valueOf(s));
        t.put("offers", off);
        ListTag n = new ListTag();
        n.addAll(news);
        t.put("news", n);
        return t;
    }
}
