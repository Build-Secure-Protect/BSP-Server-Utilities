package com.mrgregles.bsp_server_utilities.gametest;

import com.mrgregles.bsp_server_utilities.BSPServerUtilities;
import com.mrgregles.bsp_server_utilities.afk.AfkService;
import com.mrgregles.bsp_server_utilities.referral.ReferralData;
import com.mrgregles.bsp_server_utilities.referral.ReferralPayout;
import com.mrgregles.bsp_server_utilities.referral.ReferralReward;
import com.mrgregles.bsp_server_utilities.referral.ReferralService;
import com.mrgregles.bsp_server_utilities.referral.ReferralSettings;
import com.mrgregles.bsp_server_utilities.referral.ReferralStore.Referral;
import com.mrgregles.bsp_server_utilities.referral.ReferralStore.State;
import com.mrgregles.bsp_server_utilities.referral.ReferralTable;
import com.mrgregles.bsp_server_utilities.rules.RuleSet;
import com.mrgregles.bsp_server_utilities.rules.RulesService;
import com.mrgregles.bsp_server_utilities.storage.MemoryBackend;
import com.mrgregles.bsp_server_utilities.storage.Storage;
import com.mrgregles.bsp_server_utilities.storage.StorageBackend;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Referrals' minutes and payout (SU-238; owner decisions D1005 to D1007, D1009, D1026 R4, R5): a minute counts only for a
 * player not AFK and not held, on a row playing or still in time for a late code, and stops at the hours; a referral pays
 * once, with the rewards as set at that moment; the weekly cap holds a payout back until it allows; CANCEL only while
 * playing; two servers on one database pay once. Handing the rewards over is SU-239.
 */
@GameTestHolder(BSPServerUtilities.MODID)
@PrefixGameTestTemplate(false)
public class ReferralPayoutGameTests {
    private static final String EMPTY = SetupGameTests.EMPTY;
    private static final long SINCE = 1_800_000_000_000L;
    private static final ReferralReward R1 = new ReferralReward(List.of("aXRlbTE"), 500, 50, "starter"), R2 = new ReferralReward(List.of(), 250, 0, ""),
            R3 = new ReferralReward(List.of("aXRlbTM", "aXRlbTQ"), 9, 9, "other");

    private static void reset(MinecraftServer server) {
        Storage.useForTests(null);
        ReferralService.useReal();
        ReferralPayout.useReal();
        ReferralData.get(server).clear();
    }

    /** This world's referrals at SINCE, a clock the test moves, and the payouts to the list. */
    private static ReferralTable start(MinecraftServer server, AtomicLong clock, List<ReferralPayout.Paid> paid, int minutes) {
        reset(server);
        ReferralTable t = ReferralData.get(server).table();
        t.startReferralSettings(ReferralSettings.fresh(SINCE).withMinutes(minutes).withRewards(R1, R2));
        ReferralService.useForTests(clock::get, (p, o) -> {
        }, p -> {
        });
        ReferralPayout.useForTests((s, p) -> paid.add(p));
        return t;
    }

    private static Referral playing(ServerPlayer p, UUID referrer, int minutes) {
        return new Referral(p.getUUID(), p.getGameProfile().getName(), referrer, "Ana_Mod", "R4TN8W", SINCE, SINCE, minutes, State.PLAYING, 5, 0, "", "");
    }

    private static Referral of(UUID id, State state, UUID referrer, int minutes, long paidAt) {
        return new Referral(id, "x", referrer, "Ana_Mod", "R4TN8W", SINCE, SINCE, minutes, state, 5, paidAt, "", "");
    }

    private static <T> T now(CompletableFuture<T> f) {
        return f.getNow(null);
    }

