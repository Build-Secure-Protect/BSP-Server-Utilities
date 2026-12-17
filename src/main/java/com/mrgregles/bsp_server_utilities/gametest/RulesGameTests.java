package com.mrgregles.bsp_server_utilities.gametest;

import com.mojang.brigadier.CommandDispatcher;
import com.mrgregles.bsp_server_utilities.BSPServerUtilities;
import com.mrgregles.bsp_server_utilities.network.RulesAnswerPacket;
import com.mrgregles.bsp_server_utilities.network.RulesOpenPacket;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import com.mrgregles.bsp_server_utilities.rules.Agreement;
import com.mrgregles.bsp_server_utilities.rules.RuleSet;
import com.mrgregles.bsp_server_utilities.rules.RulesData;
import com.mrgregles.bsp_server_utilities.rules.RulesService;
import com.mrgregles.bsp_server_utilities.storage.MemoryBackend;
import com.mrgregles.bsp_server_utilities.storage.Storage;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.CommandEvent;
import net.minecraftforge.event.ServerChatEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The rules popup's server rules (owner decisions D7 to D13, D31 to D37, R3): the limits, the gate and the hold, the
 * answer checked on the server, LEAVE SERVER, asking everyone again, an edit resending or releasing, what a held
 * player cannot do, and the shared storage. Each test puts the rules back as they were.
 */
@GameTestHolder(BSPServerUtilities.MODID)
@PrefixGameTestTemplate(false)
public class RulesGameTests {
    private static final String EMPTY = SetupGameTests.EMPTY;
    private static final List<RuleSet.Rule> THREE = List.of(new RuleSet.Rule("Be kind", "No hate or spam."), new RuleSet.Rule("No cheats", ""), new RuleSet.Rule("Listen to staff", "Stop when asked."));

    private static RulesAnswerPacket agree(RuleSet set, List<Integer> ticked) {
        return new RulesAnswerPacket(RulesAnswerPacket.Action.AGREE, set.version(), set.revision(), ticked);
    }

