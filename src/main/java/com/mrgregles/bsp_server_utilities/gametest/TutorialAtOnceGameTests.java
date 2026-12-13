package com.mrgregles.bsp_server_utilities.gametest;

import com.mrgregles.bsp_server_utilities.BSPServerUtilities;
import com.mrgregles.bsp_server_utilities.compat.BspTeleport;
import com.mrgregles.bsp_server_utilities.network.TutorialAnswerPacket;
import com.mrgregles.bsp_server_utilities.network.TutorialAnswerPacket.Action;
import com.mrgregles.bsp_server_utilities.network.TutorialGuidePacket;
import com.mrgregles.bsp_server_utilities.network.TutorialPopupPacket;
import com.mrgregles.bsp_server_utilities.storage.MemoryBackend;
import com.mrgregles.bsp_server_utilities.storage.Storage;
import com.mrgregles.bsp_server_utilities.tutorial.Tutorial;
import com.mrgregles.bsp_server_utilities.tutorial.Tutorial.Link;
import com.mrgregles.bsp_server_utilities.tutorial.Tutorial.Place;
import com.mrgregles.bsp_server_utilities.tutorial.Tutorial.Point;
import com.mrgregles.bsp_server_utilities.tutorial.Tutorial.Problem;
import com.mrgregles.bsp_server_utilities.tutorial.TutorialAdmin;
import com.mrgregles.bsp_server_utilities.tutorial.TutorialPopup;
import com.mrgregles.bsp_server_utilities.tutorial.TutorialPopup.Button;
import com.mrgregles.bsp_server_utilities.tutorial.TutorialPopup.Job;
import com.mrgregles.bsp_server_utilities.tutorial.TutorialProgress;
import com.mrgregles.bsp_server_utilities.tutorial.TutorialRunner;
import com.mrgregles.bsp_server_utilities.tutorial.TutorialService;
import com.mrgregles.bsp_server_utilities.tutorial.TutorialStage;
import com.mrgregles.bsp_server_utilities.tutorial.TutorialText;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.ServerOpListEntry;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Links that open the next popup as soon as the one before closes (SU-200; owner decisions D937 to D940): where the
 * choice is kept (a point before with no place, or two places whose spheres overlap in one world) and where it is
 * dropped (apart, another world, a next point with no place, a point moved away); no "no path" mark for such a link;
 * kept through the table's text and the builder's save; and the flow: the next popup opens wherever the player stands,
 * after a press or a faded walking popup, never on another server, and on resuming there.
 */
@GameTestHolder(BSPServerUtilities.MODID)
@PrefixGameTestTemplate(false)
public class TutorialAtOnceGameTests {
    private static final String EMPTY = SetupGameTests.EMPTY;

    private static String here() {
        return Storage.currentServerId();
    }

    private static String dim(ServerPlayer p) {
        return p.level().dimension().location().toString();
    }

    private static TutorialPopup popup(boolean freezes, Button... buttons) {
        return new TutorialPopup(TutorialPopup.Size.FULL, freezes, 8, TutorialPopup.DEFAULT_BACKGROUND, TutorialPopup.Placement.DEFAULT,
                List.of(new TutorialPopup.Box(0, 0, 6, 2, TutorialPopup.Kind.TEXT, TutorialText.of("Hi"), TutorialPopup.Image.NONE, 0)), List.of(buttons));
    }

    private static TutorialPopup next() {
        return popup(true, Button.of("Next", Job.NEXT));
    }

    private static Tutorial publish(MinecraftServer server, Tutorial shape) {
        String id = TutorialService.create(server, null, "Console", shape.name()).tutorial().id();
        TutorialService.editDraft(server, null, "Console", id, t -> t.withPoints(shape.points()).withLinks(shape.links()));
        TutorialService.publish(server, null, "Console", id);
        return TutorialService.get(server, TutorialStage.PUBLISHED, id).orElseThrow();
    }

    private static void reset(MinecraftServer server) {
        Storage.useForTests(null);
        BspTeleport.useForTests(null);
        TutorialService.useRealClock();
        TutorialService.clearForTests(server);
        TutorialRunner.useReal();
        TutorialRunner.clearForTests(server);
        TutorialAdmin.useSenderForTests(null);
    }

