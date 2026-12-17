package com.mrgregles.bsp_server_utilities.referral;

import com.mrgregles.bsp_server_utilities.BSPServerUtilities;
import com.mrgregles.bsp_server_utilities.access.Perms;
import com.mrgregles.bsp_server_utilities.access.Staff;
import com.mrgregles.bsp_server_utilities.compat.BspCore;
import com.mrgregles.bsp_server_utilities.log.ActionLog;
import com.mrgregles.bsp_server_utilities.log.LogEntry;
import com.mrgregles.bsp_server_utilities.network.AdminReferralsEditPacket;
import com.mrgregles.bsp_server_utilities.network.AdminReferralsPacket;
import com.mrgregles.bsp_server_utilities.network.ServerUtilsNetwork;
import com.mrgregles.bsp_server_utilities.setup.Feature;
import com.mrgregles.bsp_server_utilities.setup.SetupService;
import com.mrgregles.bsp_server_utilities.setup.Switches;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

/**
 * The REFERRALS tab's requests, on the server (SU-240; owner decisions D1006, D1007, D1008, D1010, D1025, D1026): Admins
 * and Owners (who may edit this mod) change the settings, switch referrals on or off, CANCEL a referral still playing
 * and give a player a NEW CODE, each written to the Action Log (kind {@value LogEntry#REFERRAL}); other staff
 * (Moderators) see the tab read-only; anyone else is answered nothing. A reward's stacks must come from the admin's own
 * inventory, data and all (a stack already in the saved reward may stay).
 */
public final class ReferralAdmin {
    public static final int MAX_ROWS = AdminReferralsPacket.MAX_ROWS;
    private static Predicate<ServerPlayer> editor = Perms::canEdit;
    private static Predicate<ServerPlayer> staff = Staff::isStaff;
    private static BiConsumer<ServerPlayer, AdminReferralsPacket> answer = ServerUtilsNetwork::sendTo;

    private ReferralAdmin() {
    }

    /** {@code /su referrals}: the tab on its own (how a Moderator opens it); false for a player who is not staff. */
    public static boolean openAlone(ServerPlayer player) {
        boolean ed = editor.test(player);
        if (!ed && !staff.test(player)) {
            return false;
        }
        send(player, ed, true, "", "");
        return true;
    }

    /** A request from the tab; false when the player is not staff (nothing is done or answered). */
    public static boolean apply(ServerPlayer player, AdminReferralsEditPacket p) {
        boolean ed = editor.test(player);
        if (!ed && !staff.test(player)) {
            return false;
        }
        if (p.action() == AdminReferralsEditPacket.Action.REFRESH) {
            send(player, ed, false, "", "");
            return true;
        }
        if (!ed) {
            send(player, false, false, "refused", ""); // Moderators read only (D1010)
            return true;
        }
        MinecraftServer server = player.server;
        String by = player.getGameProfile().getName();
        switch (p.action()) {
            case SAVE -> save(player, p.settings());
            case SWITCH -> {
                boolean was = !Switches.off(Feature.REFERRALS);
                if (p.on() != was) {
                    if (p.on()) {
                        SetupService.turnOn(server, Feature.REFERRALS);
                    } else {
                        SetupService.turnOff(server, Feature.REFERRALS);
                    }
                    log(player, p.on() ? "turned referrals on" : "turned referrals off");
                }
                send(player, true, false, p.on() ? "on" : "off", "");
            }
            case CANCEL -> ReferralPayout.cancel(server, p.target(), by).whenComplete((c, e) -> {
                if (e != null || c == null) {
                    send(player, true, false, e != null ? "failed" : "not_playing", "");
                    return;
                }
                log(player, "cancelled the referral of " + c.name() + " (code of " + c.referrerName() + ")");
                send(player, true, false, "cancelled", c.name());
            });
            case NEW_CODE -> ReferralService.run(server, st -> {
                ReferralStore.Code old = st.referralCode(p.target());
                ReferralStore.Code next = ReferralService.newCode(st, p.target(), ReferralService.now());
                return old == null || next == null ? null : new String[]{old.name(), old.code(), next.code()};
            }).whenComplete((r, e) -> {
                if (e != null || r == null) {
                    send(player, true, false, e != null ? "failed" : "no_code", "");
                    return;
                }
                log(player, "gave " + r[0] + " a new referral code (" + r[1] + " stops working)");
                send(player, true, false, "new_code", r[0]);
            });
            default -> send(player, true, false, "", "");
        }
        return true;
    }

