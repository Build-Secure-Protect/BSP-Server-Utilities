package com.mrgregles.bsp_server_utilities.gametest;

import com.mrgregles.bsp_server_utilities.BSPServerUtilities;
import com.mrgregles.bsp_server_utilities.network.PerksViewPacket;
import com.mrgregles.bsp_server_utilities.players.Joined;
import com.mrgregles.bsp_server_utilities.players.PlayersData;
import com.mrgregles.bsp_server_utilities.referral.Perks;
import com.mrgregles.bsp_server_utilities.referral.ReferralData;
import com.mrgregles.bsp_server_utilities.referral.ReferralService;
import com.mrgregles.bsp_server_utilities.referral.ReferralSettings;
import com.mrgregles.bsp_server_utilities.referral.ReferralStore;
import com.mrgregles.bsp_server_utilities.referral.ReferralStore.Referral;
import com.mrgregles.bsp_server_utilities.referral.ReferralStore.State;
import com.mrgregles.bsp_server_utilities.referral.ReferralTable;
import com.mrgregles.bsp_server_utilities.storage.MemoryBackend;
import com.mrgregles.bsp_server_utilities.storage.Storage;
import com.mrgregles.bsp_server_utilities.storage.StorageBackend;
import io.netty.buffer.Unpooled;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Server Perks (SU-237; owner decisions D1003, D1004, D1014 to D1019, D1026): a code entered late (until the hours are
 * played, never by a player who is not new, has a code already, was cancelled or is at the question), what the REFERRALS
 * page shows (the code made once, the counts and friends without cancelled ones, the box while a code can go in),
 * {@code /perks}, {@code /referral} and {@code /referral use}, and two servers on one database. The screen and the PERKS
 * key need a client.
 */
@GameTestHolder(BSPServerUtilities.MODID)
@PrefixGameTestTemplate(false)
public class PerksGameTests {
    private static final String EMPTY = SetupGameTests.EMPTY;
    private static final long SINCE = 1_800_000_000_000L;

    private static void reset(MinecraftServer server) {
        Storage.useForTests(null);
        ReferralService.useReal();
        Perks.resetForTests();
        ReferralData.get(server).clear();
    }

    private static ReferralTable start(MinecraftServer server, List<Object> sent) {
        reset(server);
        ReferralTable t = ReferralData.get(server).table();
        t.startReferralSettings(ReferralSettings.fresh(SINCE));
        ReferralService.useForTests(() -> SINCE + 60_000, (p, o) -> sent.add(o), p -> {
        });
        return t;
    }

    /** A row as a player new to the network has it, in a state, with minutes played. */
    private static Referral row(ServerPlayer p, State state, int minutes) {
        return new Referral(p.getUUID(), p.getGameProfile().getName(), null, "", "", SINCE, 0, minutes, state, 5, 0, "", "");
    }

    private static Referral friend(UUID referrer, String name, State state, int minutes, long usedAt, long paidAt) {
        return new Referral(UUID.randomUUID(), name, referrer, "Ana_Mod", "R4TN8W", SINCE, usedAt, minutes, state, 5, paidAt, state == State.CANCELLED ? "Rook" : "", "");
    }

    /** A code entered late, the wait after a wrong one cleared first (these tests check the answers; the wait has its own). */
    private static Perks.Late late(ServerPlayer p, String code) {
        Perks.resetForTests();
        Perks.Result r = Perks.useLate(p, code).getNow(null);
        return r == null ? null : r.late();
    }

    private static <T> T now(CompletableFuture<T> f) {
        return f.getNow(null);
    }