    @GameTest(template = EMPTY)
    public void a_minute_counts_only_for_players_playing_not_afk_or_held(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        AtomicLong clock = new AtomicLong(SINCE + 60_000);
        List<ReferralPayout.Paid> paid = new ArrayList<>();
        ServerPlayer play = TestPlayers.mockServerPlayer(h), none = TestPlayers.mockServerPlayer(h), afk = TestPlayers.mockServerPlayer(h),
                held = TestPlayers.mockServerPlayer(h), nobody = TestPlayers.mockServerPlayer(h), done = TestPlayers.mockServerPlayer(h);
        UUID ana = UUID.randomUUID();
        RuleSet before = RulesService.rules(server);
        try {
            ReferralTable t = start(server, clock, paid, 3);
            t.putReferral(playing(play, ana, 0));
            t.putReferral(of(none.getUUID(), State.NONE, null, 0, 0));
            t.putReferral(playing(afk, ana, 0));
            t.putReferral(playing(held, ana, 0));
            t.putReferral(of(done.getUUID(), State.CANCELLED, ana, 1, 0));
            AfkService.markAfk(afk);
            RulesService.edit(server, s -> s.withRules(List.of(new RuleSet.Rule("Be kind", ""))));
            RulesService.check(held);
            List<ServerPlayer> all = List.of(play, none, afk, held, nobody, done);
            ReferralPayout.countMinute(server, all);
            h.assertTrue(t.referral(play.getUUID()).minutes() == 1 && t.referral(none.getUUID()).minutes() == 1,
                    "a minute for a player playing toward the hours, and for one still in time for a late code (D1004)");
            h.assertTrue(t.referral(afk.getUUID()).minutes() == 0 && t.referral(held.getUUID()).minutes() == 0,
                    "not while AFK, nor while held by the rules (D1005)");
            h.assertTrue(t.referral(nobody.getUUID()) == null && t.referral(done.getUUID()).minutes() == 1, "nothing for a player with no row or a cancelled one");
            for (int i = 0; i < 4; i++) {
                ReferralPayout.countMinute(server, List.of(none));
            }
            h.assertTrue(t.referral(none.getUUID()).minutes() == 3, "a row with no code stops at the hours (then no code can go in)");
            t.saveReferralSettings(t.loadReferralSettings().withOn(false).withRevision(SINCE + 1));
            ReferralPayout.countMinute(server, List.of(play));
            h.assertTrue(t.referral(play.getUUID()).minutes() == 1, "with referrals off nothing counts");
            h.assertTrue(paid.isEmpty(), "nothing was due");
        } finally {
            AfkService.forget(afk.getUUID());
            RulesService.forget(held.getUUID());
            RulesService.edit(server, s -> s.withRules(before.rules()));
            reset(server);
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void a_referral_pays_once_with_the_rewards_as_set_at_that_moment(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        AtomicLong clock = new AtomicLong(SINCE + 60_000);
        List<ReferralPayout.Paid> paid = new ArrayList<>();
        ServerPlayer p = TestPlayers.mockServerPlayer(h);
        UUID ana = UUID.randomUUID();
        try {
            ReferralTable t = start(server, clock, paid, 2);
            t.putReferral(playing(p, ana, 0));
            ReferralPayout.countMinute(server, List.of(p));
            h.assertTrue(t.referral(p.getUUID()).state() == State.PLAYING && paid.isEmpty(), "1 of 2 minutes: still playing");
            t.saveReferralSettings(t.loadReferralSettings().withRewards(R3, R2).withRevision(SINCE + 1)); // changed before the hours
            clock.set(SINCE + 120_000);
            List<ReferralPayout.Paid> now = now(ReferralPayout.countMinute(server, List.of(p)));
            Referral r = t.referral(p.getUUID());
            h.assertTrue(now.size() == 1 && paid.size() == 1 && r.state() == State.PAID && r.paidAt() == SINCE + 120_000 && r.minutes() == 2,
                    "the hours reached: paid once, at that minute: " + r);
            ReferralReward[] kept = ReferralSettings.rewardsOf(r.rewards());
            h.assertTrue(kept[0].equals(R3) && kept[1].equals(R2), "the rewards as set at that moment are kept with it (D1009): " + kept[0] + " " + kept[1]);
            h.assertTrue(paid.get(0).referrer().equals(ana) && paid.get(0).player().equals(p.getUUID()) && paid.get(0).rewards().equals(r.rewards()),
                    "this server is told who to pay");
            t.saveReferralSettings(t.loadReferralSettings().withRewards(R1, R1).withRevision(SINCE + 2));
            ReferralPayout.countMinute(server, List.of(p));
            h.assertTrue(paid.size() == 1 && t.referral(p.getUUID()).rewards().equals(r.rewards()) && t.referral(p.getUUID()).minutes() == 2,
                    "a later edit changes nothing paid, and a paid referral never pays again");
            ReferralSettings s = ReferralSettings.decode(t.loadReferralSettings().encode());
            h.assertTrue(s != null && s.equals(t.loadReferralSettings()), "settings with rewards and the cap survive their encoding");
        } finally {
            reset(server);
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void the_weekly_cap_holds_a_payout_back_until_it_allows(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        long day = 24L * 60 * 60 * 1000;
        AtomicLong clock = new AtomicLong(SINCE + 30 * day);
        List<ReferralPayout.Paid> paid = new ArrayList<>();
        ServerPlayer p = TestPlayers.mockServerPlayer(h);
        UUID ana = UUID.randomUUID(), earlier = UUID.randomUUID();
        try {
            ReferralTable t = start(server, clock, paid, 2);
            t.saveReferralSettings(t.loadReferralSettings().withWeekCap(1).withRevision(SINCE + 1));
            t.putReferral(of(earlier, State.PAID, ana, 2, SINCE + 30 * day - 2 * day));
            t.putReferral(playing(p, ana, 1));
            ReferralPayout.countMinute(server, List.of(p));
            Referral r = t.referral(p.getUUID());
            h.assertTrue(r.state() == State.PLAYING && r.minutes() == 2 && paid.isEmpty(), "the referrer was paid once in the last 7 days: held back, full (D1007): " + r);
            clock.set(SINCE + 30 * day + 6 * day); // the earlier payout is now more than 7 days old
            ReferralPayout.countMinute(server, List.of(p));
            h.assertTrue(t.referral(p.getUUID()).state() == State.PAID && paid.size() == 1, "once the cap allows, it pays at the next minute");
            t.putReferral(playing(p, ana, 1));
            t.saveReferralSettings(t.loadReferralSettings().withWeekCap(0).withRevision(SINCE + 2));
            ReferralPayout.countMinute(server, List.of(p));
            h.assertTrue(t.referral(p.getUUID()).state() == State.PAID && paid.size() == 2, "with no cap nothing holds it back");
        } finally {
            reset(server);
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void cancel_works_only_while_playing(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        AtomicLong clock = new AtomicLong(SINCE + 60_000);
        List<ReferralPayout.Paid> paid = new ArrayList<>();
        ServerPlayer p = TestPlayers.mockServerPlayer(h);
        UUID ana = UUID.randomUUID(), paidOne = UUID.randomUUID();
        try {
            ReferralTable t = start(server, clock, paid, 90);
            t.putReferral(playing(p, ana, 40));
            t.putReferral(of(paidOne, State.PAID, ana, 90, SINCE));
            ReferralPayout.Cancelled c = now(ReferralPayout.cancel(server, p.getUUID(), "Rook"));
            Referral r = t.referral(p.getUUID());
            h.assertTrue(c != null && c.referrer().equals(ana) && c.referrerName().equals("Ana_Mod") && r.state() == State.CANCELLED && r.cancelledBy().equals("Rook"),
                    "a referral playing is cancelled, by whom kept: " + r);
            h.assertTrue(now(ReferralPayout.cancel(server, p.getUUID(), "Rook")) == null, "cancelling again does nothing");
            h.assertTrue(now(ReferralPayout.cancel(server, paidOne, "Rook")) == null && t.referral(paidOne).state() == State.PAID, "a paid referral can't be cancelled (R4)");
            h.assertTrue(now(ReferralPayout.cancel(server, UUID.randomUUID(), "Rook")) == null, "nor a player with no referral");
            ReferralPayout.countMinute(server, List.of(p));
            h.assertTrue(t.referral(p.getUUID()).minutes() == 40, "a cancelled referral counts no more minutes");
            h.assertTrue(ReferralPayout.cancelLine("Pixl").getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents tc
                    && tc.getKey().equals("message.bsp_server_utilities.referral.cancelled") && tc.getArgs().length == 1 && "Pixl".equals(tc.getArgs()[0]),
                    "the line both players get names the other player (R5)");
        } finally {
            reset(server);
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void two_servers_on_one_database_pay_a_referral_once(GameTestHelper h) throws Exception {
        MinecraftServer server = h.getLevel().getServer();
        AtomicLong clock = new AtomicLong(SINCE + 60_000);
        List<ReferralPayout.Paid> paid = new ArrayList<>();
        MemoryBackend db = new MemoryBackend();
        Storage alpha = Storage.startWith(server, db, "alpha"), beta = Storage.startWith(server, db, "beta");
        ServerPlayer p = TestPlayers.mockServerPlayer(h), q = TestPlayers.mockServerPlayer(h);
        UUID ana = UUID.randomUUID();
        try {
            start(server, clock, paid, 2);
            alpha.drain();
            beta.drain();
            db.startReferralSettings(ReferralSettings.fresh(SINCE).withMinutes(2).withRewards(R1, R2));
            db.insertReferral(playing(p, ana, 1));
            db.insertReferral(playing(q, ana, 1));
            long before = db.latestNoticeId();
            // both servers count the same minute for the same player (a move between them): it pays once
            Storage.useForTests(alpha);
            CompletableFuture<List<ReferralPayout.Paid>> onAlpha = ReferralPayout.countMinute(server, List.of(p));
            Storage.useForTests(beta);
            CompletableFuture<List<ReferralPayout.Paid>> onBeta = ReferralPayout.countMinute(server, List.of(p));
            alpha.drain();
            beta.drain();
            h.assertTrue(now(onAlpha).size() + now(onBeta).size() == 1 && paid.size() == 1 && db.referral(p.getUUID()).state() == State.PAID,
                    "one guarded change: paid once across the network");
            h.assertTrue(!db.payReferral(p.getUUID(), ana, 2, clock.get(), "x", 0, 0, List.of()) && db.referral(p.getUUID()).rewards().equals(ReferralSettings.fresh(SINCE).withRewards(R1, R2).rewardsNow()),
                    "a second payout is refused, the kept rewards untouched");
            List<StorageBackend.Notice> notices = db.fetchNoticesAfter(before, 100);
            h.assertTrue(notices.stream().filter(n -> n.kind().equals(ReferralPayout.KIND_PAID)).count() == 1, "every server is told once: " + notices);
            // CANCEL on one server: both players are told on whichever server they are (R5)
            CompletableFuture<ReferralPayout.Cancelled> c = ReferralPayout.cancel(server, q.getUUID(), "Rook");
            beta.drain();
            h.assertTrue(now(c) != null && db.fetchNoticesAfter(before, 100).stream().anyMatch(n -> n.kind().equals(ReferralPayout.KIND_CANCEL)
                    && n.payload().startsWith(q.getUUID().toString())), "a cancel goes to every server");
            db.setFailing(true);
            CompletableFuture<List<ReferralPayout.Paid>> down = ReferralPayout.countMinute(server, List.of(q));
            beta.drain();
            h.assertTrue(now(down) != null && now(down).isEmpty(), "with the database down the minute is lost, nothing breaks");
            db.setFailing(false);
        } finally {
            reset(server);
        }
        h.succeed();
    }
}