    /** SAVE: the hours, the weekly cap and both rewards, checked again here. */
    private static void save(ServerPlayer player, String typed) {
        ReferralSettings asked = ReferralSettings.decodeRaw(typed); // checked as sent, not kept to the limits
        if (asked == null) {
            send(player, true, false, typed.isEmpty() ? "too_big" : "bad", "");
            return;
        }
        if (asked.minutes() < ReferralSettings.MIN_MINUTES || asked.minutes() > ReferralSettings.MAX_MINUTES || asked.weekCap() < 0
                || asked.weekCap() > ReferralSettings.MAX_WEEK_CAP) {
            send(player, true, false, "bad", "");
            return;
        }
        Set<String> kits = new HashSet<>();
        BspCore.kitChoices(player.server).forEach(k -> kits.add(k[0]));
        for (ReferralReward r : List.of(asked.forReferrer(), asked.forNew())) {
            if (!r.kit().isEmpty() && !kits.contains(r.kit())) {
                send(player, true, false, "bad_kit", r.kit());
                return;
            }
        }
        long at = ReferralService.now();
        ReferralService.run(player.server, st -> ReferralService.settings(st, at)).whenComplete((old, e) -> {
            if (e != null) {
                send(player, true, false, "failed", "");
                return;
            }
            if (asked.revision() != old.revision()) {
                send(player, true, false, "stale", ""); // another admin saved since these were read: their change is kept
                return;
            }
            String bad = foreignStack(player, old, asked);
            if (bad != null) {
                send(player, true, false, "bad_item", bad);
                return;
            }
            List<String> kept = new ArrayList<>(old.forReferrer().items());
            kept.addAll(old.forNew().items());
            ReferralSettings next = new ReferralSettings(old.on(), old.sinceMs(), asked.minutes(), asked.weekCap(), ownCopies(asked.forReferrer(), kept),
                    ownCopies(asked.forNew(), kept), Math.max(at, old.revision() + 1)).sanitised();
            if (next.encode().equals(old.withRevision(next.revision()).encode())) {
                send(player, true, false, "unchanged", "");
                return;
            }
            ReferralService.run(player.server, st -> {
                st.saveReferralSettings(next);
                return next;
            }).whenComplete((saved, e2) -> {
                if (e2 != null) {
                    send(player, true, false, "failed", "");
                    return;
                }
                SetupService.touched(player.server, Feature.REFERRALS);
                log(player, "saved the referral settings: " + describe(player.server, next));
                send(player, true, false, "saved", "");
            });
        });
    }

    /**
     * The name of a stack in the new rewards that is neither in the saved rewards nor in the admin's inventory (with the
     * same data and at least that many), or null when every stack is theirs to give.
     */
    @Nullable
    static String foreignStack(ServerPlayer player, ReferralSettings old, ReferralSettings asked) {
        List<String> kept = new ArrayList<>(old.forReferrer().items());
        kept.addAll(old.forNew().items());
        Map<Integer, Integer> used = new HashMap<>();
        List<String> wanted = new ArrayList<>(asked.forReferrer().items());
        wanted.addAll(asked.forNew().items());
        for (String item : wanted) {
            if (kept.remove(item)) {
                continue;
            }
            ItemStack s = ReferralRewards.stack(item);
            if (s.isEmpty()) {
                return "?";
            }
            boolean found = false;
            for (int i = 0; i < player.getInventory().getContainerSize() && !found; i++) {
                ItemStack have = player.getInventory().getItem(i);
                int left = have.getCount() - used.getOrDefault(i, 0);
                if (!have.isEmpty() && ItemStack.isSameItemSameTags(have, s) && left >= s.getCount()) {
                    used.merge(i, s.getCount(), Integer::sum);
                    found = true;
                }
            }
            if (!found) {
                return s.getHoverName().getString();
            }
        }
        return null;
    }

    /**
     * The reward with each stack new to it (not among {@code kept}, which it uses up) written out again from the stack
     * this server read, so only what the stack really holds is kept, never the extra bytes a client sent.
     */
    public static ReferralReward ownCopies(ReferralReward r, List<String> kept) {
        List<String> items = new ArrayList<>();
        for (String item : r.items()) {
            items.add(kept.remove(item) ? item : ReferralRewards.encode(ReferralRewards.stack(item)));
        }
        return new ReferralReward(items, r.pieces(), r.points(), r.kit());
    }

