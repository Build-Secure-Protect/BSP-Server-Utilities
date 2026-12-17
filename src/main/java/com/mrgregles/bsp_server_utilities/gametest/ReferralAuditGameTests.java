package com.mrgregles.bsp_server_utilities.gametest;

import com.mrgregles.bsp_server_utilities.BSPServerUtilities;
import com.mrgregles.bsp_server_utilities.api.ReferralEvent;
import com.mrgregles.bsp_server_utilities.network.PerksViewPacket;
import com.mrgregles.bsp_server_utilities.network.ReferralAnswerPacket;
import com.mrgregles.bsp_server_utilities.network.RewardCard;
import com.mrgregles.bsp_server_utilities.players.Joined;
import com.mrgregles.bsp_server_utilities.referral.Perks;
import com.mrgregles.bsp_server_utilities.referral.ReferralAdmin;
import com.mrgregles.bsp_server_utilities.referral.ReferralData;
import com.mrgregles.bsp_server_utilities.referral.ReferralPayout;
import com.mrgregles.bsp_server_utilities.referral.ReferralReward;
import com.mrgregles.bsp_server_utilities.referral.ReferralRewards;
import com.mrgregles.bsp_server_utilities.referral.ReferralService;
import com.mrgregles.bsp_server_utilities.referral.ReferralSettings;
import com.mrgregles.bsp_server_utilities.referral.ReferralStore;
import com.mrgregles.bsp_server_utilities.referral.ReferralStore.Claim;
import com.mrgregles.bsp_server_utilities.referral.ReferralStore.Referral;
import com.mrgregles.bsp_server_utilities.referral.ReferralStore.State;
import com.mrgregles.bsp_server_utilities.referral.ReferralTable;
import com.mrgregles.bsp_server_utilities.storage.MemoryBackend;
import com.mrgregles.bsp_server_utilities.storage.Storage;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * The fixes from the audit of referrals (SU-241): a payout and its stacks go together, and one that fails spares the
 * others; the handover keeps what it paid, for the popups, and one never made is finished later by any server, once; a
 * take waits for the inventory's restore, and stacks for a player who left stay owed; a check or a code from an earlier
 * login never spoils the next, and a code that goes in as the player leaves is still told and posted; the card closes
 * when referrals are turned off; a wrong late code makes the next wait, and the screen isn't read more than twice a
 * second; SAVE keeps the server's own copy of a stack.
 */
@GameTestHolder(BSPServerUtilities.MODID)
@PrefixGameTestTemplate(false)
public class ReferralAuditGameTests {
    private static final String EMPTY = SetupGameTests.EMPTY;
    private static final long SINCE = 1_800_000_000_000L;
    private static final ReferralReward REF = new ReferralReward(List.of("aXRlbTE"), 500, 50, "starter"), NEW = new ReferralReward(List.of("aXRlbTI"), 250, 0, "");

    private static void reset(MinecraftServer server) {
        Storage.useForTests(null);
        ReferralService.useReal();
        ReferralPayout.useReal();
        ReferralRewards.useReal();
        Perks.resetForTests();
        ReferralData.get(server).clear();
    }

    private static ReferralTable start(MinecraftServer server, AtomicLong clock, List<Object> sent, int minutes) {
        reset(server);
        ReferralTable t = ReferralData.get(server).table();
        t.startReferralSettings(ReferralSettings.fresh(SINCE).withMinutes(minutes).withRewards(REF, NEW));
        ReferralService.useForTests(clock::get, (p, o) -> sent.add(o), p -> {
        });
        ReferralPayout.useForTests((s, p) -> {
        });
        return t;
    }

    private static Referral playing(UUID id, UUID referrer, int minutes) {
        return new Referral(id, "Pixl", referrer, "Ana_Mod", "R4TN8W", SINCE, SINCE, minutes, State.PLAYING, 5, 0, "", "");
    }

    private static <T> T now(CompletableFuture<T> f) {
        return f.getNow(null);
    }

