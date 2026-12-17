package com.mrgregles.bsp_server_utilities.client;

import com.mrgregles.bsp_server_utilities.ServerUtilsClientConfig;
import com.mrgregles.bsp_server_utilities.network.PerksViewPacket;
import com.mrgregles.bsp_server_utilities.referral.Perks;
import com.mrgregles.bsp_server_utilities.referral.ReferralCodes;
import com.mrgregles.bsp_server_utilities.referral.ReferralSettings;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraftforge.common.ForgeConfigSpec;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Server Perks and settings (SU-237; owner decisions D1003, D1014 to D1019; look CB A as refined in set CE, D1023, D1026):
 * a teal panel nearly filling the screen with a side list of pages.
 * <ul>
 *   <li>REFERRALS: for a new player who can still enter a code (2b), a box for it with the minutes of play left (R2); for
 *   a new player with a code in (2c), who invited them and their own bar; then the player's own code with COPY, the
 *   counts, and each friend's bar or paid state (2a).</li>
 *   <li>REWARDS: what waits from paid referrals (built with the claims, SU-239; empty until then).</li>
 *   <li>SETTINGS: this mod's four switches from the client config, kept on this computer (R3).</li>
 * </ul>
 * Escape closes it, back to the inventory when it was opened from there.
 */
public class PerksScreen extends Screen {
    private static final int W = 440, H = 242, SIDE = 96, PAD = 10, KEY_H = 13, ROW = 12;
    private static final int GREEN = 0xFF8FE04A, SEL_BG = 0xFF162A26, ROW_LINE = 0xFF1A1F27;
    private static final float TITLE = 0.9f, BODY = 0.75f, SMALL = 0.65f, HINT = 0.6f;
    private static final DateTimeFormatter PAID_DATE = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);
    private PerksViewPacket view;
    private Perks.Page page;
    @Nullable
    private final Screen parent;
    private final StringBuilder typed = new StringBuilder();
    private final List<Ui.Hit> hits = new ArrayList<>();
    @Nullable
    private Ui.Hit pressed;
    private boolean sent, copied;
    private long sentAt;
    private int scroll;
    private float scale = 1f;
    /** The friends list's box this frame, for the mouse wheel: {x, y, w, h}. */
    private int[] listBox = new int[4];

    PerksScreen(PerksViewPacket view, @Nullable Screen parent) {
        super(Component.literal(Tr.t("perks.title")));
        this.view = view;
        this.page = view.page();
        this.parent = parent;
    }

    /** A new view from the server (the answer to a code entered here): the page stays where the player is. */
    void update(PerksViewPacket next) {
        this.view = next;
        this.sent = false;
        if (next.note() == Perks.Late.TAKEN) {
            typed.setLength(0);
        }
        if (next.note() == Perks.Late.NONE) {
            this.page = next.page(); // opened again on a page (the key, a command)
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    @Override
    protected void init() {
        scale = Math.min(1f, Math.min((width - 8f) / W, (height - 8f) / H));
    }

    private int left() {
        return (int) ((width / scale - W) / 2);
    }

    private int top() {
        return (int) ((height / scale - H) / 2);
    }

    // ------------------------------------------------------------------ drawing

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partial) {
        if (sent && System.currentTimeMillis() - sentAt > Ui.PENDING_MS) {
            sent = false; // no answer came: the keys work again
        }
        renderBackground(g);
        hits.clear();
        g.pose().pushPose();
        g.pose().scale(scale, scale, 1);
        draw(g, (int) (mouseX / scale), (int) (mouseY / scale));
        g.pose().popPose();
        if (hover != null && !hover.isEmpty()) {
            g.renderTooltip(font, hover, mouseX, mouseY);
        }
    }

    /** The stack under the mouse on REWARDS, for its tooltip after the scaled drawing. */
    @Nullable
    private net.minecraft.world.item.ItemStack hover;

    private void draw(GuiGraphics g, int mx, int my) {
        int x = left(), y = top();
        hover = null;
        listBox = new int[4]; // set again when the friends list is drawn
        g.fill(x, y, x + W, y + H, Ui.PANEL);
        Ui.frame(g, x, y, W, H, Ui.TEAL);
        side(g, x, y, mx, my);
        int cx = x + SIDE + PAD, cy = y + 8, cw = W - SIDE - 2 * PAD;
        switch (page) {
            case REFERRALS -> referrals(g, cx, cy, cw, y + H - 8, mx, my);
            case REWARDS -> hover = rewards(g, cx, cy, cw, y + H - 8, mx, my);
            case SETTINGS -> settings(g, cx, cy, cw, mx, my);
        }
    }

    private void side(GuiGraphics g, int x, int y, int mx, int my) {
        g.fill(x + SIDE - 1, y + 1, x + SIDE, y + H - 1, Ui.DIM);
        String title = Ui.fitBold(font, "★ " + Tr.t("perks.title").toUpperCase(Locale.ROOT), SIDE - 14, BODY);
        Ui.text(g, font, Component.literal(title).withStyle(ChatFormatting.BOLD), x + 8, y + 9, Ui.TEAL, BODY);
        int ly = y + 22;
        for (Perks.Page p : Perks.Page.values()) {
            boolean sel = p == page, hot = mx >= x + 1 && mx < x + SIDE - 1 && my >= ly && my < ly + ROW;
            if (sel) {
                g.fill(x + 1, ly, x + SIDE - 1, ly + ROW, SEL_BG);
                g.fill(x + 1, ly, x + 3, ly + ROW, Ui.TEAL);
            }
            Ui.text(g, font, Ui.fit(font, pageName(p), SIDE - 20, BODY), x + 8, ly + 3, sel ? Ui.TEAL : hot ? Ui.TEXT : Ui.MUTED, BODY);
            int waiting = p == Perks.Page.REWARDS ? waitingStacks() : 0;
            if (waiting > 0) { // the gold count (2d)
                String n = Integer.toString(waiting);
                int nw = Math.max(8, Ui.width(font, n, HINT) + 4);
                g.fill(x + SIDE - 8 - nw, ly + 2, x + SIDE - 8, ly + ROW - 2, Ui.GOLD);
                Ui.text(g, font, n, x + SIDE - 8 - nw + (nw - Ui.width(font, n, HINT)) / 2, ly + 4, 0xFF231C02, HINT);
            }
            hits.add(new Ui.Hit(x + 1, ly, SIDE - 2, ROW, () -> {
                page = p;
                scroll = 0;
            }));
            ly += ROW + 1;
        }
        List<String> hint = Ui.wrap(font, Tr.t("perks.side_hint"), SIDE - 16, HINT);
        int hy = y + H - 8 - hint.size() * 6;
        for (String line : hint) {
            Ui.text(g, font, line, x + 8, hy, Ui.MUTED, HINT);
            hy += 6;
        }
    }

    private static String pageName(Perks.Page p) {
        return switch (p) {
            case REFERRALS -> Tr.t("perks.page.referrals");
            case REWARDS -> Tr.t("perks.page.rewards");
            case SETTINGS -> Tr.t("perks.page.settings");
        };
    }

    private void heading(GuiGraphics g, int x, int y, int w, String title, String right, int rightColour) {
        String t = title.toUpperCase(Locale.ROOT);
        Ui.text(g, font, Component.literal(t).withStyle(ChatFormatting.BOLD), x, y, Ui.TEAL, TITLE);
        if (!right.isEmpty()) {
            int tw = Ui.widthBold(font, t, TITLE) + 8;
            String r = Ui.fit(font, right, w - tw, SMALL);
            Ui.text(g, font, r, x + w - Ui.width(font, r, SMALL), y + 2, rightColour, SMALL);
        }
    }

    // ------------------------------------------------------------------ REFERRALS

    private boolean newPlayer() {
        return !view.own().state().isEmpty();
    }

    private boolean invited() {
        return view.own().state().equals("playing") || view.own().state().equals("paid");
    }

    private void referrals(GuiGraphics g, int x, int y, int w, int bottom, int mx, int my) {
        String hours = ReferralSettings.hoursText(view.minutes());
        boolean top = view.own().canEnter() || invited();
        heading(g, x, y, w, Tr.t("perks.page.referrals"), top || !view.on() ? "" : Tr.t("perks.ref.subtitle", hours), Ui.MUTED);
        int cy = y + 14;
        if (!view.on()) {
            Ui.text(g, font, Ui.fit(font, Tr.t("perks.ref.off"), w, BODY), x, cy, Ui.MUTED, BODY);
            return;
        }
        if (view.own().canEnter()) {
            cy = enterWell(g, x, cy, w, hours, mx, my) + 6;
        } else if (invited()) {
            cy = invitedWell(g, x, cy, w) + 6;
        }
        if (!view.own().canEnter() && view.note() != Perks.Late.NONE) {
            cy = note(g, x, cy, w) + 4; // the answer to a code just entered, once the box has gone (taken)
        }
        // the player's own code
        Ui.text(g, font, Ui.fit(font, Tr.t(newPlayer() ? "perks.ref.own_code" : "perks.ref.your_code").toUpperCase(Locale.ROOT), w, HINT), x, cy, Ui.MUTED, HINT);
        cy += 7;
        int bx = x;
        for (int i = 0; i < ReferralCodes.LENGTH; i++) {
            g.fill(bx, cy, bx + 20, cy + 24, Ui.SLOT);
            Ui.frame(g, bx, cy, 20, 24, Ui.DIM);
            if (i < view.code().length()) {
                String c = String.valueOf(view.code().charAt(i));
                Ui.text(g, font, Component.literal(c).withStyle(ChatFormatting.BOLD), bx + (20 - Ui.widthBold(font, c, 1.4f)) / 2, cy + 7, Ui.TEAL, 1.4f);
            }
            bx += 23;
        }
        String copy = Tr.t(copied ? "perks.ref.copied" : "perks.ref.copy");
        int kw = Math.max(40, Ui.widthBold(font, copy.toUpperCase(Locale.ROOT), BODY) + 14);
        outlineKey(g, bx + 3, cy + 5, kw, copy, mx, my, () -> {
            minecraft.keyboardHandler.setClipboard(view.code());
            copied = true;
        });
        int rx = bx + 3 + kw + 10, rw = x + w - rx;
        if (view.used() > 0) {
            int tw = (rw - 6) / 3;
            tile(g, rx, cy, tw, Tr.t("perks.ref.used"), view.used(), Ui.TEXT);
            tile(g, rx + tw + 3, cy, tw, Tr.t("perks.ref.playing"), view.playing(), Ui.TEAL);
            tile(g, rx + 2 * (tw + 3), cy, tw, Tr.t("perks.ref.paid"), view.paid(), Ui.GOLD);
        } else {
            List<String> lines = Ui.wrap(font, Tr.t(newPlayer() ? "perks.ref.share_new" : "perks.ref.share", hours), rw, SMALL);
            int ly = cy + 2;
            for (int i = 0; i < Math.min(4, lines.size()); i++) {
                Ui.text(g, font, lines.get(i), rx, ly, Ui.MUTED, SMALL);
                ly += 7;
            }
        }
        cy += 24 + 8;
        List<String> foot = Ui.wrap(font, Tr.t("perks.ref.foot"), w, HINT);
        int footY = bottom - foot.size() * 6;
        if (!view.friends().isEmpty()) {
            Ui.text(g, font, Ui.fit(font, Tr.t("perks.ref.friends").toUpperCase(Locale.ROOT), w, HINT), x, cy, Ui.MUTED, HINT);
            cy += 7;
            friends(g, x, cy, w, footY - 4 - cy);
        }
        for (String line : foot) {
            Ui.text(g, font, line, x, footY, Ui.MUTED, HINT);
            footY += 6;
        }
    }

    /** 2b: the box for a code entered late, with the minutes of play left (R2). Returns the y below it. */
    private int enterWell(GuiGraphics g, int x, int y, int w, String hours, int mx, int my) {
        int h = 62;
        Ui.inset(g, x, y, w, h);
        int ix = x + 6, iy = y + 6, iw = w - 12;
        Ui.text(g, font, Component.literal(Tr.t("referral.question")).withStyle(ChatFormatting.BOLD), ix, iy, Ui.TEXT, BODY);
        int left = Math.max(0, view.minutes() - view.own().played());
        String l = Ui.fit(font, left == 1 ? Tr.t("perks.ref.left_one") : Tr.t("perks.ref.left", left), iw / 2, SMALL);
        Ui.text(g, font, l, ix + iw - Ui.width(font, l, SMALL), iy + 1, Ui.GOLD, SMALL);
        iy += 11;
        boolean wrong = view.note() == Perks.Late.WRONG && !sent;
        int bx = ix;
        for (int i = 0; i < ReferralCodes.LENGTH; i++) {
            g.fill(bx, iy, bx + 16, iy + 20, Ui.SLOT);
            Ui.frame(g, bx, iy, 16, 20, i == typed.length() && !sent ? Ui.TEAL : wrong ? Ui.BAD : Ui.DIM);
            if (i < typed.length()) {
                String c = String.valueOf(typed.charAt(i));
                Ui.text(g, font, Component.literal(c).withStyle(ChatFormatting.BOLD), bx + (16 - Ui.widthBold(font, c, 1.1f)) / 2, iy + 6, Ui.TEXT, 1.1f);
            }
            bx += 19;
        }
        String enter = Tr.t("referral.enter");
        int kw = Math.max(48, Ui.widthBold(font, enter.toUpperCase(Locale.ROOT), 0.75f) + 18);
        boolean ready = !sent && typed.length() == ReferralCodes.LENGTH;
        int ky = iy + 3;
        TutorialDraw.button(g, font, bx + 4, ky, kw, KEY_H + 2, enter, Ui.TEAL & 0xFFFFFF, ready && in(mx, my, bx + 4, ky, kw, KEY_H + 2), ready);
        if (ready) {
            hits.add(new Ui.Hit(bx + 4, ky, kw, KEY_H + 2, this::enter));
        }
        iy += 24;
        if (view.note() != Perks.Late.NONE && !sent) {
            note(g, ix, iy, iw);
        } else {
            Ui.text(g, font, Ui.fit(font, sent ? Tr.t("referral.checking") : Tr.t("perks.ref.late_hint", hours), iw, HINT), ix, iy + 1, Ui.MUTED, HINT);
        }
        return y + h;
    }

    /** 2c: who invited the player and their own bar. Returns the y below it. */
    private int invitedWell(GuiGraphics g, int x, int y, int w) {
        int h = 34;
        Ui.inset(g, x, y, w, h);
        int ix = x + 6, iy = y + 5, iw = w - 12;
        Ui.text(g, font, Component.literal(Ui.fitBold(font, Tr.t("perks.ref.invited_by", view.own().referrerName()), iw * 2 / 3, BODY)).withStyle(ChatFormatting.BOLD),
                ix, iy, Ui.TEXT, BODY);
        String code = Ui.fit(font, Tr.t("perks.ref.code", view.own().code()), iw / 3, SMALL);
        Ui.text(g, font, code, ix + iw - Ui.width(font, code, SMALL), iy + 1, Ui.MUTED, SMALL);
        iy += 11;
        boolean paid = view.own().state().equals("paid");
        int played = Math.min(view.own().played(), view.minutes());
        bar(g, ix, iy, iw, paid ? 1f : played / (float) Math.max(1, view.minutes()), paid ? Ui.GOLD : Ui.TEAL);
        iy += 8;
        String l = Ui.fit(font, paid ? Tr.t("perks.ref.played", view.minutes(), view.minutes()) : Tr.t("perks.ref.played", played, view.minutes()), iw / 2 - 4, SMALL);
        Ui.text(g, font, l, ix, iy, Ui.MUTED, SMALL);
        String r = paid ? Tr.t("perks.ref.paid_both") : Tr.t("perks.ref.to_go", Math.max(0, view.minutes() - played));
        r = Ui.fit(font, r, iw / 2, SMALL);
        Ui.text(g, font, r, ix + iw - Ui.width(font, r, SMALL), iy, paid ? Ui.GOLD : Ui.TEAL, SMALL);
        return y + h;
    }

    /** The answer to a code entered here, in its colour. Returns the y below it. */
    private int note(GuiGraphics g, int x, int y, int w) {
        String text = switch (view.note()) {
            case TAKEN -> Tr.t("referral.taken", view.noteName());
            case WRONG -> Tr.t("perks.note.wrong");
            case TOO_LATE -> Tr.t("perks.note.too_late");
            case NOT_NEW -> Tr.t("perks.note.not_new");
            case ALREADY -> Tr.t("perks.note.already", view.noteName());
            case CLOSED -> Tr.t("perks.note.closed");
            case AT_QUESTION -> Tr.t("perks.note.at_question");
            case OFF -> Tr.t("perks.ref.off");
            case BUSY -> Tr.t("referral.checking");
            case WAIT -> Tr.t("perks.note.wait");
            case FAILED, NONE -> Tr.t("referral.failed");
        };
        int colour = view.note() == Perks.Late.TAKEN ? GREEN : view.note() == Perks.Late.WRONG || view.note() == Perks.Late.FAILED || view.note() == Perks.Late.WAIT ? Ui.BAD : Ui.MUTED;
        Ui.text(g, font, Ui.fit(font, text, w, BODY), x, y, colour, BODY);
        return y + 9;
    }

    private void friends(GuiGraphics g, int x, int y, int w, int h) {
        int rows = Math.max(1, (h - 4) / ROW);
        h = rows * ROW + 4;
        Ui.inset(g, x, y, w, h);
        listBox = new int[]{x, y, w, h};
        List<PerksViewPacket.Friend> list = view.friends();
        scroll = Math.max(0, Math.min(scroll, list.size() - rows));
        int ry = y + 2;
        for (int i = scroll; i < Math.min(list.size(), scroll + rows); i++) {
            PerksViewPacket.Friend f = list.get(i);
            int rx = x + 5;
            Ui.text(g, font, Ui.fit(font, f.name(), 60, BODY), rx, ry + 3, Ui.TEXT, BODY);
            int barX = rx + 64, rightW = 74;
            if (f.state().equals("paid")) {
                String chip = Tr.t("perks.ref.paid_on", PAID_DATE.format(Instant.ofEpochMilli(f.paidAt()).atZone(ZoneId.systemDefault()))).toUpperCase(Locale.ROOT);
                int cw = Ui.width(font, chip, HINT) + 6;
                Ui.frame(g, barX, ry + 2, cw, 8, 0x80FFD23A);
                Ui.text(g, font, chip, barX + 3, ry + 4, Ui.GOLD, HINT);
            } else {
                int played = Math.min(f.minutes(), view.minutes());
                bar(g, barX, ry + 4, w - (barX - x) - rightW - 8, played / (float) Math.max(1, view.minutes()), Ui.TEAL);
                String r = Tr.t("perks.ref.of_min", played, view.minutes());
                Ui.text(g, font, r, x + w - 5 - Ui.width(font, r, SMALL), ry + 3, Ui.MUTED, SMALL);
            }
            g.fill(x + 1, ry + ROW - 1, x + w - 1, ry + ROW, ROW_LINE);
            ry += ROW;
        }
        if (list.size() > rows) {
            int track = h - 4, thumb = Math.max(8, track * rows / list.size());
            int ty = y + 2 + (track - thumb) * scroll / Math.max(1, list.size() - rows);
            g.fill(x + w - 3, ty, x + w - 1, ty + thumb, Ui.DIM);
        }
    }

    private void tile(GuiGraphics g, int x, int y, int w, String label, int n, int colour) {
        Ui.inset(g, x, y, w, 24);
        Ui.text(g, font, Ui.fit(font, label.toUpperCase(Locale.ROOT), w - 8, HINT), x + 5, y + 4, Ui.MUTED, HINT);
        Ui.text(g, font, Component.literal(Integer.toString(n)).withStyle(ChatFormatting.BOLD), x + 5, y + 12, colour, 1.1f);
    }

    private void bar(GuiGraphics g, int x, int y, int w, float part, int colour) {
        g.fill(x, y, x + w, y + 4, Ui.DIM);
        g.fill(x, y, x + Math.round(w * Math.max(0f, Math.min(1f, part))), y + 4, colour);
    }

    private void outlineKey(GuiGraphics g, int x, int y, int w, String label, int mx, int my, Runnable action) {
        boolean hot = in(mx, my, x, y, w, KEY_H);
        if (hot) {
            g.fill(x, y, x + w, y + KEY_H, 0x3019D3B0);
        }
        Ui.frame(g, x, y, w, KEY_H, Ui.TEAL);
        String s = Ui.fitBold(font, label.toUpperCase(Locale.ROOT), w - 6, BODY);
        Ui.text(g, font, Component.literal(s).withStyle(ChatFormatting.BOLD), x + (w - Ui.widthBold(font, s, BODY)) / 2, y + 4, Ui.TEAL, BODY);
        hits.add(new Ui.Hit(x, y, w, KEY_H, action));
    }

    private void enter() {
        if (!sent && typed.length() == ReferralCodes.LENGTH && view.own().canEnter()) {
            sent = true;
            sentAt = System.currentTimeMillis();
            ClientPerks.use(typed.toString());
        }
    }

    // ------------------------------------------------------------------ REWARDS (SU-239, 2d)

    private int waitingStacks() {
        int n = 0;
        for (var c : view.rewards()) {
            n += c.stacks().size();
        }
        return n;
    }

    /** A card per paid referral, newest first, with the days left and TAKE; "Take everything that fits" for all. */
    @Nullable
    private net.minecraft.world.item.ItemStack rewards(GuiGraphics g, int x, int y, int w, int bottom, int mx, int my) {
        Ui.text(g, font, Component.literal(Tr.t("perks.page.rewards").toUpperCase(Locale.ROOT)).withStyle(ChatFormatting.BOLD), x, y, Ui.TEAL, TITLE);
        List<com.mrgregles.bsp_server_utilities.network.RewardCard> cards = view.rewards();
        if (cards.isEmpty()) {
            int cy = y + 16;
            Ui.text(g, font, Ui.fit(font, Tr.t("perks.rewards.none"), w, BODY), x, cy, Ui.TEXT, BODY);
            cy += 11;
            for (String line : Ui.wrap(font, Tr.t("perks.rewards.hint"), w, SMALL)) {
                Ui.text(g, font, line, x, cy, Ui.MUTED, SMALL);
                cy += 7;
            }
            return null;
        }
        List<Long> all = new ArrayList<>();
        cards.forEach(c -> c.stacks().forEach(s -> all.add(s.id())));
        String every = Tr.t("perks.rewards.take_everything");
        int ew = Ui.widthBold(font, every.toUpperCase(Locale.ROOT), 0.75f) + 18;
        TutorialDraw.button(g, font, x + w - ew, y - 2, ew, KEY_H, every, Ui.GOLD & 0xFFFFFF, !sent && in(mx, my, x + w - ew, y - 2, ew, KEY_H), !sent);
        if (!sent) {
            hits.add(new Ui.Hit(x + w - ew, y - 2, ew, KEY_H, () -> takeRewards(all)));
        }
        List<String> hint = Ui.wrap(font, Tr.t("perks.rewards.hint_cards"), w, HINT);
        int hintY = bottom - hint.size() * 6;
        int cardH = 2 * 17 + 22, cy = y + 16;
        int fitCards = Math.max(1, (hintY - 4 - cy) / (cardH + 4));
        scroll = Math.max(0, Math.min(scroll, cards.size() - fitCards));
        listBox = new int[]{x, cy, w, hintY - cy};
        net.minecraft.world.item.ItemStack over = null;
        for (int i = scroll; i < Math.min(cards.size(), scroll + fitCards); i++) {
            var c = cards.get(i);
            Ui.inset(g, x, cy, w, cardH);
            String hours = ReferralSettings.hoursText(c.minutes());
            String title = c.side().equals("referrer") ? Tr.t("perks.rewards.card_referrer", c.otherName(), hours) : Tr.t("perks.rewards.card_new", c.otherName());
            int days = ClientRewards.daysLeft(c.expiresAt());
            String left = days <= 1 ? Tr.t("perks.rewards.days_one") : Tr.t("perks.rewards.days", days);
            String date = c.paidAt() > 0 ? PAID_DATE.format(Instant.ofEpochMilli(c.paidAt()).atZone(ZoneId.systemDefault())) : "";
            int lw = Ui.width(font, left, SMALL), dw = Ui.width(font, date, SMALL);
            Ui.text(g, font, Component.literal(Ui.fitBold(font, title, w - lw - dw - 24, BODY)).withStyle(ChatFormatting.BOLD), x + 5, cy + 5, Ui.TEXT, BODY);
            Ui.text(g, font, left, x + w - 5 - lw, cy + 6, Ui.GOLD, SMALL);
            Ui.text(g, font, date, x + w - 5 - lw - 6 - dw, cy + 6, Ui.MUTED, SMALL);
            List<com.mrgregles.bsp_server_utilities.network.RewardCard.Stack> stacks = c.stacks();
            net.minecraft.world.item.ItemStack h = RewardPopupScreen.slots(g, font, x + 5, cy + 17, 5, stacks, mx, my, hits, sent ? null : id -> takeRewards(List.of(id)));
            if (h != null) {
                over = h;
            }
            String count = stacks.size() == 1 ? Tr.t("perks.rewards.stacks_one") : Tr.t("perks.rewards.stacks", stacks.size());
            String paid = paidText(c);
            String info = paid.isEmpty() ? count : count + " · " + Tr.t("perks.rewards.paid", paid);
            String take = Tr.t("perks.rewards.take");
            int tw = Math.max(40, Ui.widthBold(font, take.toUpperCase(Locale.ROOT), BODY) + 14);
            int ix = x + 5 + 5 * 17 + 6;
            List<String> lines = Ui.wrap(font, info, w - (ix - x) - tw - 12, SMALL);
            int ly = cy + 19;
            for (int j = 0; j < Math.min(3, lines.size()); j++) {
                Ui.text(g, font, lines.get(j), ix, ly, Ui.MUTED, SMALL);
                ly += 7;
            }
            List<Long> ids = stacks.stream().map(com.mrgregles.bsp_server_utilities.network.RewardCard.Stack::id).toList();
            outlineKey(g, x + w - 5 - tw, cy + 22, tw, take, mx, my, () -> takeRewards(ids));
            cy += cardH + 4;
        }
        for (String line : hint) {
            Ui.text(g, font, line, x, hintY, Ui.MUTED, HINT);
            hintY += 6;
        }
        return over;
    }

    /** "500 pieces, 50 points, Starter Kit": what this reward paid at once. */
    private static String paidText(com.mrgregles.bsp_server_utilities.network.RewardCard c) {
        List<String> parts = new ArrayList<>();
        if (c.pieces() > 0) {
            parts.add(Tr.t("perks.rewards.pieces", String.format(Locale.ROOT, "%,d", c.pieces())));
        }
        if (c.points() > 0) {
            parts.add(Tr.t("perks.rewards.points", String.format(Locale.ROOT, "%,d", c.points())));
        }
        if (!c.kit().isEmpty()) {
            parts.add(c.kit());
        }
        return String.join(", ", parts);
    }

    private void takeRewards(List<Long> ids) {
        if (!sent && !ids.isEmpty()) {
            sent = true;
            sentAt = System.currentTimeMillis();
            ClientRewards.take(ids, true);
        }
    }

    // ------------------------------------------------------------------ SETTINGS (D1026 R3)

    private void settings(GuiGraphics g, int x, int y, int w, int mx, int my) {
        heading(g, x, y, w, Tr.t("perks.page.settings"), Tr.t("perks.set.kept"), Ui.MUTED);
        int cy = y + 14, rows = 4, h = rows * 16 + 4;
        Ui.inset(g, x, cy, w, h);
        int ry = cy + 2;
        ry = switchRow(g, x, ry, w, Tr.t("perks.set.support"), ServerUtilsClientConfig.supportButton(), ServerUtilsClientConfig.SUPPORT_BUTTON, mx, my);
        ry = switchRow(g, x, ry, w, Tr.t("perks.set.message"), ServerUtilsClientConfig.messageButton(), ServerUtilsClientConfig.MESSAGE_BUTTON, mx, my);
        ry = switchRow(g, x, ry, w, Tr.t("perks.set.worlds"), ServerUtilsClientConfig.worldGrid(), ServerUtilsClientConfig.WORLD_GRID, mx, my);
        switchRow(g, x, ry, w, Tr.t("perks.set.servers"), ServerUtilsClientConfig.serverGrid(), ServerUtilsClientConfig.SERVER_GRID, mx, my);
        cy += h + 6;
        for (String line : Ui.wrap(font, Tr.t("perks.set.hint"), w, HINT)) {
            Ui.text(g, font, line, x, cy, Ui.MUTED, HINT);
            cy += 6;
        }
    }

    private int switchRow(GuiGraphics g, int x, int y, int w, String label, boolean on, ForgeConfigSpec.BooleanValue which, int mx, int my) {
        boolean hot = in(mx, my, x + 1, y, w - 2, 16);
        if (hot) {
            g.fill(x + 1, y, x + w - 1, y + 16, 0xFF141A22);
        }
        Ui.text(g, font, Ui.fit(font, label, w - 40, BODY), x + 6, y + 5, Ui.TEXT, BODY);
        int sx = x + w - 6 - 16, sy = y + 4;
        g.fill(sx, sy, sx + 16, sy + 8, on ? Ui.TEAL : Ui.DIM);
        int kx = on ? sx + 9 : sx + 1;
        g.fill(kx, sy + 1, kx + 6, sy + 7, on ? 0xFF06231D : 0xFF6B7180);
        g.fill(x + 1, y + 15, x + w - 1, y + 16, ROW_LINE);
        hits.add(new Ui.Hit(x + 1, y, w - 2, 16, () -> ServerUtilsClientConfig.setSwitch(which, !on)));
        return y + 16;
    }

    // ------------------------------------------------------------------ input

    private static boolean in(int mx, int my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private boolean typing() {
        return page == Perks.Page.REFERRALS && view.on() && view.own().canEnter() && !sent;
    }

    @Override
    public boolean charTyped(char c, int modifiers) {
        if (typing() && ReferralCodes.allowed(c) && typed.length() < ReferralCodes.LENGTH) {
            typed.append(Character.toUpperCase(c));
        }
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            onClose();
            return true;
        }
        if (typing()) {
            if (key == GLFW.GLFW_KEY_BACKSPACE && typed.length() > 0) {
                typed.setLength(typed.length() - 1);
            } else if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
                enter();
            } else if (Screen.isPaste(key)) {
                typed.setLength(0);
                for (char c : minecraft.keyboardHandler.getClipboard().toCharArray()) {
                    if (typed.length() < ReferralCodes.LENGTH && ReferralCodes.allowed(c)) {
                        typed.append(Character.toUpperCase(c));
                    }
                }
            }
        }
        return true; // other keys stay inside the screen (E does not close it while typing a code)
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        double mx = mouseX / scale, my = mouseY / scale;
        if (page != Perks.Page.SETTINGS && mx >= listBox[0] && mx < listBox[0] + listBox[2] && my >= listBox[1] && my < listBox[1] + listBox[3]) {
            scroll = Math.max(0, scroll - (int) Math.signum(delta));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        pressed = null;
        double mx = mouseX / scale, my = mouseY / scale;
        if (button == 0) {
            for (Ui.Hit h : hits) {
                if (h.contains(mx, my)) {
                    pressed = h;
                    return true;
                }
            }
        }
        return true;
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        double mx = mouseX / scale, my = mouseY / scale;
        if (button == 0 && pressed != null) {
            Ui.Hit was = pressed;
            pressed = null;
            if (was.contains(mx, my)) {
                was.action().run();
            }
        }
        return true;
    }
}
