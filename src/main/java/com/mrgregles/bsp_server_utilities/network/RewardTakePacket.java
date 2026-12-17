package com.mrgregles.bsp_server_utilities.network;

import com.mrgregles.bsp_server_utilities.referral.ReferralRewards;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Client to server: take reward stacks by claim id (SU-239): one stack clicked, a card's TAKE or TAKE ALL, or "Take
 * everything that fits". The server takes only what fits, each once, and answers on the screen it came from.
 */
public record RewardTakePacket(boolean fromPerks, List<Long> ids) {
    public static final int MAX_IDS = 200;

    public void encode(FriendlyByteBuf buf) {
        buf.writeBoolean(fromPerks);
        int n = Math.min(MAX_IDS, ids.size());
        buf.writeVarInt(n);
        for (int i = 0; i < n; i++) {
            buf.writeLong(ids.get(i));
        }
    }

    public static RewardTakePacket decode(FriendlyByteBuf buf) {
        boolean perks = buf.readBoolean();
        int n = Math.min(MAX_IDS, buf.readVarInt());
        List<Long> ids = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            ids.add(buf.readLong());
        }
        return new RewardTakePacket(perks, ids);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ServerPlayer player = ctx.get().getSender();
        if (player != null) {
            ReferralRewards.take(player, ids, fromPerks);
        }
        ctx.get().setPacketHandled(true);
    }
}