    /** Pieces and the kit paid, RankUp's points not (its mod missing where it paid), though this server would list them. */
    private static final class Gifts implements ReferralRewards.Gifts {
        final AtomicInteger calls = new AtomicInteger();

        public boolean pieces(MinecraftServer server, UUID player, long pieces, String reason) {
            calls.incrementAndGet();
            return true;
        }

        public boolean points(MinecraftServer server, UUID player, long points, String reason) {
            calls.incrementAndGet();
            return false;
        }

        public boolean kit(MinecraftServer server, UUID player, String kit) {
            calls.incrementAndGet();
            return true;
        }

        public boolean hasPieces() {
            return true;
        }

        public boolean hasPoints() {
            return true;
        }

        public boolean hasKits() {
            return true;
        }

        public String kitName(MinecraftServer server, String kit) {
            return "Starter";
        }
    }

    @GameTest(template = EMPTY)
    public void a_payout_and_its_stacks_go_together_and_one_that_fails_spares_the_rest(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        UUID ana = UUID.randomUUID(), x = UUID.randomUUID(), y = UUID.randomUUID(), z = UUID.randomUUID();
        try {
            ReferralTable t = start(server, new AtomicLong(SINCE + 60_000), new ArrayList<>(), 2);
            for (UUID id : List.of(x, y, z)) {
                t.putReferral(playing(id, ana, 2));
            }
            ReferralStore failsForY = (ReferralStore) Proxy.newProxyInstance(ReferralStore.class.getClassLoader(), new Class<?>[]{ReferralStore.class}, (proxy, m, args) -> {
                if (m.getName().equals("payReferral") && y.equals(args[0])) {
                    throw new java.sql.SQLException("Deadlock found when trying to get lock");
                }
                try {
                    return m.invoke(t, args);
                } catch (InvocationTargetException e) {
                    throw e.getCause();
                }
            });
            List<ReferralPayout.Paid> paid = ReferralPayout.payDue(failsForY, List.of(x, y, z), t.loadReferralSettings(), SINCE + 60_000);
            h.assertTrue(paid.size() == 2 && paid.get(0).player().equals(x) && paid.get(1).player().equals(z), "the two that paid are still announced: " + paid);
            h.assertTrue(t.referral(y).state() == State.PLAYING, "the one that failed stays playing, for a later minute");
            h.assertTrue(t.referralClaimsOf(ana, SINCE + 60_000).size() == 2 && t.referralClaimsOf(x, SINCE + 60_000).size() == 1
                    && t.referralClaimsOf(y, SINCE + 60_000).isEmpty(), "each payout made its stacks with it, the failed one none");
            h.assertTrue(t.referralHanded(x) == 0 && t.referralHanded(y) == -1, "a payout starts not handed over");
        } finally {
            reset(server);
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void the_handover_keeps_what_it_paid_and_one_never_made_is_finished_once(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        AtomicLong clock = new AtomicLong(SINCE + 3_600_000);
        ServerPlayer x = TestPlayers.mockServerPlayer(h), w = TestPlayers.mockServerPlayer(h);
        UUID ana = UUID.randomUUID(), late = UUID.randomUUID(), recent = UUID.randomUUID();
        Gifts gifts = new Gifts();
        List<ReferralEvent> heard = new ArrayList<>();
        Consumer<ReferralEvent.Paid> listener = heard::add;
        MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, ReferralEvent.Paid.class, listener);
        try {
            ReferralTable t = start(server, clock, new ArrayList<>(), 2);
            ReferralRewards.useForTests(gifts);
            t.putReferral(playing(x.getUUID(), ana, 1));
            ReferralPayout.countMinute(server, List.of(x));
            int handed = t.referralHanded(x.getUUID());
            int expect = ReferralStore.HANDED_DONE | ReferralStore.HANDED_REFERRER * (ReferralStore.HANDED_PIECES | ReferralStore.HANDED_KIT)
                    | ReferralStore.HANDED_NEW * ReferralStore.HANDED_PIECES;
            h.assertTrue(handed == expect, "the handover keeps what it paid (pieces and the kit, not the points): " + handed + " not " + expect);
            RewardCard card = ReferralRewards.popupCard(server, t.referral(x.getUUID()), ReferralStore.SIDE_REFERRER, List.of(), 2, handed);
            h.assertTrue(card.pieces() == 500 && card.points() == 0 && card.kit().equals("Starter"),
                    "the popup lists what was paid, not what this server could pay: " + card);
            h.assertTrue(heard.size() == 1 && gifts.calls.get() == 4, "one Paid, and each part tried once (pieces, points and kit, then pieces)");
            // one paid 10 minutes ago and never handed over (its server stopped), one paid a minute ago (its server is at it)
            t.putReferral(playing(late, ana, 2));
            t.putReferral(playing(recent, ana, 2));
            String kept = t.loadReferralSettings().rewardsNow();
            t.payReferral(late, ana, 2, clock.get() - 600_000, kept, 0, 0, List.of());
            t.payReferral(recent, ana, 2, clock.get() - 60_000, kept, 0, 0, List.of());
            ReferralPayout.countMinute(server, List.of(w));
            h.assertTrue(t.referralHanded(late) == (expect) && t.referralHanded(recent) == 0, "a payout late by 5 minutes is handed over by a server counting a minute; a recent one waits");
            h.assertTrue(gifts.calls.get() == 8 && heard.size() == 2, "its parts and its Paid, once");
            clock.addAndGet(600_000);
            ReferralPayout.countMinute(server, List.of(w));
            h.assertTrue(gifts.calls.get() == 12 && t.referralHanded(recent) == expect && heard.size() == 3, "the other, once late too");
            ReferralPayout.countMinute(server, List.of(w));
            h.assertTrue(gifts.calls.get() == 12 && heard.size() == 3, "never twice");
            h.assertFalse(t.claimReferralHandover(late), "a handover is taken on once only");
        } finally {
            MinecraftForge.EVENT_BUS.unregister(listener);
            reset(server);
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void a_take_waits_for_the_restore_and_a_player_who_left_keeps_the_stacks_owed(GameTestHelper h) throws Exception {
        MinecraftServer server = h.getLevel().getServer();
        MemoryBackend db = new MemoryBackend();
        Storage alpha = Storage.startWith(server, db, "alpha");
        ServerPlayer p = TestPlayers.mockServerPlayer(h), q = TestPlayers.mockServerPlayer(h);
        long at = SINCE + 60_000;
        String diamonds = ReferralRewards.encode(new ItemStack(Items.DIAMOND, 3));
        try {
            start(server, new AtomicLong(at), new ArrayList<>(), 2);
            alpha.drain();
            Storage.useForTests(alpha);
            for (ServerPlayer x : List.of(p, q)) {
                db.insertReferralClaims(List.of(new Claim(0, x.getUUID(), x.getUUID(), ReferralStore.SIDE_NEW, diamonds, at, at + ReferralRewards.KEEP_MS)));
            }
            long pid = db.referralClaimsOf(p.getUUID(), at).get(0).id(), qid = db.referralClaimsOf(q.getUUID(), at).get(0).id();
            ReferralRewards.waitForTests(p.getUUID(), 100);
            CompletableFuture<Integer> early = ReferralRewards.take(p, List.of(pid), true);
            alpha.drain();
            h.assertTrue(now(early) == 0 && db.referralClaimsOf(p.getUUID(), at).size() == 1, "before the inventory's restore nothing is taken");
            ReferralRewards.restored(p.getUUID());
            CompletableFuture<Integer> left = ReferralRewards.take(p, List.of(pid), true);
            p.disconnect(); // logs out while the take is in the database
            alpha.drain();
            h.assertTrue(now(left) == 0 && p.getInventory().countItem(Items.DIAMOND) == 0, "nothing goes to a player who left");
            List<Claim> owed = db.referralClaimsOf(p.getUUID(), at);
            h.assertTrue(owed.size() == 1 && owed.get(0).item().equals(diamonds) && owed.get(0).expiresAt() == at + ReferralRewards.KEEP_MS,
                    "the stack is owed again, whole, with its days: " + owed);
            CompletableFuture<Integer> taken = ReferralRewards.take(q, List.of(qid), true);
            alpha.drain();
            h.assertTrue(now(taken) == 1 && q.getInventory().countItem(Items.DIAMOND) == 3 && db.referralClaimsOf(q.getUUID(), at).isEmpty(), "a player still here takes it");
        } finally {
            Storage.useForTests(null);
            ReferralRewards.useReal();
            reset(server);
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void an_earlier_login_never_spoils_the_next_and_a_code_in_as_the_player_leaves_is_told(GameTestHelper h) throws Exception {
        MinecraftServer server = h.getLevel().getServer();
        MemoryBackend db = new MemoryBackend();
        Storage alpha = Storage.startWith(server, db, "alpha");
        ServerPlayer first = TestPlayers.mockServerPlayer(h), q = TestPlayers.mockServerPlayer(h);
        UUID ana = UUID.randomUUID();
        List<UUID> passed = new ArrayList<>();
        List<ReferralEvent> heard = new ArrayList<>();
        Consumer<ReferralEvent.Used> listener = heard::add;
        MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, ReferralEvent.Used.class, listener);
        try {
            reset(server);
            ReferralService.useForTests(() -> SINCE + 10_000, (pl, o) -> {
            }, pl -> passed.add(pl.getUUID()));
            alpha.drain();
            db.startReferralSettings(ReferralSettings.fresh(SINCE));
            Storage.useForTests(alpha);
            for (ServerPlayer x : List.of(first, q)) {
                db.insertPlayer(new Joined(x.getUUID(), x.getGameProfile().getName(), SINCE + 1000, "alpha"));
            }
            // a quick logout and login while the first login's check is still in the database
            ReferralService.afterRules(first);
            ReferralService.forget(first.getUUID());
            ServerPlayer second = TestPlayers.again(h, first);
            ReferralService.afterRules(second);
            alpha.drain();
            h.assertTrue(ReferralService.isAsking(first.getUUID()) && ReferralService.triesForTests(first.getUUID()) == 5,
                    "the second login is asked; the first login's late answer is ignored");
            ReferralService.forget(first.getUUID());
            // a code goes in while the player logs out
            CompletableFuture<ReferralStore.Code> code = ReferralService.codeFor(server, ana, "Ana_Mod");
            ReferralService.afterRules(q);
            alpha.drain();
            long before = db.latestNoticeId();
            CompletableFuture<ReferralService.Outcome> out = ReferralService.answer(q, new ReferralAnswerPacket(ReferralAnswerPacket.Action.ENTER, now(code).code()));
            ReferralService.forget(q.getUUID());
            alpha.drain();
            h.assertTrue(now(out) == ReferralService.Outcome.NOT_ASKED && db.referral(q.getUUID()).state() == State.PLAYING, "the code went in");
            h.assertTrue(db.fetchNoticesAfter(before, 100).stream().anyMatch(n -> n.kind().equals(ReferralService.KIND_USED) && n.payload().startsWith(ana.toString()))
                    && heard.size() == 1 && heard.get(0).getPlayer().equals(q.getUUID()), "the referrer is still told (D1012) and Used still posted (D1029)");
        } finally {
            MinecraftForge.EVENT_BUS.unregister(listener);
            ReferralService.forget(first.getUUID());
            ReferralService.forget(q.getUUID());
            reset(server);
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void the_card_closes_as_no_code_when_referrals_are_turned_off(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        ServerPlayer p = TestPlayers.mockServerPlayer(h);
        UUID ana = UUID.randomUUID();
        List<UUID> passed = new ArrayList<>();
        try {
            reset(server);
            ReferralTable t = ReferralData.get(server).table();
            t.startReferralSettings(ReferralSettings.fresh(SINCE));
            ReferralService.useForTests(() -> SINCE + 10_000, (pl, o) -> {
            }, pl -> passed.add(pl.getUUID()));
            com.mrgregles.bsp_server_utilities.players.PlayersData.get(server).add(new Joined(p.getUUID(), p.getGameProfile().getName(), SINCE + 1000, "alpha"));
            String code = now(ReferralService.codeFor(server, ana, "Ana_Mod")).code();
            ReferralService.afterRules(p);
            h.assertTrue(ReferralService.isAsking(p.getUUID()), "asked");
            t.saveReferralSettings(t.loadReferralSettings().withOn(false).withRevision(SINCE + 1));
            h.assertTrue(now(ReferralService.answer(p, new ReferralAnswerPacket(ReferralAnswerPacket.Action.ENTER, code))) == ReferralService.Outcome.NO_CODE,
                    "a code entered after referrals were turned off closes the card");
            h.assertTrue(!ReferralService.isAsking(p.getUUID()) && passed.contains(p.getUUID()) && t.referral(p.getUUID()).state() == State.NONE,
                    "the row says no code, and the tutorial offer comes");
        } finally {
            com.mrgregles.bsp_server_utilities.players.PlayersData.get(server).remove(p.getUUID());
            ReferralService.forget(p.getUUID());
            reset(server);
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void a_wrong_late_code_makes_the_next_wait_and_the_screen_is_read_at_most_twice_a_second(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        AtomicLong clock = new AtomicLong(SINCE + 60_000);
        List<Object> sent = new ArrayList<>();
        ServerPlayer p = TestPlayers.mockServerPlayer(h);
        UUID ana = UUID.randomUUID();
        try {
            ReferralTable t = start(server, clock, sent, 90);
            String code = now(ReferralService.codeFor(server, ana, "Ana_Mod")).code();
            t.putReferral(new Referral(p.getUUID(), p.getGameProfile().getName(), null, "", "", SINCE, 0, 5, State.NONE, 0, 0, "", ""));
            h.assertTrue(now(Perks.useLate(p, "ZZZZZZ")).late() == Perks.Late.WRONG, "a code nobody has");
            h.assertTrue(now(Perks.useLate(p, code)).late() == Perks.Late.WAIT, "the next, at once, waits");
            clock.addAndGet(Perks.WRONG_WAIT_MS - 1);
            h.assertTrue(now(Perks.useLate(p, code)).late() == Perks.Late.WAIT, "until " + Perks.WRONG_WAIT_MS + " ms have passed");
            clock.addAndGet(1);
            h.assertTrue(now(Perks.useLate(p, code)).late() == Perks.Late.TAKEN, "then it is checked");
            sent.clear();
            Perks.openAsked(p, Perks.Page.REFERRALS);
            Perks.openAsked(p, Perks.Page.REFERRALS);
            h.assertTrue(sent.stream().filter(o -> o instanceof PerksViewPacket).count() == 1, "the screen asked for twice at once is read once");
            clock.addAndGet(Perks.OPEN_GAP_MS);
            Perks.openAsked(p, Perks.Page.REWARDS);
            h.assertTrue(sent.stream().filter(o -> o instanceof PerksViewPacket).count() == 2, "and again half a second later");
        } finally {
            ReferralService.forget(p.getUUID());
            reset(server);
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void save_keeps_the_servers_own_copy_of_a_new_stack(GameTestHelper h) throws Exception {
        CompoundTag tag = new ItemStack(Items.DIAMOND, 2).save(new CompoundTag());
        tag.putString("Smuggled", "x".repeat(1000));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        NbtIo.write(tag, new DataOutputStream(bytes));
        String sent = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes.toByteArray());
        String kept = "aXRlbTE";
        ReferralReward r = ReferralAdmin.ownCopies(new ReferralReward(List.of(kept, sent), 5, 0, ""), new ArrayList<>(List.of(kept)));
        String own = ReferralRewards.encode(new ItemStack(Items.DIAMOND, 2));
        h.assertTrue(r.items().get(0).equals(kept) && r.items().get(1).equals(own) && r.pieces() == 5,
                "a stack already saved stays as it was; a new one is written from the server's own copy, without the extra bytes");
        h.succeed();
    }
}
