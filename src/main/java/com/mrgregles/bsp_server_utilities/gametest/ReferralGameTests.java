package com.mrgregles.bsp_server_utilities.gametest;

import com.mrgregles.bsp_server_utilities.BSPServerUtilities;
import com.mrgregles.bsp_server_utilities.network.ReferralAnswerPacket;
import com.mrgregles.bsp_server_utilities.network.ReferralAskPacket;
import com.mrgregles.bsp_server_utilities.network.RulesAnswerPacket;
import com.mrgregles.bsp_server_utilities.network.TutorialOfferPacket;
import com.mrgregles.bsp_server_utilities.players.Joined;
import com.mrgregles.bsp_server_utilities.players.PlayersData;
import com.mrgregles.bsp_server_utilities.referral.ReferralCodes;
import com.mrgregles.bsp_server_utilities.referral.ReferralData;
import com.mrgregles.bsp_server_utilities.referral.ReferralService;
import com.mrgregles.bsp_server_utilities.referral.ReferralSettings;
import com.mrgregles.bsp_server_utilities.referral.ReferralStore;
import com.mrgregles.bsp_server_utilities.referral.ReferralTable;
import com.mrgregles.bsp_server_utilities.rules.RuleSet;
import com.mrgregles.bsp_server_utilities.rules.RulesService;
import com.mrgregles.bsp_server_utilities.setup.Feature;
import com.mrgregles.bsp_server_utilities.setup.Switches;
import com.mrgregles.bsp_server_utilities.storage.MemoryBackend;
import com.mrgregles.bsp_server_utilities.storage.Storage;
import com.mrgregles.bsp_server_utilities.storage.StorageBackend;
import com.mrgregles.bsp_server_utilities.tutorial.Tutorial;
import com.mrgregles.bsp_server_utilities.tutorial.TutorialPopup;
import com.mrgregles.bsp_server_utilities.tutorial.TutorialRunner;
import com.mrgregles.bsp_server_utilities.tutorial.TutorialService;
import com.mrgregles.bsp_server_utilities.tutorial.TutorialStage;
import com.mrgregles.bsp_server_utilities.tutorial.TutorialText;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Referrals, the code and the question after the rules (SU-236; owner decisions D1002 to D1012, D1026): codes made once,
 * unique and from the alphabet, NEW CODE; who is asked (new to the network since referrals began, the player counter on,
 * referrals on); a code nobody has and the 5 tries; a code that goes in and the referrer told; asked again after a
 * logout; the order with the rules and the tutorial offer; two servers on one database. The card itself needs a client.
 */
@GameTestHolder(BSPServerUtilities.MODID)
@PrefixGameTestTemplate(false)
public class ReferralGameTests {
    private static final String EMPTY = SetupGameTests.EMPTY;
    private static final long SINCE = 1_800_000_000_000L;

    private static void reset(MinecraftServer server) {
        Storage.useForTests(null);
        ReferralService.useReal();
        ReferralData.get(server).clear();
    }

    /** This world's referrals beginning at SINCE, packets and what follows the question to the lists given. */
    private static void start(MinecraftServer server, List<Object> sent, List<UUID> passed) {
        reset(server);
        ReferralData.get(server).table().startReferralSettings(ReferralSettings.fresh(SINCE));
        ReferralService.useForTests(() -> SINCE + 10_000, (p, o) -> sent.add(o), p -> passed.add(p.getUUID()));
    }

    private static Joined joined(ServerPlayer p, long at) {
        return new Joined(p.getUUID(), p.getGameProfile().getName(), at, "alpha");
    }

    private static <T> List<T> of(List<Object> sent, Class<T> type) {
        List<T> out = new ArrayList<>();
        for (Object o : sent) {
            if (type.isInstance(o)) {
                out.add(type.cast(o));
            }
        }
        return out;
    }

