package com.mrgregles.bsp_server_utilities.client;

import com.mrgregles.bsp_server_utilities.network.ReferralAnswerPacket;
import com.mrgregles.bsp_server_utilities.network.ReferralAskPacket;
import com.mrgregles.bsp_server_utilities.referral.ReferralCodes;
import com.mrgregles.bsp_server_utilities.referral.ReferralSettings;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The referral question after the rules (SU-236; look CB A as refined in set CE, D1023, D1026): a teal card in the
 * middle, "Did a player invite you?", six character boxes that take only the letters and digits a code is made of
 * (typed or pasted), NO CODE and ENTER, and a line on entering one later in PERKS. A code nobody has turns the boxes red
 * with the tries left; a code that goes in shows large with whose it is and START PLAYING. NO CODE is always there, so
 * Escape does nothing until a code went in (then it is START PLAYING).
 */
public class ReferralQuestionScreen extends Screen {
    private static final int W = 220, PAD = 12, KEY_H = 16, BOX_W = 16, BOX_H = 20, BIG_W = 20, BIG_H = 24, GAP = 3;
    private static final int GREEN = 0xFF8FE04A;
    private static final float BODY = 0.8f, HINT = 0.65f;
    private ReferralAskPacket ask;
    private final StringBuilder typed = new StringBuilder();
    private final List<Ui.Hit> hits = new ArrayList<>();
    @Nullable
    private Ui.Hit pressed;
    /** An answer is on its way: the keys wait for the server's reply. */
    private boolean sent;
    private long sentAt;
    private float scale = 1f;
    private int cardH = 170;

    ReferralQuestionScreen(ReferralAskPacket ask) {
        super(Component.literal(Tr.t("referral.question")));
        this.ask = ask;
    }

    /** The server's reply to an answer: the same card in its next state. */
    void update(ReferralAskPacket next) {
        this.ask = next;
        this.sent = false;
    }

    ReferralAskPacket packet() {
        return ask;
    }

    private boolean taken() {
        return ask.step() == ReferralAskPacket.Step.TAKEN;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }

    @Override
    protected void init() {
        scale = Math.min(1f, Math.min((width - 8f) / W, (height - 8f) / cardH));
    }

    private void send(ReferralAnswerPacket.Action action) {
        if (sent) {
            return;
        }
        sent = true;
        sentAt = System.currentTimeMillis();
        ClientReferral.send(new ReferralAnswerPacket(action, typed.toString()));
    }

    private void enter() {
        if (!taken() && typed.length() == ReferralCodes.LENGTH) {
            send(ReferralAnswerPacket.Action.ENTER);
        }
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
    }

    private void draw(GuiGraphics g, int mx, int my) {
        String hours = ReferralSettings.hoursText(ask.minutes());
        List<String> lead = taken() ? List.of() : Ui.wrap(font, Tr.t("referral.lead", hours), W - 2 * PAD, BODY);
        List<String> played = taken() ? Ui.wrap(font, Tr.t("referral.taken_lead", hours), W - 2 * PAD, BODY) : List.of();
        List<String> later = taken() ? List.of() : Ui.wrap(font, Tr.t("referral.later_hint", hours), W - 2 * PAD, HINT);
        int h = taken()
                ? PAD + 12 + 8 + BIG_H + 8 + 9 + 6 + played.size() * 8 + 10 + KEY_H + PAD
                : PAD + 12 + 6 + lead.size() * 8 + 6 + BOX_H + 5 + 7 + 8 + KEY_H + 10 + later.size() * 7 + PAD;
        if (h != cardH) {
            cardH = h;
            scale = Math.min(1f, Math.min((width - 8f) / W, (height - 8f) / cardH));
        }
        int x = (int) ((width / scale - W) / 2), y = (int) ((height / scale - h) / 2);
        g.fill(x, y, x + W, y + h, Ui.PANEL);
        Ui.frame(g, x, y, W, h, Ui.TEAL);
        String title = Ui.fitBold(font, Tr.t("referral.question"), W - 2 * PAD, 1f);
        Ui.text(g, font, Component.literal(title).withStyle(ChatFormatting.BOLD), x + PAD, y + PAD, Ui.TEAL, 1f);
        int cy = y + PAD + 12;
        if (taken()) {
            cy += 8;
            boxes(g, x, cy, ask.code().isEmpty() ? typed.toString() : ask.code(), BIG_W, BIG_H, Ui.DIM, Ui.TEAL, -1);
            cy += BIG_H + 8;
            String ok = Ui.fit(font, Tr.t("referral.taken", ask.takenBy()), W - 2 * PAD, 1f);
            Ui.text(g, font, ok, x + (W - Ui.width(font, ok, 1f)) / 2, cy, GREEN, 1f);
            cy += 9 + 6;
            for (String line : played) {
                Ui.text(g, font, line, x + (W - Ui.width(font, line, BODY)) / 2, cy, Ui.MUTED, BODY);
                cy += 8;
            }
            cy += 10;
            String play = Tr.t("referral.play");
            int pw = keyWidth(play);
            key(g, x + (W - pw) / 2, cy, pw, play, Ui.TEAL & 0xFFFFFF, true, mx, my, () -> send(ReferralAnswerPacket.Action.PLAY));
            return;
        }
        cy += 6;
        for (String line : lead) {
            Ui.text(g, font, line, x + PAD, cy, Ui.MUTED, BODY);
            cy += 8;
        }
        cy += 6;
        boolean wrong = ask.step() == ReferralAskPacket.Step.WRONG && !sent;
        int cursor = typed.length() < ReferralCodes.LENGTH ? typed.length() : -1;
        boxes(g, x, cy, typed.toString(), BOX_W, BOX_H, wrong ? Ui.BAD : Ui.DIM, Ui.TEXT, cursor);
        cy += BOX_H + 5;
        String note;
        int noteColour;
        if (sent) {
            note = Tr.t("referral.checking");
            noteColour = Ui.MUTED;
        } else if (wrong) {
            note = ask.tries() == 1 ? Tr.t("referral.wrong_one") : Tr.t("referral.wrong", ask.tries());
            noteColour = Ui.BAD;
        } else if (ask.step() == ReferralAskPacket.Step.FAILED) {
            note = Tr.t("referral.failed");
            noteColour = Ui.BAD;
        } else {
            note = Tr.t("referral.hint");
            noteColour = Ui.MUTED;
        }
        float noteScale = wrong || ask.step() == ReferralAskPacket.Step.FAILED ? 0.75f : HINT;
        note = Ui.fit(font, note, W - 2 * PAD, noteScale);
        Ui.text(g, font, note, x + (W - Ui.width(font, note, noteScale)) / 2, cy, noteColour, noteScale);
        cy += 7 + 8;
        String no = Tr.t("referral.no_code"), go = Tr.t("referral.enter");
        int nw = keyWidth(no), gw = keyWidth(go), kx = x + (W - nw - 5 - gw) / 2;
        key(g, kx, cy, nw, no, 0x2A2F3A, !sent, mx, my, () -> send(ReferralAnswerPacket.Action.NO_CODE));
        key(g, kx + nw + 5, cy, gw, go, Ui.TEAL & 0xFFFFFF, !sent && typed.length() == ReferralCodes.LENGTH, mx, my, this::enter);
        cy += KEY_H + 10;
        for (String line : later) {
            Ui.text(g, font, line, x + (W - Ui.width(font, line, HINT)) / 2, cy, Ui.MUTED, HINT);
            cy += 7;
        }
    }

