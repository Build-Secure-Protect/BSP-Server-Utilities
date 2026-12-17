package com.mrgregles.bsp_server_utilities.network;

import com.mrgregles.bsp_server_utilities.referral.ReferralAdmin;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * Client to server from the REFERRALS tab (SU-240): REFRESH; SAVE the hours, weekly cap and both rewards as typed
 * ({@code settings}, {@code ReferralSettings.encode}); SWITCH referrals on or off; CANCEL the referral of {@code target}
 * (the new player) or give {@code target} a NEW CODE, each after SURE?. The server checks every one again.
 */
public record AdminReferralsEditPacket(Action action, String settings, boolean on, UUID target) {
    public enum Action { REFRESH, SAVE, SWITCH, CANCEL, NEW_CODE }

    public static final UUID NOBODY = new UUID(0, 0);
    /** A client's packet to the server holds about 32 KB: the settings with both rewards' stacks must fit in this. */
    public static final int MAX_SETTINGS = 30_000;

    public static AdminReferralsEditPacket ask() {
        return new AdminReferralsEditPacket(Action.REFRESH, "", false, NOBODY);
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeEnum(action);
        buf.writeUtf(settings.length() > MAX_SETTINGS ? "" : settings, MAX_SETTINGS);
        buf.writeBoolean(on);
        buf.writeUUID(target);
    }

    public static AdminReferralsEditPacket decode(FriendlyByteBuf buf) {
        return new AdminReferralsEditPacket(buf.readEnum(Action.class), buf.readUtf(MAX_SETTINGS), buf.readBoolean(), buf.readUUID());
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ServerPlayer player = ctx.get().getSender();
        if (player != null) {
            ReferralAdmin.apply(player, this);
        }
        ctx.get().setPacketHandled(true);
    }
}
