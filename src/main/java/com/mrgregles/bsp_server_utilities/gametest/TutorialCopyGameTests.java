package com.mrgregles.bsp_server_utilities.gametest;

import com.mrgregles.bsp_server_utilities.BSPServerUtilities;
import com.mrgregles.bsp_server_utilities.log.ActionLog;
import com.mrgregles.bsp_server_utilities.log.LogEntry;
import com.mrgregles.bsp_server_utilities.network.TutorialBlobPacket;
import com.mrgregles.bsp_server_utilities.network.TutorialEditPacket;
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

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Copying tutorial points (SU-203, SU-204; owner decisions D942 to D947): a copy of one point keeps its title, icon,
 * popup and radius, has a fresh id, no place, no links and no GO TO BRANCH buttons, lands below and to the right of
 * the original, and is refused when the tutorial is full; the builder's save keeps it. A group copy keeps places, the
 * links between the copied points with their paths and AT ONCE, and GO TO BRANCH buttons inside the group; links
 * into or out of it are not copied; FROM HERE TO THE END takes every point after one; the limits refuse it whole; the
 * server's COPY action does it for editors only, above the published copy's ids, and tells the admin's builder.
 */
@GameTestHolder(BSPServerUtilities.MODID)
@PrefixGameTestTemplate(false)
public class TutorialCopyGameTests {
    private static final String EMPTY = SetupGameTests.EMPTY;

    private static TutorialPopup popup(Button... buttons) {
        return new TutorialPopup(TutorialPopup.Size.SMALL, true, 8, TutorialPopup.DEFAULT_BACKGROUND, TutorialPopup.Placement.DEFAULT,
                List.of(new TutorialPopup.Box(0, 0, 6, 2, TutorialPopup.Kind.TEXT, TutorialText.of("Pick a way"), TutorialPopup.Image.NONE, 0)), List.of(buttons));
    }

    /** Welcome (no place) → Spawn Hall (placed, radius 5, a fork with two GO TO BRANCH and PREVIOUS) → Bank or Kit. */
    private static Tutorial tree() {
        Place hall = new Place("alpha", "minecraft:overworld", 100, 64, 0, 5);
        List<Point> ps = List.of(
                new Point(0, "Welcome", "", 0, 0, Place.NONE, popup(Button.of("Next", Job.NEXT))),
                new Point(1, "Spawn Hall", "minecraft:bell", 40, 10, hall,
                        popup(new Button("Full tour", 0x19D3B0, Job.BRANCH, 2, ""), new Button("Quick start", 0xFFD23A, Job.BRANCH, 3, ""), Button.of("Back", Job.PREVIOUS))),
                new Point(2, "The Bank", "", 80, 0, Place.NONE, popup(Button.of("Next", Job.NEXT))),
                new Point(3, "Starter Kit", "", 80, 40, Place.NONE, popup(Button.of("Next", Job.NEXT))));
        return Tutorial.create("Copies").withPoints(ps).withLinks(List.of(new Link(0, 1, List.of()), new Link(1, 2, List.of()), new Link(1, 3, List.of()))).sanitised();
    }