    private static ReferralAskPacket last(List<Object> sent) {
        List<ReferralAskPacket> all = of(sent, ReferralAskPacket.class);
        return all.isEmpty() ? null : all.get(all.size() - 1);
    }

    private static ReferralService.Outcome answer(ServerPlayer p, ReferralAnswerPacket.Action a, String code) {
        return ReferralService.answer(p, new ReferralAnswerPacket(a, code)).getNow(null);
    }

    private static <T> T now(CompletableFuture<T> f) {
        return f.getNow(null);
    }

    private static ReferralStore.Referral row(MinecraftServer server, UUID id) {
        return ReferralData.get(server).table().referral(id);
    }

    @GameTest(template = EMPTY)
    public void codes_are_made_once_unique_and_from_the_alphabet(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        try {
            reset(server);
            h.assertTrue(ReferralCodes.ALPHABET.chars().noneMatch(c -> "0O1IL".indexOf(c) >= 0) && ReferralCodes.ALPHABET.length() == 31,
                    "the alphabet leaves out 0, O, 1, I and L (D1002)");
            Random r = new Random(7);
            Set<String> seen = new HashSet<>();
            for (int i = 0; i < 500; i++) {
                String c = ReferralCodes.make(r);
                h.assertTrue(ReferralCodes.valid(c), "every code made is 6 characters from the alphabet: " + c);
                seen.add(c);
            }
            h.assertTrue(seen.size() > 495, "codes are spread out: " + seen.size() + " different of 500");
            h.assertTrue("K7QM4X".equals(ReferralCodes.normalise(" k7q-m4x ")), "a typed code is read in any case, without spaces or dashes");
            h.assertTrue(ReferralCodes.normalise("K7QM40") == null && ReferralCodes.normalise("K7QM4") == null && ReferralCodes.normalise("K7QM4XY") == null,
                    "a 0, or the wrong length, is never a code");

            UUID ana = UUID.randomUUID(), bo = UUID.randomUUID();
            ReferralData.get(server).table().startReferralSettings(ReferralSettings.fresh(SINCE));
            ReferralStore.Code first = now(ReferralService.codeFor(server, ana, "Ana_Mod"));
            ReferralStore.Code again = now(ReferralService.codeFor(server, ana, "Ana_Mod"));
            ReferralStore.Code other = now(ReferralService.codeFor(server, bo, "Bo"));
            h.assertTrue(first != null && first.equals(again) && first.name().equals("Ana_Mod"), "a player's code is made the first time and kept (D1002): " + first + " " + again);
            h.assertTrue(other != null && !other.code().equals(first.code()), "two players never share a code");
            ReferralTable t = ReferralData.get(server).table();
            h.assertFalse(t.insertReferralCode(new ReferralStore.Code(UUID.randomUUID(), "Cy", first.code(), 1)), "a code another player has is refused by the store");
            ReferralStore.Code fresh = now(ReferralService.newCode(server, ana));
            h.assertTrue(fresh != null && !fresh.code().equals(first.code()) && ReferralCodes.valid(fresh.code()), "NEW CODE gives a different code: " + fresh);
            h.assertTrue(t.referralCodeByText(first.code()) == null && t.referralCodeByText(fresh.code()).player().equals(ana), "the old code stops working at once (D1002)");
            h.assertTrue(now(ReferralService.newCode(server, UUID.randomUUID())) == null, "NEW CODE for a player who never had one makes nothing");
            ReferralTable loaded = ReferralTable.load(t.save());
            h.assertTrue(loaded.referralCode(ana).equals(t.referralCode(ana)) && loaded.referralCode(bo).equals(other)
                    && loaded.loadReferralSettings() != null && loaded.loadReferralSettings().equals(t.loadReferralSettings()), "the world's save keeps codes and settings");
        } finally {
            reset(server);
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void only_players_new_to_the_network_are_asked(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        List<Object> sent = new ArrayList<>();
        List<UUID> passed = new ArrayList<>();
        ServerPlayer fresh = TestPlayers.mockServerPlayer(h), old = TestPlayers.mockServerPlayer(h), unknown = TestPlayers.mockServerPlayer(h),
                late = TestPlayers.mockServerPlayer(h);
        Set<Feature> switches = Switches.all();
        try {
            start(server, sent, passed);
            PlayersData.get(server).add(joined(fresh, SINCE + 1000));
            PlayersData.get(server).add(joined(old, SINCE - 60_000));
            ReferralService.afterRules(fresh);
            ReferralAskPacket ask = last(sent);
            h.assertTrue(ask != null && ask.step() == ReferralAskPacket.Step.ASK && ask.tries() == 5 && ask.minutes() == 90,
                    "a player whose first join is after referrals began is asked, 5 tries, 1 h 30 m: " + ask);
            h.assertTrue(ReferralService.isAsking(fresh.getUUID()) && RulesService.busy(fresh.getUUID()) && passed.isEmpty(),
                    "they are held at the question, other popups wait, and the tutorial offer has not come");
            ReferralStore.Referral r = row(server, fresh.getUUID());
            h.assertTrue(r != null && r.state() == ReferralStore.State.ASKING && r.tries() == 5 && r.name().equals(fresh.getGameProfile().getName()),
                    "their row is made, asking: " + r);
            ReferralService.afterRules(old);
            h.assertTrue(of(sent, ReferralAskPacket.class).size() == 1 && passed.contains(old.getUUID()) && row(server, old.getUUID()) == null,
                    "a player who joined before referrals began is never asked, and goes straight on");
            // nobody on the counter's list: new only while the counter runs
            Switches.set(java.util.EnumSet.of(Feature.PLAYERS));
            ReferralService.afterRules(unknown);
            h.assertTrue(passed.contains(unknown.getUUID()) && row(server, unknown.getUUID()) == null, "with the player counter off nobody counts as new");
            Switches.set(switches);
            // referrals turned off
            ReferralTable t = ReferralData.get(server).table();
            t.saveReferralSettings(t.loadReferralSettings().withOn(false).withRevision(SINCE + 1));
            PlayersData.get(server).add(joined(late, SINCE + 2000));
            ReferralService.afterRules(late);
            h.assertTrue(passed.contains(late.getUUID()) && row(server, late.getUUID()) == null, "with referrals off nobody is asked");
        } finally {
            Switches.set(switches);
            for (ServerPlayer p : List.of(fresh, old, unknown, late)) {
                PlayersData.get(server).remove(p.getUUID());
                ReferralService.forget(p.getUUID());
            }
            reset(server);
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void a_code_nobody_has_costs_a_try_and_the_fifth_closes_as_no_code(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        List<Object> sent = new ArrayList<>();
        List<UUID> passed = new ArrayList<>();
        ServerPlayer p = TestPlayers.mockServerPlayer(h);
        try {
            start(server, sent, passed);
            PlayersData.get(server).add(joined(p, SINCE + 1000));
            ReferralStore.Code own = now(ReferralService.codeFor(server, p.getUUID(), p.getGameProfile().getName()));
            ReferralService.afterRules(p);
            h.assertTrue(answer(p, ReferralAnswerPacket.Action.ENTER, own.code()) == ReferralService.Outcome.WRONG, "a player's own code never goes in");
            ReferralAskPacket wrong = last(sent);
            h.assertTrue(wrong.step() == ReferralAskPacket.Step.WRONG && wrong.tries() == 4, "the card says so with 4 tries left: " + wrong);
            h.assertTrue(row(server, p.getUUID()).tries() == 4, "the tries left are kept with the row");
            h.assertTrue(answer(p, ReferralAnswerPacket.Action.ENTER, "K7QM40") == ReferralService.Outcome.WRONG, "a code with a 0 is nobody's (a try)");
            h.assertTrue(answer(p, ReferralAnswerPacket.Action.PLAY, "") == ReferralService.Outcome.WAIT, "START PLAYING before a code went in is ignored");
            answer(p, ReferralAnswerPacket.Action.ENTER, "ZZZZZZ");
            h.assertTrue(answer(p, ReferralAnswerPacket.Action.ENTER, "YYYYYY") == ReferralService.Outcome.WRONG && ReferralService.triesForTests(p.getUUID()) == 1,
                    "four wrong: one try left");
            h.assertTrue(answer(p, ReferralAnswerPacket.Action.ENTER, "XXXXXX") == ReferralService.Outcome.LAST_TRY, "the fifth wrong try ends the question");
            h.assertTrue(!ReferralService.isAsking(p.getUUID()) && last(sent).step() == ReferralAskPacket.Step.CLOSE && passed.contains(p.getUUID()),
                    "the card closes as NO CODE and the tutorial offer comes next");
            h.assertTrue(row(server, p.getUUID()).state() == ReferralStore.State.NONE, "the row says no code (one can still be entered later, D1004)");
            h.assertTrue(answer(p, ReferralAnswerPacket.Action.ENTER, "ABCDEF") == ReferralService.Outcome.NOT_ASKED, "an answer after the card closed does nothing");
            passed.clear();
            ReferralService.afterRules(p);
            h.assertTrue(!ReferralService.isAsking(p.getUUID()) && passed.contains(p.getUUID()), "a player who answered is not asked again at the next login");
        } finally {
            PlayersData.get(server).remove(p.getUUID());
            ReferralService.forget(p.getUUID());
            reset(server);
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void a_code_goes_in_and_start_playing_lets_the_tutorial_offer_come(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        List<Object> sent = new ArrayList<>();
        List<UUID> passed = new ArrayList<>();
        ServerPlayer p = TestPlayers.mockServerPlayer(h), q = TestPlayers.mockServerPlayer(h);
        UUID ana = UUID.randomUUID();
        try {
            start(server, sent, passed);
            PlayersData.get(server).add(joined(p, SINCE + 1000));
            PlayersData.get(server).add(joined(q, SINCE + 1000));
            ReferralStore.Code code = now(ReferralService.codeFor(server, ana, "Ana_Mod"));
            ReferralService.afterRules(p);
            answer(p, ReferralAnswerPacket.Action.ENTER, "ZZZZZZ");
            String typed = code.code().toLowerCase(java.util.Locale.ROOT).substring(0, 3) + "-" + code.code().substring(3);
            h.assertTrue(answer(p, ReferralAnswerPacket.Action.ENTER, typed) == ReferralService.Outcome.TAKEN, "the referrer's code goes in, typed in any case with a dash");
            ReferralAskPacket taken = last(sent);
            h.assertTrue(taken.step() == ReferralAskPacket.Step.TAKEN && taken.takenBy().equals("Ana_Mod") && taken.code().equals(code.code()),
                    "the card names whose code it is (R1): " + taken);
            ReferralStore.Referral r = row(server, p.getUUID());
            h.assertTrue(r.state() == ReferralStore.State.PLAYING && ana.equals(r.referrer()) && r.referrerName().equals("Ana_Mod") && r.code().equals(code.code())
                    && r.usedAt() == SINCE + 10_000 && r.minutes() == 0, "the row is playing toward the hours, with the referrer and code: " + r);
            h.assertTrue(ReferralService.isAsking(p.getUUID()) && passed.isEmpty(), "the card waits for START PLAYING, the player still held");
            h.assertTrue(answer(p, ReferralAnswerPacket.Action.ENTER, code.code()) == ReferralService.Outcome.WAIT, "another code after one went in is ignored");
            h.assertTrue(answer(p, ReferralAnswerPacket.Action.PLAY, "") == ReferralService.Outcome.PLAYING, "START PLAYING closes it");
            h.assertTrue(!ReferralService.isAsking(p.getUUID()) && passed.contains(p.getUUID()) && last(sent).step() == ReferralAskPacket.Step.CLOSE,
                    "and the tutorial offer comes as usual");
            // NO CODE straight away
            ReferralService.afterRules(q);
            h.assertTrue(answer(q, ReferralAnswerPacket.Action.NO_CODE, "") == ReferralService.Outcome.NO_CODE, "NO CODE is taken");
            h.assertTrue(row(server, q.getUUID()).state() == ReferralStore.State.NONE && passed.contains(q.getUUID()) && !ReferralService.isAsking(q.getUUID()),
                    "the row says no code and the tutorial offer comes");
            h.assertFalse(ReferralData.get(server).table().useReferralCode(p.getUUID(), ana, "Ana_Mod", code.code(), 1, 90),
                    "a referral already playing takes no second code");
        } finally {
            for (ServerPlayer x : List.of(p, q)) {
                PlayersData.get(server).remove(x.getUUID());
                ReferralService.forget(x.getUUID());
            }
            reset(server);
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void a_player_who_logs_out_at_the_question_is_asked_again_with_the_tries_left(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        List<Object> sent = new ArrayList<>();
        List<UUID> passed = new ArrayList<>();
        ServerPlayer p = TestPlayers.mockServerPlayer(h);
        try {
            start(server, sent, passed);
            PlayersData.get(server).add(joined(p, SINCE + 1000));
            ReferralService.afterRules(p);
            answer(p, ReferralAnswerPacket.Action.ENTER, "ZZZZZZ");
            answer(p, ReferralAnswerPacket.Action.ENTER, "YYYYYY");
            RulesService.forget(p.getUUID()); // what their logout does
            h.assertFalse(ReferralService.isAsking(p.getUUID()) || RulesService.busy(p.getUUID()), "a logout forgets the card");
            sent.clear();
            ReferralService.afterRules(p);
            ReferralAskPacket again = last(sent);
            h.assertTrue(again != null && again.step() == ReferralAskPacket.Step.ASK && again.tries() == 3 && ReferralService.triesForTests(p.getUUID()) == 3,
                    "asked again at the next login, with the 3 tries they had left: " + again);
            ReferralService.afterRules(p);
            h.assertTrue(of(sent, ReferralAskPacket.class).size() == 2 && passed.isEmpty(), "the rules asked again while the card is up: the card shows once more, nothing else");
        } finally {
            PlayersData.get(server).remove(p.getUUID());
            ReferralService.forget(p.getUUID());
            reset(server);
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void the_question_comes_between_the_rules_and_the_tutorial_offer(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        List<Object> sent = new ArrayList<>();
        ServerPlayer p = TestPlayers.mockServerPlayer(h);
        RuleSet before = RulesService.rules(server);
        try {
            reset(server);
            ReferralData.get(server).table().startReferralSettings(ReferralSettings.fresh(SINCE));
            TutorialService.clearForTests(server);
            TutorialService.useClockForTests(() -> SINCE);
            TutorialRunner.useForTests(() -> SINCE + 10_000, (pl, o) -> sent.add(o));
            ReferralService.useForTests(() -> SINCE + 10_000, (pl, o) -> sent.add(o), TutorialRunner::afterRules); // the real order
            TutorialPopup pop = new TutorialPopup(TutorialPopup.Size.FULL, true, 8, TutorialPopup.DEFAULT_BACKGROUND, TutorialPopup.Placement.DEFAULT,
                    List.of(new TutorialPopup.Box(0, 0, 6, 2, TutorialPopup.Kind.TEXT, TutorialText.of("Hi"), TutorialPopup.Image.NONE, 0)),
                    List.of(TutorialPopup.Button.of("End", TutorialPopup.Job.END)));
            String id = TutorialService.create(server, null, "Console", "Welcome").tutorial().id();
            TutorialService.editDraft(server, null, "Console", id, t -> t.withStart(Tutorial.Start.FIRST_JOIN).withOffer("Want a tour?")
                    .withPoints(List.of(new Tutorial.Point(0, "Hello", "", 0, 0, Tutorial.Place.NONE, pop))));
            TutorialService.publish(server, null, "Console", id);
            PlayersData.get(server).add(joined(p, SINCE + 1000));

            RuleSet set = RulesService.edit(server, s -> s.withRules(List.of(new RuleSet.Rule("Be kind", ""))));
            TutorialRunner.joinForTests(p);
            RulesService.login(p);
            RulesService.settled(p);
            h.assertTrue(RulesService.isHeld(p.getUUID()) && of(sent, ReferralAskPacket.class).isEmpty(), "first the rules: no question while they hold the player");
            h.assertTrue(RulesService.answer(p, new RulesAnswerPacket(RulesAnswerPacket.Action.AGREE, set.version(), set.revision(), List.of(0))) == RulesService.Outcome.AGREED, "AGREE");
            h.assertTrue(ReferralService.isAsking(p.getUUID()) && !of(sent, ReferralAskPacket.class).isEmpty() && of(sent, TutorialOfferPacket.class).isEmpty(),
                    "then the code question, and the tutorial offer waits for it: " + sent);
            answer(p, ReferralAnswerPacket.Action.NO_CODE, "");
            TutorialOfferPacket offer = of(sent, TutorialOfferPacket.class).isEmpty() ? null : of(sent, TutorialOfferPacket.class).get(0);
            h.assertTrue(offer != null && offer.tutorial().equals(id), "then the tutorial offer (D722): " + sent);
            int askAt = -1, offerAt = -1;
            for (int i = 0; i < sent.size(); i++) {
                if (sent.get(i) instanceof ReferralAskPacket && askAt < 0) {
                    askAt = i;
                }
                if (sent.get(i) instanceof TutorialOfferPacket) {
                    offerAt = i;
                }
            }
            h.assertTrue(askAt >= 0 && askAt < offerAt, "in that order");

            // with no rules to agree to, the question comes straight after login
            RulesService.forget(p.getUUID());
            RulesService.edit(server, s -> s.withRules(List.of()));
            ServerPlayer q = TestPlayers.mockServerPlayer(h);
            PlayersData.get(server).add(joined(q, SINCE + 1000));
            try {
                RulesService.login(q);
                RulesService.settled(q);
                h.assertTrue(ReferralService.isAsking(q.getUUID()) && !RulesService.isHeld(q.getUUID()), "nothing to agree to: the question comes at once");
            } finally {
                RulesService.forget(q.getUUID());
                PlayersData.get(server).remove(q.getUUID());
            }
        } finally {
            RulesService.forget(p.getUUID());
            RulesService.edit(server, s -> s.withRules(before.rules()));
            PlayersData.get(server).remove(p.getUUID());
            TutorialService.useRealClock();
            TutorialService.clearForTests(server);
            TutorialRunner.useReal();
            TutorialRunner.clearForTests(server);
            reset(server);
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void two_servers_on_one_database_share_codes_settings_and_referrals(GameTestHelper h) throws Exception {
        MinecraftServer server = h.getLevel().getServer();
        List<Object> sent = new ArrayList<>();
        List<UUID> passed = new ArrayList<>();
        MemoryBackend db = new MemoryBackend();
        Storage alpha = Storage.startWith(server, db, "alpha"), beta = Storage.startWith(server, db, "beta");
        ServerPlayer p = TestPlayers.mockServerPlayer(h), q = TestPlayers.mockServerPlayer(h);
        UUID ana = UUID.randomUUID();
        try {
            reset(server);
            ReferralService.useForTests(() -> SINCE + 10_000, (pl, o) -> sent.add(o), pl -> passed.add(pl.getUUID()));
            alpha.drain();
            beta.drain();
            // one start for the network
            ReferralSettings a = db.startReferralSettings(ReferralSettings.fresh(SINCE));
            ReferralSettings b = db.startReferralSettings(ReferralSettings.fresh(SINCE + 5000));
            h.assertTrue(a.sinceMs() == SINCE && b.equals(a), "the second server takes the network's start, not its own: " + b);
            // codes: one per player, the same on both servers
            Storage.useForTests(alpha);
            CompletableFuture<ReferralStore.Code> onAlpha = ReferralService.codeFor(server, ana, "Ana_Mod");
            alpha.drain();
            Storage.useForTests(beta);
            CompletableFuture<ReferralStore.Code> onBeta = ReferralService.codeFor(server, ana, "Ana_Mod");
            beta.drain();
            h.assertTrue(now(onAlpha) != null && now(onAlpha).equals(now(onBeta)), "a player's code is the same on every server: " + now(onAlpha) + " " + now(onBeta));
            // the question on beta, for a player beta's table knows as new
            db.insertPlayer(joined(p, SINCE + 1000));
            db.insertPlayer(joined(q, SINCE - 1000));
            ReferralService.afterRules(p);
            ReferralService.afterRules(q);
            h.assertTrue(RulesService.busy(p.getUUID()) && !ReferralService.isAsking(p.getUUID()), "while the table is read, other popups wait");
            beta.drain();
            h.assertTrue(ReferralService.isAsking(p.getUUID()) && !ReferralService.isAsking(q.getUUID()) && passed.contains(q.getUUID()),
                    "the network's first-join list decides who is new");
            h.assertTrue(db.referral(p.getUUID()) != null && db.referral(p.getUUID()).state() == ReferralStore.State.ASKING, "the row is in the network's table");
            long noticesBefore = db.latestNoticeId();
            CompletableFuture<ReferralService.Outcome> took = ReferralService.answer(p, new ReferralAnswerPacket(ReferralAnswerPacket.Action.ENTER, now(onAlpha).code()));
            h.assertTrue(answer(p, ReferralAnswerPacket.Action.ENTER, "ZZZZZZ") == ReferralService.Outcome.WAIT, "a second answer while one is checked waits");
            beta.drain();
            h.assertTrue(took.getNow(null) == ReferralService.Outcome.TAKEN && db.referral(p.getUUID()).state() == ReferralStore.State.PLAYING, "the code goes in on the network's table");
            List<StorageBackend.Notice> notices = db.fetchNoticesAfter(noticesBefore, 100);
            h.assertTrue(notices.stream().anyMatch(n -> n.kind().equals(ReferralService.KIND_USED) && n.payload().startsWith(ana.toString())),
                    "the referrer is told on whichever server they are (D1012): " + notices);
            // the guarded change: a second server cannot put another code in
            h.assertFalse(db.useReferralCode(p.getUUID(), UUID.randomUUID(), "Other", "ABCDEF", SINCE + 20_000, 90), "a referral playing takes no other code from another server");
            // NEW CODE on alpha: the old code is nobody's on beta too
            Storage.useForTests(alpha);
            CompletableFuture<ReferralStore.Code> renewed = ReferralService.newCode(server, ana);
            alpha.drain();
            h.assertTrue(now(renewed) != null && db.referralCodeByText(now(onAlpha).code()) == null && db.referralCodeByText(now(renewed).code()).player().equals(ana),
                    "NEW CODE: the old code stops working across the network");
            // the database down: the player goes on, and is asked at the next login
            ServerPlayer r = TestPlayers.mockServerPlayer(h);
            db.insertPlayer(joined(r, SINCE + 1000));
            db.setFailing(true);
            ReferralService.afterRules(r);
            alpha.drain();
            h.assertTrue(passed.contains(r.getUUID()) && !ReferralService.busy(r.getUUID()), "with the database down the question is skipped this time");
            db.setFailing(false);
        } finally {
            ReferralService.forget(p.getUUID());
            ReferralService.forget(q.getUUID());
            reset(server);
        }
        h.succeed();
    }
}
