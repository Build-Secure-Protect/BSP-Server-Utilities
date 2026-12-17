package com.mrgregles.bsp_server_utilities.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * Server to client: how many reward stacks wait for the player and when the first is gone (0: none), for the gold PERKS
 * key and its hover line (SU-239; D1015, set CC A 3c). Sent after the rules at login and on every change.
 */
public record RewardStatePacket(int stacks, long firstGoneAt) {
    public void encode(FriendlyByteBuf buf) {
        buf.writeVarInt(stacks);
        buf.writeLong(firstGoneAt);
    }

    public static RewardStatePacket decode(FriendlyByteBuf buf) {
        return new RewardStatePacket(buf.readVarInt(), buf.readLong());
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> com.mrgregles.bsp_server_utilities.client.ClientRewards.state(this));
        ctx.get().setPacketHandled(true);
    }
}
