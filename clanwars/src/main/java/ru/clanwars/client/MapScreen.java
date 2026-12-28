package ru.clanwars.client;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;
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
    private static final String[] TABS = {"Карта", "Клан", "Дипломатия", "Вести"};
    private static final String[] PATTERNS =
            {"Сплошной", "Две полосы", "Столб", "Крест", "Диагональ", "Шахматы", "Квадрат", "Клин"};

    // палитра старой бумаги
    private static final int INK = 0x3B2A1A, FADED = 0x7A6344, RED = 0x8A2A1A, GREEN = 0x3F5A22;
    private static final int PAPER = 0xFFE3D3A8, PAPER_DARK = 0xFFCDB580, LINE = 0xFF5A4228;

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
            button((tab == i ? "• " + TABS[i] + " •" : TABS[i]), 8 + i * 76, 6, 74, () -> {
                minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.BOOK_PAGE_TURN, 1.0F));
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
            EditBox box = field(8, height - 26, width - 110, 200, newsText, "Телеграмма в редакцию...");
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
                button(c.getBoolean("offerPeace") ? "Принять мир!" : "Предложить мир", width - 108, y, 100,
                        () -> sendId("peace", id));
            } else if (rel.equals("ally")) {
                button("Разорвать", width - 68, y, 60, () -> sendId("break", id));
            } else {
                button("Война", width - 58, y, 50, () -> sendId("war", id));
                button(c.getBoolean("offerAlly") ? "Принять союз!" : "Союз", width - 148, y, 86,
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
        sheet(g, 3, 28, width - 6, height - 31);
        for (var child : children())
            if (child instanceof EditBox box) paper(g, box.getX() - 4, box.getY() - 6, box.getWidth() + 8, 20);
        if (tab == 0) drawMap(g, mx, my);
        else if (tab == 1) drawClan(g);
        else if (tab == 2) drawDiplomacy(g);
        else drawNews(g);
        super.render(g, mx, my, partial);
    }

    /** Большой лист пергамента с пятнами и двойной рамкой. */
    private void sheet(GuiGraphics g, int x, int y, int w, int h) {
        g.fill(x + 3, y + 3, x + w + 3, y + h + 3, 0x80000000);
        g.fill(x, y, x + w, y + h, PAPER);
        Random r = new Random(7);
        for (int i = 0; i < w * h / 700; i++) {
            int px = x + r.nextInt(Math.max(1, w - 3)), py = y + r.nextInt(Math.max(1, h - 3));
            g.fill(px, py, px + 1 + r.nextInt(2), py + 1 + r.nextInt(2), 0x305A4228);
        }
        g.renderOutline(x + 1, y + 1, w - 2, h - 2, LINE);
        g.renderOutline(x + 3, y + 3, w - 6, h - 6, 0x805A4228);
    }

    /** Маленькая бумажка с тенью. */
    private void paper(GuiGraphics g, int x, int y, int w, int h) {
        g.fill(x + 2, y + 2, x + w + 2, y + h + 2, 0x50000000);
        g.fill(x, y, x + w, y + h, 0xFFEEE2BE);
        g.renderOutline(x, y, w, h, 0xFF8C744C);
    }

    private void text(GuiGraphics g, String s, int x, int y, int color) {
        g.drawString(font, s, x, y, color, false);
    }

    private void centered(GuiGraphics g, String s, int x, int y, int color) {
        text(g, s, x - font.width(s) / 2, y, color);
    }

    /** Крупный газетный заголовок. */
    private void title(GuiGraphics g, String s, int x, int y, float scale) {
        g.pose().pushPose();
        g.pose().translate(x, y, 0);
        g.pose().scale(scale, scale, 1);
        centered(g, "§l" + s, 0, 0, INK);
        g.pose().popPose();
    }

    private void drawMap(GuiGraphics g, int mx, int my) {
        if (dirty) rebuildImage();
        g.blit(textureId, mapX, mapY, 0, 0, mapW, mapH, mapW, mapH);
        g.enableScissor(mapX, mapY, mapX + mapW, mapY + mapH);

        ListTag marks = ClientState.list("marks");
        for (int i = 0; i < marks.size(); i++) {
            CompoundTag m = marks.getCompound(i);
            int x = sx(m.getInt("x")), y = sy(m.getInt("z"));
            g.fill(x - 1, y - 11, x, y + 1, LINE);                 // древко
            g.fill(x, y - 11, x + 9, y - 5, 0xFF000000 | RED);     // вымпел
            g.fill(x + 6, y - 9, x + 9, y - 7, PAPER);
            int dist = (int) Math.hypot(m.getInt("x") - minecraft.player.getX(), m.getInt("z") - minecraft.player.getZ());
            label(g, m.getString("by") + " " + dist + " м", x, y + 3);
        }
        ListTag pos = ClientState.list("pos");
        for (int i = 0; i < pos.size(); i++) {
            CompoundTag p = pos.getCompound(i);
            int x = sx(p.getInt("x")), y = sy(p.getInt("z"));
            dot(g, x, y, p.getBoolean("ally") ? 0xFF2F5C66 : 0xFF000000 | GREEN);
            label(g, p.getString("name"), x, y - 15);
        }
        dot(g, sx(minecraft.player.getX()), sy(minecraft.player.getZ()), 0xFF000000 | RED);
        compass(g, mapX + mapW - 26, mapY + mapH - 28);
        g.disableScissor();
        g.renderOutline(mapX - 1, mapY - 1, mapW + 2, mapH + 2, LINE);
        drawCounter(g);

        text(g, "ЛКМ: метка / убрать   ПКМ: двигать   колесо: зум", 8, height - 13, FADED);
        if (mx >= mapX && mx < mapX + mapW && my >= mapY && my < mapY + mapH) {
            int wx = (int) Math.floor(wx(mx)), wz = (int) Math.floor(wz(my));
            Integer owner = ClientState.claims.get(ChunkPos.asLong(wx >> 4, wz >> 4));
            CompoundTag c = owner == null ? null : ClientState.clans.get(owner);
            g.renderTooltip(font, Component.literal((c == null ? "Ничья земля" : c.getString("name"))
                    + "  " + wx + ", " + wz), mx, my);
        }
    }

    private void label(GuiGraphics g, String s, int x, int y) {
        int half = font.width(s) / 2;
        g.fill(x - half - 2, y - 1, x + half + 2, y + 9, 0xD0E3D3A8);
        centered(g, s, x, y, INK);
    }

    /** Роза ветров. */
    private void compass(GuiGraphics g, int x, int y) {
        for (int i = 0; i < 14; i++) {
            int half = (14 - i) / 4;
            g.fill(x - half, y - i - 1, x + half + 1, y - i, 0xFF000000 | RED);
            g.fill(x - half, y + i, x + half + 1, y + i + 1, LINE);
            g.fill(x - i - 1, y - half, x - i, y + half + 1, LINE);
            g.fill(x + i, y - half, x + i + 1, y + half + 1, LINE);
        }
        label(g, "С", x, y - 25);
    }

    /** Счётчик территорий: кланы по убыванию площади, 1 чанк = 256 м². */
    private void drawCounter(GuiGraphics g) {
        List<CompoundTag> top = new ArrayList<>(ClientState.clans.values());
        if (top.isEmpty()) return;
        top.sort((a, b) -> b.getInt("chunks") - a.getInt("chunks"));
        int rows = Math.min(5, top.size()), w = 170, x = mapX + 6, y = mapY + 6;
        paper(g, x, y, w, 17 + rows * 11);
        centered(g, "§lРЕЕСТР ЗЕМЕЛЬ", x + w / 2, y + 3, INK);
        g.fill(x + 6, y + 13, x + w - 6, y + 14, LINE);
        for (int i = 0; i < rows; i++) {
            CompoundTag c = top.get(i);
            int line = y + 17 + i * 11;
            String area = c.getInt("chunks") * 256 + " м²";
            drawFlag(g, c, x + 5, line, 9, 7);
            text(g, font.plainSubstrByWidth(c.getString("name"), w - 30 - font.width(area)), x + 19, line, INK);
            text(g, area, x + w - 5 - font.width(area), line, FADED);
        }
    }

    private void dot(GuiGraphics g, int x, int y, int color) {
        g.fill(x - 4, y - 2, x + 4, y + 2, LINE);
        g.fill(x - 2, y - 4, x + 2, y + 4, LINE);
        g.fill(x - 2, y - 2, x + 2, y + 2, color);
    }

    private void drawClan(GuiGraphics g) {
        int me = ClientState.myClan();
        if (me < 0) {
            drawFlag(g, pattern, color1, color2, 172, 58, 60, 40);
            centered(g, "Ваше знамя", 202, 104, FADED);
            text(g, "§lЗАПИСЬ В КЛАНЫ", width - 180, 34, INK);
            List<CompoundTag> all = others();
            int rows = Math.max(1, (height - 80) / 22);
            for (int i = 0; i < rows && page * rows + i < all.size(); i++) {
                CompoundTag c = all.get(page * rows + i);
                int y = 50 + i * 22;
                drawFlag(g, c, width - 180, y - 1, 21, 14);
                text(g, font.plainSubstrByWidth(c.getString("name"), 80), width - 154, y + 2, INK);
            }
            return;
        }
        CompoundTag mine = ClientState.clans.get(me);
        if (mine == null) return;
        drawFlag(g, mine, 12, 36, 45, 30);
        text(g, "§l" + mine.getString("name"), 66, 36, INK);
        text(g, "Его Величество " + mine.getString("kingName"), 66, 47, RED);
        text(g, "Земли: " + mine.getInt("chunks") + " чанк. = " + mine.getInt("chunks") * 256 + " м²", 66, 58, FADED);
        boolean base = mine.getBoolean("base");
        text(g, base ? "Ставка на месте" : "Ставки нет: король должен поставить кровать", 12, 72, base ? GREEN : RED);
        g.fill(10, 82, 230, 83, LINE);
        ListTag members = mine.getList("members", 10);
        int rows = Math.max(1, (height - 118) / 22);
        for (int i = 0; i < rows && page * rows + i < members.size(); i++)
            text(g, (page * rows + i + 1) + ". " + members.getCompound(page * rows + i).getString("name"),
                    12, 90 + i * 22, INK);
    }

    private void drawDiplomacy(GuiGraphics g) {
        if (ClientState.myClan() < 0) {
            text(g, "Сначала создайте клан или вступите в него.", 10, 36, FADED);
            return;
        }
        List<CompoundTag> all = others();
        if (all.isEmpty()) text(g, "Других держав пока не замечено.", 10, 36, FADED);
        int rows = Math.max(1, (height - 62) / 30);
        for (int i = 0; i < rows && page * rows + i < all.size(); i++) {
            CompoundTag c = all.get(page * rows + i);
            int y = 34 + i * 30;
            drawFlag(g, c, 10, y + 2, 21, 14);
            text(g, c.getString("name") + " (" + c.getInt("size") + " чел., " + c.getInt("chunks") * 256 + " м²)",
                    36, y, INK);
            String rel = c.getString("rel");
            if (rel.equals("war"))
                text(g, "ВОЙНА " + c.getInt("ours") + " : " + c.getInt("theirs") + " (до 1000)", 36, y + 11, RED);
            else if (rel.equals("ally")) text(g, "Союзный договор", 36, y + 11, GREEN);
            else text(g, "Нейтралитет", 36, y + 11, FADED);
            g.fill(10, y + 23, width - 10, y + 24, 0x605A4228);
        }
    }

    // ---------- газета ----------

    private static String headline(CompoundTag n) {
        if (!n.getBoolean("auto")) return "СЛОВО КОРОЛЯ";
        String t = n.getString("text");
        if (t.startsWith("ВОЙНА")) return "ВОЙНА!";
        if (t.startsWith("ПОБЕДА")) return "ПОБЕДА!";
        if (t.startsWith("База")) return "СТАВКА ПАЛА";
        if (t.startsWith("Основан")) return "НОВАЯ ДЕРЖАВА";
        if (t.contains("разорвал")) return "РАЗРЫВ";
        if (t.contains("заключили мир")) return "МИР";
        if (t.contains("союз")) return "СОЮЗ";
        return "ХРОНИКА";
    }

    private void drawNews(GuiGraphics g) {
        ListTag news = ClientState.list("news");
        int mid = width / 2;
        title(g, "ВЕСТИ", mid, 33, 2.5f);
        g.fill(10, 55, width - 10, 57, LINE);
        centered(g, "Газета всех держав  •  выпуск № " + news.size() + "  •  цена: 1 изумруд", mid, 59, FADED);
        g.fill(10, 69, width - 10, 70, LINE);
        if (news.isEmpty()) {
            centered(g, "Типография ждёт первых известий...", mid, 84, FADED);
            return;
        }
        int columns = width >= 360 ? 2 : 1;
        int w = (width - 20 - (columns - 1) * 10) / columns;
        int top = 75, bottom = height - (ClientState.data.getBoolean("king") ? 36 : 8);
        int[] used = {top, top};
        g.enableScissor(4, 72, width - 4, bottom);
        for (int i = newsScroll; i < news.size(); i++) {
            CompoundTag n = news.getCompound(i);
            List<FormattedCharSequence> lines = font.split(FormattedText.of(n.getString("text")), w - 16);
            int h = 36 + lines.size() * 10;
            int col = columns == 2 && used[1] < used[0] ? 1 : 0;
            int y = used[col];
            if (y + h > bottom && y > top) break;
            int x = 10 + col * (w + 10) + (i % 3 - 1) * 2;
            clipping(g, x, y, w, h, i);
            centered(g, "§l" + headline(n), x + w / 2, y + 7, INK);
            g.fill(x + 12, y + 17, x + w - 12, y + 18, LINE);
            int ty = y + 21;
            for (FormattedCharSequence line : lines) {
                g.drawString(font, line, x + 8, ty, INK, false);
                ty += 10;
            }
            String sign = "— " + n.getString("clan") + (n.getInt("day") > 0 ? ", день " + n.getInt("day") : "");
            text(g, sign, x + w - 8 - font.width(sign), ty + 3, FADED);
            used[col] = y + h + 8;
        }
        g.disableScissor();
    }

    /** Газетная вырезка: рваные края и кусочек скотча. */
    private void clipping(GuiGraphics g, int x, int y, int w, int h, int seed) {
        g.fill(x + 3, y + 3, x + w + 3, y + h + 3, 0x40000000);
        g.fill(x, y + 2, x + w, y + h - 2, 0xFFF1E8CC);
        Random r = new Random(ClientState.list("news").size() - seed);
        for (int i = 0; i < w; i += 3) {
            int end = Math.min(x + w, x + i + 3);
            g.fill(x + i, y + r.nextInt(3), end, y + 2, 0xFFF1E8CC);
            g.fill(x + i, y + h - 2, end, y + h - r.nextInt(3), 0xFFF1E8CC);
        }
        int tape = seed % 2 == 0 ? x - 3 : x + w - 19;
        g.fill(tape, y - 2, tape + 22, y + 5, 0x90B89A5C);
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
                LevelChunk chunk = level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false);
                if (chunk == null) continue;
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

    /** Старая карта: яркость переводится в оттенки бумаги, вода остаётся чуть синеватой. */
    private static int sepia(int rgb) {
        int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255;
        double light = Math.min(1, (r * 0.3 + g * 0.59 + b * 0.11) / 200);
        int tone = mix(0x4A3520, 0xE8D7A8, light);
        return b > r + 40 && b > g + 30 ? mix(tone, 0x5E7C80, 0.6) : tone;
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
                // неразведанное: пустой пергамент со штриховкой
                int rgb = colors == null ? (Math.floorMod(px + py, 7) == 0 ? 0xC4AD7C : 0xD6C190)
                        : sepia(colors[(z & 15) * 16 + (x & 15)]);

                Integer owner = ClientState.claims.get(chunk);
                CompoundTag clan = owner == null ? null : ClientState.clans.get(owner);
                if (clan != null) {
                    int color = ClientState.rgb(clan.getInt("c1"));
                    boolean border = edge(owner, x, z, -1, 0) || edge(owner, x, z, 1, 0)
                            || edge(owner, x, z, 0, -1) || edge(owner, x, z, 0, 1);
                    rgb = border ? shade(color, 0.8) : mix(rgb, color, 0.4);
                } else if (zoom >= 1 && ((x & 15) == 0 || (z & 15) == 0)) {
                    rgb = shade(rgb, 0.9); // сетка чанков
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

    private void drawFlag(GuiGraphics g, CompoundTag c, int x, int y, int w, int h) {
        drawFlag(g, c.getInt("pattern"), c.getInt("c1"), c.getInt("c2"), x, y, w, h);
    }

    private void drawFlag(GuiGraphics g, int pat, int c1, int c2, int x, int y, int w, int h) {
        ClientState.flag(g, x, y, w, h, pat, c1, c2);
        g.fill(x, y, x + w, y + h, 0x30A07830); // выцветшая ткань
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
        addRenderableWidget(new RetroButton(x, y, w, Component.literal(text), click));
    }

    private EditBox field(int x, int y, int w, int max, String value, String hint) {
        EditBox box = new EditBox(font, x + 4, y + 6, w - 8, 12, Component.literal(hint));
        box.setBordered(false);
        box.setTextColor(0x2A1C0E);
        box.setMaxLength(max);
        box.setValue(value);
        box.setHint(Component.literal(hint).withStyle(ChatFormatting.DARK_GRAY));
        return addRenderableWidget(box);
    }

    /** Кнопка в виде картонной таблички. */
    private static class RetroButton extends Button {
        RetroButton(int x, int y, int w, Component text, Runnable click) {
            super(x, y, w, 20, text, b -> click.run(), DEFAULT_NARRATION);
        }

        @Override
        public void renderWidget(GuiGraphics g, int mx, int my, float partial) {
            var font = net.minecraft.client.Minecraft.getInstance().font;
            boolean hover = isHoveredOrFocused();
            int x = getX(), y = getY(), w = getWidth(), h = getHeight();
            g.fill(x + 2, y + 2, x + w + 1, y + h + 1, 0x60000000);
            g.fill(x, y, x + w, y + h, hover ? 0xFF5A4228 : PAPER_DARK);
            g.renderOutline(x, y, w, h, LINE);
            g.renderOutline(x + 2, y + 2, w - 4, h - 4, 0x805A4228);
            String s = font.plainSubstrByWidth(getMessage().getString(), w - 4);
            g.drawString(font, s, x + (w - font.width(s)) / 2, y + 6, hover ? 0xF1E8CC : INK, false);
        }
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
