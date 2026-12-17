package com.mrgregles.bsp_server_utilities.network;

import com.mrgregles.bsp_server_utilities.referral.ReferralService;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * Client to server: the answer to the referral question (SU-236): ENTER with the code typed, NO CODE, or START PLAYING
 * once a code went in. The server checks it against what the card shows.
 */
public record ReferralAnswerPacket(Action action, String code) {
    public enum Action { ENTER, NO_CODE, PLAY }

    public void encode(FriendlyByteBuf buf) {
        buf.writeEnum(action);
        buf.writeUtf(code, 16);
    }

    public static ReferralAnswerPacket decode(FriendlyByteBuf buf) {
        return new ReferralAnswerPacket(buf.readEnum(Action.class), buf.readUtf(16));
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ServerPlayer player = ctx.get().getSender();
        if (player != null) {
            ReferralService.answer(player, this);
        }
        ctx.get().setPacketHandled(true);
    }
}