    /** The settings as the Action Log line says them. */
    static String describe(MinecraftServer server, ReferralSettings s) {
        return ReferralSettings.hoursText(s.minutes()) + ", " + (s.weekCap() == 0 ? "no weekly cap" : "at most " + s.weekCap() + " a week")
                + "; for the player who shared the code: " + reward(s.forReferrer()) + "; for the new player: " + reward(s.forNew());
    }

    private static String reward(ReferralReward r) {
        if (r.isEmpty()) {
            return "nothing";
        }
        List<String> parts = new ArrayList<>();
        for (String item : r.items()) {
            ItemStack s = ReferralRewards.stack(item);
            if (!s.isEmpty()) {
                parts.add(s.getCount() + " " + s.getHoverName().getString());
            }
        }
        if (r.pieces() > 0) {
            parts.add(String.format(Locale.ROOT, "%,d pieces", r.pieces()));
        }
        if (r.points() > 0) {
            parts.add(String.format(Locale.ROOT, "%,d points", r.points()));
        }
        if (!r.kit().isEmpty()) {
            parts.add("kit " + r.kit());
        }
        return String.join(", ", parts);
    }

    private static void log(ServerPlayer player, String text) {
        ActionLog.record(player.server, ActionLog.entryFor(player, ActionLog.tracked(player).orElse(new Staff.Role("", "Admin", Staff.OPERATOR_COLOUR)), LogEntry.REFERRAL, text));
    }

    // ------------------------------------------------------------------ the view

    /** Sends the tab's data, with the answer to a change ({@code note}, and a name it names). */
    static void send(ServerPlayer player, boolean ed, boolean open, String note, String noteName) {
        MinecraftServer server = player.server;
        long at = ReferralService.now();
        ReferralService.run(server, st -> {
            ReferralSettings s = ReferralService.settings(st, at);
            List<ReferralStore.Referral> rows = st.recentReferrals(MAX_ROWS);
            List<UUID> ids = rows.stream().map(ReferralStore.Referral::player).toList();
            return new Object[]{s, rows, st.referralClaimsFor(ids, at)};
        }).whenComplete((res, e) -> {
            if (e != null) {
                BSPServerUtilities.LOGGER.warn("BSP-Server Utilities: the REFERRALS tab could not be read: {}", e.toString());
                return;
            }
            ReferralSettings s = (ReferralSettings) res[0];
            @SuppressWarnings("unchecked") List<ReferralStore.Referral> rows = (List<ReferralStore.Referral>) res[1];
            @SuppressWarnings("unchecked") List<ReferralStore.Claim> claims = (List<ReferralStore.Claim>) res[2];
            Map<UUID, int[]> waiting = new HashMap<>();
            Map<UUID, Long> gone = new HashMap<>();
            for (ReferralStore.Claim c : claims) {
                waiting.computeIfAbsent(c.referral(), k -> new int[1])[0]++;
                gone.merge(c.referral(), c.expiresAt(), Math::min);
            }
            List<AdminReferralsPacket.Row> out = new ArrayList<>();
            for (ReferralStore.Referral r : rows) {
                int[] w = waiting.get(r.player());
                out.add(new AdminReferralsPacket.Row(r.player(), r.name(), r.referrer(), r.referrerName(), r.code(), r.state().id(), r.minutes(), r.usedAt(), r.paidAt(),
                        r.cancelledBy(), w == null ? 0 : w[0], gone.getOrDefault(r.player(), 0L), server.getPlayerList().getPlayer(r.player()) != null));
            }
            List<AdminReferralsPacket.Kit> kits = BspCore.kitChoices(server).stream().map(k -> new AdminReferralsPacket.Kit(k[0], k[1])).toList();
            answer.accept(player, new AdminReferralsPacket(open, ed, !Switches.off(Feature.REFERRALS), s.encode(), kits, out, note, noteName));
        });
    }

    // ------------------------------------------------------------------ tests

    /** Tests: who counts as an editor and as staff, and where the answers go (null: as in a real game). */
    public static void useForTests(@Nullable Predicate<ServerPlayer> ed, @Nullable Predicate<ServerPlayer> st, @Nullable BiConsumer<ServerPlayer, AdminReferralsPacket> a) {
        editor = ed != null ? ed : Perms::canEdit;
        staff = st != null ? st : Staff::isStaff;
        answer = a != null ? a : ServerUtilsNetwork::sendTo;
    }
}
