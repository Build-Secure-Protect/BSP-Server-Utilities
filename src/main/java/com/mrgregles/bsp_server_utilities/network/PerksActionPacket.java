package com.mrgregles.bsp_server_utilities.network;

import com.mrgregles.bsp_server_utilities.referral.Perks;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * Client to server: Server Perks (SU-237). OPEN asks for the screen on {@code page} (the PERKS key, the Controls key, a
 * page in the side list); USE enters a referral code late, from the REFERRALS page (D1004), as {@code /referral use} does.
 */
public record PerksActionPacket(Action action, Perks.Page page, String code) {
    public enum Action { OPEN, USE }

    public void encode(FriendlyByteBuf buf) {
        buf.writeEnum(action);
        buf.writeEnum(page);
        buf.writeUtf(code, 16);
    }

    public static PerksActionPacket decode(FriendlyByteBuf buf) {
        return new PerksActionPacket(buf.readEnum(Action.class), buf.readEnum(Perks.Page.class), buf.readUtf(16));
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ServerPlayer player = ctx.get().getSender();
        if (player != null) {
            switch (action) {
                case OPEN -> Perks.openAsked(player, page);
                case USE -> Perks.useFromScreen(player, code);
            }
        }
        ctx.get().setPacketHandled(true);
    }
}
