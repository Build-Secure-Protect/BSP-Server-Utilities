package com.mrgregles.bsp_server_utilities.referral;

import com.mrgregles.bsp_server_utilities.BSPServerUtilities;
import com.mrgregles.bsp_server_utilities.afk.AfkService;
import com.mrgregles.bsp_server_utilities.rules.RulesService;
import com.mrgregles.bsp_server_utilities.storage.Storage;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;

/**
 * Referrals' minutes and payout (SU-238; owner decisions D1005 to D1007, D1009, D1026 R4, R5).
 *
 * <p><b>The minutes.</b> Once a minute each server adds a minute to the row of every player on it who is not AFK (this
 * mod's AFK check) and not held by the rules popup or the referral question: a row playing toward the hours, or one with
 * no code yet while a code can still be entered late (D1004). A player is on one server at a time, so the adds never
 * clash. Rows stop at the hours.
 *
 * <p><b>The payout.</b> A row playing with the hours reached is paid in one guarded change ({@code playing} to
 * {@code paid}), keeping both rewards as they are set at that moment (D1009), so two servers never pay it twice. A
 * referrer who already has the weekly cap of referrals paid in the last 7 days (D1007) holds it back: it stays playing,
 * full, and is paid at a later minute once the cap allows. The stacks owed are made with the payout, all or nothing. The
 * rest (pieces, points, the kit) is handed over by the server that paid it ({@link ReferralRewards}), which first takes
 * the handover on in the store, so it happens once; a payout whose server stopped or failed before that is handed over
 * by whichever server counts a minute {@value #HANDOVER_LATE_MINUTES} minutes later. Then every server is told (notice
 * {@value #KIND_PAID}) so the players get their popups wherever they are.
 *
 * <p><b>CANCEL.</b> Staff cancel a referral only while it is playing (R4); both players are told on whichever server they
 * are (R5).
 */
public final class ReferralPayout {
    public static final String KIND_PAID = "referral_paid", KIND_CANCEL = "referral_cancel";
    public static final int MINUTE_TICKS = 1200;
    /** A payout not handed over this long after it was made is handed over by another server (its own stopped or failed). */
    public static final int HANDOVER_LATE_MINUTES = 5;
    private static final int HANDOVER_BATCH = 20;
    private static final String SEP = "\u001f";
    private static int ticks;
    /** What happens on this server when a referral pays (SU-239 hands the rewards over); tests swap it. */
    private static BiConsumer<MinecraftServer, Paid> onPaid = ReferralPayout::paidHere;

    /** A referral just paid: the new player, the referrer, the code, the hours in minutes, when, and the rewards it kept. */
    public record Paid(UUID player, String name, UUID referrer, String referrerName, String code, int minutes, long atMs, String rewards) {
        String encode() {
            return String.join(SEP, player.toString(), name, referrer.toString(), referrerName, code, Integer.toString(minutes), Long.toString(atMs), rewards);
        }

