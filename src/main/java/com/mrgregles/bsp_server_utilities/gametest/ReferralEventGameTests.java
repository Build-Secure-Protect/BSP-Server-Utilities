package com.mrgregles.bsp_server_utilities.gametest;

import com.mrgregles.bsp_server_utilities.BSPServerUtilities;
import com.mrgregles.bsp_server_utilities.api.ReferralEvent;
import com.mrgregles.bsp_server_utilities.network.ReferralAnswerPacket;
import com.mrgregles.bsp_server_utilities.players.Joined;
import com.mrgregles.bsp_server_utilities.players.PlayersData;
import com.mrgregles.bsp_server_utilities.referral.Perks;
import com.mrgregles.bsp_server_utilities.referral.ReferralData;
import com.mrgregles.bsp_server_utilities.referral.ReferralPayout;
import com.mrgregles.bsp_server_utilities.referral.ReferralService;
import com.mrgregles.bsp_server_utilities.referral.ReferralSettings;
import com.mrgregles.bsp_server_utilities.referral.ReferralStore;
import com.mrgregles.bsp_server_utilities.referral.ReferralStore.Referral;
import com.mrgregles.bsp_server_utilities.referral.ReferralStore.State;
import com.mrgregles.bsp_server_utilities.referral.ReferralTable;
import com.mrgregles.bsp_server_utilities.storage.Storage;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * The referral event for other mods (SU-241; owner decision D1029): {@code ReferralEvent.Used} once when a code goes in,
 * at the question or late; {@code ReferralEvent.Paid} once when a referral pays; nothing for a wrong code, NO CODE, a
 * second try or a staff CANCEL; and a listener that throws never stops the referral.
 */
@GameTestHolder(BSPServerUtilities.MODID)
@PrefixGameTestTemplate(false)
public class ReferralEventGameTests {
    private static final String EMPTY = SetupGameTests.EMPTY;
    private static final long SINCE = 1_800_000_000_000L;
    private static final long AT = SINCE + 10_000;

    private static void reset(MinecraftServer server) {
        Storage.useForTests(null);
        ReferralService.useReal();
        ReferralPayout.useReal();
        Perks.resetForTests();
        ReferralData.get(server).clear();
    }

    /** This world's referrals at SINCE needing the given minutes, packets and the tutorial offer ignored, payout popups ignored. */
    private static ReferralTable start(MinecraftServer server, int minutes) {
        reset(server);
        ReferralTable t = ReferralData.get(server).table();
        t.startReferralSettings(ReferralSettings.fresh(SINCE).withMinutes(minutes));
        ReferralService.useForTests(() -> AT, (p, o) -> {
        }, p -> {
        });
        ReferralPayout.useForTests((s, p) -> {
        });
        return t;
    }

