package ru.clanwars;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerSetSpawnEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import java.util.*;

/** Вся игровая логика. Клиенту не доверяем: каждое действие проверяется здесь. */
public class ServerLogic {
    static final int CAPTURE_SECONDS = 40;
    static final int WAR_GOAL = 1000;
    static final int PATTERNS = 8;

    private static class Capture {
        int clan, seconds;
    }

    private final Map<Long, Capture> captures = new HashMap<>();
    private int ticks;

    // ---------- действия из меню ----------

    static void action(ServerPlayer p, CompoundTag t) {
        MinecraftServer server = p.server;
        ClanData d = ClanData.get(server);
        ClanData.Clan mine = d.clanOf(p.getUUID());
        String a = t.getString("a");
        boolean king = mine != null && mine.king.equals(p.getUUID());
        ClanData.Clan other = d.clans.get(t.getInt("id"));

        switch (a) {
            case "create" -> {
                String name = t.getString("name").trim();
                if (mine != null || name.length() < 2 || name.length() > 20) {
                    say(p, "§cНазвание должно быть от 2 до 20 символов.");
                    return;
                }
                for (ClanData.Clan c : d.clans.values())
                    if (c.name.equalsIgnoreCase(name)) {
                        say(p, "§cТакой клан уже есть.");
                        return;
                    }
                ClanData.Clan c = new ClanData.Clan();
                c.id = d.nextClan++;
                c.name = name;
                c.pattern = Math.floorMod(t.getInt("pat"), PATTERNS);
                c.color1 = Math.floorMod(t.getInt("c1"), 16);
                c.color2 = Math.floorMod(t.getInt("c2"), 16);
                c.king = p.getUUID();
                c.members.put(p.getUUID(), p.getGameProfile().getName());
                d.clans.put(c.id, c);
                announce(server, d, c, "Основан новый клан «" + name + "»!");
                BlockPos bed = p.getRespawnPosition();
                if (bed != null && p.getRespawnDimension() == Level.OVERWORLD
                        && server.overworld().getBlockState(bed).getBlock() instanceof BedBlock) {
                    setBase(p, d, c, bed);
                } else {
                    say(p, "§eПоставьте кровать и нажмите по ней: это будет база клана.");
                }
            }
            case "join" -> {
                if (mine != null || other == null) return;
                other.members.put(p.getUUID(), p.getGameProfile().getName());
                tell(server, other, "§a" + p.getGameProfile().getName() + " вступил в клан.");
            }
            case "leave" -> {
                if (mine != null) removeMember(server, d, mine, p.getUUID());
            }
            case "kick" -> {
                if (king && t.hasUUID("uuid") && !t.getUUID("uuid").equals(p.getUUID())
                        && mine.members.containsKey(t.getUUID("uuid")))
                    removeMember(server, d, mine, t.getUUID("uuid"));
            }
            case "mark" -> {
                if (mine == null) return;
                ClanData.Mark m = new ClanData.Mark();
                m.id = d.nextMark++;
                m.x = t.getInt("x");
                m.z = t.getInt("z");
                m.by = p.getGameProfile().getName();
                mine.marks.add(m);
                if (mine.marks.size() > 20) mine.marks.remove(0);
                tell(server, mine, "§b" + m.by + " поставил метку: " + m.x + ", " + m.z);
            }
            case "unmark" -> {
                if (mine != null) mine.marks.removeIf(m -> m.id == t.getInt("id"));
            }
            case "news" -> {
                String text = t.getString("text").trim();
                if (!king || text.isEmpty()) return;
                addNews(server, d, mine, text.substring(0, Math.min(200, text.length())), false);
            }
            case "ally", "peace" -> {
                if (!king || other == null || other == mine) return;
                ClanData.Relation r = d.relation(mine.id, other.id);
                boolean peace = a.equals("peace");
                if (peace ? (r == null || !r.war) : r != null) return;
                if (d.offers.remove(other.id + ":" + mine.id + ":" + a)) {
                    if (peace) {
                        d.relations.remove(ClanData.pair(mine.id, other.id));
                        announce(server, d, mine, "«" + mine.name + "» и «" + other.name + "» заключили мир.");
                    } else {
                        relate(d, mine.id, other.id, false);
                        announce(server, d, mine, "«" + mine.name + "» и «" + other.name + "» заключили союз!");
                    }
                } else {
                    d.offers.add(mine.id + ":" + other.id + ":" + a);
                    tell(server, mine, "§eПредложение отправлено.");
                    tell(server, other, "§eКлан «" + mine.name + "» предлагает " + (peace ? "мир" : "союз")
                            + ". Ответ: меню M, вкладка «Дипломатия».");
                }
            }
            case "war" -> {
                if (!king || other == null || other == mine) return;
                ClanData.Relation r = d.relation(mine.id, other.id);
                if (r != null && r.war) return;
                declareWar(server, d, mine, other);
            }
            case "break" -> {
                if (!king || other == null) return;
                ClanData.Relation r = d.relation(mine.id, other.id);
                if (r == null || r.war) return;
                d.relations.remove(ClanData.pair(mine.id, other.id));
                announce(server, d, mine, "«" + mine.name + "» разорвал союз с «" + other.name + "».");
            }
            default -> {
                return;
            }
        }
        d.setDirty();
        syncAll(server, d);
    }

