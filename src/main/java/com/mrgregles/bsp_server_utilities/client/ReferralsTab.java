package com.mrgregles.bsp_server_utilities.client;

import com.mrgregles.bsp_server_utilities.network.AdminReferralsEditPacket;
import com.mrgregles.bsp_server_utilities.network.AdminReferralsPacket;
import com.mrgregles.bsp_server_utilities.network.RewardCard;
import com.mrgregles.bsp_server_utilities.network.ServerUtilsNetwork;
import com.mrgregles.bsp_server_utilities.referral.ReferralReward;
import com.mrgregles.bsp_server_utilities.referral.ReferralRewards;
import com.mrgregles.bsp_server_utilities.referral.ReferralSettings;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * The REFERRALS tab (SU-240; look CD A as refined in set CE 4a and 4b, D1025, D1026). On the left the switch, the hours
 * to play, the weekly cap and both rewards: nine slots each (a stack from the inventory row below is added to the reward
 * picked, a stack in a reward is taken out by clicking it), pieces, points and a kit; "Not saved", UNDO and SAVE. On the
 * right every referral with filter chips and a search, a bar or the paid or cancelled state, the chosen row's line, and
 * CANCEL (while playing, R4) and NEW CODE for whoever shared the code, each on two presses. A Moderator sees it all
 * read-only.
 */
final class ReferralsTab {
    /** What the tab needs from the screen it is drawn in: the /su panel, or a Moderator's own window. */
    interface Host {
        Font font();

        void addBox(EditBox box);

        int pageW();

        int pageH();

        /** Makes the boxes again (they take the values kept here). */
        void rebuild();
    }