    @GameTest(template = EMPTY)
    public void a_late_code_goes_in_only_for_a_new_player_with_none_before_the_hours(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        List<Object> sent = new ArrayList<>();
        ServerPlayer fresh = TestPlayers.mockServerPlayer(h), old = TestPlayers.mockServerPlayer(h), slow = TestPlayers.mockServerPlayer(h),
                cancelled = TestPlayers.mockServerPlayer(h), asked = TestPlayers.mockServerPlayer(h);
        UUID ana = UUID.randomUUID();
        try {
            ReferralTable t = start(server, sent);
            String code = now(ReferralService.codeFor(server, ana, "Ana_Mod")).code();
            t.putReferral(row(fresh, State.NONE, 89));
            t.putReferral(row(slow, State.NONE, 90));
            t.putReferral(row(cancelled, State.CANCELLED, 10));

            h.assertTrue(late(fresh, "ZZZZZZ") == Perks.Late.WRONG && late(fresh, "nope") == Perks.Late.WRONG, "a code nobody has, or not a code at all, is refused");
            String own = now(ReferralService.codeFor(server, fresh.getUUID(), fresh.getGameProfile().getName())).code();
            h.assertTrue(late(fresh, own) == Perks.Late.WRONG, "a player's own code never goes in");
            h.assertTrue(t.referral(fresh.getUUID()).state() == State.NONE, "a refused code changes nothing");
            Perks.resetForTests();
            Perks.Result taken = now(Perks.useLate(fresh, code.toLowerCase(java.util.Locale.ROOT)));
            h.assertTrue(taken.late() == Perks.Late.TAKEN && taken.name().equals("Ana_Mod"), "with 89 of 90 minutes played the code still goes in (D1004): " + taken);
            Referral r = t.referral(fresh.getUUID());
            h.assertTrue(r.state() == State.PLAYING && ana.equals(r.referrer()) && r.code().equals(code) && r.usedAt() == SINCE + 60_000 && r.minutes() == 89,
                    "the row plays on toward the hours, its minutes kept: " + r);
            Perks.Result again = now(Perks.useLate(fresh, code));
            h.assertTrue(again.late() == Perks.Late.ALREADY && again.name().equals("Ana_Mod"), "a second code is refused, naming who invited them: " + again);

            h.assertTrue(late(slow, code) == Perks.Late.TOO_LATE && t.referral(slow.getUUID()).state() == State.NONE, "once the hours are played a code can't be added (D1004)");
            h.assertTrue(late(old, code) == Perks.Late.NOT_NEW && t.referral(old.getUUID()) == null, "a player who is not new to the network can't add one");
            h.assertTrue(late(cancelled, code) == Perks.Late.CLOSED, "a cancelled referral takes no new code");

            PlayersData.get(server).add(new Joined(asked.getUUID(), asked.getGameProfile().getName(), SINCE + 1000, "alpha"));
            ReferralService.afterRules(asked);
            h.assertTrue(ReferralService.isAsking(asked.getUUID()) && late(asked, code) == Perks.Late.AT_QUESTION, "at the question, the card answers, not /referral use");

            t.saveReferralSettings(t.loadReferralSettings().withMinutes(120).withRevision(SINCE + 1));
            h.assertTrue(late(slow, code) == Perks.Late.TAKEN, "the hours come from the settings (D1006): 90 of 120 minutes is still in time");
            t.saveReferralSettings(t.loadReferralSettings().withOn(false).withRevision(SINCE + 2));
            h.assertTrue(late(old, code) == Perks.Late.OFF, "with referrals off nothing goes in");
        } finally {
            PlayersData.get(server).remove(asked.getUUID());
            for (ServerPlayer p : List.of(fresh, old, slow, cancelled, asked)) {
                ReferralService.forget(p.getUUID());
            }
            reset(server);
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void the_referrals_page_shows_the_code_counts_friends_and_the_late_box(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        List<Object> sent = new ArrayList<>();
        ServerPlayer ana = TestPlayers.mockServerPlayer(h), fresh = TestPlayers.mockServerPlayer(h);
        try {
            ReferralTable t = start(server, sent);
            PerksViewPacket first = now(Perks.view(ana, Perks.Page.REFERRALS, new Perks.Result(Perks.Late.NONE, "")));
            h.assertTrue(first.on() && first.minutes() == 90 && first.code().length() == 6 && t.referralCode(ana.getUUID()) != null,
                    "the page makes the player's code the first time (everyone has one): " + first);
            h.assertTrue(first.own().equals(PerksViewPacket.Own.NONE) && first.used() == 0 && first.friends().isEmpty(), "a player who is not new: no box, nothing used yet");
            t.putReferral(friend(ana.getUUID(), "Pixl", State.PLAYING, 65, SINCE + 3, 0));
            t.putReferral(friend(ana.getUUID(), "Juniper_K", State.PAID, 90, SINCE + 2, SINCE + 5000));
            t.putReferral(friend(ana.getUUID(), "Dupe_W", State.CANCELLED, 20, SINCE + 1, 0));
            t.putReferral(friend(UUID.randomUUID(), "Someone", State.PLAYING, 5, SINCE + 4, 0));
            PerksViewPacket v = now(Perks.view(ana, Perks.Page.SETTINGS, new Perks.Result(Perks.Late.NONE, "")));
            h.assertTrue(v.code().equals(first.code()) && v.page() == Perks.Page.SETTINGS, "the same code, and the page asked for");
            h.assertTrue(v.used() == 2 && v.playing() == 1 && v.paid() == 1, "the counts leave out a cancelled referral and other players' ones: " + v.used() + " " + v.playing() + " " + v.paid());
            h.assertTrue(v.friends().size() == 2 && v.friends().get(0).name().equals("Pixl") && v.friends().get(0).minutes() == 65
                    && v.friends().get(1).state().equals("paid") && v.friends().get(1).paidAt() == SINCE + 5000, "friends newest first, with minutes or when paid: " + v.friends());

            t.putReferral(row(fresh, State.NONE, 36));
            PerksViewPacket box = now(Perks.view(fresh, Perks.Page.REFERRALS, new Perks.Result(Perks.Late.NONE, "")));
            h.assertTrue(box.own().canEnter() && box.own().state().equals("none") && box.own().played() == 36, "a new player with no code sees the box (2b), 54 minutes left: " + box.own());
            Perks.useFromScreen(fresh, first.code());
            PerksViewPacket after = (PerksViewPacket) sent.get(sent.size() - 1);
            h.assertTrue(after.note() == Perks.Late.TAKEN && after.noteName().equals(ana.getGameProfile().getName()) && !after.own().canEnter()
                    && after.own().state().equals("playing") && after.own().referrerName().equals(ana.getGameProfile().getName()) && after.own().code().equals(first.code()),
                    "ENTER on the page: the page comes back with who invited them (2c): " + after);
            PerksViewPacket off;
            t.saveReferralSettings(t.loadReferralSettings().withOn(false).withRevision(SINCE + 1));
            off = now(Perks.view(fresh, Perks.Page.REFERRALS, new Perks.Result(Perks.Late.NONE, "")));
            h.assertTrue(!off.on() && !off.own().canEnter(), "with referrals off the page says so, with no box");

            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            v.encode(buf);
            h.assertTrue(PerksViewPacket.decode(buf).equals(v), "the view survives its byte round trip");
        } finally {
            ReferralService.forget(fresh.getUUID());
            reset(server);
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void perks_and_referral_commands_open_the_page_and_take_a_late_code(GameTestHelper h) throws Exception {
        MinecraftServer server = h.getLevel().getServer();
        List<Object> sent = new ArrayList<>();
        ServerPlayer p = TestPlayers.mockServerPlayer(h);
        UUID ana = UUID.randomUUID();
        try {
            ReferralTable t = start(server, sent);
            String code = now(ReferralService.codeFor(server, ana, "Ana_Mod")).code();
            t.putReferral(row(p, State.NONE, 0));
            var d = server.getCommands().getDispatcher();
            var source = p.createCommandSourceStack();
            d.execute("perks", source);
            d.execute("referral", source);
            List<PerksViewPacket> views = new ArrayList<>();
            sent.forEach(o -> {
                if (o instanceof PerksViewPacket v) {
                    views.add(v);
                }
            });
            h.assertTrue(views.size() == 2 && views.stream().allMatch(v -> v.page() == Perks.Page.REFERRALS), "/perks and /referral open Server Perks on REFERRALS (D1017, D1018)");
            d.execute("referral use " + code, source);
            h.assertTrue(t.referral(p.getUUID()).state() == State.PLAYING && ana.equals(t.referral(p.getUUID()).referrer()), "/referral use <code> takes a code late (D1004)");
        } finally {
            ReferralService.forget(p.getUUID());
            reset(server);
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void a_late_code_on_two_servers_goes_in_once_and_tells_the_referrer(GameTestHelper h) throws Exception {
        MinecraftServer server = h.getLevel().getServer();
        List<Object> sent = new ArrayList<>();
        MemoryBackend db = new MemoryBackend();
        Storage alpha = Storage.startWith(server, db, "alpha");
        ServerPlayer p = TestPlayers.mockServerPlayer(h);
        UUID ana = UUID.randomUUID(), bo = UUID.randomUUID();
        try {
            start(server, sent);
            alpha.drain();
            db.startReferralSettings(ReferralSettings.fresh(SINCE));
            db.insertReferralCode(new ReferralStore.Code(ana, "Ana_Mod", "K7QM4X", 1));
            db.insertReferralCode(new ReferralStore.Code(bo, "Bo", "H9BQ2F", 1));
            db.insertReferral(row(p, State.NONE, 10));
            Storage.useForTests(alpha);
            long before = db.latestNoticeId();
            CompletableFuture<Perks.Result> first = Perks.useLate(p, "K7QM4X");
            h.assertTrue(now(Perks.useLate(p, "H9BQ2F")).late() == Perks.Late.BUSY, "a second code while one is checked waits");
            alpha.drain();
            h.assertTrue(now(first).late() == Perks.Late.TAKEN && db.referral(p.getUUID()).referrerName().equals("Ana_Mod"), "the code goes in on the network's table");
            List<StorageBackend.Notice> notices = db.fetchNoticesAfter(before, 100);
            h.assertTrue(notices.stream().anyMatch(n -> n.kind().equals(ReferralService.KIND_USED) && n.payload().startsWith(ana.toString())),
                    "the referrer is told on whichever server they are (D1012)");
            h.assertFalse(db.useReferralCode(p.getUUID(), bo, "Bo", "H9BQ2F", SINCE, 90), "another server cannot put a second code in");
            CompletableFuture<Perks.Result> second = Perks.useLate(p, "H9BQ2F");
            alpha.drain();
            h.assertTrue(now(second).late() == Perks.Late.ALREADY, "and the page says who invited them");
            db.setFailing(true);
            CompletableFuture<Perks.Result> down = Perks.useLate(p, "H9BQ2F");
            alpha.drain();
            h.assertTrue(now(down).late() == Perks.Late.FAILED, "with the database down the answer says so");
            db.setFailing(false);
        } finally {
            ReferralService.forget(p.getUUID());
            reset(server);
        }
        h.succeed();
    }
}
