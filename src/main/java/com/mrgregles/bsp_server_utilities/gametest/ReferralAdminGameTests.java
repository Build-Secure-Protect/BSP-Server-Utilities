package com.mrgregles.bsp_server_utilities.gametest;

import com.mrgregles.bsp_server_utilities.BSPServerUtilities;
import com.mrgregles.bsp_server_utilities.log.ActionLog;
import com.mrgregles.bsp_server_utilities.log.LogEntry;
import com.mrgregles.bsp_server_utilities.network.AdminReferralsEditPacket;
import com.mrgregles.bsp_server_utilities.network.AdminReferralsEditPacket.Action;
import com.mrgregles.bsp_server_utilities.network.AdminReferralsPacket;
import com.mrgregles.bsp_server_utilities.players.Joined;
import com.mrgregles.bsp_server_utilities.players.PlayersData;
import com.mrgregles.bsp_server_utilities.referral.ReferralAdmin;
import com.mrgregles.bsp_server_utilities.referral.ReferralData;
import com.mrgregles.bsp_server_utilities.referral.ReferralPayout;
import com.mrgregles.bsp_server_utilities.referral.ReferralReward;
import com.mrgregles.bsp_server_utilities.referral.ReferralRewards;
import com.mrgregles.bsp_server_utilities.referral.ReferralService;
import com.mrgregles.bsp_server_utilities.referral.ReferralSettings;
import com.mrgregles.bsp_server_utilities.referral.ReferralStore;
import com.mrgregles.bsp_server_utilities.referral.ReferralStore.Referral;
import com.mrgregles.bsp_server_utilities.referral.ReferralStore.State;
import com.mrgregles.bsp_server_utilities.referral.ReferralTable;
import com.mrgregles.bsp_server_utilities.setup.Feature;
import com.mrgregles.bsp_server_utilities.setup.SetupService;
import com.mrgregles.bsp_server_utilities.setup.Switches;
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
import java.util.Set;
import java.util.UUID;

/**
 * The /su REFERRALS tab on the server (SU-240; owner decisions D1006 to D1010, D1025, D1026): who may see it and who may
 * change it, SAVE with its checks (a reward's stacks from the admin's own inventory, the hours, the cap, the kit), the
 * switch (the setup guide's REFERRALS), CANCEL and NEW CODE, each in the Action Log, and what the list shows. The screen
 * needs a client.
 */
@GameTestHolder(BSPServerUtilities.MODID)
@PrefixGameTestTemplate(false)
public class ReferralAdminGameTests {
    private static final String EMPTY = SetupGameTests.EMPTY;
    private static final long SINCE = 1_800_000_000_000L;

    private static void reset(MinecraftServer server) {
        Storage.useForTests(null);
        ReferralService.useReal();
        ReferralPayout.useReal();
        ReferralRewards.useReal();
        ReferralAdmin.useForTests(null, null, null);
        ReferralData.get(server).clear();
    }

    /** {@code admin} edits, {@code mod} is staff only, anyone else nobody; the answers to the list. */
    private static ReferralTable start(MinecraftServer server, ServerPlayer admin, ServerPlayer mod, List<AdminReferralsPacket> answers) {
        reset(server);
        ReferralTable t = ReferralData.get(server).table();
        t.startReferralSettings(ReferralSettings.fresh(SINCE));
        ReferralService.useForTests(() -> SINCE + 60_000, (p, o) -> {
        }, p -> {
        });
        ReferralAdmin.useForTests(p -> p == admin, p -> p == admin || p == mod, (p, a) -> answers.add(a));
        return t;
    }

    private static AdminReferralsPacket last(List<AdminReferralsPacket> answers) {
        return answers.isEmpty() ? null : answers.get(answers.size() - 1);
    }

    private static AdminReferralsEditPacket save(ReferralSettings s) {
        return new AdminReferralsEditPacket(Action.SAVE, s.encode(), false, AdminReferralsEditPacket.NOBODY);
    }