    private static <T> T last(List<Object> sent, Class<T> type) {
        T found = null;
        for (Object o : sent) {
            if (type.isInstance(o)) {
                found = type.cast(o);
            }
        }
        return found;
    }

    private static void press(ServerPlayer p, String tutorial, int point, int index) {
        TutorialRunner.answer(p, new TutorialAnswerPacket(Action.BUTTON, tutorial, point, index));
    }

    @Nullable
    private static Link link(Tutorial t, int from, int to) {
        for (Link l : t.links()) {
            if (l.from() == from && l.to() == to) {
                return l;
            }
        }
        return null;
    }

    private static boolean noPath(Tutorial t, int from, int to) {
        return t.issues().stream().anyMatch(i -> i.problem() == Problem.NO_PATH && i.from() == from && i.to() == to);
    }

    @GameTest(template = EMPTY)
    public void at_once_is_kept_only_where_the_points_allow_it(GameTestHelper h) {
        String s = "alpha", o = "minecraft:overworld";
        List<Point> ps = List.of(
                new Point(0, "Welcome", "", 0, 0, Place.NONE, next()),
                new Point(1, "Market", "", 0, 0, new Place(s, o, 0, 64, 0, 2), next()),
                new Point(2, "Prices", "", 0, 0, new Place(s, o, 3, 64, 1, 2), next()),        // sqrt(10) from Market: spheres of 2 + 2 overlap
                new Point(3, "Office", "", 0, 0, new Place(s, o, 7, 64, 1, 2), next()),        // 4 from Prices: just touching
                new Point(4, "Far", "", 0, 0, new Place(s, o, 40, 64, 1, 2), next()),          // 33 from Office: apart
                new Point(5, "Nether", "", 0, 0, new Place(s, "minecraft:the_nether", 40, 64, 1, 2), next()), // same blocks, another world
                new Point(6, "Quiz", "", 0, 0, Place.NONE, next()));                            // no place: nothing to choose
        List<Link> ls = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            ls.add(new Link(i, i + 1, List.of(), true));
        }
        Tutorial t = Tutorial.create("At once").withPoints(ps).withLinks(ls).sanitised();
        h.assertTrue(link(t, 0, 1).atOnce(), "from a point with no place to a placed one (D938)");
        h.assertTrue(link(t, 1, 2).atOnce() && link(t, 2, 3).atOnce(), "spheres that overlap, or just touch (radii added)");
        h.assertTrue(!link(t, 3, 4).atOnce(), "apart: dropped");
        h.assertTrue(!link(t, 4, 5).atOnce(), "another world: dropped, it keeps TAKE ME THERE");
        h.assertTrue(!link(t, 5, 6).atOnce(), "a next point with no place always opens at once: nothing kept");
        h.assertTrue(!noPath(t, 1, 2) && !noPath(t, 2, 3) && noPath(t, 3, 4), "an at-once link is not marked \"no path\"; one apart still is: " + t.issues());
        // the table's text keeps it, and a path drawn before stays stored beside it
        List<BlockPos> walked = List.of(new BlockPos(0, 64, 0), new BlockPos(3, 64, 1));
        Tutorial withPath = t.withLinks(t.links().stream().map(l -> l.from() == 1 ? l.withPath(walked) : l).toList()).sanitised();
        Tutorial back = Tutorial.decode(withPath.encode());
        h.assertTrue(back != null && link(back, 1, 2).atOnce() && link(back, 1, 2).path().equals(walked) && !link(back, 3, 4).atOnce(),
                "kept through the table's text, with the path drawn before it");
        h.assertTrue(!link(Tutorial.decode(Tutorial.create("Old").withPoints(ps).withLinks(List.of(new Link(1, 2, List.of()))).encode()), 1, 2).atOnce(),
                "a copy saved without the flag reads as off");
        // a point moved away drops it (D940), and the link is marked again
        List<Point> moved = new ArrayList<>(t.points());
        moved.set(2, moved.get(2).withPlace(new Place(s, o, 20, 64, 1, 2)));
        Tutorial after = t.withPoints(moved).sanitised();
        h.assertTrue(!link(after, 1, 2).atOnce() && noPath(after, 1, 2), "moved apart: AT ONCE dropped and \"no path\" shown");
        moved.set(2, moved.get(2).withPlace(new Place(s, o, 3, 64, 1, 2)));
        h.assertTrue(!link(after.withPoints(moved).sanitised(), 1, 2).atOnce(), "moving it back does not choose it again");
        h.assertTrue(Tutorial.atOnceAllowed(ps.get(0), ps.get(1)) && !Tutorial.atOnceAllowed(ps.get(1), ps.get(0)),
                "allowed one way only: a next point with no place has no choice");
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void an_at_once_link_opens_the_next_popup_wherever_the_player_stands(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        List<Object> sent = new ArrayList<>();
        ServerPlayer p = TestPlayers.mockServerPlayer(h);
        try {
            reset(server);
            TutorialRunner.useForTests(System::currentTimeMillis, (pl, x) -> sent.add(x));
            String d = dim(p);
            List<Point> ps = List.of(
                    new Point(0, "Market", "", 0, 0, new Place(here(), d, 0, 64, 0, 2), next()),
                    new Point(1, "Prices", "", 0, 0, new Place(here(), d, 3, 64, 0, 2), next()),
                    new Point(2, "Office", "", 0, 0, new Place(here(), d, 40, 64, 0, 2), next()),
                    new Point(3, "Walk on", "", 0, 0, new Place(here(), d, 43, 64, 0, 2), popup(false)),
                    new Point(4, "Last", "", 0, 0, new Place(here(), d, 46, 64, 0, 2), next()));
            List<BlockPos> path = List.of(new BlockPos(3, 64, 0), new BlockPos(20, 64, 0), new BlockPos(40, 64, 0));
            Tutorial t = publish(server, Tutorial.create("Market").withPoints(ps).withLinks(List.of(
                    new Link(0, 1, List.of(), true), new Link(1, 2, path, true), new Link(2, 3, List.of(), true), new Link(3, 4, List.of(), true))).sanitised());
            h.assertTrue(link(t, 0, 1).atOnce() && !link(t, 1, 2).atOnce() && link(t, 3, 4).atOnce(), "published as chosen, the one apart dropped");
            p.setPos(0.5, 64, 0.5);
            TutorialRunner.joinForTests(p);
            TutorialRunner.afterRules(p);
            TutorialRunner.start(p, t.id());
            h.assertTrue(last(sent, TutorialPopupPacket.class).point() == 0, "the first point, where the player stands");
            // walked off out of both spheres while reading: NEXT still opens Prices at once
            p.setPos(-30.5, 64, 0.5);
            sent.clear();
            press(p, t.id(), 0, 0);
            TutorialProgress at = TutorialRunner.active(server, p.getUUID()).orElseThrow();
            h.assertTrue(at.point() == 1 && at.reached() && last(sent, TutorialPopupPacket.class) != null && last(sent, TutorialPopupPacket.class).point() == 1,
                    "an at-once link opens the next popup as soon as the one before closes, wherever the player stands (D937): " + at);
            h.assertTrue(last(sent, TutorialGuidePacket.class) == null || last(sent, TutorialGuidePacket.class).equals(TutorialGuidePacket.CLEAR),
                    "no way there is shown");
            // a link with a path: the way there, as before
            sent.clear();
            press(p, t.id(), 1, 0);
            at = TutorialRunner.active(server, p.getUUID()).orElseThrow();
            TutorialGuidePacket guide = last(sent, TutorialGuidePacket.class);
            h.assertTrue(at.point() == 2 && !at.reached() && guide != null && guide.point() == 2 && guide.path().equals(path),
                    "a walked path still leads there: " + guide);
            // arriving, then a walking popup that fades: its at-once link opens the last point straight away
            p.setPos(40.5, 64, 0.5);
            TutorialRunner.checkForTests(p);
            press(p, t.id(), 2, 0);
            h.assertTrue(TutorialRunner.active(server, p.getUUID()).orElseThrow().reached(), "Walk on opens at once after Office");
            p.setPos(80.5, 64, 0.5);
            sent.clear();
            TutorialRunner.answer(p, new TutorialAnswerPacket(Action.WALKED, t.id(), 3, -1));
            at = TutorialRunner.active(server, p.getUUID()).orElseThrow();
            h.assertTrue(at.point() == 4 && at.reached() && last(sent, TutorialPopupPacket.class).point() == 4,
                    "after a walking popup fades, an at-once link opens the next popup though the player walked away: " + at);
            // the last point's NEXT
            press(p, t.id(), 4, 0);
            h.assertTrue(TutorialRunner.progress(server, p.getUUID(), t.id()).state() == TutorialProgress.State.FINISHED, "the last NEXT finishes it");
        } finally {
            reset(server);
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void at_once_never_crosses_servers_and_opens_on_arrival(GameTestHelper h) throws Exception {
        MinecraftServer server = h.getLevel().getServer();
        List<Object> sent = new ArrayList<>();
        MemoryBackend db = new MemoryBackend();
        Storage alpha = Storage.startWith(server, db, "alpha");
        Storage beta = Storage.startWith(server, db, "beta");
        alpha.drain();
        beta.drain();
        ServerPlayer p = TestPlayers.mockServerPlayer(h);
        try {
            reset(server);
            Storage.useForTests(alpha);
            TutorialRunner.useForTests(System::currentTimeMillis, (pl, x) -> sent.add(x));
            List<Point> ps = List.of(
                    new Point(0, "Welcome", "", 0, 0, Place.NONE, next()),
                    new Point(1, "Hub", "", 0, 0, new Place("beta", dim(p), 500, 64, 500, 2), next()));
            Tutorial t = publish(server, Tutorial.create("Hub").withPoints(ps).withLinks(List.of(new Link(0, 1, List.of(), true))).sanitised());
            alpha.drain();
            h.assertTrue(link(t, 0, 1).atOnce(), "from a point with no place, AT ONCE may be chosen for a point anywhere");
            p.setPos(0.5, 64, 0.5);
            TutorialRunner.onLogin(p);
            TutorialRunner.afterRules(p);
            alpha.drain();
            alpha.drain();
            TutorialRunner.start(p, t.id());
            sent.clear();
            press(p, t.id(), 0, 0);
            alpha.drain();
            TutorialProgress at = TutorialRunner.active(server, p.getUUID()).orElseThrow();
            h.assertTrue(at.point() == 1 && !at.reached() && last(sent, TutorialPopupPacket.class) == TutorialPopupPacket.CLOSE,
                    "on another server it does not open here: the player is sent there (or told where) as before (D938): " + at);
            // logging in again on this server reaches the point through the login's own step: still not opened here
            TutorialRunner.clearForTests(server);
            sent.clear();
            TutorialRunner.onLogin(p);
            TutorialRunner.afterRules(p);
            alpha.drain();
            alpha.drain();
            at = TutorialRunner.active(server, p.getUUID()).orElseThrow();
            TutorialPopupPacket shown = last(sent, TutorialPopupPacket.class);
            h.assertTrue(at.point() == 1 && !at.reached() && (shown == null || shown.point() != 1),
                    "a login on the wrong server does not open it at once (audit of SU-204): " + at);
            TutorialRunner.resume(p);
            at = TutorialRunner.active(server, p.getUUID()).orElseThrow();
            h.assertTrue(!at.reached(), "nor does /tutorial resume");
            // on the other server the tutorial resumes and the popup opens at once, far from its place
            TutorialRunner.clearForTests(server);
            Storage.useForTests(beta);
            sent.clear();
            TutorialRunner.onLogin(p);
            TutorialRunner.afterRules(p);
            beta.drain();
            beta.drain();
            at = TutorialRunner.active(server, p.getUUID()).orElseThrow();
            h.assertTrue(at.point() == 1 && at.reached() && last(sent, TutorialPopupPacket.class) != null && last(sent, TutorialPopupPacket.class).point() == 1,
                    "arriving on its server, the point opens at once though the player is 700 blocks from it: " + at);
        } finally {
            alpha.close();
            beta.close();
            reset(server);
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void the_builder_save_keeps_at_once_where_allowed(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        ServerPlayer admin = TestPlayers.mockServerPlayer(h);
        server.getPlayerList().getOps().add(new ServerOpListEntry(admin.getGameProfile(), 4, false));
        try {
            reset(server);
            TutorialAdmin.useSenderForTests((pl, x) -> {
            });
            String d = dim(admin);
            String id = TutorialService.create(server, admin, "", "Saved").tutorial().id();
            List<Point> ps = List.of(
                    new Point(0, "Gate", "", 0, 0, new Place(here(), d, 0, 64, 0, 2), next()),
                    new Point(1, "Hall", "", 40, 0, new Place(here(), d, 2, 64, 0, 2), next()),
                    new Point(2, "Tower", "", 80, 0, new Place(here(), d, 60, 64, 0, 2), next()));
            TutorialService.editDraft(server, admin, "", id, t -> t.withPoints(ps).withLinks(List.of(new Link(0, 1, List.of()), new Link(1, 2, List.of()))));
            Tutorial draft = TutorialService.get(server, TutorialStage.DRAFT, id).orElseThrow();
            CompoundTag save = new CompoundTag();
            save.put("tutorial", draft.withLinks(List.of(new Link(0, 1, List.of(), true), new Link(1, 2, List.of(), true))).save());
            TutorialAdmin.save(admin, save);
            Tutorial now = TutorialService.get(server, TutorialStage.DRAFT, id).orElseThrow();
            h.assertTrue(link(now, 0, 1).atOnce() && !link(now, 1, 2).atOnce(), "the builder's AT ONCE is saved where allowed, refused where apart");
            save.put("tutorial", now.withLinks(List.of(new Link(0, 1, List.of(), false), now.links().get(1))).save());
            TutorialAdmin.save(admin, save);
            h.assertTrue(!link(TutorialService.get(server, TutorialStage.DRAFT, id).orElseThrow(), 0, 1).atOnce(), "and taken off again");
        } finally {
            server.getPlayerList().getOps().remove(admin.getGameProfile());
            reset(server);
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void at_once_waits_for_the_points_world_then_opens_on_entering_it(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        List<Object> sent = new ArrayList<>();
        ServerPlayer p = TestPlayers.mockServerPlayer(h);
        net.minecraft.server.level.ServerLevel home = h.getLevel(), nether = server.getLevel(net.minecraft.world.level.Level.NETHER);
        try {
            reset(server);
            TutorialRunner.useForTests(System::currentTimeMillis, (pl, x) -> sent.add(x));
            List<Point> ps = List.of(
                    new Point(0, "Welcome", "", 0, 0, Place.NONE, next()),
                    new Point(1, "Fortress", "", 0, 0, new Place(here(), "minecraft:the_nether", 500, 64, 500, 2), next()));
            Tutorial t = publish(server, Tutorial.create("Nether").withPoints(ps).withLinks(List.of(new Link(0, 1, List.of(), true))).sanitised());
            h.assertTrue(nether != null && link(t, 0, 1).atOnce(), "AT ONCE from a point with no place to one in another world");
            p.setPos(0.5, 64, 0.5);
            TutorialRunner.joinForTests(p);
            TutorialRunner.afterRules(p);
            TutorialRunner.start(p, t.id());
            press(p, t.id(), 0, 0);
            TutorialRunner.resume(p);
            TutorialRunner.checkForTests(p);
            TutorialProgress at = TutorialRunner.active(server, p.getUUID()).orElseThrow();
            h.assertTrue(at.point() == 1 && !at.reached(), "in the overworld the nether point is not opened, after a press, a resume or a check (D938): " + at);
            // arriving in its world (a portal, a move): it opens at once, 700 blocks from its place
            p.setServerLevel(nether);
            sent.clear();
            TutorialRunner.checkForTests(p);
            at = TutorialRunner.active(server, p.getUUID()).orElseThrow();
            h.assertTrue(at.reached() && last(sent, TutorialPopupPacket.class) != null && last(sent, TutorialPopupPacket.class).point() == 1,
                    "entering the point's world opens it at once: " + at);
        } finally {
            p.setServerLevel(home);
            reset(server);
        }
        h.succeed();
    }
}