    private static void relate(ClanData d, int a, int b, boolean war) {
        ClanData.Relation r = new ClanData.Relation();
        r.a = Math.min(a, b);
        r.b = Math.max(a, b);
        r.war = war;
        d.relations.put(ClanData.pair(a, b), r);
    }

    private static void declareWar(MinecraftServer s, ClanData d, ClanData.Clan from, ClanData.Clan to) {
        relate(d, from.id, to.id, true);
        d.offers.removeIf(o -> o.startsWith(from.id + ":" + to.id + ":") || o.startsWith(to.id + ":" + from.id + ":"));
        announce(s, d, from, "ВОЙНА! «" + from.name + "» напал на «" + to.name + "».");
    }

    private static void addScore(MinecraftServer s, ClanData d, ClanData.Clan winner, ClanData.Clan loser, int points) {
        ClanData.Relation r = d.relation(winner.id, loser.id);
        if (r == null || !r.war) return;
        int score = r.a == winner.id ? (r.scoreA += points) : (r.scoreB += points);
        if (score >= WAR_GOAL) {
            d.relations.remove(ClanData.pair(winner.id, loser.id));
            announce(s, d, winner, "ПОБЕДА! «" + winner.name + "» выиграл войну против «" + loser.name + "».");
        }
        d.setDirty();
    }

    private static void removeMember(MinecraftServer s, ClanData d, ClanData.Clan c, UUID who) {
        String name = c.members.remove(who);
        if (c.members.isEmpty()) {
            d.clans.remove(c.id);
            d.claims.values().removeIf(id -> id == c.id);
            d.relations.values().removeIf(r -> r.a == c.id || r.b == c.id);
            d.offers.removeIf(o -> o.startsWith(c.id + ":") || o.contains(":" + c.id + ":"));
            announce(s, d, c, "Клан «" + c.name + "» распущен.");
            return;
        }
        if (who.equals(c.king)) {
            c.king = c.members.keySet().iterator().next();
            announce(s, d, c, "У клана «" + c.name + "» новый король: " + c.members.get(c.king) + ".");
        }
        tell(s, c, "§7" + name + " больше не в клане.");
    }

    // ---------- база (кровать) ----------

    private static void setBase(ServerPlayer p, ClanData d, ClanData.Clan c, BlockPos bed) {
        long key = new ChunkPos(bed).toLong();
        Integer owner = d.claims.get(key);
        if (owner != null && owner != c.id) {
            say(p, "§cЗдесь чужая территория. Сначала захватите этот чанк.");
            return;
        }
        c.base = bed.immutable();
        d.claims.put(key, c.id);
        d.setDirty();
        tell(p.server, c, "§aБаза клана установлена.");
    }

    private static void loseBase(MinecraftServer s, ClanData d, ClanData.Clan victim, ClanData.Clan attacker) {
        victim.base = null;
        d.claims.values().removeIf(id -> id == victim.id);
        announce(s, d, victim, "База клана «" + victim.name + "» разрушена! Все его границы стёрты.");
        if (attacker != null && attacker != victim) addScore(s, d, attacker, victim, 25);
        d.setDirty();
        syncAll(s, d);
    }

