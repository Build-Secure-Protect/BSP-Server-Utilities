package com.mrgregles.bsp_server_utilities.network;

import com.mrgregles.bsp_server_utilities.referral.Perks;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.ArrayList;
import java.util.List;

/**
 * Server to client: the Server Perks screen (SU-237; owner decisions D1003, D1014 to D1019, look CB A as refined in set
 * CE), opened on {@code page}, with what its REFERRALS page shows: whether referrals are on and the play that pays both
 * players ({@code minutes}), the player's own code, where they stand as a new player ({@code own}), the counts and the
 * friends who used their code (at most {@link #MAX_FRIENDS}, newest first), and the answer to a code they entered
 * ({@code note}, with the name it names), and for REWARDS the stacks still owed, a card per paid referral, newest first
 * (SU-239).
 */
public record PerksViewPacket(Perks.Page page, boolean on, int minutes, String code, Own own, int used, int playing, int paid, List<Friend> friends,
                              Perks.Late note, String noteName, List<RewardCard> rewards) {
    public static final int MAX_REWARDS = 20;
    public static final int MAX_FRIENDS = 50;

    /**
     * The player as a new player: {@code state} the row's state ({@code ""} when they have none: not new), who invited
     * them and with which code, the minutes played toward the hours, and whether a code can still go in (D1004).
     */
    public record Own(String state, String referrerName, String code, int played, boolean canEnter) {
        public static final Own NONE = new Own("", "", "", 0, false);
    }

    /** A friend who used the player's code: their name, the referral's state, minutes played, when it was paid (0: not yet). */
    public record Friend(String name, String state, int minutes, long paidAt) {
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeEnum(page);
        buf.writeBoolean(on);
        buf.writeVarInt(minutes);
        buf.writeUtf(code, 16);
        buf.writeUtf(own.state(), 16);
        buf.writeUtf(own.referrerName(), 32);
        buf.writeUtf(own.code(), 16);
        buf.writeVarInt(own.played());
        buf.writeBoolean(own.canEnter());
        buf.writeVarInt(used);
        buf.writeVarInt(playing);
        buf.writeVarInt(paid);
        int n = Math.min(MAX_FRIENDS, friends.size());
        buf.writeVarInt(n);
        for (int i = 0; i < n; i++) {
            Friend f = friends.get(i);
            buf.writeUtf(f.name(), 32);
            buf.writeUtf(f.state(), 16);
            buf.writeVarInt(f.minutes());
            buf.writeLong(f.paidAt());
        }
        buf.writeEnum(note);
        buf.writeUtf(noteName, 32);
        RewardCard.writeAll(buf, rewards, MAX_REWARDS);
    }

    public static PerksViewPacket decode(FriendlyByteBuf buf) {
        Perks.Page page = buf.readEnum(Perks.Page.class);
        boolean on = buf.readBoolean();
        int minutes = buf.readVarInt();
        String code = buf.readUtf(16);
        Own own = new Own(buf.readUtf(16), buf.readUtf(32), buf.readUtf(16), buf.readVarInt(), buf.readBoolean());
        int used = buf.readVarInt(), playing = buf.readVarInt(), paid = buf.readVarInt();
        int n = Math.min(MAX_FRIENDS, buf.readVarInt());
        List<Friend> friends = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            friends.add(new Friend(buf.readUtf(32), buf.readUtf(16), buf.readVarInt(), buf.readLong()));
        }
        return new PerksViewPacket(page, on, minutes, code, own, used, playing, paid, friends, buf.readEnum(Perks.Late.class), buf.readUtf(32),
                RewardCard.readAll(buf, MAX_REWARDS));
    }

    public void handle(java.util.function.Supplier<NetworkEvent.Context> ctx) {
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> com.mrgregles.bsp_server_utilities.client.ClientPerks.view(this));
        ctx.get().setPacketHandled(true);
    }
}
