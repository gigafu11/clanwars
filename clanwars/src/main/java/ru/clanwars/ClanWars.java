package ru.clanwars;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.function.Supplier;

@Mod(ClanWars.ID)
public class ClanWars {
    public static final String ID = "clanwars";
    private static final String VERSION = "1";
    public static final SimpleChannel NET = NetworkRegistry.newSimpleChannel(
            new ResourceLocation(ID, "main"), () -> VERSION, VERSION::equals, VERSION::equals);

    /** Сервер -> клиент: полный снимок состояния. */
    public record Sync(CompoundTag tag) {}

    /** Клиент -> сервер: действие игрока. */
    public record Action(CompoundTag tag) {}

    public ClanWars() {
        NET.registerMessage(0, Sync.class,
                (Sync m, FriendlyByteBuf b) -> b.writeNbt(m.tag()),
                b -> new Sync(b.readNbt()),
                ClanWars::onSync);
        NET.registerMessage(1, Action.class,
                (Action m, FriendlyByteBuf b) -> b.writeNbt(m.tag()),
                b -> new Action(b.readNbt()),
                ClanWars::onAction);
        MinecraftForge.EVENT_BUS.register(new ServerLogic());
    }

    private static void onSync(Sync m, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() ->
                DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ru.clanwars.client.ClientState.receive(m.tag())));
        ctx.get().setPacketHandled(true);
    }

    private static void onAction(Action m, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            ServerPlayer player = ctx.get().getSender();
            if (player != null && m.tag() != null) ServerLogic.action(player, m.tag());
        });
        ctx.get().setPacketHandled(true);
    }

    public static void send(ServerPlayer player, CompoundTag tag) {
        NET.send(PacketDistributor.PLAYER.with(() -> player), new Sync(tag));
    }
}