        @Nullable
        static Paid decode(String s) {
            String[] f = s.split(SEP, 8);
            if (f.length != 8) {
                return null;
            }
            try {
                return new Paid(UUID.fromString(f[0]), f[1], UUID.fromString(f[2]), f[3], f[4], Integer.parseInt(f[5]), Long.parseLong(f[6]), f[7]);
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
    }

    private ReferralPayout() {
    }

    // ------------------------------------------------------------------ the minutes

    /** Every server tick: once a minute, a minute for everyone here who is playing. */
    public static void tick(MinecraftServer server) {
        if (++ticks % MINUTE_TICKS == 0) {
            countMinute(server, server.getPlayerList().getPlayers());
        }
    }

    /** Whether a player's minute counts (D1005): not AFK, not at the rules or the referral question. */
    public static boolean counts(ServerPlayer p) {
        return !AfkService.isAfk(p.getUUID()) && !RulesService.busy(p.getUUID()) && !p.hasDisconnected();
    }

    /** One minute for these players: added, then any referral now due is paid. The referrals paid, on the server thread. */
    public static CompletableFuture<List<Paid>> countMinute(MinecraftServer server, Collection<ServerPlayer> online) {
        List<UUID> ids = new ArrayList<>();
        for (ServerPlayer p : online) {
            if (counts(p)) {
                ids.add(p.getUUID());
            }
        }
        if (ids.isEmpty()) {
            return CompletableFuture.completedFuture(List.of());
        }
        long at = ReferralService.now();
        CompletableFuture<List<Paid>> out = new CompletableFuture<>();
        ReferralService.run(server, st -> {
            List<Paid> late = lateHandovers(st, at); // even with referrals off: these were paid already
            ReferralSettings s = ReferralService.settings(st, at);
            if (!ReferralService.on(s)) {
                return new List[]{List.<Paid>of(), late}; // referrals off: nothing counts or pays
            }
            return new List[]{payDue(st, st.addReferralMinute(ids, s.minutes()), s, at), late};
        }).whenComplete((both, e) -> {
            if (e != null) {
                BSPServerUtilities.LOGGER.warn("BSP-Server Utilities: a referral minute could not be counted: {}", e.toString());
                out.complete(List.of());
                return;
            }
            @SuppressWarnings("unchecked") List<Paid> paid = (List<Paid>) both[0];
            @SuppressWarnings("unchecked") List<Paid> late = (List<Paid>) both[1];
            for (Paid p : late) {
                BSPServerUtilities.LOGGER.info("Referral paid earlier on a server that stopped before handing it over: {} with {}'s code; handed over here", p.name(), p.referrerName());
                handOver(server, p);
            }
            for (Paid p : paid) {
                announce(server, p);
            }
            out.complete(paid);
        });
        return out;
    }

    /** On the store: payouts never handed over by their server, taken on here (each once across the network). */
    static List<Paid> lateHandovers(ReferralStore st, long at) throws Exception {
        List<Paid> out = new ArrayList<>();
        for (ReferralStore.Referral r : st.unhandedReferrals(at - HANDOVER_LATE_MINUTES * 60_000L, HANDOVER_BATCH)) {
            if (r.referrer() != null && st.claimReferralHandover(r.player())) {
                out.add(new Paid(r.player(), r.name(), r.referrer(), r.referrerName(), r.code(), r.minutes(), r.paidAt(), r.rewards()));
            }
        }
        return out;
    }

    /**
     * On the store: pays each due referral the cap allows, with the rewards as set now (D1009) and its stacks owed in the
     * same change (SU-239). A referral that fails is left for a later minute; the ones paid before it are still announced.
     */
    public static List<Paid> payDue(ReferralStore st, List<UUID> due, ReferralSettings s, long at) {
        List<Paid> paid = new ArrayList<>();
        String rewards = s.rewardsNow();
        for (UUID id : due) {
            try {
                ReferralStore.Referral r = st.referral(id);
                if (r == null || r.referrer() == null) {
                    continue;
                }
                if (st.payReferral(id, r.referrer(), s.minutes(), at, rewards, s.weekCap(), at - ReferralSettings.WEEK_MS, ReferralRewards.claimsFor(id, r.referrer(), rewards, at))) {
                    paid.add(new Paid(id, r.name(), r.referrer(), r.referrerName(), r.code(), s.minutes(), at, rewards));
                }
            } catch (Exception e) {
                BSPServerUtilities.LOGGER.warn("BSP-Server Utilities: a referral could not be paid this minute: {}", e.toString());
            }
        }
        return paid;
    }

    /** A referral this server just paid: its handover taken on, then made. */
    private static void announce(MinecraftServer server, Paid p) {
        BSPServerUtilities.LOGGER.info("Referral paid: {} played the hours with {}'s code", p.name(), p.referrerName());
        ReferralService.run(server, st -> st.claimReferralHandover(p.player())).whenComplete((mine, e) -> {
            if (e != null) {
                BSPServerUtilities.LOGGER.warn("BSP-Server Utilities: a referral's handover could not be taken on (another server hands it over later): {}", e.toString());
                return;
            }
            if (mine) {
                handOver(server, p);
            }
        });
    }

    /**
     * Hands a payout over on this server, which took it on: pieces, points and the kit (what was paid is kept for the
     * popups), then the popups, the notice and the event for other mods.
     */
    private static void handOver(MinecraftServer server, Paid p) {
        int handed = ReferralRewards.handOver(server, p);
        ReferralService.run(server, st -> {
            st.setReferralHanded(p.player(), handed);
            return null;
        }).whenComplete((v, e) -> {
            if (e != null) {
                BSPServerUtilities.LOGGER.warn("BSP-Server Utilities: what a referral's handover paid could not be kept: {}", e.toString());
            }
            onPaid.accept(server, p);
            Storage s = Storage.active();
            if (s != null) {
                s.publish(KIND_PAID, p.encode());
            }
            ReferralService.post(new com.mrgregles.bsp_server_utilities.api.ReferralEvent.Paid(server, p.player(), p.name(), p.referrer(), p.referrerName(),
                    p.code(), p.minutes(), p.atMs())); // here only: the other servers hear the notice, not the event
        });
    }

    /** A referral paid, here or on another server: its players here get their popups (SU-239). */
    static void paidHere(MinecraftServer server, Paid p) {
        ReferralRewards.paid(server, p);
    }

    // ------------------------------------------------------------------ CANCEL (D1007, R4, R5)

    /** A referral cancelled: who it was between. */
    public record Cancelled(UUID player, String name, UUID referrer, String referrerName) {
    }

    /**
     * Staff's CANCEL: a referral still playing toward its hours stops (a paid one cannot be cancelled, R4), and both
     * players are told on whichever server they are (R5). Null when there was nothing playing to cancel.
     */
    public static CompletableFuture<Cancelled> cancel(MinecraftServer server, UUID player, String by) {
        CompletableFuture<Cancelled> out = new CompletableFuture<>();
        ReferralService.run(server, st -> {
            ReferralStore.Referral r = st.referral(player);
            if (r == null || r.referrer() == null || !st.cancelReferral(player, by)) {
                return null;
            }
            return new Cancelled(player, r.name(), r.referrer(), r.referrerName());
        }).whenComplete((c, e) -> {
            if (e != null) {
                out.completeExceptionally(e);
                return;
            }
            if (c != null) {
                tellCancelled(server, c);
                Storage s = Storage.active();
                if (s != null) {
                    s.publish(KIND_CANCEL, String.join(SEP, c.player().toString(), c.name(), c.referrer().toString(), c.referrerName()));
                }
            }
            out.complete(c);
        });
        return out;
    }

    private static void tellCancelled(MinecraftServer server, Cancelled c) {
        ServerPlayer newPlayer = server.getPlayerList().getPlayer(c.player()), referrer = server.getPlayerList().getPlayer(c.referrer());
        if (newPlayer != null) {
            newPlayer.sendSystemMessage(cancelLine(c.referrerName()));
        }
        if (referrer != null) {
            referrer.sendSystemMessage(cancelLine(c.name()));
        }
    }

    public static Component cancelLine(String other) {
        return Component.translatable("message.bsp_server_utilities.referral.cancelled", other).withStyle(ChatFormatting.GRAY);
    }

    /** The notice handlers; once, when the mod is constructed. */
    public static void registerNotices() {
        Storage.on(KIND_PAID, (server, n) -> {
            Paid p = Paid.decode(n.payload());
            if (p != null) {
                onPaid.accept(server, p);
            }
        });
        Storage.on(KIND_CANCEL, (server, n) -> {
            String[] f = n.payload().split(SEP, -1);
            if (f.length != 4) {
                return;
            }
            try {
                tellCancelled(server, new Cancelled(UUID.fromString(f[0]), f[1], UUID.fromString(f[2]), f[3]));
            } catch (IllegalArgumentException ignored) {
                // not a player id
            }
        });
    }

    // ------------------------------------------------------------------ tests

    public static void useForTests(BiConsumer<MinecraftServer, Paid> paid) {
        onPaid = paid;
    }

    public static void useReal() {
        onPaid = ReferralPayout::paidHere;
    }
}
