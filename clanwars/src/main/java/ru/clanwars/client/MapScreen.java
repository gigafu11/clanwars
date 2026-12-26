package ru.clanwars.client;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import ru.clanwars.ClanWars;

import java.util.*;

public class MapScreen extends Screen {
    private static final String[] TABS = {"Карта", "Клан", "Дипломатия", "СМИ"};
    private static final String[] PATTERNS =
            {"Сплошной", "Две полосы", "Столб", "Крест", "Диагональ", "Шахматы", "Квадрат", "Клин"};

    /** Уже виденные чанки: по цвету на каждый блок. */
    static final Map<Long, int[]> terrain = new HashMap<>();

    private static int tab;
    private static double zoom = 1.0;
    private double centerX, centerZ;

    private DynamicTexture texture;
    private ResourceLocation textureId;
    private int mapX, mapY, mapW, mapH, age;
    private boolean dirty = true;

    private String clanName = "", newsText = "", layoutKey = "";
    private int pattern = 1, color1 = 14, color2 = 4, page, newsScroll;

    public MapScreen() {
        super(Component.literal("Войны кланов"));
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void init() {
        if (textureId == null) {
            centerX = minecraft.player.getX();
            centerZ = minecraft.player.getZ();
        }
        for (int i = 0; i < TABS.length; i++) {
            int n = i;
            button((tab == i ? "§e" : "") + TABS[i], 8 + i * 76, 6, 74, () -> {
                tab = n;
                page = 0;
                rebuildWidgets();
            });
        }
        mapX = 8;
        mapY = 30;
        mapW = width - 16;
        mapH = height - 46;
        createTexture();
        layoutKey = key();

        if (tab == 0) {
            button("Ко мне", width - 68, mapY + 4, 56, () -> {
                centerX = minecraft.player.getX();
                centerZ = minecraft.player.getZ();
                dirty = true;
            });
        } else if (tab == 1) {
            initClan();
        } else if (tab == 2) {
            initDiplomacy();
        } else if (tab == 3 && ClientState.data.getBoolean("king")) {
            EditBox box = field(8, height - 26, width - 110, 200, newsText, "Новость");
            box.setResponder(s -> newsText = s);
            button("Опубликовать", width - 96, height - 26, 88, () -> {
                CompoundTag t = action("news");
                t.putString("text", newsText);
                send(t);
                newsText = "";
                rebuildWidgets();
            });
        }
    }

    private void initClan() {
        int me = ClientState.myClan();
        if (me < 0) {
            EditBox box = field(8, 32, 150, 20, clanName, "Название клана");
            box.setResponder(s -> clanName = s);
            button("Узор: " + PATTERNS[pattern], 8, 56, 150, () -> {
                pattern = (pattern + 1) % PATTERNS.length;
                rebuildWidgets();
            });
            button("Цвет 1: " + colorName(color1), 8, 78, 150, () -> {
                color1 = (color1 + 1) % 16;
                rebuildWidgets();
            });
            button("Цвет 2: " + colorName(color2), 8, 100, 150, () -> {
                color2 = (color2 + 1) % 16;
                rebuildWidgets();
            });
            button("Создать клан", 8, 122, 150, () -> {
                CompoundTag t = action("create");
                t.putString("name", clanName);
                t.putInt("pat", pattern);
                t.putInt("c1", color1);
                t.putInt("c2", color2);
                send(t);
            });
            List<CompoundTag> all = others();
            int rows = Math.max(1, (height - 80) / 22);
            pager(all.size(), rows);
            for (int i = 0; i < rows && page * rows + i < all.size(); i++) {
                int id = all.get(page * rows + i).getInt("id");
                button("Вступить", width - 68, 46 + i * 22, 60, () -> sendId("join", id));
            }
        } else {
            CompoundTag mine = ClientState.clans.get(me);
            if (mine == null) return;
            ListTag members = mine.getList("members", 10);
            int rows = Math.max(1, (height - 118) / 22);
            pager(members.size(), rows);
            if (ClientState.data.getBoolean("king")) {
                for (int i = 0; i < rows && page * rows + i < members.size(); i++) {
                    CompoundTag m = members.getCompound(page * rows + i);
                    if (m.getUUID("uuid").equals(minecraft.player.getUUID())) continue;
                    button("Выгнать", 160, 84 + i * 22, 60, () -> {
                        CompoundTag t = action("kick");
                        t.putUUID("uuid", m.getUUID("uuid"));
                        send(t);
                    });
                }
            }
            button("Покинуть клан", width - 108, 32, 100, () -> sendId("leave", me));
        }
    }

    private void initDiplomacy() {
        if (ClientState.myClan() < 0) return;
        List<CompoundTag> all = others();
        int rows = Math.max(1, (height - 62) / 30);
        pager(all.size(), rows);
        if (!ClientState.data.getBoolean("king")) return;
        for (int i = 0; i < rows && page * rows + i < all.size(); i++) {
            CompoundTag c = all.get(page * rows + i);
            int id = c.getInt("id"), y = 34 + i * 30;
            String rel = c.getString("rel");
            if (rel.equals("war")) {
                button(c.getBoolean("offerPeace") ? "§aПринять мир" : "Предложить мир", width - 108, y, 100,
                        () -> sendId("peace", id));
            } else if (rel.equals("ally")) {
                button("Разорвать", width - 68, y, 60, () -> sendId("break", id));
            } else {
                button("§cВойна", width - 58, y, 50, () -> sendId("war", id));
                button(c.getBoolean("offerAlly") ? "§aПринять союз" : "Союз", width - 148, y, 86,
                        () -> sendId("ally", id));
            }
        }
    }

    void onSync() {
        dirty = tab == 0;
        if (!key().equals(layoutKey)) rebuildWidgets();
    }

    /** Меняется, только когда надо перестроить кнопки. */
    private String key() {
        StringBuilder s = new StringBuilder().append(ClientState.myClan()).append(ClientState.data.getBoolean("king"));
        for (CompoundTag c : ClientState.clans.values())
            s.append(c.getInt("id")).append(c.getString("rel")).append(c.getBoolean("offerAlly"))
                    .append(c.getBoolean("offerPeace")).append(c.getList("members", 10).size());
        return s.toString();
    }

    // ---------- отрисовка ----------

    @Override
    public void render(GuiGraphics g, int mx, int my, float partial) {
        renderBackground(g);
        if (tab == 0) drawMap(g, mx, my);
        else if (tab == 1) drawClan(g);
        else if (tab == 2) drawDiplomacy(g);
        else drawNews(g);
        super.render(g, mx, my, partial);
    }

    private void drawMap(GuiGraphics g, int mx, int my) {
        if (dirty) rebuildImage();
        g.blit(textureId, mapX, mapY, 0, 0, mapW, mapH, mapW, mapH);
        g.enableScissor(mapX, mapY, mapX + mapW, mapY + mapH);

        for (int i = 0; i < ClientState.list("marks").size(); i++) {
            CompoundTag m = ClientState.list("marks").getCompound(i);
            int x = sx(m.getInt("x")), y = sy(m.getInt("z"));
            g.fill(x - 1, y - 9, x, y + 1, 0xFFFFFFFF);
            g.fill(x, y - 9, x + 7, y - 4, 0xFFFF3333);
            int dist = (int) Math.hypot(m.getInt("x") - minecraft.player.getX(), m.getInt("z") - minecraft.player.getZ());
            g.drawCenteredString(font, m.getString("by") + " " + dist + " м", x, y + 3, 0xFFFFFF);
        }
        for (int i = 0; i < ClientState.list("pos").size(); i++) {
            CompoundTag p = ClientState.list("pos").getCompound(i);
            dot(g, sx(p.getInt("x")), sy(p.getInt("z")), p.getBoolean("ally") ? 0xFF55FFFF : 0xFF55FF55);
            g.drawCenteredString(font, p.getString("name"), sx(p.getInt("x")), sy(p.getInt("z")) - 13, 0xFFFFFF);
        }
        dot(g, sx(minecraft.player.getX()), sy(minecraft.player.getZ()), 0xFFFFFFFF);
        g.disableScissor();
        drawCounter(g);

        g.drawString(font, "ЛКМ: метка / убрать   ПКМ: двигать   колесо: зум", 8, height - 12, 0xAAAAAA);
        if (mx >= mapX && mx < mapX + mapW && my >= mapY && my < mapY + mapH) {
            int wx = (int) Math.floor(wx(mx)), wz = (int) Math.floor(wz(my));
            Integer owner = ClientState.claims.get(ChunkPos.asLong(wx >> 4, wz >> 4));
            CompoundTag c = owner == null ? null : ClientState.clans.get(owner);
            g.renderTooltip(font, Component.literal((c == null ? "Ничья земля" : c.getString("name"))
                    + "  " + wx + ", " + wz), mx, my);
        }
    }

    /** Счётчик территорий: кланы по убыванию площади, 1 чанк = 256 м². */
    private void drawCounter(GuiGraphics g) {
        List<CompoundTag> top = new ArrayList<>(ClientState.clans.values());
        if (top.isEmpty()) return;
        top.sort((a, b) -> b.getInt("chunks") - a.getInt("chunks"));
        int rows = Math.min(5, top.size()), w = 170, x = mapX + 4, y = mapY + 4;
        g.fill(x, y, x + w, y + 14 + rows * 11, 0xB0000000);
        g.drawString(font, "Территории", x + 4, y + 3, 0xFFFF55);
        for (int i = 0; i < rows; i++) {
            CompoundTag c = top.get(i);
            int line = y + 14 + i * 11;
            String area = c.getInt("chunks") * 256 + " м²";
            g.fill(x + 4, line + 1, x + 10, line + 7, 0xFF000000 | ClientState.rgb(c.getInt("c1")));
            g.drawString(font, font.plainSubstrByWidth(c.getString("name"), w - 24 - font.width(area)),
                    x + 14, line, 0xFFFFFF);
            g.drawString(font, area, x + w - 4 - font.width(area), line, 0xAAAAAA);
        }
    }

    private void dot(GuiGraphics g, int x, int y, int color) {
        g.fill(x - 3, y - 3, x + 3, y + 3, 0xFF000000);
        g.fill(x - 2, y - 2, x + 2, y + 2, color);
    }

    private void drawClan(GuiGraphics g) {
        int me = ClientState.myClan();
        if (me < 0) {
            ClientState.flag(g, 172, 56, 60, 40, pattern, color1, color2);
            g.drawString(font, "Или вступите:", width - 180, 32, 0xFFFF55);
            List<CompoundTag> all = others();
            int rows = Math.max(1, (height - 80) / 22);
            for (int i = 0; i < rows && page * rows + i < all.size(); i++) {
                CompoundTag c = all.get(page * rows + i);
                int y = 50 + i * 22;
                drawFlag(g, c, width - 180, y - 1);
                g.drawString(font, font.plainSubstrByWidth(c.getString("name"), 80), width - 154, y + 2, 0xFFFFFF);
            }
            return;
        }
        CompoundTag mine = ClientState.clans.get(me);
        if (mine == null) return;
        ClientState.flag(g, 10, 34, 45, 30, mine.getInt("pattern"), mine.getInt("c1"), mine.getInt("c2"));
        g.drawString(font, "§l" + mine.getString("name"), 64, 34, 0xFFFFFF);
        g.drawString(font, "Король: " + mine.getString("kingName"), 64, 45, 0xFFFF55);
        g.drawString(font, "Земли: " + mine.getInt("chunks") + " чанк. = " + mine.getInt("chunks") * 256 + " м²", 64, 56, 0xAAAAAA);
        g.drawString(font, mine.getBoolean("base") ? "§aБаза стоит" : "§cНет базы: король должен поставить кровать",
                10, 72, 0xFFFFFF);
        ListTag members = mine.getList("members", 10);
        int rows = Math.max(1, (height - 118) / 22);
        for (int i = 0; i < rows && page * rows + i < members.size(); i++)
            g.drawString(font, members.getCompound(page * rows + i).getString("name"), 10, 90 + i * 22, 0xFFFFFF);
    }

    private void drawDiplomacy(GuiGraphics g) {
        if (ClientState.myClan() < 0) {
            g.drawString(font, "Сначала создайте клан или вступите в него.", 10, 36, 0xAAAAAA);
            return;
        }
        List<CompoundTag> all = others();
        if (all.isEmpty()) g.drawString(font, "Других кланов пока нет.", 10, 36, 0xAAAAAA);
        int rows = Math.max(1, (height - 62) / 30);
        for (int i = 0; i < rows && page * rows + i < all.size(); i++) {
            CompoundTag c = all.get(page * rows + i);
            int y = 34 + i * 30;
            drawFlag(g, c, 10, y + 2);
            g.drawString(font, c.getString("name") + " §7(" + c.getInt("size") + " чел., "
                    + c.getInt("chunks") * 256 + " м²)", 36, y, 0xFFFFFF);
            String rel = c.getString("rel");
            String status = rel.equals("war") ? "§cВойна " + c.getInt("ours") + " : " + c.getInt("theirs") + " (до 1000)"
                    : rel.equals("ally") ? "§aСоюз" : "§7Нейтралитет";
            g.drawString(font, status, 36, y + 11, 0xFFFFFF);
        }
    }

    private void drawNews(GuiGraphics g) {
        ListTag news = ClientState.list("news");
        if (news.isEmpty()) g.drawString(font, "Новостей пока нет.", 10, 36, 0xAAAAAA);
        int y = 34, bottom = height - (ClientState.data.getBoolean("king") ? 34 : 8);
        for (int i = newsScroll; i < news.size(); i++) {
            CompoundTag n = news.getCompound(i);
            List<FormattedCharSequence> lines = font.split(FormattedText.of(n.getString("text")), width - 24);
            if (y + 12 + lines.size() * 10 > bottom) break;
            g.drawString(font, "§6§l" + n.getString("clan"), 10, y, 0xFFFFFF);
            y += 11;
            for (FormattedCharSequence line : lines) {
                g.drawString(font, line, 14, y, 0xFFFFFF);
                y += 10;
            }
            y += 6;
        }
    }

    // ---------- мышь ----------

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (super.mouseClicked(mx, my, button)) return true;
        if (tab != 0 || button != 0 || ClientState.myClan() < 0 || my < mapY || my >= mapY + mapH) return false;
        ListTag marks = ClientState.list("marks");
        for (int i = 0; i < marks.size(); i++) {
            CompoundTag m = marks.getCompound(i);
            if (Math.abs(sx(m.getInt("x")) - mx) < 8 && Math.abs(sy(m.getInt("z")) - my) < 10) {
                sendId("unmark", m.getInt("id"));
                return true;
            }
        }
        CompoundTag t = action("mark");
        t.putInt("x", (int) Math.floor(wx(mx)));
        t.putInt("z", (int) Math.floor(wz(my)));
        send(t);
        return true;
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (tab == 0 && button == 1) {
            centerX -= dx / zoom;
            centerZ -= dy / zoom;
            dirty = true;
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double delta) {
        if (tab == 0) {
            zoom = Math.max(0.25, Math.min(8, delta > 0 ? zoom * 1.25 : zoom / 1.25));
            dirty = true;
        } else if (tab == 3) {
            newsScroll = Math.max(0, Math.min(ClientState.list("news").size() - 1, newsScroll - (int) Math.signum(delta)));
        }
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (!(getFocused() instanceof EditBox) && ClientState.OPEN.matches(key, scan)) {
            onClose();
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    @Override
    public void tick() {
        // EditBox в 1.20.1 нужно тикать, чтобы мигал курсор
        for (var child : children()) if (child instanceof EditBox box) box.tick();
        if (age++ % 40 == 0) {
            scanChunks();
            dirty = true;
        }
    }

    // ---------- картинка карты ----------

    private void createTexture() {
        releaseTexture();
        texture = new DynamicTexture(Math.max(1, mapW), Math.max(1, mapH), false);
        textureId = minecraft.getTextureManager().register("clanwars_map", texture);
        dirty = true;
    }

    private void releaseTexture() {
        if (textureId != null) minecraft.getTextureManager().release(textureId);
    }

    @Override
    public void removed() {
        releaseTexture();
        textureId = null;
    }

    private void scanChunks() {
        var level = minecraft.level;
        ChunkPos center = minecraft.player.chunkPosition();
        int radius = minecraft.options.getEffectiveRenderDistance();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int cx = center.x - radius; cx <= center.x + radius; cx++) {
            for (int cz = center.z - radius; cz <= center.z + radius; cz++) {
                if (!(level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false) instanceof LevelChunk chunk))
                    continue;
                                LevelChunk chunk = level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false);
                if (chunk == null) continue;
                    continue;
                int[] colors = new int[256];
                for (int x = 0; x < 16; x++) {
                    int previous = Integer.MIN_VALUE;
                    for (int z = 0; z < 16; z++) {
                        int y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
                        pos.set(cx * 16 + x, y, cz * 16 + z);
                        int rgb = chunk.getBlockState(pos).getMapColor(level, pos).col;
                        double shade = previous == Integer.MIN_VALUE || y == previous ? 1.0 : y > previous ? 1.15 : 0.82;
                        previous = y;
                        colors[z * 16 + x] = shade(rgb, shade);
                    }
                }
                terrain.put(ChunkPos.asLong(cx, cz), colors);
            }
        }
    }

