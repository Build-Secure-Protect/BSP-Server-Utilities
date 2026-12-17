package com.mrgregles.bsp_server_utilities.gametest;

import com.mrgregles.bsp_server_utilities.BSPServerUtilities;
import com.mrgregles.bsp_server_utilities.network.PerksViewPacket;
import com.mrgregles.bsp_server_utilities.network.RewardCard;
import com.mrgregles.bsp_server_utilities.network.RewardPopupPacket;
import com.mrgregles.bsp_server_utilities.network.RewardStatePacket;
import com.mrgregles.bsp_server_utilities.referral.Perks;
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
import io.netty.buffer.Unpooled;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Referral rewards handed over (SU-239; owner decisions D1008, D1011, D1012, D1015, D1024): the stacks owed made once
 * with the payout, pieces, points and the kit paid once through the optional mods (and skipped without them), the popup
 * once per payout and side (an offline player gets it at their next login), taking only what fits whole and each stack
 * once, expiry after 30 days, Perks › REWARDS, and two servers on one database. The popup and the gold key need a client.
 */
@GameTestHolder(BSPServerUtilities.MODID)
@PrefixGameTestTemplate(false)
public class ReferralRewardsGameTests {
    private static final String EMPTY = SetupGameTests.EMPTY;
    private static final long SINCE = 1_800_000_000_000L, DAY = 24L * 60 * 60 * 1000;

    /** What the optional mods were asked to pay, and whether they are "here". */
    static final class Gifts implements ReferralRewards.Gifts {
        final List<String> calls = new ArrayList<>();
        final boolean here;

        Gifts(boolean here) {
            this.here = here;
        }

        public boolean pieces(MinecraftServer s, UUID p, long n, String reason) {
            calls.add("pieces " + n + " " + p);
            return here;
        }

        public boolean points(MinecraftServer s, UUID p, long n, String reason) {
            calls.add("points " + n + " " + p);
            return here;
        }

        public boolean kit(MinecraftServer s, UUID p, String kit) {
            calls.add("kit " + kit + " " + p);
            return here;
        }

        public boolean hasPieces() {
            return here;
        }

        public boolean hasPoints() {
            return here;
        }

        public boolean hasKits() {
            return here;
        }

        public String kitName(MinecraftServer s, String kit) {
            return "The " + kit;
        }
    }

    private static ReferralReward forReferrer() {
        return new ReferralReward(List.of(ReferralRewards.encode(new ItemStack(Items.DIAMOND, 5)), ReferralRewards.encode(new ItemStack(Items.GOLD_INGOT, 16))), 500, 50, "starter");
    }

    private static ReferralReward forNew() {
        return new ReferralReward(List.of(ReferralRewards.encode(new ItemStack(Items.APPLE, 3))), 250, 0, "");
    }

    private static void reset(MinecraftServer server) {
        Storage.useForTests(null);
        ReferralService.useReal();
        ReferralPayout.useReal();
        ReferralRewards.useReal();
        ReferralData.get(server).clear();
    }

    private static ReferralTable start(MinecraftServer server, AtomicLong clock, List<Object> sent, Gifts gifts) {
        reset(server);
        ReferralTable t = ReferralData.get(server).table();
        t.startReferralSettings(ReferralSettings.fresh(SINCE).withMinutes(1).withRewards(forReferrer(), forNew()));
        ReferralService.useForTests(clock::get, (p, o) -> sent.add(o), p -> {
        });
        ReferralRewards.useForTests(gifts);
        return t;
    }