    @SubscribeEvent
    public void onSetSpawn(PlayerSetSpawnEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || e.getNewSpawn() == null
                || e.getSpawnLevel() != Level.OVERWORLD) return;
        ClanData d = ClanData.get(p.server);
        ClanData.Clan c = d.clanOf(p.getUUID());
        // базу клана задаёт только кровать короля
        if (c == null || !c.king.equals(p.getUUID()) || e.getNewSpawn().equals(c.base)) return;
        if (p.server.overworld().getBlockState(e.getNewSpawn()).getBlock() instanceof BedBlock) {
            setBase(p, d, c, e.getNewSpawn());
            syncAll(p.server, d);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onBreak(BlockEvent.BreakEvent e) {
        if (!(e.getPlayer() instanceof ServerPlayer p) || !(e.getState().getBlock() instanceof BedBlock)
                || p.level().dimension() != Level.OVERWORLD) return;
        ClanData d = ClanData.get(p.server);
        BlockState state = e.getState();
        BlockPos secondHalf = e.getPos().relative(BedBlock.getConnectedDirection(state));
        for (ClanData.Clan c : new ArrayList<>(d.clans.values()))
            if (c.base != null && (c.base.equals(e.getPos()) || c.base.equals(secondHalf)))
                loseBase(p.server, d, c, d.clanOf(p.getUUID()));
    }

    // ---------- PvP ----------

    @SubscribeEvent
    public void onAttack(LivingAttackEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer victim)
                || !(e.getSource().getEntity() instanceof ServerPlayer attacker) || victim == attacker) return;
        ClanData d = ClanData.get(victim.server);
        ClanData.Clan a = d.clanOf(attacker.getUUID()), v = d.clanOf(victim.getUUID());
        if (a != null && v != null && d.allied(a.id, v.id)) e.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onDeath(LivingDeathEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer victim)
                || !(e.getSource().getEntity() instanceof ServerPlayer attacker)) return;
        ClanData d = ClanData.get(victim.server);
        ClanData.Clan a = d.clanOf(attacker.getUUID()), v = d.clanOf(victim.getUUID());
        if (a != null && v != null && a != v) addScore(victim.server, d, a, v, 1);
    }

    // ---------- захват ----------

    @SubscribeEvent
    public void onTick(TickEvent.ServerTickEvent e) {
        if (e.phase != TickEvent.Phase.END || ++ticks % 20 != 0) return;
        MinecraftServer s = e.getServer();
        ClanData d = ClanData.get(s);
        ServerLevel world = s.overworld();

        // кровать могли взорвать: проверяем раз в секунду
        for (ClanData.Clan c : new ArrayList<>(d.clans.values()))
            if (c.base != null && world.hasChunkAt(c.base)
                    && !(world.getBlockState(c.base).getBlock() instanceof BedBlock))
                loseBase(s, d, c, null);

        Map<Long, List<ServerPlayer>> inChunk = new HashMap<>();
        for (ServerPlayer p : s.getPlayerList().getPlayers())
            if (p.level() == world && p.isAlive() && !p.isSpectator())
                inChunk.computeIfAbsent(p.chunkPosition().toLong(), k -> new ArrayList<>()).add(p);

        captures.keySet().retainAll(inChunk.keySet());
        inChunk.forEach((key, players) -> capture(s, d, key, players));
        syncAll(s, d);
    }

    private void capture(MinecraftServer s, ClanData d, long key, List<ServerPlayer> players) {
        Integer ownerId = d.claims.get(key);
        ClanData.Clan owner = ownerId == null ? null : d.clans.get(ownerId);
        ClanData.Clan attacker = null;
        boolean contested = false;
        List<ServerPlayer> attackers = new ArrayList<>();
        for (ServerPlayer p : players) {
            ClanData.Clan c = d.clanOf(p.getUUID());
            if (c == null) continue;
            if (owner != null && d.allied(owner.id, c.id)) {
                contested = true; // защитник или союзник защитника на месте
            } else if (c.base != null) {
                if (attacker != null && attacker != c) contested = true;
                attacker = c;
                attackers.add(p);
            }
        }
        if (attacker == null) {
            captures.remove(key);
            return;
        }
        if (owner != null && owner.base != null && new ChunkPos(owner.base).toLong() == key) {
            captures.remove(key);
            for (ServerPlayer p : attackers) bar(p, "§cЭто база врага: сломайте кровать!");
            return;
        }
        Capture cap = captures.computeIfAbsent(key, k -> new Capture());
        if (cap.clan != attacker.id) {
            cap.clan = attacker.id;
            cap.seconds = 0;
            if (owner != null) {
                tell(s, owner, "§cВашу территорию захватывают! " + attackers.get(0).getBlockX() + ", "
                        + attackers.get(0).getBlockZ());
                ClanData.Relation r = d.relation(owner.id, attacker.id);
                if (r == null) declareWar(s, d, attacker, owner);
            }
        }
        if (contested) {
            for (ServerPlayer p : attackers) bar(p, "§eЗахват остановлен: в чанке противник");
            return;
        }
        cap.seconds++;
        for (ServerPlayer p : attackers) bar(p, "§fЗахват: " + cap.seconds + " / " + CAPTURE_SECONDS + " сек");
        if (cap.seconds >= CAPTURE_SECONDS) {
            d.claims.put(key, attacker.id);
            captures.remove(key);
            for (ServerPlayer p : attackers) bar(p, "§aЧанк захвачен!");
            if (owner != null) addScore(s, d, attacker, owner, 5);
            d.setDirty();
        }
    }

    // ---------- сообщения и синхронизация ----------

    private static void say(ServerPlayer p, String text) {
        p.sendSystemMessage(Component.literal(text));
    }

    private static void bar(ServerPlayer p, String text) {
        p.displayClientMessage(Component.literal(text), true);
    }

    private static void tell(MinecraftServer s, ClanData.Clan c, String text) {
        for (ServerPlayer p : s.getPlayerList().getPlayers())
            if (c.members.containsKey(p.getUUID())) say(p, text);
    }

    private static void addNews(MinecraftServer s, ClanData d, ClanData.Clan c, String text, boolean auto) {
        CompoundTag n = new CompoundTag();
        n.putString("clan", c.name);
        n.putString("text", text);
        n.putBoolean("auto", auto);
        n.putInt("day", (int) (s.overworld().getDayTime() / 24000L) + 1);
        d.news.add(0, n);
        while (d.news.size() > 50) d.news.remove(d.news.size() - 1);
        d.setDirty();
        for (ServerPlayer p : s.getPlayerList().getPlayers())
            say(p, "§6[Вести] §e" + c.name + ": §f" + text);
    }

    private static void announce(MinecraftServer s, ClanData d, ClanData.Clan about, String text) {
        addNews(s, d, about, text, true);
    }

    private static void syncAll(MinecraftServer s, ClanData d) {
        long[] keys = new long[d.claims.size()];
        int[] owners = new int[d.claims.size()];
        int i = 0;
        for (Map.Entry<Long, Integer> e : d.claims.entrySet()) {
            keys[i] = e.getKey();
            owners[i++] = e.getValue();
        }
        Map<Integer, Integer> counts = new HashMap<>();
        for (int id : owners) counts.merge(id, 1, Integer::sum);
        ListTag news = new ListTag();
        news.addAll(d.news);

        for (ServerPlayer p : s.getPlayerList().getPlayers()) {
            ClanData.Clan mine = d.clanOf(p.getUUID());
            CompoundTag t = new CompoundTag();
            t.putInt("me", mine == null ? -1 : mine.id);
            t.putBoolean("king", mine != null && mine.king.equals(p.getUUID()));
            t.putLongArray("keys", keys);
            t.putIntArray("owners", owners);
            t.put("news", news.copy());

            ListTag clans = new ListTag();
            for (ClanData.Clan c : d.clans.values()) {
                CompoundTag x = new CompoundTag();
                x.putInt("id", c.id);
                x.putString("name", c.name);
                x.putInt("pattern", c.pattern);
                x.putInt("c1", c.color1);
                x.putInt("c2", c.color2);
                x.putString("kingName", c.members.getOrDefault(c.king, "?"));
                x.putInt("chunks", counts.getOrDefault(c.id, 0));
                x.putInt("size", c.members.size());
                if (mine == c) {
                    x.putBoolean("base", c.base != null);
                    ListTag members = new ListTag();
                    c.members.forEach((uuid, name) -> {
                        CompoundTag m = new CompoundTag();
                        m.putUUID("uuid", uuid);
                        m.putString("name", name);
                        members.add(m);
                    });
                    x.put("members", members);
                } else if (mine != null) {
                    ClanData.Relation r = d.relation(mine.id, c.id);
                    if (r != null) {
                        x.putString("rel", r.war ? "war" : "ally");
                        x.putInt("ours", r.a == mine.id ? r.scoreA : r.scoreB);
                        x.putInt("theirs", r.a == mine.id ? r.scoreB : r.scoreA);
                    }
                    x.putBoolean("offerAlly", d.offers.contains(c.id + ":" + mine.id + ":ally"));
                    x.putBoolean("offerPeace", d.offers.contains(c.id + ":" + mine.id + ":peace"));
                }
                clans.add(x);
            }
            t.put("clans", clans);

            ListTag pos = new ListTag(), marks = new ListTag();
            if (mine != null) {
                for (ServerPlayer o : s.getPlayerList().getPlayers()) {
                    ClanData.Clan c = d.clanOf(o.getUUID());
                    if (o == p || c == null || o.level() != p.level() || !d.allied(mine.id, c.id)) continue;
                    CompoundTag m = new CompoundTag();
                    m.putString("name", o.getGameProfile().getName());
                    m.putInt("x", o.getBlockX());
                    m.putInt("z", o.getBlockZ());
                    m.putBoolean("ally", c != mine);
                    pos.add(m);
                }
                // свои метки и метки союзников
                for (ClanData.Clan c : d.clans.values()) {
                    if (!d.allied(mine.id, c.id)) continue;
                    for (ClanData.Mark mk : c.marks) {
                        CompoundTag m = new CompoundTag();
                        m.putInt("id", mk.id);
                        m.putInt("x", mk.x);
                        m.putInt("z", mk.z);
                        m.putString("by", mk.by);
                        marks.add(m);
                    }
                }
            }
            t.put("pos", pos);
            t.put("marks", marks);
            ClanWars.send(p, t);
        }
    }
}