    private static int shade(int rgb, double k) {
        int r = Math.min(255, (int) ((rgb >> 16 & 255) * k));
        int g = Math.min(255, (int) ((rgb >> 8 & 255) * k));
        int b = Math.min(255, (int) ((rgb & 255) * k));
        return r << 16 | g << 8 | b;
    }

    private static int mix(int a, int b, double k) {
        return shade(a, 1 - k) + shade(b, k);
    }

    private void rebuildImage() {
        NativeImage image = texture.getPixels();
        if (image == null) return;
        for (int px = 0; px < image.getWidth(); px++) {
            for (int py = 0; py < image.getHeight(); py++) {
                int x = (int) Math.floor(wx(mapX + px)), z = (int) Math.floor(wz(mapY + py));
                long chunk = ChunkPos.asLong(x >> 4, z >> 4);
                int[] colors = terrain.get(chunk);
                int rgb = colors == null ? 0x1B1B24 : colors[(z & 15) * 16 + (x & 15)];

                Integer owner = ClientState.claims.get(chunk);
                CompoundTag clan = owner == null ? null : ClientState.clans.get(owner);
                if (clan != null) {
                    int color = ClientState.rgb(clan.getInt("c1"));
                    boolean border = edge(owner, x, z, -1, 0) || edge(owner, x, z, 1, 0)
                            || edge(owner, x, z, 0, -1) || edge(owner, x, z, 0, 1);
                    rgb = border ? color : mix(rgb, color, 0.45);
                }
                // NativeImage хранит цвет как ABGR
                image.setPixelRGBA(px, py, 0xFF000000 | (rgb & 255) << 16 | (rgb & 0xFF00) | (rgb >> 16 & 255));
            }
        }
        texture.upload();
        dirty = false;
    }