    private static List<Integer> all(RuleSet set) {
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < set.rules().size(); i++) {
            out.add(i);
        }
        return out;
    }

    @GameTest(template = EMPTY)
    public void rule_set_keeps_to_its_limits_and_round_trips(GameTestHelper h) {
        List<RuleSet.Rule> many = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            many.add(new RuleSet.Rule("Rule " + i, "text " + i));
        }
        many.add(0, new RuleSet.Rule("   ", "a rule with no title"));
        many.add(1, new RuleSet.Rule("x".repeat(60) + "\nsecond line §cred", "t".repeat(450)));
        RuleSet s = new RuleSet("", "intro\nnext", "bye", many, 0, 5).sanitised();
        h.assertTrue(s.rules().size() == RuleSet.MAX_RULES, "at most 20 rules, the untitled one dropped: " + s.rules().size());
        h.assertTrue(s.rules().get(0).title().length() == RuleSet.MAX_TITLE && !s.rules().get(0).title().contains("\n"), "a title keeps to 48 characters on one line: " + s.rules().get(0).title());
        h.assertTrue(s.rules().get(0).text().length() == RuleSet.MAX_TEXT, "a text keeps to 400: " + s.rules().get(0).text().length());
        RuleSet.Rule colour = new RuleSet("h", "", "", List.of(new RuleSet.Rule("a §cred", "")), 1, 0).sanitised().rules().get(0);
        h.assertTrue(colour.title().equals("a cred"), "formatting codes are taken out: " + colour.title());
        h.assertTrue(s.heading().equals(RuleSet.DEFAULT_HEADING) && s.intro().equals("intro\nnext") && s.version() == 1, "an empty heading is the default, the intro keeps its line break, the version is at least 1: " + s.heading() + " / " + s.version());
        h.assertTrue(RuleSet.load(s.save()).equals(s), "saved and loaded unchanged");
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void a_new_player_is_held_after_the_gate_and_freed_only_by_agreeing_to_every_rule(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        RuleSet before = RulesService.rules(server);
        ServerPlayer player = TestPlayers.mockServerPlayer(h);
        try {
            RuleSet set = RulesService.edit(server, s -> s.withRules(THREE));
            h.assertTrue(set.rules().size() == 3 && set.revision() > before.revision() && set.version() == before.version(), "an edit keeps the version and raises the revision: " + set);
            RulesService.login(player);
            h.assertFalse(RulesService.isHeld(player.getUUID()), "nobody is held at login itself (the popup waits until they settle in)");
            RulesService.settled(player);
            h.assertTrue(RulesService.isHeld(player.getUUID()) && RulesService.needsAgreement(server, player.getUUID()), "a player who never agreed is held once settled");

            h.assertTrue(RulesService.answer(player, agree(set, List.of(0, 2))) == RulesService.Outcome.NOT_ALL_TICKED, "AGREE with a box left unticked is refused");
            h.assertTrue(RulesService.answer(player, new RulesAnswerPacket(RulesAnswerPacket.Action.AGREE, set.version(), set.revision() - 1, all(set))) == RulesService.Outcome.CHANGED, "AGREE to an older copy of the rules is refused");
            h.assertTrue(RulesService.isHeld(player.getUUID()), "still held after both");
            h.assertTrue(RulesService.answer(player, agree(set, all(set))) == RulesService.Outcome.AGREED, "AGREE with every rule ticked is taken");
            h.assertFalse(RulesService.isHeld(player.getUUID()), "and the hold ends");
            Agreement a = RulesService.agreement(server, player.getUUID());
            h.assertTrue(a != null && a.version() == set.version() && a.name().equals(player.getGameProfile().getName()), "the agreement is recorded with the version and name: " + a);
            h.assertTrue(RulesService.answer(player, agree(set, all(set))) == RulesService.Outcome.NOT_HELD, "an answer from a player who is not held does nothing");

            RulesService.forget(player.getUUID());
            RulesService.login(player);
            RulesService.settled(player);
            h.assertFalse(RulesService.isHeld(player.getUUID()), "a player who agreed is not asked again at the next login (D7)");
        } finally {
            RulesService.forget(player.getUUID());
            RulesService.edit(server, s -> s.withRules(before.rules()));
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void ask_everyone_again_holds_players_who_agreed_and_an_edit_resends_or_releases(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        RuleSet before = RulesService.rules(server);
        ServerPlayer player = TestPlayers.mockServerPlayer(h);
        try {
            RuleSet set = RulesService.edit(server, s -> s.withRules(THREE));
            RulesService.check(player);
            RulesService.answer(player, agree(set, all(set)));
            h.assertFalse(RulesService.isHeld(player.getUUID()), "agreed to version " + set.version());
            RuleSet again = RulesService.askEveryoneAgain(server);
            h.assertTrue(again.version() == set.version() + 1, "ask everyone again raises the version: " + again.version());
            h.assertTrue(RulesService.needsAgreement(server, player.getUUID()), "a player who agreed to the old version must agree again");
            RulesService.check(player); // a mock player is not in the player list, so the recheck of everyone online is run for it here
            h.assertTrue(RulesService.isHeld(player.getUUID()), "and is held at once (R3)");
            h.assertTrue(RulesService.answer(player, agree(set, all(set))) == RulesService.Outcome.CHANGED, "an answer to the old version is refused");

            RuleSet edited = RulesService.edit(server, s -> s.withRules(List.of(new RuleSet.Rule("Only rule", ""))));
            h.assertTrue(RulesService.isHeld(player.getUUID()) && edited.version() == again.version(), "an edit keeps them held (the popup is sent again) and keeps the version");
            RulesService.edit(server, s -> s.withRules(List.of()));
            h.assertFalse(RulesService.isHeld(player.getUUID()), "with no rules left nobody is held");
            h.assertFalse(RulesService.needsAgreement(server, player.getUUID()), "and nobody needs to agree");

            RulesService.edit(server, s -> s.withRules(THREE));
            RulesService.check(player);
            RuleSet now = RulesService.rules(server);
            RulesService.answer(player, agree(now, all(now)));
            RulesService.reset(server, player.getUUID());
            h.assertTrue(RulesService.agreement(server, player.getUUID()) == null && RulesService.needsAgreement(server, player.getUUID()), "a reset forgets one player's agreement");
        } finally {
            RulesService.forget(player.getUUID());
            RulesService.edit(server, s -> s.withRules(before.rules()));
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void leave_server_disconnects_with_the_admins_message(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        RuleSet before = RulesService.rules(server);
        ServerPlayer player = TestPlayers.mockServerPlayer(h);
        AtomicReference<Component> said = new AtomicReference<>();
        RulesService.useDisconnectorForTests((p, message) -> said.set(message));
        try {
            RulesService.edit(server, s -> s.withRules(THREE).withTexts(s.heading(), s.intro(), "Come back when you are ready."));
            RulesService.check(player);
            RuleSet set = RulesService.rules(server);
            h.assertTrue(RulesService.answer(player, new RulesAnswerPacket(RulesAnswerPacket.Action.LEAVE, set.version(), set.revision(), List.of())) == RulesService.Outcome.LEFT, "LEAVE SERVER is taken");
            h.assertTrue(said.get() != null && said.get().getString().equals("Come back when you are ready."), "with the admin's message: " + said.get());
            h.assertTrue(RulesService.isHeld(player.getUUID()), "still held while the kick lands (the network kick can take 3 s)");
            RulesService.forget(player.getUUID()); // what their logout does
            h.assertFalse(RulesService.isHeld(player.getUUID()), "the hold ends with the connection");
            h.assertTrue(RulesService.needsAgreement(server, player.getUUID()), "and they will be asked again next time (D10)");
        } finally {
            RulesService.useRealDisconnector();
            RulesService.forget(player.getUUID());
            RulesService.edit(server, s -> s.withRules(before.rules()).withTexts(before.heading(), before.intro(), before.leaveMessage()));
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void a_held_player_cannot_act_chat_or_be_hurt_and_a_tossed_item_comes_back(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        RuleSet before = RulesService.rules(server);
        ServerPlayer player = TestPlayers.mockServerPlayer(h);
        Vec3 start = h.absoluteVec(new Vec3(12.5, 2, 12.5));
        player.moveTo(start.x, start.y, start.z, 0, 0);
        try {
            RulesService.edit(server, s -> s.withRules(THREE));
            RulesService.check(player);
            h.assertTrue(RulesService.isHeld(player.getUUID()), "held");

            player.getInventory().selected = 0;
            player.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 5));
            player.drop(true);
            h.assertTrue(player.getInventory().countItem(Items.DIAMOND) == 5, "a tossed stack comes back into the inventory: " + player.getInventory().countItem(Items.DIAMOND));
            List<ItemEntity> dropped = h.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(start, start).inflate(4));
            h.assertTrue(dropped.isEmpty(), "and nothing is dropped: " + dropped);

            h.assertFalse(ForgeHooks.onPlayerAttack(player, player.damageSources().generic(), 5f), "nothing can hurt them");
            ServerChatEvent chat = new ServerChatEvent(player, "hello", Component.literal("hello"));
            MinecraftForge.EVENT_BUS.post(chat);
            h.assertTrue(chat.isCanceled(), "chat is blocked");
            CommandDispatcher<CommandSourceStack> d = server.getCommands().getDispatcher();
            CommandSourceStack source = player.createCommandSourceStack();
            CommandEvent seed = new CommandEvent(d.parse("seed", source));
            MinecraftForge.EVENT_BUS.post(seed);
            CommandEvent rules = new CommandEvent(d.parse("rules", source));
            MinecraftForge.EVENT_BUS.post(rules);
            h.assertTrue(seed.isCanceled() && !rules.isCanceled(), "commands are blocked except /rules: " + seed.isCanceled() + " " + rules.isCanceled());

            player.setPos(start.x + 1, start.y, start.z);
            RulesService.tick(server);
            h.assertTrue(player.position().distanceTo(start) < 0.01, "a step is undone: " + player.position());
            player.setPos(start.x + 8, start.y, start.z);
            RulesService.tick(server);
            RulesService.tick(server);
            h.assertTrue(player.position().distanceTo(start) > 7, "a teleport-sized move (a landing) moves the anchor instead: " + player.position());

            RuleSet set = RulesService.rules(server);
            com.mrgregles.bsp_server_utilities.referral.ReferralService.useForTests(System::currentTimeMillis, (p, o) -> {
            }, p -> {
            });
            RulesService.answer(player, agree(set, all(set)));
            // new to the network: the referral question holds them the same way until they answer it (SU-236)
            h.assertTrue(!RulesService.isHeld(player.getUUID()) && com.mrgregles.bsp_server_utilities.referral.ReferralService.isAsking(player.getUUID()),
                    "after agreeing a new player is at the referral question");
            ServerChatEvent asked = new ServerChatEvent(player, "hi", Component.literal("hi"));
            MinecraftForge.EVENT_BUS.post(asked);
            CommandEvent seed2 = new CommandEvent(d.parse("seed", source));
            MinecraftForge.EVENT_BUS.post(seed2);
            h.assertTrue(asked.isCanceled() && seed2.isCanceled(), "while asked, chat and commands are blocked as for the rules");
            Vec3 at = player.position();
            player.setPos(at.x + 1, at.y, at.z);
            com.mrgregles.bsp_server_utilities.referral.ReferralService.tick(server);
            h.assertTrue(player.position().distanceTo(at) < 0.01, "and a step is undone: " + player.position());
            com.mrgregles.bsp_server_utilities.referral.ReferralService.answer(player,
                    new com.mrgregles.bsp_server_utilities.network.ReferralAnswerPacket(com.mrgregles.bsp_server_utilities.network.ReferralAnswerPacket.Action.NO_CODE, ""));
            ServerChatEvent after = new ServerChatEvent(player, "hi", Component.literal("hi"));
            MinecraftForge.EVENT_BUS.post(after);
            h.assertFalse(after.isCanceled(), "after agreeing (and answering the referral question) they can chat");
        } finally {
            com.mrgregles.bsp_server_utilities.referral.ReferralService.useReal();
            RulesService.forget(player.getUUID());
            RulesService.edit(server, s -> s.withRules(before.rules()));
            player.getInventory().clearContent();
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void rules_and_agreements_go_through_the_shared_storage(GameTestHelper h) throws Exception {
        MinecraftServer server = h.getLevel().getServer();
        RuleSet before = RulesService.rules(server);
        MemoryBackend db = new MemoryBackend();
        Storage alpha = Storage.startWith(server, db, "alpha");
        alpha.drain();
        Storage.useForTests(alpha);
        ServerPlayer player = TestPlayers.mockServerPlayer(h);
        try {
            RulesService.onServerStarted(server);
            alpha.drain();
            h.assertTrue(db.loadRules() != null, "with no shared rules yet, ours are written");
            RuleSet set = RulesService.edit(server, s -> s.withRules(THREE));
            alpha.drain();
            h.assertTrue(db.loadRules().equals(set), "an edit is written through: " + db.loadRules());
            h.assertTrue(db.fetchNoticesAfter(0, 10).stream().anyMatch(n -> n.kind().equals(RulesService.KIND_RULES)), "and announced");

            db.saveAgreement(player.getUUID(), new Agreement(set.version(), 1L, "beta", "someone")); // agreed on another server
            RulesData.get(server).putAgreementForTests(player.getUUID(), null);
            RulesService.login(player);
            RulesService.settled(player);
            h.assertFalse(RulesService.isHeld(player.getUUID()), "while the database has not answered, nobody is held");
            alpha.drain();
            h.assertFalse(RulesService.isHeld(player.getUUID()), "the agreement made on another server counts here");
            RulesService.forget(player.getUUID());

            db.saveAgreement(player.getUUID(), null);
            RulesService.login(player);
            RulesService.settled(player);
            alpha.drain();
            h.assertTrue(RulesService.isHeld(player.getUUID()), "with no agreement anywhere they are held");
            RulesService.answer(player, agree(set, all(set)));
            alpha.drain();
            Agreement saved = db.loadAgreement(player.getUUID());
            h.assertTrue(saved != null && saved.version() == set.version() && saved.server().equals(Storage.currentServerId()), "the agreement is written for the network: " + saved);
            int[] counted = {-1};
            RulesService.countAgreed(server, n -> counted[0] = n);
            alpha.drain();
            h.assertTrue(counted[0] == 1, "the count comes from the database: " + counted[0]);

            RuleSet newer = set.withRules(List.of(new RuleSet.Rule("From beta", ""))).withRevision(set.revision() + 1000);
            db.saveRules(newer);
            RulesService.reloadShared(server, false);
            alpha.drain();
            h.assertTrue(RulesService.rules(server).equals(newer), "a newer shared copy replaces ours on a notice");
            RulesService.reloadShared(server, false);
            db.saveRules(set);
            alpha.drain();
            h.assertTrue(RulesService.rules(server).equals(newer), "an older copy never does");
        } finally {
            Storage.useForTests(null);
            alpha.close();
            RulesService.forget(player.getUUID());
            RulesService.edit(server, s -> s.withRules(before.rules()));
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void rules_packets_round_trip(GameTestHelper h) {
        RuleSet set = new RuleSet("Server rules", "Intro\nline two", "Bye", THREE, 4, 123456789L);
        RulesOpenPacket open = RulesOpenPacket.of(set, true, 0);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        open.encode(buf);
        RulesOpenPacket back = RulesOpenPacket.decode(buf);
        h.assertTrue(back.equals(open), "the popup packet comes back unchanged: " + back);
        RulesOpenPacket read = RulesOpenPacket.of(set, false, 1_700_000_000_000L);
        buf = new FriendlyByteBuf(Unpooled.buffer());
        read.encode(buf);
        h.assertTrue(RulesOpenPacket.decode(buf).equals(read), "and the read-only one with its date");
        RulesAnswerPacket answer = new RulesAnswerPacket(RulesAnswerPacket.Action.AGREE, 4, 123456789L, List.of(0, 1, 2));
        buf = new FriendlyByteBuf(Unpooled.buffer());
        answer.encode(buf);
        h.assertTrue(RulesAnswerPacket.decode(buf).equals(answer), "the answer comes back unchanged");
        h.succeed();
    }

    // ------------------------------------------------------------------ BSP-Core's player reset (PR17)

    /** Stands in for BSP-Core's {@code PlayerResetEvent$Forgotten}, which the BSP-Core jar this mod builds against lacks. */
    public static class ResetStandIn extends net.minecraftforge.eventbus.api.Event {
        private final MinecraftServer server;
        private final java.util.UUID player;
        private final String name, by;
        private final long resetMs;
        private final boolean origin;

        public ResetStandIn(MinecraftServer server, java.util.UUID player, String name, long resetMs, boolean origin, String by) {
            this.server = server;
            this.player = player;
            this.name = name;
            this.resetMs = resetMs;
            this.origin = origin;
            this.by = by;
        }

        public MinecraftServer getServer() {
            return server;
        }

        public java.util.UUID getPlayer() {
            return player;
        }

        public String getName() {
            return name;
        }

        public long getResetMs() {
            return resetMs;
        }

        public boolean isOrigin() {
            return origin;
        }

        public String getBy() {
            return by;
        }
    }

    @GameTest(template = EMPTY)
    public void the_bsp_core_reset_is_heard_by_class_name_and_nothing_is_registered_when_the_class_is_missing(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        AtomicReference<String> got = new AtomicReference<>();
        com.mrgregles.bsp_server_utilities.compat.BspCore.PlayerResetListener listener = (srv, id, name, ms, origin, by) ->
                got.set((srv == server) + " " + id + " " + name + " " + ms + " " + origin + " " + by);
        h.assertTrue(com.mrgregles.bsp_server_utilities.compat.BspCore.hookPlayerReset("com.mrgregles.bsp_core.api.event.NoSuchEvent$Forgotten", listener) == null, "a missing class: not listening");
        h.assertTrue(com.mrgregles.bsp_server_utilities.compat.BspCore.hookPlayerReset("java.lang.String", listener) == null, "a class that is not an event: not listening");
        boolean real;
        try {
            Class.forName(com.mrgregles.bsp_server_utilities.compat.BspCore.PLAYER_RESET_EVENT);
            real = true;
        } catch (ClassNotFoundException e) {
            real = false;
        }
        h.assertTrue(com.mrgregles.bsp_server_utilities.compat.BspCore.onPlayerReset(listener) == (real && com.mrgregles.bsp_server_utilities.compat.BspCore.isLoaded()),
                "listening at server start exactly when BSP-Core has the event (it " + (real ? "has" : "does not") + " here)");
        MinecraftForge.EVENT_BUS.post(new ResetStandIn(server, java.util.UUID.randomUUID(), "Nobody", 1L, false, "Admin"));
        h.assertTrue(got.get() == null, "nothing hears an event that was never hooked");

        Object hooked = com.mrgregles.bsp_server_utilities.compat.BspCore.hookPlayerReset(ResetStandIn.class.getName(), listener);
        try {
            h.assertTrue(hooked != null, "a class with the getters: listening");
            java.util.UUID id = java.util.UUID.randomUUID();
            MinecraftForge.EVENT_BUS.post(new ResetStandIn(server, id, "Steve", 1234L, true, "Admin"));
            h.assertTrue(("true " + id + " Steve 1234 true Admin").equals(got.get()), "every getter read by reflection: " + got.get());
        } finally {
            if (hooked != null) {
                MinecraftForge.EVENT_BUS.unregister(hooked);
            }
        }
        got.set(null);
        MinecraftForge.EVENT_BUS.post(new ResetStandIn(server, java.util.UUID.randomUUID(), "Gone", 5L, false, "Admin"));
        h.assertTrue(got.get() == null, "unregistered when done: nothing hears it any more");
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void a_bsp_core_reset_asks_for_the_rules_again_and_a_late_server_keeps_an_agreement_given_since(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        java.util.UUID id = java.util.UUID.randomUUID();
        int version = RulesService.rules(server).version();
        RulesData data = RulesData.get(server);
        try {
            data.putAgreementForTests(id, new Agreement(version, 1_000L, "test", "Reset"));
            com.mrgregles.bsp_server_utilities.players.PlayerReset.Result late = com.mrgregles.bsp_server_utilities.players.PlayerReset.forget(server, id, "Reset", 500L, false);
            h.assertTrue(late.applied() && !late.rulesForNetwork() && !late.rulesHere() && RulesService.agreement(server, id) != null,
                    "another server, the agreement made after the reset: kept (" + late + ")");
            com.mrgregles.bsp_server_utilities.players.PlayerReset.Result here = com.mrgregles.bsp_server_utilities.players.PlayerReset.forget(server, id, "Reset", 2_000L, false);
            h.assertTrue(here.applied() && !here.rulesForNetwork() && here.rulesHere() && RulesService.agreement(server, id) == null,
                    "another server, the agreement made before the reset: this world's copy forgotten (" + here + ")");

            data.putAgreementForTests(id, new Agreement(version, 2_100L, "test", "Reset"));
            com.mrgregles.bsp_server_utilities.players.PlayerReset.Result origin = com.mrgregles.bsp_server_utilities.players.PlayerReset.forget(server, id, "Reset", 2_500L, true);
            h.assertTrue(origin.applied() && origin.rulesForNetwork() && RulesService.agreement(server, id) == null,
                    "where it was typed: the agreement cleared for the network, so the rules popup shows again (" + origin + ")");

            data.putAgreementForTests(id, new Agreement(version, 3_000L, "test", "Reset"));
            com.mrgregles.bsp_server_utilities.players.PlayerReset.Result after = com.mrgregles.bsp_server_utilities.players.PlayerReset.forget(server, id, "Reset", 2_900L, true);
            h.assertTrue(after.applied() && !after.rulesForNetwork() && RulesService.agreement(server, id) != null,
                    "where it was typed, but the agreement was given after the reset (a repeat after a restart): kept (" + after + ")");

            data.putAgreementForTests(id, new Agreement(version, 4_000L, "test", "Reset"));
            h.assertTrue(com.mrgregles.bsp_server_utilities.players.PlayerReset.forget(server, id, "Reset", 2_500L, true) == com.mrgregles.bsp_server_utilities.players.PlayerReset.Result.ALREADY
                    && RulesService.agreement(server, id) != null, "the same reset heard again does nothing: the agreement given since stays");
            h.assertTrue(com.mrgregles.bsp_server_utilities.players.PlayerReset.forget(server, id, "Reset", 2_000L, false) == com.mrgregles.bsp_server_utilities.players.PlayerReset.Result.ALREADY,
                    "nor on another server");
        } finally {
            data.putAgreementForTests(id, null);
        }
        h.succeed();
    }
}
