package ru.clanwars.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.DyeColor;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;
import ru.clanwars.ClanWars;

import java.util.HashMap;
import java.util.Map;

public class ClientState {
    static final KeyMapping OPEN = new KeyMapping("key.clanwars.map", InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_M, "key.categories.clanwars");

    static CompoundTag data = new CompoundTag();
    static final Map<Long, Integer> claims = new HashMap<>();
    static final Map<Integer, CompoundTag> clans = new HashMap<>();

    public static void receive(CompoundTag t) {
        data = t;
        claims.clear();
        long[] keys = t.getLongArray("keys");
        int[] owners = t.getIntArray("owners");
        for (int i = 0; i < Math.min(keys.length, owners.length); i++) claims.put(keys[i], owners[i]);
        clans.clear();
        for (Tag raw : t.getList("clans", Tag.TAG_COMPOUND)) {
            CompoundTag c = (CompoundTag) raw;
            clans.put(c.getInt("id"), c);
        }
        if (Minecraft.getInstance().screen instanceof MapScreen screen) screen.onSync();
    }

    static ListTag list(String name) {
        return data.getList(name, Tag.TAG_COMPOUND);
    }

    static int myClan() {
        return data.contains("me") ? data.getInt("me") : -1;
    }

    static int rgb(int dye) {
        return DyeColor.byId(dye).getTextColor() & 0xFFFFFF;
    }

    static void flag(GuiGraphics g, int x, int y, int w, int h, int pattern, int c1, int c2) {
        int a = 0xFF000000 | rgb(c1), b = 0xFF000000 | rgb(c2);
        g.fill(x - 1, y - 1, x + w + 1, y + h + 1, 0xFF000000);
        g.fill(x, y, x + w, y + h, a);
        switch (pattern) {
            case 1 -> g.fill(x, y + h / 2, x + w, y + h, b);                       // две полосы
            case 2 -> g.fill(x + w / 3, y, x + w * 2 / 3, y + h, b);               // триколор-столб
            case 3 -> {                                                            // крест
                g.fill(x + w * 2 / 5, y, x + w * 3 / 5, y + h, b);
                g.fill(x, y + h * 2 / 5, x + w, y + h * 3 / 5, b);
            }
            case 4 -> {                                                            // диагональ
                for (int i = 0; i < w; i++) g.fill(x + i, y + i * h / w, x + i + 1, y + h, b);
            }
            case 5 -> {                                                            // шахматы
                for (int i = 0; i < 4; i++)
                    for (int j = 0; j < 4; j++)
                        if ((i + j) % 2 == 1)
                            g.fill(x + i * w / 4, y + j * h / 4, x + (i + 1) * w / 4, y + (j + 1) * h / 4, b);
            }
            case 6 -> g.fill(x + w / 4, y + h / 4, x + w * 3 / 4, y + h * 3 / 4, b); // квадрат
            case 7 -> {                                                             // клин
                for (int j = 0; j < h; j++)
                    g.fill(x, y + j, x + Math.max(1, (h / 2 - Math.abs(j - h / 2)) * w / h), y + j + 1, b);
            }
            default -> { }                                                          // сплошной
        }
    }

    @Mod.EventBusSubscriber(modid = ClanWars.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static class ModEvents {
        @SubscribeEvent
        public static void keys(RegisterKeyMappingsEvent e) {
            e.register(OPEN);
        }
    }

    @Mod.EventBusSubscriber(modid = ClanWars.ID, value = Dist.CLIENT)
    public static class ForgeEvents {
        @SubscribeEvent
        public static void tick(TickEvent.ClientTickEvent e) {
            Minecraft mc = Minecraft.getInstance();
            if (e.phase != TickEvent.Phase.END || mc.player == null) return;
            while (OPEN.consumeClick()) if (mc.screen == null) mc.setScreen(new MapScreen());
        }

        @SubscribeEvent
        public static void logout(ClientPlayerNetworkEvent.LoggingOut e) {
            data = new CompoundTag();
            claims.clear();
            clans.clear();
            MapScreen.terrain.clear();
        }
    }
}