    /** Six boxes centred in the card, one character each; {@code cursor} is the box with the teal frame (-1: none). */
    private void boxes(GuiGraphics g, int x, int y, String chars, int bw, int bh, int frame, int ink, int cursor) {
        int total = ReferralCodes.LENGTH * bw + (ReferralCodes.LENGTH - 1) * GAP;
        int bx = x + (W - total) / 2;
        float s = bh >= BIG_H ? 1.4f : 1.1f;
        for (int i = 0; i < ReferralCodes.LENGTH; i++) {
            g.fill(bx, y, bx + bw, y + bh, Ui.SLOT);
            Ui.frame(g, bx, y, bw, bh, i == cursor && !sent ? Ui.TEAL : frame);
            if (i < chars.length()) {
                String c = String.valueOf(chars.charAt(i));
                int cw = Ui.widthBold(font, c, s);
                Ui.text(g, font, Component.literal(c).withStyle(ChatFormatting.BOLD), bx + (bw - cw) / 2, y + (bh - (int) (7 * s)) / 2, ink, s);
            }
            bx += bw + GAP;
        }
    }

    private int keyWidth(String label) {
        return Math.max(56, Ui.widthBold(font, label.toUpperCase(Locale.ROOT), 0.75f) + 18);
    }

    private void key(GuiGraphics g, int x, int y, int w, String label, int colour, boolean enabled, int mx, int my, Runnable action) {
        boolean hot = enabled && mx >= x && mx < x + w && my >= y && my < y + KEY_H;
        TutorialDraw.button(g, font, x, y, w, KEY_H, label, colour, hot, enabled);
        if (enabled) {
            hits.add(new Ui.Hit(x, y, w, KEY_H, action));
        }
    }

    // ------------------------------------------------------------------ typing and keys

    @Override
    public boolean charTyped(char c, int modifiers) {
        if (taken() || sent) {
            return true;
        }
        if (ReferralCodes.allowed(c) && typed.length() < ReferralCodes.LENGTH) {
            typed.append(Character.toUpperCase(c));
            clearWrong();
        }
        return true;
    }

    /** Typing, deleting or pasting again clears the red. */
    private void clearWrong() {
        if (ask.step() != ReferralAskPacket.Step.ASK) {
            ask = new ReferralAskPacket(ReferralAskPacket.Step.ASK, ask.tries(), ask.minutes(), "", "");
        }
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (taken()) {
            if (key == GLFW.GLFW_KEY_ESCAPE || key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
                send(ReferralAnswerPacket.Action.PLAY);
            }
            return true;
        }
        if (sent) {
            return true;
        }
        if (key == GLFW.GLFW_KEY_BACKSPACE && typed.length() > 0) {
            typed.setLength(typed.length() - 1);
            clearWrong();
            return true;
        }
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
            enter();
            return true;
        }
        if (Screen.isPaste(key)) {
            String clip = minecraft.keyboardHandler.getClipboard();
            typed.setLength(0);
            clearWrong();
            for (char c : clip.toCharArray()) {
                if (typed.length() < ReferralCodes.LENGTH && ReferralCodes.allowed(c)) {
                    typed.append(Character.toUpperCase(c));
                }
            }
            return true;
        }
        return true; // Escape and every other key stay inside the card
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