    @GameTest(template = EMPTY)
    public void a_copy_of_one_point_has_no_place_and_no_links(GameTestHelper h) {
        Tutorial t = tree();
        Tutorial c = t.withCopyOf(1, 10).orElseThrow();
        Point was = c.point(1), copy = c.point(10);
        h.assertTrue(copy != null && copy.title().equals("Spawn Hall") && copy.icon().equals("minecraft:bell"), "a fresh id, the same title and icon (D943)");
        h.assertTrue(!copy.place().isSet() && copy.place().radius() == 5, "no place, the same radius (D942): " + copy.place());
        h.assertTrue(copy.cx() == 40 + Tutorial.COPY_STEP && copy.cy() == 10 + Tutorial.COPY_STEP, "below and to the right of the original");
        h.assertTrue(copy.popup().size() == TutorialPopup.Size.SMALL && copy.popup().boxes().equals(was.popup().boxes()), "the same popup");
        h.assertTrue(copy.popup().buttons().size() == 1 && copy.popup().buttons().get(0).job() == Job.PREVIOUS,
                "its GO TO BRANCH buttons drop out, the others stay: " + copy.popup().buttons());
        h.assertTrue(c.links().size() == 3 && c.links().stream().noneMatch(l -> l.from() == 10 || l.to() == 10), "no links");
        h.assertTrue(was.equals(t.point(1)) && was.popup().buttons().size() == 3, "the original is untouched");
        h.assertTrue(c.issues().stream().anyMatch(i -> i.problem() == Problem.MANY_STARTS && i.point() == 10),
                "with no link into it the copy is marked as a second start until it is linked in");
        h.assertTrue(t.withCopyOf(7, 10).isEmpty() && t.withCopyOf(1, 2).isEmpty() && t.withCopyOf(1, -1).isEmpty(),
                "a missing point, a taken id or a negative one: nothing copied");
        // a full tutorial refuses (D947)
        List<Point> many = new ArrayList<>();
        for (int i = 0; i < Tutorial.MAX_POINTS; i++) {
            many.add(new Point(i, "P" + i, "", i * 30, 0, Place.NONE, popup(Button.of("Next", Job.NEXT))));
        }
        Tutorial full = Tutorial.create("Full").withPoints(many).sanitised();
        h.assertTrue(full.points().size() == Tutorial.MAX_POINTS && full.withCopyOf(0, 100).isEmpty(), "64 points: refused whole");
        h.assertTrue(full.withPoints(many.subList(0, 63)).sanitised().withCopyOf(0, 100).orElseThrow().points().size() == 64, "63: one more fits");
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void the_builder_save_keeps_a_copy(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        ServerPlayer admin = TestPlayers.mockServerPlayer(h);
        server.getPlayerList().getOps().add(new ServerOpListEntry(admin.getGameProfile(), 4, false));
        try {
            Storage.useForTests(null);
            TutorialService.clearForTests(server);
            TutorialAdmin.useSenderForTests((pl, x) -> {
            });
            String id = TutorialService.create(server, admin, "", "Copies").tutorial().id();
            Tutorial shape = tree();
            TutorialService.editDraft(server, admin, "", id, t -> t.withPoints(shape.points()).withLinks(shape.links()));
            Tutorial draft = TutorialService.get(server, TutorialStage.DRAFT, id).orElseThrow();
            CompoundTag save = new CompoundTag();
            save.put("tutorial", draft.withCopyOf(1, 4).orElseThrow().save());
            TutorialAdmin.save(admin, save);
            Tutorial now = TutorialService.get(server, TutorialStage.DRAFT, id).orElseThrow();
            Point copy = now.point(4);
            h.assertTrue(copy != null && copy.title().equals("Spawn Hall") && !copy.place().isSet() && copy.place().radius() == 5 && now.point(1).place().isSet(),
                    "the builder's copy is saved with no place; the original keeps its place: " + copy);
        } finally {
            server.getPlayerList().getOps().remove(admin.getGameProfile());
            TutorialAdmin.useSenderForTests(null);
            TutorialService.clearForTests(server);
            TutorialRunner.clearForTests(server);
        }
        h.succeed();
    }

    /** Bank (a fork: Market or Kit) → Market → Prices (at once) → Office → Portal (another server); Teams → Portal. */
    private static Tutorial town() {
        String a = "alpha", o = "minecraft:overworld";
        List<Point> ps = List.of(
                new Point(0, "Welcome", "", 0, 0, Place.NONE, popup(Button.of("Next", Job.NEXT))),
                new Point(1, "The Bank", "", 40, 0, new Place(a, o, 0, 64, 0, 2),
                        popup(new Button("Market", 0x19D3B0, Job.BRANCH, 2, ""), new Button("Kit", 0xFFD23A, Job.BRANCH, 7, ""))),
                new Point(2, "The Market", "", 80, 10, new Place(a, o, 30, 64, 0, 2), popup(Button.of("Next", Job.NEXT))),
                new Point(3, "Prices", "", 120, 20, new Place(a, o, 32, 64, 0, 2), popup(Button.of("Next", Job.NEXT))),
                new Point(4, "Land Office", "", 160, 0, new Place(a, o, 60, 64, 0, 2), popup(Button.of("Next", Job.NEXT))),
                new Point(5, "Portal Room", "", 200, 0, new Place("beta", o, 5, 70, 5, 2), popup(Button.of("End", Job.END))),
                new Point(6, "Teams Board", "", 160, 80, new Place(a, o, 90, 64, 0, 2), popup(Button.of("Next", Job.NEXT))),
                new Point(7, "Starter Kit", "", 80, 80, new Place(a, o, 90, 64, 30, 2), popup(Button.of("Next", Job.NEXT))));
        List<Link> ls = List.of(new Link(0, 1, List.of()), new Link(1, 2, walk(0, 30)), new Link(1, 7, walk(0, 90)),
                new Link(2, 3, List.of(), true), new Link(3, 4, walk(32, 60)), new Link(4, 5, List.of()),
                new Link(7, 6, walk(90, 90)), new Link(6, 5, List.of()));
        return Tutorial.create("Town").withPoints(ps).withLinks(ls).sanitised();
    }

    private static List<BlockPos> walk(int x0, int x1) {
        List<BlockPos> out = new ArrayList<>();
        for (int x = x0; x <= x1; x += 3) {
            out.add(new BlockPos(x, 64, 0));
        }
        return out;
    }

    private static Link link(Tutorial t, int from, int to) {
        for (Link l : t.links()) {
            if (l.from() == from && l.to() == to) {
                return l;
            }
        }
        return null;
    }

    @GameTest(template = EMPTY)
    public void a_group_copy_keeps_places_paths_and_the_links_between_its_points(GameTestHelper h) {
        Tutorial t = town();
        h.assertTrue(link(t, 2, 3).atOnce() && t.points().size() == 8 && t.links().size() == 8, "the town as drawn: " + t.links());
        Tutorial.GroupCopy c = t.withGroupCopy(Set.of(1, 2, 3), 20);
        Tutorial n = c.tutorial();
        h.assertTrue(n != null && c.ids().equals(java.util.Map.of(1, 20, 2, 21, 3, 22)), "fresh ids from 20, in the draft's order: " + c.ids());
        h.assertTrue(n.point(21).place().equals(t.point(2).place()) && n.point(21).title().equals("The Market"), "a group copy keeps places (D945)");
        h.assertTrue(link(n, 20, 21) != null && link(n, 20, 21).path().equals(walk(0, 30)), "a link between copied points keeps its path");
        h.assertTrue(link(n, 21, 22) != null && link(n, 21, 22).atOnce(), "and AT ONCE");
        h.assertTrue(n.links().size() == 10 && n.links().stream().noneMatch(l -> l.to() == 20 || l.from() == 22),
                "links into or out of the group are not copied: " + n.links());
        List<Button> bs = n.point(20).popup().buttons();
        h.assertTrue(bs.size() == 1 && bs.get(0).job() == Job.BRANCH && bs.get(0).target() == 21,
                "GO TO BRANCH to a copied point names its copy; to a point outside it drops out: " + bs);
        h.assertTrue(n.point(20).cy() == 0 + 20 + Tutorial.GROUP_GAP && n.point(22).cy() == 20 + 20 + Tutorial.GROUP_GAP && n.point(21).cx() == 80,
                "the copies land under the lowest original, the group's shape kept");
        h.assertTrue(n.point(1).equals(t.point(1)) && link(n, 1, 2).equals(link(t, 1, 2)), "the originals are untouched");
        // FROM HERE TO THE END
        Set<Integer> from = t.fromHere(1);
        h.assertTrue(from.equals(Set.of(1, 2, 7, 3, 4, 5, 6)), "the point and every point after it, down every branch: " + from);
        h.assertTrue(t.fromHere(4).equals(Set.of(4, 5)) && t.fromHere(99).isEmpty(), "from a later point; a missing one gives nothing");
        Tutorial all = t.withGroupCopy(t.fromHere(4), 10).tutorial();
        h.assertTrue(all != null && link(all, 10, 11) != null && all.point(11).place().server().equals("beta") && link(all, 6, 11) == null,
                "the stop on another server copied with its link; Teams Board's link into it is not");
        // ids already taken are passed over
        h.assertTrue(t.withGroupCopy(Set.of(2, 3), 6).ids().equals(java.util.Map.of(2, 8, 3, 9)), "a taken id is skipped");
        h.assertTrue(t.withGroupCopy(Set.of(42), 20).tutorial() == null, "nothing to copy: nothing done");
        h.assertTrue(t.withGroupCopy(Set.of(2), -1).tutorial() == null && t.withGroupCopy(Set.of(2, 3), Integer.MAX_VALUE).tutorial() == null,
                "no fresh id left (none above, or the range would wrap): refused, never a reused id (audit of SU-204)");
        h.assertTrue(t.withGroupCopy(Set.of(2), Integer.MAX_VALUE).ids().equals(java.util.Map.of(2, Integer.MAX_VALUE)), "the last id itself is used");
        // the limits (D947)
        List<Point> many = new ArrayList<>();
        for (int i = 0; i < 63; i++) {
            many.add(new Point(i, "P" + i, "", i * 30, 0, Place.NONE, popup(Button.of("Next", Job.NEXT))));
        }
        Tutorial nearlyFull = Tutorial.create("Nearly").withPoints(many).sanitised();
        Tutorial.GroupCopy over = nearlyFull.withGroupCopy(Set.of(0, 1), 100);
        h.assertTrue(over.tutorial() == null && over.tooManyPoints() && over.pointsFit() == 1, "63 points and 2 to copy: refused whole, 1 fits");
        List<Link> dense = new ArrayList<>();
        for (int i = 0; i < 20 && dense.size() < Tutorial.MAX_LINKS; i++) {
            for (int j = i + 1; j < 20 && dense.size() < Tutorial.MAX_LINKS; j++) {
                dense.add(new Link(i, j, List.of()));
            }
        }
        Tutorial busy = Tutorial.create("Busy").withPoints(many.subList(0, 20)).withLinks(dense).sanitised();
        Tutorial.GroupCopy links = busy.withGroupCopy(Set.of(0, 1, 2), 100);
        h.assertTrue(busy.links().size() == Tutorial.MAX_LINKS && links.tutorial() == null && links.tooManyLinks(), "128 links: a copy adding links is refused");
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void the_copy_action_copies_on_the_server_for_editors(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        ServerPlayer admin = TestPlayers.mockServerPlayer(h), player = TestPlayers.mockServerPlayer(h);
        server.getPlayerList().getOps().add(new ServerOpListEntry(admin.getGameProfile(), 4, false));
        List<Object> sent = new ArrayList<>();
        try {
            Storage.useForTests(null);
            TutorialService.clearForTests(server);
            TutorialAdmin.useSenderForTests((pl, x) -> sent.add(x));
            String id = TutorialService.create(server, admin, "", "Town copy " + admin.getUUID()).tutorial().id();
            Tutorial shape = town();
            TutorialService.editDraft(server, admin, "", id, t -> t.withPoints(shape.points()).withLinks(shape.links()));
            TutorialService.publish(server, admin, "", id);
            // the draft loses Teams Board (id 6) and Starter Kit (7): new ids still go above the published 7
            Tutorial d = TutorialService.get(server, TutorialStage.DRAFT, id).orElseThrow();
            TutorialService.editDraft(server, admin, "", id, t -> t.withPoints(d.points().subList(0, 6))
                    .withLinks(d.links().stream().filter(l -> l.from() < 6 && l.to() < 6).toList()));
            // a player who may not edit: nothing
            TutorialAdmin.edit(player, new TutorialEditPacket(TutorialEditPacket.Action.COPY, id, -1, 0, "2,3"));
            h.assertTrue(TutorialService.get(server, TutorialStage.DRAFT, id).orElseThrow().points().size() == 6, "only editors copy");
            sent.clear();
            TutorialAdmin.edit(admin, TutorialEditPacket.of(TutorialEditPacket.Action.OPEN, id));
            sent.clear();
            TutorialAdmin.edit(admin, new TutorialEditPacket(TutorialEditPacket.Action.COPY, id, -1, 0, "2, 3,x,99"));
            Tutorial now = TutorialService.get(server, TutorialStage.DRAFT, id).orElseThrow();
            h.assertTrue(now.point(8) != null && now.point(9) != null && now.point(8).place().equals(now.point(2).place())
                            && link(now, 8, 9) != null && link(now, 8, 9).atOnce(),
                    "COPY: the listed points copied on the server with their places and AT ONCE, ids above the published 7: " + now.points().size());
            TutorialBlobPacket.Collector col = new TutorialBlobPacket.Collector();
            CompoundTag view = null;
            for (Object o : sent) {
                if (o instanceof TutorialBlobPacket b) {
                    CompoundTag got = col.add(b);
                    if (got != null) {
                        view = got;
                    }
                }
            }
            h.assertTrue(view != null && java.util.Arrays.equals(view.getCompound("copy").getIntArray("ids"), new int[]{8, 9}),
                    "the admin's builder is told which points are the copies: " + view);
            h.assertTrue(TutorialService.get(server, TutorialStage.PUBLISHED, id).orElseThrow().points().size() == 8, "the published copy is untouched");
            boolean logged = ActionLog.recent(server, 50, false, List.of(LogEntry.TUTORIAL)).stream().anyMatch(e -> e.text().contains("copied 2 points in the tutorial Town copy"));
            h.assertTrue(logged, "a copy is in the Action Log");
            // FROM HERE TO THE END from the Land Office (4): it and the Portal Room
            sent.clear();
            TutorialAdmin.edit(admin, new TutorialEditPacket(TutorialEditPacket.Action.COPY, id, 4, 1, ""));
            Tutorial more = TutorialService.get(server, TutorialStage.DRAFT, id).orElseThrow();
            h.assertTrue(more.point(10) != null && more.point(10).title().equals("Land Office") && more.point(11) != null && link(more, 10, 11) != null,
                    "FROM HERE TO THE END copies the point and every point after it");
            // a refused copy says why
            List<Point> fill = new ArrayList<>(more.points());
            for (int i = 0; fill.size() < Tutorial.MAX_POINTS; i++) {
                fill.add(new Point(200 + i, "Filler " + i, "", 0, 300 + i, Place.NONE, popup(Button.of("Next", Job.NEXT))));
            }
            TutorialService.editDraft(server, admin, "", id, t -> t.withPoints(fill));
            sent.clear();
            TutorialAdmin.edit(admin, new TutorialEditPacket(TutorialEditPacket.Action.COPY, id, -1, 0, "2,3"));
            col = new TutorialBlobPacket.Collector();
            view = null;
            for (Object o : sent) {
                if (o instanceof TutorialBlobPacket b) {
                    CompoundTag got = col.add(b);
                    if (got != null) {
                        view = got;
                    }
                }
            }
            h.assertTrue(TutorialService.get(server, TutorialStage.DRAFT, id).orElseThrow().points().size() == Tutorial.MAX_POINTS
                            && view != null && view.getCompound("copy").getString("refused").equals("points") && view.getCompound("copy").getInt("fit") == 0,
                    "a full tutorial: nothing copied, and the builder is told why: " + (view == null ? null : view.getCompound("copy")));
        } finally {
            server.getPlayerList().getOps().remove(admin.getGameProfile());
            TutorialAdmin.useSenderForTests(null);
            TutorialService.clearForTests(server);
            TutorialRunner.clearForTests(server);
        }
        h.succeed();
    }
}
