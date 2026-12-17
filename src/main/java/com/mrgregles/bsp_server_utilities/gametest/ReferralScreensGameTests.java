package com.mrgregles.bsp_server_utilities.gametest;

import com.mrgregles.bsp_server_utilities.BSPServerUtilities;
import com.mrgregles.bsp_server_utilities.network.AdminReferralsEditPacket;
import com.mrgregles.bsp_server_utilities.network.AdminReferralsPacket;
import com.mrgregles.bsp_server_utilities.network.ReferralAnswerPacket;
import com.mrgregles.bsp_server_utilities.network.ReferralAskPacket;
import com.mrgregles.bsp_server_utilities.players.Joined;
import com.mrgregles.bsp_server_utilities.players.PlayersData;
import com.mrgregles.bsp_server_utilities.referral.ReferralAdmin;
import com.mrgregles.bsp_server_utilities.referral.ReferralData;
import com.mrgregles.bsp_server_utilities.referral.ReferralService;
import com.mrgregles.bsp_server_utilities.referral.ReferralSettings;
import com.mrgregles.bsp_server_utilities.referral.ReferralTable;
import com.mrgregles.bsp_server_utilities.storage.Storage;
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

/**
 * The server's side of the screens' fixes from the audit (SU-241): a SAVE made from settings another admin has saved
 * over since is refused, theirs kept; the referral card always gets an answer, so it never waits on "Checking…"; and
 * the tab's answer carries an item's name of any length.
 */
@GameTestHolder(BSPServerUtilities.MODID)
@PrefixGameTestTemplate(false)
public class ReferralScreensGameTests {
    private static final String EMPTY = SetupGameTests.EMPTY;
    private static final long SINCE = 1_800_000_000_000L;

    private static void reset(MinecraftServer server) {
        Storage.useForTests(null);
        ReferralService.useReal();
        ReferralAdmin.useForTests(null, null, null);
        ReferralData.get(server).clear();
    }

    private static AdminReferralsEditPacket save(ReferralSettings s) {
        return new AdminReferralsEditPacket(AdminReferralsEditPacket.Action.SAVE, s.encode(), false, AdminReferralsEditPacket.NOBODY);
    }

    @GameTest(template = EMPTY)
    public void a_save_from_settings_another_admin_saved_over_is_refused(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        ServerPlayer ana = TestPlayers.mockServerPlayer(h), bo = TestPlayers.mockServerPlayer(h);
        List<AdminReferralsPacket> answers = new ArrayList<>();
        try {
            reset(server);
            ReferralTable t = ReferralData.get(server).table();
            t.startReferralSettings(ReferralSettings.fresh(SINCE));
            ReferralService.useForTests(() -> SINCE + 60_000, (p, o) -> {
            }, p -> {
            });
            ReferralAdmin.useForTests(p -> p == ana || p == bo, p -> p == ana || p == bo, (p, a) -> answers.add(a));
            ReferralSettings read = t.loadReferralSettings(); // both tabs open on these
            ReferralAdmin.apply(bo, save(read.withMinutes(60)));
            h.assertTrue(answers.get(answers.size() - 1).note().equals("saved") && t.loadReferralSettings().minutes() == 60, "Bo saves first");
            ReferralAdmin.apply(ana, save(read.withMinutes(120)));
            h.assertTrue(answers.get(answers.size() - 1).note().equals("stale") && t.loadReferralSettings().minutes() == 60,
                    "Ana's save from the settings before Bo's is refused, and Bo's change stays");
            ReferralAdmin.apply(ana, save(t.loadReferralSettings().withMinutes(120)));
            h.assertTrue(answers.get(answers.size() - 1).note().equals("saved") && t.loadReferralSettings().minutes() == 120, "from the newest settings it saves");
        } finally {
            reset(server);
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void the_card_always_gets_an_answer(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        List<Object> sent = new ArrayList<>();
        ServerPlayer p = TestPlayers.mockServerPlayer(h), gone = TestPlayers.mockServerPlayer(h);
        try {
            reset(server);
            ReferralData.get(server).table().startReferralSettings(ReferralSettings.fresh(SINCE));
            ReferralService.useForTests(() -> SINCE + 10_000, (pl, o) -> sent.add(o), pl -> {
            });
            ReferralService.answer(gone, new ReferralAnswerPacket(ReferralAnswerPacket.Action.ENTER, "ABCDEF"));
            h.assertTrue(!sent.isEmpty() && sent.get(sent.size() - 1) instanceof ReferralAskPacket a && a.step() == ReferralAskPacket.Step.CLOSE,
                    "an answer from a card the server isn't asking closes it (a lost answer, a server move)");
            PlayersData.get(server).add(new Joined(p.getUUID(), p.getGameProfile().getName(), SINCE + 1000, "alpha"));
            ReferralService.afterRules(p);
            int before = sent.size();
            h.assertTrue(ReferralService.answer(p, new ReferralAnswerPacket(ReferralAnswerPacket.Action.PLAY, "")).getNow(null) == ReferralService.Outcome.WAIT,
                    "START PLAYING before a code went in changes nothing");
            h.assertTrue(sent.size() == before + 1 && sent.get(sent.size() - 1) instanceof ReferralAskPacket a && a.step() == ReferralAskPacket.Step.ASK && a.tries() == 5,
                    "but the card is sent as it stands, so it doesn't wait on nothing");
        } finally {
            PlayersData.get(server).remove(p.getUUID());
            ReferralService.forget(p.getUUID());
            reset(server);
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void the_tabs_answer_carries_an_item_name_of_any_length(GameTestHelper h) {
        AdminReferralsPacket p = new AdminReferralsPacket(false, true, true, "", List.of(), List.of(), "bad_item", "Sword of ".repeat(30));
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        p.encode(buf); // threw before: a name over 64 characters
        AdminReferralsPacket back = AdminReferralsPacket.decode(buf);
        h.assertTrue(back.note().equals("bad_item") && back.noteName().length() == 64 && back.noteName().startsWith("Sword of Sword of") && back.noteName().endsWith("…"),
                "the name is cut to 64 characters with …: " + back.noteName());
        h.succeed();
    }
}