    /** Listens for both kinds into the list; the listeners to take off afterwards. */
    private static List<Consumer<? extends ReferralEvent>> listen(List<ReferralEvent> heard) {
        Consumer<ReferralEvent.Used> used = heard::add;
        Consumer<ReferralEvent.Paid> paid = heard::add;
        MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, ReferralEvent.Used.class, used);
        MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, ReferralEvent.Paid.class, paid);
        return List.of(used, paid);
    }

    private static void stop(List<Consumer<? extends ReferralEvent>> listeners) {
        listeners.forEach(MinecraftForge.EVENT_BUS::unregister);
    }

    private static Joined joined(ServerPlayer p) {
        return new Joined(p.getUUID(), p.getGameProfile().getName(), SINCE + 1000, "alpha");
    }

    private static ReferralService.Outcome answer(ServerPlayer p, ReferralAnswerPacket.Action a, String code) {
        return ReferralService.answer(p, new ReferralAnswerPacket(a, code)).getNow(null);
    }

    private static <T> T now(CompletableFuture<T> f) {
        return f.getNow(null);
    }

    private static <T> List<T> of(List<ReferralEvent> heard, Class<T> type) {
        return heard.stream().filter(type::isInstance).map(type::cast).toList();
    }

    @GameTest(template = EMPTY)
    public void a_code_at_the_question_or_late_posts_used_once(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        List<ReferralEvent> heard = new ArrayList<>();
        ServerPlayer p = TestPlayers.mockServerPlayer(h), q = TestPlayers.mockServerPlayer(h), late = TestPlayers.mockServerPlayer(h);
        UUID ana = UUID.randomUUID();
        var listeners = listen(heard);
        try {
            ReferralTable t = start(server, 90);
            for (ServerPlayer x : List.of(p, q)) {
                PlayersData.get(server).add(joined(x));
            }
            ReferralStore.Code code = now(ReferralService.codeFor(server, ana, "Ana_Mod"));
            // at the question
            ReferralService.afterRules(p);
            answer(p, ReferralAnswerPacket.Action.ENTER, "ZZZZZZ");
            h.assertTrue(heard.isEmpty(), "a code that is nobody's posts nothing: " + heard);
            h.assertTrue(answer(p, ReferralAnswerPacket.Action.ENTER, code.code().toLowerCase(java.util.Locale.ROOT)) == ReferralService.Outcome.TAKEN, "the code goes in");
            h.assertTrue(heard.size() == 1 && heard.get(0) instanceof ReferralEvent.Used, "one Used: " + heard);
            ReferralEvent e = heard.get(0);
            h.assertTrue(e.getPlayer().equals(p.getUUID()) && e.getPlayerName().equals(p.getGameProfile().getName()) && e.getReferrer().equals(ana)
                            && e.getReferrerName().equals("Ana_Mod") && e.getCode().equals(code.code()) && e.getMinutes() == 90 && e.getAtMs() == AT
                            && e.getServer() == server,
                    "its fields: the new player, the referrer, the code as stored, the hours in minutes, when");
            answer(p, ReferralAnswerPacket.Action.PLAY, "");
            ReferralService.afterRules(q);
            answer(q, ReferralAnswerPacket.Action.NO_CODE, "");
            h.assertTrue(heard.size() == 1, "START PLAYING and NO CODE post nothing: " + heard);
            // late, in Server Perks or /referral use
            t.putReferral(new Referral(late.getUUID(), late.getGameProfile().getName(), null, "", "", SINCE, 0, 10, State.NONE, 0, 0, "", ""));
            h.assertTrue(now(Perks.useLate(late, "YYYYYY")).late() == Perks.Late.WRONG && heard.size() == 1, "a wrong late code posts nothing");
            Perks.resetForTests(); // the wait after a wrong code has its own test
            h.assertTrue(now(Perks.useLate(late, code.code())).late() == Perks.Late.TAKEN, "a late code goes in");
            List<ReferralEvent.Used> used = of(heard, ReferralEvent.Used.class);
            h.assertTrue(used.size() == 2 && used.get(1).getPlayer().equals(late.getUUID()) && used.get(1).getReferrer().equals(ana)
                    && used.get(1).getCode().equals(code.code()) && used.get(1).getMinutes() == 90, "a second Used, for the late code: " + heard);
            h.assertTrue(now(Perks.useLate(late, code.code())).late() == Perks.Late.ALREADY && heard.size() == 2, "trying again posts nothing");
            h.assertTrue(of(heard, ReferralEvent.Paid.class).isEmpty(), "no Paid while playing");
        } finally {
            stop(listeners);
            for (ServerPlayer x : List.of(p, q, late)) {
                PlayersData.get(server).remove(x.getUUID());
                ReferralService.forget(x.getUUID());
            }
            reset(server);
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void a_payout_posts_paid_once_and_cancel_posts_nothing(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        List<ReferralEvent> heard = new ArrayList<>();
        ServerPlayer p = TestPlayers.mockServerPlayer(h), c = TestPlayers.mockServerPlayer(h);
        UUID ana = UUID.randomUUID();
        var listeners = listen(heard);
        try {
            ReferralTable t = start(server, 2);
            t.putReferral(new Referral(p.getUUID(), p.getGameProfile().getName(), ana, "Ana_Mod", "R4TN8W", SINCE, SINCE, 0, State.PLAYING, 5, 0, "", ""));
            t.putReferral(new Referral(c.getUUID(), c.getGameProfile().getName(), ana, "Ana_Mod", "R4TN8W", SINCE, SINCE, 0, State.PLAYING, 5, 0, "", ""));
            ReferralPayout.countMinute(server, List.of(p));
            h.assertTrue(heard.isEmpty(), "a minute short of the hours posts nothing");
            ReferralPayout.countMinute(server, List.of(p));
            h.assertTrue(heard.size() == 1 && heard.get(0) instanceof ReferralEvent.Paid, "the hours reached: one Paid: " + heard);
            ReferralEvent e = heard.get(0);
            h.assertTrue(e.getPlayer().equals(p.getUUID()) && e.getReferrer().equals(ana) && e.getReferrerName().equals("Ana_Mod") && e.getCode().equals("R4TN8W")
                    && e.getMinutes() == 2 && e.getAtMs() == AT, "its fields: the referral, the minutes played, when it paid");
            h.assertTrue(t.referral(p.getUUID()).state() == State.PAID, "and the referral is paid");
            ReferralPayout.countMinute(server, List.of(p));
            h.assertTrue(heard.size() == 1, "a paid referral posts no second Paid");
            h.assertTrue(now(ReferralPayout.cancel(server, c.getUUID(), "Rook")) != null && heard.size() == 1, "a staff CANCEL posts nothing (D1029)");
        } finally {
            stop(listeners);
            reset(server);
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void a_listener_that_throws_never_stops_a_referral(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        ServerPlayer p = TestPlayers.mockServerPlayer(h), late = TestPlayers.mockServerPlayer(h);
        UUID ana = UUID.randomUUID();
        Consumer<ReferralEvent.Used> badUsed = e -> {
            throw new IllegalStateException("a listener's own fault");
        };
        Consumer<ReferralEvent.Paid> badPaid = e -> {
            throw new IllegalStateException("a listener's own fault");
        };
        MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, ReferralEvent.Used.class, badUsed);
        MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, ReferralEvent.Paid.class, badPaid);
        try {
            ReferralTable t = start(server, 1);
            PlayersData.get(server).add(joined(p));
            ReferralStore.Code code = now(ReferralService.codeFor(server, ana, "Ana_Mod"));
            ReferralService.afterRules(p);
            h.assertTrue(answer(p, ReferralAnswerPacket.Action.ENTER, code.code()) == ReferralService.Outcome.TAKEN && t.referral(p.getUUID()).state() == State.PLAYING,
                    "the code still goes in at the question");
            t.putReferral(new Referral(late.getUUID(), late.getGameProfile().getName(), null, "", "", SINCE, 0, 0, State.NONE, 0, 0, "", ""));
            h.assertTrue(now(Perks.useLate(late, code.code())).late() == Perks.Late.TAKEN, "and late");
            List<ReferralPayout.Paid> paid = now(ReferralPayout.countMinute(server, List.of(late)));
            h.assertTrue(paid != null && paid.size() == 1 && t.referral(late.getUUID()).state() == State.PAID, "and the payout completes");
        } finally {
            MinecraftForge.EVENT_BUS.unregister(badUsed);
            MinecraftForge.EVENT_BUS.unregister(badPaid);
            for (ServerPlayer x : List.of(p, late)) {
                PlayersData.get(server).remove(x.getUUID());
                ReferralService.forget(x.getUUID());
            }
            reset(server);
        }
        h.succeed();
    }
}