    /** Пиксель лежит на границе владений клана. */
    private boolean edge(int owner, int x, int z, int dx, int dz) {
        int width = (int) Math.max(1, Math.ceil(1.5 / zoom));
        int nx = x + dx * width, nz = z + dz * width;
        return !Integer.valueOf(owner).equals(ClientState.claims.get(ChunkPos.asLong(nx >> 4, nz >> 4)));
    }

    private double wx(double screenX) {
        return centerX + (screenX - mapX - mapW / 2.0) / zoom;
    }

    private double wz(double screenY) {
        return centerZ + (screenY - mapY - mapH / 2.0) / zoom;
    }

    private int sx(double worldX) {
        return (int) (mapX + mapW / 2.0 + (worldX - centerX) * zoom);
    }

    private int sy(double worldZ) {
        return (int) (mapY + mapH / 2.0 + (worldZ - centerZ) * zoom);
    }

    // ---------- мелочи ----------

    private List<CompoundTag> others() {
        List<CompoundTag> list = new ArrayList<>();
        for (CompoundTag c : ClientState.clans.values()) if (c.getInt("id") != ClientState.myClan()) list.add(c);
        list.sort(Comparator.comparingInt(c -> c.getInt("id")));
        return list;
    }

    private void drawFlag(GuiGraphics g, CompoundTag c, int x, int y) {
        ClientState.flag(g, x, y, 21, 14, c.getInt("pattern"), c.getInt("c1"), c.getInt("c2"));
    }