    private static Referral playing(UUID player, String name, UUID referrer, String referrerName) {
        return new Referral(player, name, referrer, referrerName, "R4TN8W", SINCE, SINCE, 0, State.PLAYING, 5, 0, "", "");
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

    private static <T> T last(List<Object> sent, Class<T> type) {
        List<T> all = of(sent, type);
        return all.isEmpty() ? null : all.get(all.size() - 1);
    }

    @GameTest(template = EMPTY)
    public void a_payout_makes_the_stacks_owed_and_pays_the_rest_once(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        AtomicLong clock = new AtomicLong(SINCE + 60_000);
        List<Object> sent = new ArrayList<>();
        Gifts gifts = new Gifts(true);
        ServerPlayer p = TestPlayers.mockServerPlayer(h), ana = TestPlayers.mockServerPlayer(h);
        try {
            ReferralTable t = start(server, clock, sent, gifts);
            t.putReferral(playing(p.getUUID(), "Pixl", ana.getUUID(), "Ana_Mod"));
            ReferralPayout.countMinute(server, List.of(p));
            List<Claim> mine = t.referralClaimsOf(ana.getUUID(), clock.get()), theirs = t.referralClaimsOf(p.getUUID(), clock.get());
            h.assertTrue(mine.size() == 2 && theirs.size() == 1, "one claim per stack for each side (D1011): " + mine.size() + " " + theirs.size());
            h.assertTrue(mine.stream().allMatch(c -> c.expiresAt() == clock.get() + ReferralRewards.KEEP_MS && c.referral().equals(p.getUUID())
                    && c.side().equals(ReferralStore.SIDE_REFERRER)), "kept 30 days from the payout, for this referral and side");
            h.assertTrue(ItemStack.isSameItemSameTags(ReferralRewards.stack(mine.get(0).item()), new ItemStack(Items.DIAMOND)) && ReferralRewards.stack(mine.get(0).item()).getCount() == 5,
                    "a stack comes back as it was placed, count and all");
            h.assertTrue(gifts.calls.equals(List.of("pieces 500 " + ana.getUUID(), "points 50 " + ana.getUUID(), "kit starter " + ana.getUUID(), "pieces 250 " + p.getUUID())),
                    "pieces, points and the kit to each side, once (D1008): " + gifts.calls);
            ReferralPayout.countMinute(server, List.of(p));
            h.assertTrue(gifts.calls.size() == 4 && t.referralClaimsOf(ana.getUUID(), clock.get()).size() == 2, "a paid referral pays nothing again");
        } finally {
            reset(server);
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void the_popup_comes_once_per_side_and_waits_for_an_offline_player(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        AtomicLong clock = new AtomicLong(SINCE + 60_000);
        List<Object> sent = new ArrayList<>();
        ServerPlayer p = TestPlayers.mockServerPlayer(h), ana = TestPlayers.mockServerPlayer(h);
        try {
            ReferralTable t = start(server, clock, sent, new Gifts(true));
            t.putReferral(playing(p.getUUID(), "Pixl", ana.getUUID(), "Ana_Mod"));
            ReferralPayout.countMinute(server, List.of(p)); // neither is in the player list here: as if both were away
            h.assertTrue(of(sent, RewardPopupPacket.class).isEmpty(), "nobody here to show it to: it waits");
            ReferralRewards.deliver(p); // their next login, past the rules
            RewardPopupPacket pop = last(sent, RewardPopupPacket.class);
            RewardCard c = pop == null || pop.cards().size() != 1 ? null : pop.cards().get(0);
            h.assertTrue(c != null && !pop.update() && c.side().equals("new") && c.otherName().equals("Ana_Mod") && c.stacks().size() == 1 && c.pieces() == 250
                    && c.points() == 0 && c.kit().isEmpty() && c.minutes() == 1 && c.expiresAt() == clock.get() + ReferralRewards.KEEP_MS,
                    "the new player's popup: their stack, the pieces paid, the hours: " + c);
            RewardStatePacket st = last(sent, RewardStatePacket.class);
            h.assertTrue(st != null && st.stacks() == 1 && st.firstGoneAt() == clock.get() + ReferralRewards.KEEP_MS, "and the key's state: 1 stack");
            ReferralRewards.deliver(p);
            h.assertTrue(of(sent, RewardPopupPacket.class).size() == 1, "the popup is shown once only");
            ReferralRewards.deliver(ana);
            RewardCard r = last(sent, RewardPopupPacket.class).cards().get(0);
            h.assertTrue(r.side().equals("referrer") && r.otherName().equals("Pixl") && r.stacks().size() == 2 && r.pieces() == 500 && r.points() == 50
                    && r.kit().equals("The starter"), "the referrer's popup names the new player, with their own reward (D1012): " + r);

            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            r.encode(buf);
            RewardCard back = RewardCard.decode(buf);
            h.assertTrue(back.referral().equals(r.referral()) && back.stacks().size() == 2 && back.stacks().get(1).id() == r.stacks().get(1).id()
                    && ItemStack.matches(back.stacks().get(0).item(), r.stacks().get(0).item()) && back.kit().equals(r.kit()) && back.pieces() == 500,
                    "a card survives its byte round trip, stacks and all");
        } finally {
            reset(server);
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void without_the_optional_mods_only_the_stacks_are_owed(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        AtomicLong clock = new AtomicLong(SINCE + 60_000);
        List<Object> sent = new ArrayList<>();
        Gifts gifts = new Gifts(false);
        ServerPlayer p = TestPlayers.mockServerPlayer(h), ana = TestPlayers.mockServerPlayer(h);
        try {
            ReferralTable t = start(server, clock, sent, gifts);
            t.putReferral(playing(p.getUUID(), "Pixl", ana.getUUID(), "Ana_Mod"));
            ReferralPayout.countMinute(server, List.of(p));
            h.assertTrue(t.referral(p.getUUID()).state() == State.PAID && t.referralClaimsOf(ana.getUUID(), clock.get()).size() == 2,
                    "the payout and its stacks do not need BSP-Core or RankUp");
            ReferralRewards.deliver(ana);
            RewardCard c = last(sent, RewardPopupPacket.class).cards().get(0);
            h.assertTrue(c.pieces() == 0 && c.points() == 0 && c.kit().isEmpty() && c.stacks().size() == 2, "the popup lists nothing their missing mods could not pay: " + c);
        } finally {
            reset(server);
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void taking_gives_only_what_fits_whole_and_each_stack_once(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        AtomicLong clock = new AtomicLong(SINCE + 60_000);
        List<Object> sent = new ArrayList<>();
        ServerPlayer p = TestPlayers.mockServerPlayer(h), ana = TestPlayers.mockServerPlayer(h);
        try {
            ReferralTable t = start(server, clock, sent, new Gifts(true));
            t.putReferral(playing(p.getUUID(), "Pixl", ana.getUUID(), "Ana_Mod"));
            ReferralPayout.countMinute(server, List.of(p));
            var inv = ana.getInventory();
            for (int i = 0; i < 36; i++) {
                inv.items.set(i, new ItemStack(Items.COBBLESTONE, 64));
            }
            inv.items.set(3, new ItemStack(Items.DIAMOND, 60)); // room for 4 more diamonds only
            inv.items.set(7, ItemStack.EMPTY); // and one free slot
            List<Claim> owed = t.referralClaimsOf(ana.getUUID(), clock.get());
            List<Long> ids = owed.stream().map(Claim::id).toList();
            Integer given = ReferralRewards.take(ana, ids, false).getNow(null);
            h.assertTrue(given != null && given == 1, "the 5 diamonds fit (4 on the stack, 1 in the free slot); the 16 gold then has no room: " + given);
            h.assertTrue(inv.items.get(3).getCount() == 64 && inv.items.get(7).is(Items.DIAMOND) && inv.items.get(7).getCount() == 1, "given into the inventory");
            List<Claim> left = t.referralClaimsOf(ana.getUUID(), clock.get());
            h.assertTrue(left.size() == 1 && ReferralRewards.stack(left.get(0).item()).is(Items.GOLD_INGOT), "what did not fit stays owed, whole");
            RewardPopupPacket upd = last(sent, RewardPopupPacket.class);
            h.assertTrue(upd != null && upd.update() && upd.cards().size() == 1 && upd.cards().get(0).stacks().size() == 1, "the popup is told what is left");
            h.assertTrue(ReferralRewards.take(ana, List.of(ids.get(0)), false).getNow(null) == 0, "a stack already taken is never given again");
            inv.items.set(7, ItemStack.EMPTY);
            ReferralRewards.take(ana, List.of(left.get(0).id()), true);
            h.assertTrue(t.referralClaimsOf(ana.getUUID(), clock.get()).isEmpty() && inv.items.get(7).is(Items.GOLD_INGOT), "with room it comes");
            PerksViewPacket perks = last(sent, PerksViewPacket.class);
            h.assertTrue(perks != null && perks.page() == Perks.Page.REWARDS && perks.rewards().isEmpty(), "from Perks, the REWARDS page comes back, now empty");
            RewardStatePacket st = last(sent, RewardStatePacket.class);
            h.assertTrue(st != null && st.stacks() == 0, "and the key goes back to plain");
            h.assertTrue(ReferralRewards.take(p, List.of(ids.get(0)), false).getNow(null) == 0, "nobody takes another player's stack");
        } finally {
            ana.getInventory().clearContent();
            reset(server);
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void stacks_not_taken_in_30_days_are_gone(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        AtomicLong clock = new AtomicLong(SINCE + 60_000);
        List<Object> sent = new ArrayList<>();
        ServerPlayer p = TestPlayers.mockServerPlayer(h), ana = TestPlayers.mockServerPlayer(h);
        try {
            ReferralTable t = start(server, clock, sent, new Gifts(true));
            t.putReferral(playing(p.getUUID(), "Pixl", ana.getUUID(), "Ana_Mod"));
            ReferralPayout.countMinute(server, List.of(p));
            long paid = clock.get();
            List<Long> ids = t.referralClaimsOf(ana.getUUID(), paid).stream().map(Claim::id).toList();
            PerksViewPacket v = Perks.view(ana, Perks.Page.REWARDS, new Perks.Result(Perks.Late.NONE, "")).getNow(null);
            h.assertTrue(v.rewards().size() == 1 && v.rewards().get(0).stacks().size() == 2 && v.rewards().get(0).otherName().equals("Pixl") && v.rewards().get(0).pieces() == 500,
                    "Perks › REWARDS: a card per paid referral, with what it paid (2d): " + v.rewards());
            clock.set(paid + ReferralRewards.KEEP_MS - 1);
            h.assertTrue(t.referralClaimsOf(ana.getUUID(), clock.get()).size() == 2, "still there on the last day");
            clock.set(paid + ReferralRewards.KEEP_MS);
            h.assertTrue(t.referralClaimsOf(ana.getUUID(), clock.get()).isEmpty(), "gone after 30 days (D1011)");
            ana.getInventory().clearContent();
            h.assertTrue(ReferralRewards.take(ana, ids, false).getNow(null) == 0 && ana.getInventory().isEmpty(), "an expired stack can't be taken");
            h.assertTrue(t.pruneReferralClaims(clock.get()) == 3, "and the hourly prune drops them, both sides' (2 + 1)");
        } finally {
            reset(server);
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void two_servers_give_a_stack_once(GameTestHelper h) throws Exception {
        MinecraftServer server = h.getLevel().getServer();
        AtomicLong clock = new AtomicLong(SINCE + 60_000);
        List<Object> sent = new ArrayList<>();
        MemoryBackend db = new MemoryBackend();
        Storage alpha = Storage.startWith(server, db, "alpha");
        ServerPlayer p = TestPlayers.mockServerPlayer(h), ana = TestPlayers.mockServerPlayer(h);
        try {
            start(server, clock, sent, new Gifts(true));
            alpha.drain();
            db.startReferralSettings(ReferralSettings.fresh(SINCE).withMinutes(1).withRewards(forReferrer(), forNew()));
            db.insertReferral(playing(p.getUUID(), "Pixl", ana.getUUID(), "Ana_Mod"));
            Storage.useForTests(alpha);
            ReferralPayout.countMinute(server, List.of(p));
            alpha.drain();
            List<Claim> owed = db.referralClaimsOf(ana.getUUID(), clock.get());
            h.assertTrue(owed.size() == 2 && db.untoldReferralPayouts(ana.getUUID()).size() == 1, "the stacks and the popup wait in the network's tables");
            h.assertTrue(db.takeReferralClaim(owed.get(0).id(), ana.getUUID(), clock.get()), "another server takes one");
            ana.getInventory().clearContent();
            var f = ReferralRewards.take(ana, owed.stream().map(Claim::id).toList(), false);
            alpha.drain();
            h.assertTrue(f.getNow(null) == 1 && ana.getInventory().countItem(Items.DIAMOND) == 0 && ana.getInventory().countItem(Items.GOLD_INGOT) == 16,
                    "this server gives only the one still there");
            h.assertTrue(db.markReferralTold(p.getUUID(), ReferralStore.SIDE_REFERRER) && !db.markReferralTold(p.getUUID(), ReferralStore.SIDE_REFERRER),
                    "a popup is marked shown once only across the network");
        } finally {
            ana.getInventory().clearContent();
            reset(server);
        }
        h.succeed();
    }
}
