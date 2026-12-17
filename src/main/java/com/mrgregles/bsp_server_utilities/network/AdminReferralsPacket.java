package com.mrgregles.bsp_server_utilities.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Server to client: the REFERRALS tab (SU-240; look CD A, D1025, D1026): whether this staff member may change it
 * ({@code editor}: Admins and Owners; Moderators read), whether referrals are on (the setup guide's switch), the settings
 * with both rewards ({@code ReferralSettings.encode}), BSP-Core's kits to pick from, the newest referrals (at most
 * {@link #MAX_ROWS}), and the answer to the last change ({@code note}, with a name). {@code open}: open the tab on its
 * own (a Moderator's {@code /su referrals}).
 */
public record AdminReferralsPacket(boolean open, boolean editor, boolean on, String settings, List<Kit> kits, List<Row> rows, String note, String noteName) {
    public static final int MAX_ROWS = 200, MAX_KITS = 100;

    public record Kit(String id, String name) {
    }

    /**
     * One referral: the new player, who shared the code, the code, the state, the minutes played, when the code went in
     * and when it was paid, who cancelled it, how many stacks still wait from it and when the first is gone, and whether
     * the new player is on this server now.
     */
    public record Row(UUID player, String name, UUID referrer, String referrerName, String code, String state, int minutes, long usedAt, long paidAt,
                      String cancelledBy, int waiting, long firstGone, boolean here) {
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeBoolean(open);
        buf.writeBoolean(editor);
        buf.writeBoolean(on);
        buf.writeUtf(settings, 262_144);
        int k = Math.min(MAX_KITS, kits.size());
        buf.writeVarInt(k);
        for (int i = 0; i < k; i++) {
            buf.writeUtf(kits.get(i).id(), 64);
            buf.writeUtf(kits.get(i).name(), 64);
        }
        int n = Math.min(MAX_ROWS, rows.size());
        buf.writeVarInt(n);
        for (int i = 0; i < n; i++) {
            Row r = rows.get(i);
            buf.writeUUID(r.player());
            buf.writeUtf(r.name(), 32);
            buf.writeUUID(r.referrer());
            buf.writeUtf(r.referrerName(), 32);
            buf.writeUtf(r.code(), 8);
            buf.writeUtf(r.state(), 16);
            buf.writeVarInt(r.minutes());
            buf.writeLong(r.usedAt());
            buf.writeLong(r.paidAt());
            buf.writeUtf(r.cancelledBy(), 32);
            buf.writeVarInt(r.waiting());
            buf.writeLong(r.firstGone());
            buf.writeBoolean(r.here());
        }
        buf.writeUtf(note, 32);
        buf.writeUtf(noteName.length() > 64 ? noteName.substring(0, 63) + "\u2026" : noteName, 64); // an item's name has no limit
    }

    public static AdminReferralsPacket decode(FriendlyByteBuf buf) {
        boolean open = buf.readBoolean(), editor = buf.readBoolean(), on = buf.readBoolean();
        String settings = buf.readUtf(262_144);
        int k = Math.min(MAX_KITS, buf.readVarInt());
        List<Kit> kits = new ArrayList<>(k);
        for (int i = 0; i < k; i++) {
            kits.add(new Kit(buf.readUtf(64), buf.readUtf(64)));
        }
        int n = Math.min(MAX_ROWS, buf.readVarInt());
        List<Row> rows = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            rows.add(new Row(buf.readUUID(), buf.readUtf(32), buf.readUUID(), buf.readUtf(32), buf.readUtf(8), buf.readUtf(16), buf.readVarInt(), buf.readLong(),
                    buf.readLong(), buf.readUtf(32), buf.readVarInt(), buf.readLong(), buf.readBoolean()));
        }
        return new AdminReferralsPacket(open, editor, on, settings, kits, rows, buf.readUtf(32), buf.readUtf(64));
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> com.mrgregles.bsp_server_utilities.client.ClientAdmin.referrals(this));
        ctx.get().setPacketHandled(true);
    }
}