    private static String colorName(int id) {
        String[] names = {"белый", "оранжевый", "пурпурный", "голубой", "жёлтый", "лаймовый", "розовый", "серый",
                "св.-серый", "бирюзовый", "фиолетовый", "синий", "коричневый", "зелёный", "красный", "чёрный"};
        return names[DyeColor.byId(id).getId()];
    }

    private void pager(int total, int rows) {
        if (page * rows >= total) page = 0;
        if (total <= rows) return;
        button("Дальше ▶", width - 78, height - 26, 70, () -> {
            page = (page + 1) * rows >= total ? 0 : page + 1;
            rebuildWidgets();
        });
    }

    private void button(String text, int x, int y, int w, Runnable click) {
        addRenderableWidget(Button.builder(Component.literal(text), b -> click.run()).bounds(x, y, w, 20).build());
    }

    private EditBox field(int x, int y, int w, int max, String value, String hint) {
        EditBox box = new EditBox(font, x, y, w, 20, Component.literal(hint));
        box.setMaxLength(max);
        box.setValue(value);
        box.setHint(Component.literal(hint));
        return addRenderableWidget(box);
    }

    private static CompoundTag action(String name) {
        CompoundTag t = new CompoundTag();
        t.putString("a", name);
        return t;
    }

    private static void send(CompoundTag t) {
        ClanWars.NET.sendToServer(new ClanWars.Action(t));
    }

    private static void sendId(String name, int id) {
        CompoundTag t = action(name);
        t.putInt("id", id);
        send(t);
    }
}
