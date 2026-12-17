package com.mrgregles.bsp_server_utilities.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * Server to client: the referral question after the rules (SU-236; owner decisions D1023, D1026), "Did a player invite
 * you?". {@code ASK} opens the card; {@code WRONG} says no player has the code typed, with the tries left; {@code TAKEN}
 * says whose code went in ({@code takenBy}, the code {@code code}) and offers START PLAYING; {@code FAILED} says the code could not be checked
 * (no try is used); {@code CLOSE} takes the card away. {@code minutes} is the play that pays both players.
 */
public record ReferralAskPacket(Step step, int tries, int minutes, String takenBy, String code) {
    public enum Step { ASK, WRONG, TAKEN, FAILED, CLOSE }

    public void encode(FriendlyByteBuf buf) {
        buf.writeEnum(step);
        buf.writeVarInt(tries);
        buf.writeVarInt(minutes);
        buf.writeUtf(takenBy, 32);
        buf.writeUtf(code, 16);
    }

    public static ReferralAskPacket decode(FriendlyByteBuf buf) {
        return new ReferralAskPacket(buf.readEnum(Step.class), buf.readVarInt(), buf.readVarInt(), buf.readUtf(32), buf.readUtf(16));
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> com.mrgregles.bsp_server_utilities.client.ClientReferral.ask(this));
        ctx.get().setPacketHandled(true);
    }
}
