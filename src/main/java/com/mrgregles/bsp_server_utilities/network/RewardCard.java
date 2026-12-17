package com.mrgregles.bsp_server_utilities.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * One paid referral's reward for one player, as the payout popup and Perks › REWARDS show it (SU-239; set CC A, set CE
 * 2d): which referral (the new player's id) and side ({@code referrer} or {@code new}), the other player's name, when it
 * was paid and when its stacks are gone (D1011), the stacks still owed (each with its claim id), and what was paid at
 * once: pieces, points and a kit's name (0 or empty: none, or its mod is missing), and the hours that paid it in minutes.
 */
public record RewardCard(UUID referral, String side, String otherName, long paidAt, long expiresAt, List<Stack> stacks, long pieces, long points, String kit,
                         int minutes) {
    public static final int MAX_STACKS = 9;

    /** A stack owed, by its claim id. */
    public record Stack(long id, ItemStack item) {
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeUUID(referral);
        buf.writeUtf(side, 8);
        buf.writeUtf(otherName, 32);
        buf.writeLong(paidAt);
        buf.writeLong(expiresAt);
        int n = Math.min(MAX_STACKS, stacks.size());
        buf.writeVarInt(n);
        for (int i = 0; i < n; i++) {
            buf.writeLong(stacks.get(i).id());
            buf.writeItem(stacks.get(i).item());
        }
        buf.writeVarLong(pieces);
        buf.writeVarLong(points);
        buf.writeUtf(kit, 64);
        buf.writeVarInt(minutes);
    }

    public static RewardCard decode(FriendlyByteBuf buf) {
        UUID referral = buf.readUUID();
        String side = buf.readUtf(8), other = buf.readUtf(32);
        long paidAt = buf.readLong(), expiresAt = buf.readLong();
        int n = Math.min(MAX_STACKS, buf.readVarInt());
        List<Stack> stacks = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            stacks.add(new Stack(buf.readLong(), buf.readItem()));
        }
        return new RewardCard(referral, side, other, paidAt, expiresAt, stacks, buf.readVarLong(), buf.readVarLong(), buf.readUtf(64), buf.readVarInt());
    }

    static void writeAll(FriendlyByteBuf buf, List<RewardCard> cards, int max) {
        int n = Math.min(max, cards.size());
        buf.writeVarInt(n);
        for (int i = 0; i < n; i++) {
            cards.get(i).encode(buf);
        }
    }

    static List<RewardCard> readAll(FriendlyByteBuf buf, int max) {
        int n = Math.min(max, buf.readVarInt());
        List<RewardCard> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            out.add(decode(buf));
        }
        return out;
    }
}