    private static LogEntry newestLog(MinecraftServer server) {
        List<LogEntry> l = ActionLog.recent(server, 1, false, List.of(LogEntry.REFERRAL));
        return l.isEmpty() ? null : l.get(0);
    }

    @GameTest(template = EMPTY)
    public void admins_change_moderators_read_and_nobody_else_sees_it(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        List<AdminReferralsPacket> answers = new ArrayList<>();
        ServerPlayer admin = TestPlayers.mockServerPlayer(h), mod = TestPlayers.mockServerPlayer(h), player = TestPlayers.mockServerPlayer(h);
        try {
            ReferralTable t = start(server, admin, mod, answers);
            h.assertFalse(ReferralAdmin.apply(player, AdminReferralsEditPacket.ask()) || ReferralAdmin.openAlone(player), "a player who is not staff gets nothing");
            h.assertTrue(answers.isEmpty(), "and no answer");
            ReferralAdmin.apply(mod, AdminReferralsEditPacket.ask());
            AdminReferralsPacket v = last(answers);
            h.assertTrue(v != null && !v.editor() && !v.open() && v.on(), "a Moderator sees the tab, read-only (D1010)");
            ReferralAdmin.apply(mod, save(t.loadReferralSettings().withMinutes(30)));
            h.assertTrue(last(answers).note().equals("refused") && t.loadReferralSettings().minutes() == 90, "and can change nothing");
            ReferralAdmin.apply(mod, new AdminReferralsEditPacket(Action.SWITCH, "", false, AdminReferralsEditPacket.NOBODY));
            h.assertTrue(last(answers).note().equals("refused") && !Switches.off(Feature.REFERRALS), "not even the switch");
            h.assertTrue(ReferralAdmin.openAlone(mod) && last(answers).open() && !last(answers).editor(), "/su referrals opens it on its own for a Moderator");
            ReferralAdmin.apply(admin, AdminReferralsEditPacket.ask());
            h.assertTrue(last(answers).editor(), "an Admin may change it");
        } finally {
            reset(server);
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void save_takes_rewards_only_from_the_admins_inventory_and_logs_it(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        List<AdminReferralsPacket> answers = new ArrayList<>();
        ServerPlayer admin = TestPlayers.mockServerPlayer(h), mod = TestPlayers.mockServerPlayer(h);
        try {
            ReferralTable t = start(server, admin, mod, answers);
            ItemStack named = new ItemStack(Items.DIAMOND, 5);
            named.setHoverName(net.minecraft.network.chat.Component.literal("Welcome gem"));
            admin.getInventory().items.set(0, named.copy());
            String gem = ReferralRewards.encode(named);
            ReferralSettings base = t.loadReferralSettings();
            ReferralSettings asked = base.withMinutes(120).withWeekCap(3)
                    .withRewards(new ReferralReward(List.of(gem), 500, 50, ""), new ReferralReward(List.of(), 250, 0, ""));
            ReferralAdmin.apply(admin, save(asked));
            ReferralSettings s = t.loadReferralSettings();
            h.assertTrue(last(answers).note().equals("saved") && s.minutes() == 120 && s.weekCap() == 3 && s.forReferrer().items().equals(List.of(gem))
                    && s.forReferrer().pieces() == 500 && s.forNew().pieces() == 250 && s.sinceMs() == base.sinceMs(), "saved for the network, when referrals began kept: " + s);
            LogEntry e = newestLog(server);
            h.assertTrue(e != null && e.kind().equals(LogEntry.REFERRAL) && e.text().contains("saved the referral settings") && e.text().contains("2 h")
                    && e.text().contains("Welcome gem") && e.text().contains("at most 3 a week"), "logged, kind referral: " + e);
            // the stack stays in the reward though it left the inventory; a new one must be there
            admin.getInventory().clearContent();
            ReferralAdmin.apply(admin, save(s.withMinutes(60)));
            h.assertTrue(last(answers).note().equals("saved") && t.loadReferralSettings().minutes() == 60, "a stack already in the reward may stay");
            ReferralSettings two = t.loadReferralSettings().withRewards(new ReferralReward(List.of(gem, gem), 0, 0, ""), ReferralReward.NONE);
            ReferralAdmin.apply(admin, save(two));
            h.assertTrue(last(answers).note().equals("bad_item") && last(answers).noteName().equals("Welcome gem") && t.loadReferralSettings().forReferrer().items().size() == 1,
                    "a second stack not in the inventory is refused, by name");
            admin.getInventory().items.set(4, new ItemStack(Items.DIAMOND, 5)); // the same item without the name is not the same stack
            ReferralAdmin.apply(admin, save(two));
            h.assertTrue(last(answers).note().equals("bad_item"), "a stack must match with its data");
            ReferralAdmin.apply(admin, save(t.loadReferralSettings().withMinutes(0)));
            h.assertTrue(last(answers).note().equals("bad"), "hours below a minute are refused");
            ReferralAdmin.apply(admin, save(t.loadReferralSettings().withRewards(new ReferralReward(List.of(), 0, 0, "no_such_kit_su240"), ReferralReward.NONE)));
            h.assertTrue(last(answers).note().equals("bad_kit"), "a kit BSP-Core doesn't have is refused");
            ReferralAdmin.apply(admin, save(t.loadReferralSettings()));
            h.assertTrue(last(answers).note().equals("unchanged"), "saving what is saved changes nothing");
            ReferralAdmin.apply(admin, new AdminReferralsEditPacket(Action.SAVE, "", false, AdminReferralsEditPacket.NOBODY));
            h.assertTrue(last(answers).note().equals("too_big"), "settings too large to send arrive empty and are refused");
        } finally {
            admin.getInventory().clearContent();
            reset(server);
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void the_switch_is_the_setup_guides_and_turns_referrals_off(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        List<AdminReferralsPacket> answers = new ArrayList<>();
        ServerPlayer admin = TestPlayers.mockServerPlayer(h), mod = TestPlayers.mockServerPlayer(h), fresh = TestPlayers.mockServerPlayer(h);
        List<UUID> passed = new ArrayList<>();
        boolean wasOff = Switches.off(Feature.REFERRALS);
        try {
            start(server, admin, mod, answers);
            ReferralService.useForTests(() -> SINCE + 60_000, (p, o) -> {
            }, p -> passed.add(p.getUUID()));
            ReferralAdmin.apply(admin, new AdminReferralsEditPacket(Action.SWITCH, "", false, AdminReferralsEditPacket.NOBODY));
            h.assertTrue(Switches.off(Feature.REFERRALS) && SetupService.isOff(server, Feature.REFERRALS) && !last(answers).on() && last(answers).note().equals("off"),
                    "OFF is the setup guide's REFERRALS switch");
            h.assertTrue(newestLog(server).text().equals("turned referrals off"), "logged");
            PlayersData.get(server).add(new Joined(fresh.getUUID(), fresh.getGameProfile().getName(), SINCE + 1000, "alpha"));
            ReferralService.afterRules(fresh);
            h.assertTrue(passed.contains(fresh.getUUID()) && !ReferralService.isAsking(fresh.getUUID()), "with referrals off a new player is not asked");
            ReferralAdmin.apply(admin, new AdminReferralsEditPacket(Action.SWITCH, "", true, AdminReferralsEditPacket.NOBODY));
            h.assertTrue(!Switches.off(Feature.REFERRALS) && last(answers).on() && newestLog(server).text().equals("turned referrals on"), "and on again");
        } finally {
            if (wasOff) {
                SetupService.turnOff(server, Feature.REFERRALS);
            } else {
                SetupService.turnOn(server, Feature.REFERRALS);
            }
            PlayersData.get(server).remove(fresh.getUUID());
            ReferralService.forget(fresh.getUUID());
            reset(server);
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void cancel_and_new_code_from_the_tab_are_logged(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        List<AdminReferralsPacket> answers = new ArrayList<>();
        ServerPlayer admin = TestPlayers.mockServerPlayer(h), mod = TestPlayers.mockServerPlayer(h);
        UUID pixl = UUID.randomUUID(), juniper = UUID.randomUUID(), ana = UUID.randomUUID();
        try {
            ReferralTable t = start(server, admin, mod, answers);
            String code = ReferralService.codeFor(server, ana, "Ana_Mod").getNow(null).code();
            t.putReferral(new Referral(pixl, "Pixl", ana, "Ana_Mod", code, SINCE, SINCE + 5, 65, State.PLAYING, 5, 0, "", ""));
            t.putReferral(new Referral(juniper, "Juniper_K", ana, "Ana_Mod", code, SINCE, SINCE + 3, 90, State.PAID, 5, SINCE + 9, "", ""));
            t.insertReferralClaims(List.of(new ReferralStore.Claim(0, ana, juniper, ReferralStore.SIDE_REFERRER, "x", SINCE + 9, SINCE + 9 + ReferralRewards.KEEP_MS)));
            ReferralAdmin.apply(admin, AdminReferralsEditPacket.ask());
            AdminReferralsPacket v = last(answers);
            h.assertTrue(v.rows().size() == 2 && v.rows().get(0).name().equals("Pixl") && v.rows().get(0).minutes() == 65 && v.rows().get(1).state().equals("paid")
                    && v.rows().get(1).waiting() == 1 && v.rows().get(1).firstGone() == SINCE + 9 + ReferralRewards.KEEP_MS && v.rows().get(1).paidAt() == SINCE + 9,
                    "the list: newest first, minutes, paid with what still waits: " + v.rows());
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            v.encode(buf);
            h.assertTrue(AdminReferralsPacket.decode(buf).equals(v), "the tab's data survives its byte round trip");

            ReferralAdmin.apply(admin, new AdminReferralsEditPacket(Action.CANCEL, "", false, juniper));
            h.assertTrue(last(answers).note().equals("not_playing") && t.referral(juniper).state() == State.PAID, "a paid referral can't be cancelled (R4)");
            ReferralAdmin.apply(admin, new AdminReferralsEditPacket(Action.CANCEL, "", false, pixl));
            Referral r = t.referral(pixl);
            h.assertTrue(last(answers).note().equals("cancelled") && last(answers).noteName().equals("Pixl") && r.state() == State.CANCELLED
                    && r.cancelledBy().equals(admin.getGameProfile().getName()), "CANCEL from the tab, by whom kept: " + r);
            h.assertTrue(newestLog(server).text().equals("cancelled the referral of Pixl (code of Ana_Mod)"), "logged: " + newestLog(server).text());
            ReferralAdmin.apply(mod, new AdminReferralsEditPacket(Action.NEW_CODE, "", false, ana));
            h.assertTrue(last(answers).note().equals("refused") && t.referralCodeByText(code) != null, "a Moderator gives no new code");
            ReferralAdmin.apply(admin, new AdminReferralsEditPacket(Action.NEW_CODE, "", false, ana));
            h.assertTrue(last(answers).note().equals("new_code") && last(answers).noteName().equals("Ana_Mod") && t.referralCodeByText(code) == null
                    && !t.referralCode(ana).code().equals(code), "NEW CODE: the old one stops working (D1002)");
            h.assertTrue(newestLog(server).text().startsWith("gave Ana_Mod a new referral code (" + code + " stops working)"), "logged");
            ReferralAdmin.apply(admin, new AdminReferralsEditPacket(Action.NEW_CODE, "", false, UUID.randomUUID()));
            h.assertTrue(last(answers).note().equals("no_code"), "a player with no code gets none");
            h.assertTrue(Set.copyOf(LogEntry.KINDS).contains(LogEntry.REFERRAL), "the Action Log knows the kind");
        } finally {
            reset(server);
        }
        h.succeed();
    }
}
