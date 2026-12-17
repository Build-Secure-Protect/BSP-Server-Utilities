package com.mrgregles.bsp_server_utilities.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.List;
import java.util.function.Supplier;

/**
 * Server to client: the payout popup (SU-239; set CC A, D1015, D1024). {@code update} false: these payouts are new, each
 * shown in turn once the screen is free; true: the stacks left on cards already shown, after a TAKE.
 */
public record RewardPopupPacket(boolean update, List<RewardCard> cards) {
    public static final int MAX_CARDS = 20;

    public void encode(FriendlyByteBuf buf) {
        buf.writeBoolean(update);
        RewardCard.writeAll(buf, cards, MAX_CARDS);
    }

    public static RewardPopupPacket decode(FriendlyByteBuf buf) {
        return new RewardPopupPacket(buf.readBoolean(), RewardCard.readAll(buf, MAX_CARDS));
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> com.mrgregles.bsp_server_utilities.client.ClientRewards.popup(this));
        ctx.get().setPacketHandled(true);
    }
}