    private static final int LX = 8, LW = 186, TOP = 24, SLOT = 17, KEY_H = 13, ROW = 11, REFRESH_TICKS = 100, KIT_LINES = 8;
    /** Below this the page can't hold both columns: it says so instead. */
    private static final int MIN_W = LX + LW + 10 + 200, MIN_H = 200;
    private static final long SURE_MS = 3000, NOTE_MS = 3000;
    private static final float TINY = 0.6f, SMALL = 0.7f;
    private static final int OK = 0xFF8FE04A, AMBER = 0xFFF2B544, SEL_BG = 0xFF1E1830, RED_EDGE = 0xFF5A2A2A;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);

    private final Host host;
    @Nullable
    private AdminReferralsPacket data;
    private ReferralSettings saved = ReferralSettings.fresh(0);
    /** The settings the boxes were filled from: what SAVE changes (another admin's save since makes it stale). */
    private ReferralSettings base = saved;
    // what is typed and picked, kept here because the boxes are made again on every resize
    private String fHours = "", fCap = "", fRefPieces = "", fRefPoints = "", fNewPieces = "", fNewPoints = "", fSearch = "";
    private final List<String> refItems = new ArrayList<>(), newItems = new ArrayList<>();
    private String refKit = "", newKit = "";
    /** The reward an inventory click adds to: 0 the player who shared the code, 1 the new player. */
    private int target;
    /** The kit picker open for a reward (0 or 1), or -1. */
    private int picker = -1;
    private int invRow, listScroll, refreshIn, kitScroll;
    private String filter = "all";
    @Nullable
    private UUID chosen;
    private long cancelSure, codeSure, noteUntil;
    private String note = "";
    private int noteColour = Ui.MUTED;
    private boolean loading, sent;
    private long sentAt;

    ReferralsTab(Host host) {
        this.host = host;
    }

    private boolean editor() {
        return data != null && data.editor();
    }

    void open() {
        refreshIn = REFRESH_TICKS;
        ServerUtilsNetwork.CHANNEL.sendToServer(AdminReferralsEditPacket.ask());
    }

    void tick() {
        if (--refreshIn <= 0) {
            open();
        }
    }

    void accept(AdminReferralsPacket p) {
        boolean first = data == null;
        data = p;
        ReferralSettings s = ReferralSettings.decode(p.settings());
        if (s != null) {
            saved = s;
        }
        if (first || !dirty() || p.note().equals("saved")) {
            load(); // the boxes are made again only when a value changed, so typing in FIND goes on
        }
        if (!p.note().isEmpty()) {
            sent = false;
        }
        String name = p.noteName();
        switch (p.note()) {
            case "saved" -> showNote(Tr.t("referrals.tab.note.saved"), OK);
            case "unchanged" -> showNote(Tr.t("referrals.tab.note.unchanged"), Ui.MUTED);
            case "on" -> showNote(Tr.t("referrals.tab.note.on"), OK);
            case "off" -> showNote(Tr.t("referrals.tab.note.off"), AMBER);
            case "cancelled" -> showNote(Tr.t("referrals.tab.note.cancelled", name), OK);
            case "new_code" -> showNote(Tr.t("referrals.tab.note.new_code", name), OK);
            case "not_playing" -> showNote(Tr.t("referrals.tab.note.not_playing"), Ui.BAD);
            case "no_code" -> showNote(Tr.t("referrals.tab.note.no_code"), Ui.BAD);
            case "bad" -> showNote(Tr.t("referrals.tab.note.bad"), Ui.BAD);
            case "bad_kit" -> showNote(Tr.t("referrals.tab.note.bad_kit", name), Ui.BAD);
            case "bad_item" -> showNote(Tr.t("referrals.tab.note.bad_item", name), Ui.BAD);
            case "too_big" -> showNote(Tr.t("referrals.tab.note.too_big"), Ui.BAD);
            case "stale" -> showNote(Tr.t("referrals.tab.note.stale"), Ui.BAD);
            case "refused" -> showNote(Tr.t("referrals.tab.note.refused"), Ui.BAD);
            case "failed" -> showNote(Tr.t("referrals.tab.note.failed"), Ui.BAD);
            default -> {
            }
        }
    }

    private void showNote(String text, int colour) {
        note = text;
        noteColour = colour;
        noteUntil = System.currentTimeMillis() + NOTE_MS;
    }

    // ------------------------------------------------------------------ the settings as typed

    /** The boxes back to what is saved (UNDO, or a fresh answer while nothing is typed); made again only if a value changed. */
    private void load() {
        String before = shown();
        base = saved;
        loading = true;
        fHours = hoursText(saved.minutes());
        fCap = saved.weekCap() == 0 ? "" : Integer.toString(saved.weekCap());
        fRefPieces = number(saved.forReferrer().pieces());
        fRefPoints = number(saved.forReferrer().points());
        fNewPieces = number(saved.forNew().pieces());
        fNewPoints = number(saved.forNew().points());
        refItems.clear();
        refItems.addAll(saved.forReferrer().items());
        newItems.clear();
        newItems.addAll(saved.forNew().items());
        refKit = saved.forReferrer().kit();
        newKit = saved.forNew().kit();
        loading = false;
        if (!shown().equals(before)) {
            host.rebuild(); // the boxes are made again with these values
        }
    }

    /** What the boxes show, to tell whether they must be made again. */
    private String shown() {
        return String.join("\u001f", fHours, fCap, fRefPieces, fRefPoints, fNewPieces, fNewPoints);
    }

    private static String number(long n) {
        return n == 0 ? "" : Long.toString(n);
    }

    /** 90 → "1.5", 60 → "1", 100 → "1.67". */
    static String hoursText(int minutes) {
        String s = String.format(Locale.ROOT, "%.2f", minutes / 60.0);
        s = s.replaceAll("0+$", "");
        return s.endsWith(".") ? s.substring(0, s.length() - 1) : s;
    }

    /** The minutes typed as hours, or -1 when it isn't a number of hours from 1 minute to 100 hours. */
    static int minutesOf(String hours) {
        try {
            double h = Double.parseDouble(hours.trim().replace(',', '.'));
            int m = (int) Math.round(h * 60);
            return m < ReferralSettings.MIN_MINUTES || m > ReferralSettings.MAX_MINUTES ? -1 : m;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static long parse(String s) {
        try {
            return s.isBlank() ? 0 : Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** The settings as they would be saved, or null while a box holds something that isn't a number. */
    @Nullable
    private ReferralSettings typed() {
        int minutes = minutesOf(fHours);
        long cap = parse(fCap), rp = parse(fRefPieces), rq = parse(fRefPoints), np = parse(fNewPieces), nq = parse(fNewPoints);
        if (minutes < 0 || cap < 0 || cap > ReferralSettings.MAX_WEEK_CAP || rp < 0 || rq < 0 || np < 0 || nq < 0 || rq > ReferralReward.MAX_POINTS || nq > ReferralReward.MAX_POINTS
                || rp > ReferralReward.MAX_PIECES || np > ReferralReward.MAX_PIECES) {
            return null;
        }
        return new ReferralSettings(base.on(), base.sinceMs(), minutes, (int) cap, new ReferralReward(refItems, rp, (int) rq, refKit).sanitised(),
                new ReferralReward(newItems, np, (int) nq, newKit).sanitised(), base.revision());
    }

    private boolean dirty() {
        ReferralSettings t = typed();
        return t == null || !t.encode().equals(base.encode());
    }

    /** Changes typed here while another admin saved: SAVE would undo theirs, so it waits for UNDO. */
    private boolean stale() {
        return dirty() && saved.revision() != base.revision();
    }

    private void save() {
        ReferralSettings t = typed();
        if (t == null || sent) {
            return;
        }
        String s = t.encode();
        if (s.length() > AdminReferralsEditPacket.MAX_SETTINGS) {
            showNote(Tr.t("referrals.tab.note.too_big"), Ui.BAD);
            return;
        }
        sent = true;
        sentAt = System.currentTimeMillis();
        ServerUtilsNetwork.CHANNEL.sendToServer(new AdminReferralsEditPacket(AdminReferralsEditPacket.Action.SAVE, s, false, AdminReferralsEditPacket.NOBODY));
    }

    // ------------------------------------------------------------------ boxes

    void addWidgets(int x, int y) {
        if (data == null || tooSmall()) {
            return;
        }
        if (editor()) {
            int lx = x + LX;
            box(lx + 58, y + TOP + 14, 26, 6, fHours, s -> fHours = s, "0123456789.,");
            box(lx + 150, y + TOP + 14, 28, 4, fCap, s -> fCap = s, "0123456789")
                    .setHint(Component.literal(Tr.t("referrals.tab.cap_none")).withStyle(ChatFormatting.DARK_GRAY));
            int[] wy = {wellY(y, 0), wellY(y, 1)};
            box(lx + 30, wy[0] + 22, 34, 10, fRefPieces, s -> fRefPieces = s, "0123456789");
            box(lx + 90, wy[0] + 22, 26, 7, fRefPoints, s -> fRefPoints = s, "0123456789");
            box(lx + 30, wy[1] + 22, 34, 10, fNewPieces, s -> fNewPieces = s, "0123456789");
            box(lx + 90, wy[1] + 22, 26, 7, fNewPoints, s -> fNewPoints = s, "0123456789");
        }
        int rx = x + rightX(), sw = searchW();
        boolean below = searchBelow();
        EditBox search = box(below ? rx : rx + rightW() - sw, below ? y + TOP + 12 : y + TOP - 1, below ? rightW() : sw, 16, fSearch, s -> {
            fSearch = s;
            listScroll = 0;
        }, null);
        search.setHint(Component.literal(Tr.t("referrals.tab.find")).withStyle(ChatFormatting.DARK_GRAY));
    }

    private EditBox box(int x, int y, int w, int max, String value, java.util.function.Consumer<String> to, @Nullable String allowed) {
        EditBox b = new EditBox(host.font(), x, y, w, 11, Component.empty());
        b.setMaxLength(max);
        if (allowed != null) {
            b.setFilter(s -> s.chars().allMatch(c -> allowed.indexOf(c) >= 0));
        }
        loading = true;
        b.setValue(value);
        loading = false;
        b.setResponder(s -> {
            if (!loading) {
                to.accept(s);
            }
        });
        host.addBox(b);
        return b;
    }

    // ------------------------------------------------------------------ layout

    private int rightX() {
        return LX + LW + 10;
    }

    private int rightW() {
        return Math.max(80, host.pageW() - rightX() - 8);
    }

    private boolean tooSmall() {
        return host.pageW() < MIN_W || host.pageH() < MIN_H;
    }

    /** The chips' labels: All, Playing, Paid, Cancelled with their counts. */
    private List<String> chipLabels() {
        int playing = 0, paid = 0, cancelled = 0;
        for (var r : data.rows()) {
            switch (r.state()) {
                case "playing" -> playing++;
                case "paid" -> paid++;
                case "cancelled" -> cancelled++;
                default -> {
                }
            }
        }
        return List.of(Tr.t("referrals.tab.chip_all", data.rows().size()), Tr.t("referrals.tab.chip_playing", playing), Tr.t("referrals.tab.chip_paid", paid),
                Tr.t("referrals.tab.chip_cancelled", cancelled));
    }

    /** The chips' width, with room for a count to grow a digit before the boxes are made again. */
    private int chipsW() {
        int w = 10;
        for (String l : chipLabels()) {
            w += Ui.width(host.font(), l.toUpperCase(Locale.ROOT), TINY) + 11;
        }
        return w;
    }

    /** FIND beside the chips when there is room for it, else on its own line under them. */
    private boolean searchBelow() {
        return rightW() - chipsW() < 60;
    }

    private int searchW() {
        return Math.min(90, rightW() - chipsW());
    }

    /** The top of a reward's well (0: the player who shared the code, 1: the new player). */
    private static int wellY(int y, int which) {
        return y + TOP + 38 + which * 48;
    }

    // ------------------------------------------------------------------ drawing

    void render(GuiGraphics g, int x, int y, int mx, int my, List<Ui.Hit> hits) {
        Font font = host.font();
        if (data == null) {
            Ui.text(g, font, Ui.fit(font, Tr.t("referrals.tab.waiting"), host.pageW() - 2 * LX, SMALL), x + LX, y + TOP, Ui.MUTED, SMALL);
            return;
        }
        if (tooSmall()) {
            int ty = y + TOP;
            for (String l : Ui.wrap(font, Tr.t("referrals.tab.too_small"), host.pageW() - 2 * LX, SMALL)) {
                Ui.text(g, font, l, x + LX, ty, Ui.MUTED, SMALL);
                ty += 8;
            }
            return;
        }
        if (sent && System.currentTimeMillis() - sentAt > Ui.PENDING_MS) {
            sent = false; // no answer came: SAVE works again
        }
        List<Ui.Hit> overlay = new ArrayList<>();
        ItemStack hover = editor() ? settingsEditor(g, x, y, mx, my, hits, overlay) : settingsRead(g, x, y, mx, my);
        ItemStack listHover = list(g, x + rightX(), y, rightW(), mx, my, hits);
        if (hover == null) {
            hover = listHover;
        }
        hits.addAll(0, overlay); // the kit picker's list, over everything else
        if (hover != null && !hover.isEmpty() && picker < 0) {
            g.renderTooltip(font, hover, mx, my);
        }
    }

    /** An Admin's settings (4a). Returns the stack under the mouse. */
    @Nullable
    private ItemStack settingsEditor(GuiGraphics g, int x, int y, int mx, int my, List<Ui.Hit> hits, List<Ui.Hit> overlay) {
        Font font = host.font();
        int lx = x + LX, cy = y + TOP;
        boolean on = data.on();
        Ui.text(g, font, Component.literal(Tr.t("referrals.tab.title").toUpperCase(Locale.ROOT)).withStyle(ChatFormatting.BOLD), lx, cy, Ui.VIOLET, 0.8f);
        // the switch: the setup guide's REFERRALS switch
        int sx = lx + LW - 16;
        g.fill(sx, cy, sx + 16, cy + 8, on ? Ui.VIOLET : Ui.DIM);
        g.fill(on ? sx + 9 : sx + 1, cy + 1, (on ? sx + 9 : sx + 1) + 6, cy + 7, on ? 0xFF120D1C : 0xFF6B7180);
        String state = Tr.t(on ? "referrals.tab.on" : "referrals.tab.off");
        Ui.text(g, font, state, sx - 4 - Ui.width(font, state, TINY), cy + 1, on ? Ui.VIOLET : Ui.MUTED, TINY);
        hits.add(new Ui.Hit(sx - 30, cy - 2, 46, 12, () -> ServerUtilsNetwork.CHANNEL.sendToServer(
                new AdminReferralsEditPacket(AdminReferralsEditPacket.Action.SWITCH, "", !on, AdminReferralsEditPacket.NOBODY))));
        // hours and the cap
        Ui.text(g, font, Ui.fit(font, Tr.t("referrals.tab.hours"), 56, TINY), lx, cy + 16, Ui.MUTED, TINY);
        Ui.text(g, font, Ui.fit(font, Tr.t("referrals.tab.cap"), 50, TINY), lx + 98, cy + 16, Ui.MUTED, TINY);
        if (minutesOf(fHours) < 0) {
            Ui.text(g, font, Ui.fit(font, Tr.t("referrals.tab.hours_bad"), LW, TINY), lx, cy + 26, Ui.BAD, TINY);
        }
        ItemStack hover = null;
        for (int which = 0; which < 2; which++) {
            ItemStack h = rewardEditor(g, lx, wellY(y, which), which, mx, my, hits, overlay);
            if (h != null) {
                hover = h;
            }
        }
        // the admin's inventory, a row at a time (the wheel moves through the rows)
        int iy = wellY(y, 1) + 44;
        Ui.text(g, font, Ui.fit(font, Tr.t("referrals.tab.inventory").toUpperCase(Locale.ROOT), LW, TINY), lx, iy, Ui.MUTED, TINY);
        var player = Minecraft.getInstance().player;
        if (player != null) {
            for (int i = 0; i < 9; i++) {
                int slot = invRow * 9 + i, sx2 = lx + i * SLOT, sy2 = iy + 7;
                ItemStack s = player.getInventory().items.get(slot);
                boolean hot = mx >= sx2 && mx < sx2 + 16 && my >= sy2 && my < sy2 + 16;
                g.fill(sx2, sy2, sx2 + 16, sy2 + 16, Ui.SLOT);
                Ui.frame(g, sx2, sy2, 16, 16, hot && !s.isEmpty() ? Ui.VIOLET : Ui.DIM);
                g.renderItem(s, sx2, sy2);
                g.renderItemDecorations(host.font(), s, sx2, sy2);
                if (hot && !s.isEmpty()) {
                    hover = s;
                    ItemStack copy = s.copy();
                    hits.add(new Ui.Hit(sx2, sy2, 16, 16, () -> add(copy)));
                }
            }
            String rowName = Ui.fit(font, Tr.t("referrals.tab.row", invRow + 1), LW - 9 * SLOT - 2, TINY);
            Ui.text(g, font, rowName, lx + 9 * SLOT + 2, iy + 12, Ui.MUTED, TINY);
        }
        // the footer: the answer or "Not saved", UNDO, SAVE
        int fy = y + host.pageH() - 8 - KEY_H;
        boolean dirty = dirty(), stale = stale(), canSave = dirty && !stale && typed() != null && !sent;
        String save = Tr.t("referrals.tab.save"), undo = Tr.t("referrals.tab.undo");
        int ws = Ui.widthBold(font, save, TINY) + 16, wu = Ui.widthBold(font, undo, TINY) + 16;
        int kx = lx + LW - ws;
        g.fill(kx, fy, kx + ws, fy + KEY_H, canSave ? Ui.VIOLET : 0xFF3D2F5C);
        Ui.text(g, font, Component.literal(save).withStyle(ChatFormatting.BOLD), kx + 8, fy + 4, canSave ? Ui.INK : 0xFF7A6A99, TINY);
        if (canSave) {
            hits.add(new Ui.Hit(kx, fy, ws, KEY_H, this::save));
        }
        kx -= wu + 4;
        Ui.frame(g, kx, fy, wu, KEY_H, Ui.DIM);
        Ui.text(g, font, Component.literal(undo).withStyle(ChatFormatting.BOLD), kx + 8, fy + 4, dirty ? Ui.TEXT : 0xFF5A6170, TINY);
        if (dirty) {
            hits.add(new Ui.Hit(kx, fy, wu, KEY_H, this::load));
        }
        boolean bad = dirty && typed() == null && minutesOf(fHours) >= 0;
        String left = System.currentTimeMillis() < noteUntil ? note : stale ? Tr.t("referrals.tab.stale") : bad ? Tr.t("referrals.tab.bad_number")
                : dirty ? Tr.t("referrals.tab.not_saved") : "";
        int colour = System.currentTimeMillis() < noteUntil ? noteColour : stale || bad ? Ui.BAD : Ui.GOLD;
        List<String> lines = Ui.wrap(font, left, kx - lx - 6, TINY);
        for (int i = 0; i < Math.min(2, lines.size()); i++) {
            Ui.text(g, font, lines.get(i), lx, fy + (lines.size() == 1 ? 4 : 1 + i * 6), colour, TINY);
        }
        return hover;
    }

    /** One reward's well: its nine slots, pieces, points and the kit picker. Returns the stack under the mouse. */
    @Nullable
    private ItemStack rewardEditor(GuiGraphics g, int lx, int wy, int which, int mx, int my, List<Ui.Hit> hits, List<Ui.Hit> overlay) {
        Font font = host.font();
        Ui.text(g, font, Ui.fit(font, Tr.t(which == 0 ? "referrals.tab.for_referrer" : "referrals.tab.for_new").toUpperCase(Locale.ROOT), LW, TINY), lx, wy - 7, Ui.MUTED, TINY);
        Ui.inset(g, lx, wy, LW, 38);
        if (target == which) {
            Ui.frame(g, lx, wy, LW, 38, Ui.VIOLET);
        }
        hits.add(new Ui.Hit(lx, wy, LW, 20, () -> target = which));
        List<String> items = which == 0 ? refItems : newItems;
        ItemStack hover = null;
        for (int i = 0; i < ReferralReward.MAX_ITEMS; i++) {
            int sx = lx + 3 + i * 20, sy = wy + 3;
            boolean hot = mx >= sx && mx < sx + 16 && my >= sy && my < sy + 16;
            g.fill(sx, sy, sx + 16, sy + 16, Ui.SLOT);
            Ui.frame(g, sx, sy, 16, 16, hot && i < items.size() ? Ui.BAD : Ui.DIM);
            if (i < items.size()) {
                ItemStack s = ReferralRewards.stack(items.get(i));
                g.renderItem(s, sx, sy);
                g.renderItemDecorations(font, s, sx, sy);
                if (hot) {
                    hover = s;
                    int at = i;
                    hits.add(0, new Ui.Hit(sx, sy, 16, 16, () -> {
                        items.remove(at); // taken out of the reward (back to the inventory's choice)
                        target = which;
                    }));
                }
            }
        }
        Ui.text(g, font, Ui.fit(font, Tr.t("referrals.tab.pieces"), 26, TINY), lx + 3, wy + 24, Ui.MUTED, TINY);
        Ui.text(g, font, Ui.fit(font, Tr.t("referrals.tab.points"), 21, TINY), lx + 68, wy + 24, Ui.MUTED, TINY);
        // the kit picker
        String kit = which == 0 ? refKit : newKit;
        int kx = lx + 122, kw = LW - 125;
        g.fill(kx, wy + 21, kx + kw, wy + 33, Ui.SLOT);
        Ui.frame(g, kx, wy + 21, kw, 12, picker == which ? Ui.VIOLET : Ui.DIM);
        String shown = kit.isEmpty() ? Tr.t("referrals.tab.kit_none") : kitName(kit);
        Ui.text(g, font, Ui.fit(font, Tr.t("referrals.tab.kit", shown), kw - 6, TINY), kx + 3, wy + 24, kit.isEmpty() ? Ui.MUTED : Ui.TEXT, TINY);
        hits.add(new Ui.Hit(kx, wy + 21, kw, 12, () -> {
            picker = picker == which ? -1 : which;
            kitScroll = 0;
        }));
        if (picker == which) {
            List<AdminReferralsPacket.Kit> kits = new ArrayList<>();
            kits.add(new AdminReferralsPacket.Kit("", Tr.t("referrals.tab.kit_none")));
            kits.addAll(data.kits());
            int lines = Math.min(kits.size(), KIT_LINES);
            kitScroll = Math.max(0, Math.min(kitScroll, kits.size() - lines)); // the wheel moves through a longer list
            int ly = wy + 34, lh = lines * 10 + 2;
            g.pose().pushPose();
            g.pose().translate(0, 0, 300);
            g.fill(kx, ly, kx + kw, ly + lh, 0xFF0C0E12);
            Ui.frame(g, kx, ly, kw, lh, Ui.VIOLET);
            if (kitScroll > 0) {
                Ui.text(g, font, "\u25B2", kx + kw - 7, ly + 1, Ui.MUTED, TINY);
            }
            if (kitScroll + lines < kits.size()) {
                Ui.text(g, font, "\u25BC", kx + kw - 7, ly + lh - 6, Ui.MUTED, TINY);
            }
            for (int j = 0; j < lines; j++) {
                AdminReferralsPacket.Kit k = kits.get(kitScroll + j);
                int ry = ly + 1 + j * 10;
                boolean hot = mx >= kx && mx < kx + kw && my >= ry && my < ry + 10;
                if (hot) {
                    g.fill(kx + 1, ry, kx + kw - 1, ry + 10, SEL_BG);
                }
                Ui.text(g, font, Ui.fit(font, k.name(), kw - 12, TINY), kx + 3, ry + 2, k.id().equals(kit) ? Ui.VIOLET : Ui.TEXT, TINY);
                overlay.add(new Ui.Hit(kx, ry, kw, 10, () -> {
                    if (which == 0) {
                        refKit = k.id();
                    } else {
                        newKit = k.id();
                    }
                    picker = -1;
                }));
            }
            if (data.kits().isEmpty()) {
                Ui.text(g, font, Ui.fit(font, Tr.t("referrals.tab.no_kits"), kw - 6, TINY), kx + 3, ly + lh + 2, Ui.MUTED, TINY);
            }
            g.pose().popPose();
            overlay.add(new Ui.Hit(0, 0, 10_000, 10_000, () -> picker = -1)); // a click anywhere else closes it
        }
        return hover;
    }

    private String kitName(String id) {
        for (AdminReferralsPacket.Kit k : data.kits()) {
            if (k.id().equals(id)) {
                return k.name();
            }
        }
        return id;
    }

    /** An inventory stack added to the reward picked (at most nine). */
    private void add(ItemStack s) {
        List<String> items = target == 0 ? refItems : newItems;
        if (items.size() >= ReferralReward.MAX_ITEMS) {
            showNote(Tr.t("referrals.tab.note.full"), Ui.BAD);
            return;
        }
        String enc = ReferralRewards.encode(s);
        if (!enc.isEmpty()) {
            items.add(enc);
        }
    }

    /** A Moderator's settings (4b): read-only lines. Returns the stack under the mouse. */
    @Nullable
    private ItemStack settingsRead(GuiGraphics g, int x, int y, int mx, int my) {
        Font font = host.font();
        int lx = x + LX, cy = y + TOP;
        Ui.text(g, font, Component.literal(Tr.t("referrals.tab.title").toUpperCase(Locale.ROOT)).withStyle(ChatFormatting.BOLD), lx, cy, Ui.VIOLET, 0.8f);
        String state = Tr.t(data.on() ? "referrals.tab.on" : "referrals.tab.off");
        Ui.text(g, font, state, lx + LW - Ui.width(font, state, TINY), cy + 1, data.on() ? Ui.VIOLET : Ui.MUTED, TINY);
        String line = Tr.t(saved.weekCap() == 0 ? "referrals.tab.read_hours" : "referrals.tab.read_hours_cap", ReferralSettings.hoursText(saved.minutes()), saved.weekCap());
        Ui.text(g, font, Ui.fit(font, line, LW, TINY), lx, cy + 14, Ui.TEXT, TINY);
        ItemStack hover = null;
        int ry = cy + 28;
        for (int which = 0; which < 2; which++) {
            ReferralReward r = which == 0 ? saved.forReferrer() : saved.forNew();
            Ui.text(g, font, Ui.fit(font, Tr.t(which == 0 ? "referrals.tab.for_referrer" : "referrals.tab.for_new").toUpperCase(Locale.ROOT), LW, TINY), lx, ry, Ui.MUTED, TINY);
            ry += 7;
            List<RewardCard.Stack> stacks = new ArrayList<>();
            for (String item : r.items()) {
                stacks.add(new RewardCard.Stack(0, ReferralRewards.stack(item)));
            }
            if (!stacks.isEmpty()) {
                ItemStack h = RewardPopupScreen.slots(g, font, lx, ry, 9, stacks, mx, my, new ArrayList<>(), null);
                if (h != null) {
                    hover = h;
                }
                ry += SLOT + 2;
            }
            List<String> parts = new ArrayList<>();
            if (r.pieces() > 0) {
                parts.add(Tr.t("referrals.tab.read_pieces", String.format(Locale.ROOT, "%,d", r.pieces())));
            }
            if (r.points() > 0) {
                parts.add(Tr.t("referrals.tab.read_points", String.format(Locale.ROOT, "%,d", r.points())));
            }
            if (!r.kit().isEmpty()) {
                parts.add(kitName(r.kit()));
            }
            String text = parts.isEmpty() && stacks.isEmpty() ? Tr.t("referrals.tab.read_nothing") : String.join(" · ", parts);
            for (String l : Ui.wrap(font, text, LW, TINY)) {
                Ui.text(g, font, l, lx, ry, Ui.TEXT, TINY);
                ry += 7;
            }
            ry += 6;
        }
        for (String l : Ui.wrap(font, Tr.t("referrals.tab.read_only"), LW, TINY)) {
            Ui.text(g, font, l, lx, ry, Ui.MUTED, TINY);
            ry += 7;
        }
        if (System.currentTimeMillis() < noteUntil) {
            Ui.text(g, font, Ui.fit(font, note, LW, TINY), lx, y + host.pageH() - 14, noteColour, TINY);
        }
        return hover;
    }

    // ------------------------------------------------------------------ the list

    private boolean shown(AdminReferralsPacket.Row r) {
        if (!filter.equals("all") && !r.state().equals(filter)) {
            return false;
        }
        String q = fSearch.trim().toLowerCase(Locale.ROOT);
        return q.isEmpty() || r.name().toLowerCase(Locale.ROOT).contains(q) || r.referrerName().toLowerCase(Locale.ROOT).contains(q) || r.code().toLowerCase(Locale.ROOT).contains(q);
    }

    @Nullable
    private ItemStack list(GuiGraphics g, int x, int y, int w, int mx, int my, List<Ui.Hit> hits) {
        Font font = host.font();
        int cy = y + TOP;
        // the chips: All, Playing, Paid, Cancelled
        List<String> labels = chipLabels();
        int chipX = x;
        chipX = chip(g, chipX, cy, labels.get(0), "all", Ui.MUTED, mx, my, hits);
        chipX = chip(g, chipX, cy, labels.get(1), "playing", Ui.TEAL, mx, my, hits);
        chipX = chip(g, chipX, cy, labels.get(2), "paid", Ui.GOLD, mx, my, hits);
        chip(g, chipX, cy, labels.get(3), "cancelled", Ui.BAD, mx, my, hits);
        // the header and the rows (FIND has its own line under the chips on a narrow page)
        int ly = cy + 18 + (searchBelow() ? 13 : 0), footH = 42, bottom = y + host.pageH() - 8 - footH; // the keys under it end at pageH - 24, above the setup guide's footer
        int nameW = Math.min(60, w / 5), byW = Math.min(60, w / 5), codeW = 40;
        Ui.inset(g, x, ly, w, bottom - ly);
        Ui.text(g, font, Tr.t("referrals.tab.col_new").toUpperCase(Locale.ROOT), x + 4, ly + 3, Ui.MUTED, TINY);
        Ui.text(g, font, Tr.t("referrals.tab.col_by").toUpperCase(Locale.ROOT), x + 4 + nameW, ly + 3, Ui.MUTED, TINY);
        Ui.text(g, font, Tr.t("referrals.tab.col_code").toUpperCase(Locale.ROOT), x + 4 + nameW + byW, ly + 3, Ui.MUTED, TINY);
        Ui.text(g, font, Tr.t("referrals.tab.col_state").toUpperCase(Locale.ROOT), x + 4 + nameW + byW + codeW, ly + 3, Ui.MUTED, TINY);
        List<AdminReferralsPacket.Row> rows = data.rows().stream().filter(this::shown).toList();
        int fit = Math.max(1, (bottom - ly - 13) / ROW);
        listScroll = Math.max(0, Math.min(listScroll, rows.size() - fit));
        int ry = ly + 11;
        int minutes = saved.minutes();
        if (rows.isEmpty()) {
            Ui.text(g, font, Ui.fit(font, Tr.t(data.rows().isEmpty() ? "referrals.tab.none" : "referrals.tab.none_match"), w - 8, TINY), x + 4, ry + 3, Ui.MUTED, TINY);
        }
        for (int i = listScroll; i < Math.min(rows.size(), listScroll + fit); i++) {
            AdminReferralsPacket.Row r = rows.get(i);
            boolean sel = r.player().equals(chosen);
            if (sel) {
                g.fill(x + 1, ry, x + w - 1, ry + ROW, SEL_BG);
                g.fill(x + 1, ry, x + 3, ry + ROW, Ui.VIOLET);
            }
            Ui.text(g, font, Component.literal(Ui.fitBold(font, r.name(), nameW - 6, TINY)).withStyle(ChatFormatting.BOLD), x + 4, ry + 3, Ui.TEXT, TINY);
            Ui.text(g, font, Ui.fit(font, r.referrerName(), byW - 4, TINY), x + 4 + nameW, ry + 3, Ui.TEXT, TINY);
            Ui.text(g, font, Ui.fit(font, r.code(), codeW - 4, TINY), x + 4 + nameW + byW, ry + 3, Ui.MUTED, TINY);
            int sx = x + 4 + nameW + byW + codeW, sw = x + w - 4 - sx;
            switch (r.state()) {
                case "playing" -> {
                    String m = r.minutes() + "/" + minutes;
                    int mw = Ui.width(font, m, TINY);
                    int bw = Math.max(10, sw - mw - 4);
                    g.fill(sx, ry + 4, sx + bw, ry + 7, Ui.DIM);
                    g.fill(sx, ry + 4, sx + Math.round(bw * Math.min(1f, r.minutes() / (float) Math.max(1, minutes))), ry + 7, Ui.TEAL);
                    Ui.text(g, font, m, sx + bw + 4, ry + 3, Ui.MUTED, TINY);
                }
                case "paid" -> {
                    int cw = chipLabel(g, sx, ry + 1, Ui.fit(font, Tr.t("referrals.tab.paid_on", day(r.paidAt())), Math.max(10, sw - 6), TINY), Ui.GOLD);
                    String w2 = r.waiting() == 0 ? Tr.t("referrals.tab.taken") : Tr.t("referrals.tab.waiting_n", r.waiting(), ClientRewards.daysLeft(r.firstGone()));
                    if (sw - cw - 4 > 20) {
                        chipLabel(g, sx + cw + 3, ry + 1, Ui.fit(font, w2, sw - cw - 10, TINY), r.waiting() == 0 ? OK : Ui.MUTED);
                    }
                }
                case "cancelled" -> chipLabel(g, sx, ry + 1, Ui.fit(font, Tr.t("referrals.tab.cancelled_by", r.cancelledBy()), sw - 6, TINY), Ui.BAD);
                default -> {
                }
            }
            UUID id = r.player();
            hits.add(new Ui.Hit(x + 1, ry, w - 2, ROW, () -> {
                chosen = id;
                cancelSure = 0;
                codeSure = 0;
            }));
            ry += ROW;
        }
        // the chosen row's line and keys
        AdminReferralsPacket.Row pick = data.rows().stream().filter(r -> r.player().equals(chosen)).findFirst().orElse(null);
        int fy = bottom + 4;
        if (pick == null) {
            Ui.text(g, font, Ui.fit(font, Tr.t("referrals.tab.pick"), w, TINY), x, fy, Ui.MUTED, TINY);
            return null;
        }
        String line = pick.name() + " · " + Tr.t("referrals.tab.line_min", Math.min(pick.minutes(), minutes), minutes) + " · "
                + Tr.t("referrals.tab.line_used", pick.code(), day(pick.usedAt())) + (pick.here() ? " · " + Tr.t("referrals.tab.line_here") : "");
        Ui.text(g, font, Ui.fit(font, line, w, TINY), x, fy, Ui.MUTED, TINY);
        if (!editor()) {
            return null;
        }
        int ky = fy + 9;
        long now = System.currentTimeMillis();
        if (pick.state().equals("playing")) {
            String c = Tr.t(now < cancelSure ? "referrals.tab.sure" : "referrals.tab.cancel");
            int cw = Ui.widthBold(font, c, TINY) + 14;
            g.fill(x, ky, x + cw, ky + KEY_H, now < cancelSure ? 0xFF3A2A2A : Ui.PANEL);
            Ui.frame(g, x, ky, cw, KEY_H, now < cancelSure ? Ui.BAD : RED_EDGE);
            Ui.text(g, font, Component.literal(c).withStyle(ChatFormatting.BOLD), x + 7, ky + 4, Ui.BAD, TINY);
            UUID target = pick.player();
            hits.add(new Ui.Hit(x, ky, cw, KEY_H, () -> {
                if (System.currentTimeMillis() < cancelSure) {
                    cancelSure = 0;
                    ServerUtilsNetwork.CHANNEL.sendToServer(new AdminReferralsEditPacket(AdminReferralsEditPacket.Action.CANCEL, "", false, target));
                } else {
                    cancelSure = System.currentTimeMillis() + SURE_MS;
                }
            }));
        }
        String n = now < codeSure ? Tr.t("referrals.tab.sure") : Tr.t("referrals.tab.new_code", pick.referrerName());
        int nw = Math.min(w / 2, Ui.widthBold(font, n, TINY) + 14);
        int nx = x + w - nw;
        Ui.frame(g, nx, ky, nw, KEY_H, Ui.VIOLET);
        Ui.text(g, font, Component.literal(Ui.fitBold(font, n, nw - 8, TINY)).withStyle(ChatFormatting.BOLD), nx + 5, ky + 4, Ui.VIOLET, TINY);
        UUID referrer = pick.referrer();
        hits.add(new Ui.Hit(nx, ky, nw, KEY_H, () -> {
            if (System.currentTimeMillis() < codeSure) {
                codeSure = 0;
                ServerUtilsNetwork.CHANNEL.sendToServer(new AdminReferralsEditPacket(AdminReferralsEditPacket.Action.NEW_CODE, "", false, referrer));
            } else {
                codeSure = System.currentTimeMillis() + SURE_MS;
            }
        }));
        if (now < cancelSure || now < codeSure) {
            String warn = Tr.t(now < cancelSure ? "referrals.tab.sure_cancel" : "referrals.tab.sure_code", now < cancelSure ? pick.name() : pick.referrerName());
            Ui.text(g, font, Ui.fit(font, warn, w, TINY), x, ky + KEY_H + 2, Ui.BAD, TINY);
        }
        return null;
    }

    private static String day(long ms) {
        return ms <= 0 ? "" : DAY.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()));
    }

    private int chip(GuiGraphics g, int x, int y, String label, String which, int colour, int mx, int my, List<Ui.Hit> hits) {
        Font font = host.font();
        int w = Ui.width(font, label.toUpperCase(Locale.ROOT), TINY) + 8;
        boolean on = filter.equals(which);
        if (on) {
            g.fill(x, y, x + w, y + 10, 0x40000000 | (colour & 0xFFFFFF));
        }
        Ui.frame(g, x, y, w, 10, on ? colour : Ui.DIM);
        Ui.text(g, font, label.toUpperCase(Locale.ROOT), x + 4, y + 2, colour, TINY);
        hits.add(new Ui.Hit(x, y, w, 10, () -> {
            filter = which;
            listScroll = 0;
        }));
        return x + w + 3;
    }

    /** A small framed label in a row (the paid date, what waits, who cancelled). Returns its width. */
    private int chipLabel(GuiGraphics g, int x, int y, String label, int colour) {
        Font font = host.font();
        String s = label.toUpperCase(Locale.ROOT);
        int w = Ui.width(font, s, TINY) + 6;
        Ui.frame(g, x, y, w, 9, 0x80000000 | (colour & 0xFFFFFF));
        Ui.text(g, font, s, x + 3, y + 2, colour, TINY);
        return w;
    }

    /** The wheel: the inventory row over the inventory, else the list. */
    boolean scroll(double mx, double my, int x, int y, double delta) {
        if (picker >= 0) {
            kitScroll = Math.max(0, kitScroll - (int) Math.signum(delta));
            return true;
        }
        if (editor() && mx < x + LX + LW && my >= wellY(y, 1) + 44) {
            invRow = Math.floorMod(invRow - (int) Math.signum(delta), 4);
            return true;
        }
        if (mx >= x + rightX()) {
            listScroll = Math.max(0, listScroll - (int) Math.signum(delta));
            return true;
        }
        return false;
    }
}
