package com.mrgregles.bsp_server_utilities.client;

import com.mrgregles.bsp_server_utilities.network.RewardCard;
import com.mrgregles.bsp_server_utilities.referral.ReferralSettings;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.LongConsumer;

/**
 * The payout popup (SU-239; look CC A, D1024): a gold card with the reward's stacks in slots (click one, or TAKE ALL),
 * what was paid at once as done lines, a gold line for what does not fit and how long it waits, and LATER. Escape is
 * LATER; nothing is lost either way, and the stacks wait in Perks › REWARDS.
 */
public class RewardPopupScreen extends Screen {
    private static final int W = 240, PAD = 10, SLOT = 17, COLS = 4, KEY_H = 16;
    private static final int GREEN = 0xFF8FE04A;
    private static final float BODY = 0.8f, SMALL = 0.7f;
    private RewardCard card;
    private final List<Ui.Hit> hits = new ArrayList<>();
    @Nullable
    private Ui.Hit pressed;
    private boolean sent;
    private long sentAt;
    private float scale = 1f;
    private int cardH = 180;

    RewardPopupScreen(RewardCard card) {
        super(Component.literal(Tr.t("rewards.title_referrer")));
        this.card = card;
    }

    boolean same(RewardCard c) {
        return c.referral().equals(card.referral()) && c.side().equals(card.side());
    }

    RewardCard card() {
        return card;
    }

    /** A take was sent from here and its answer hasn't come. */
    boolean waiting() {
        return sent;
    }

    /** The stacks left after a take; the popup goes once nothing is left. */
    void update(RewardCard c) {
        card = c;
        sent = false;
        if (c.stacks().isEmpty()) {
            ClientRewards.next();
        }
    }

    private boolean referrerSide() {
        return card.side().equals("referrer");
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        ClientRewards.next(); // LATER: nothing is lost
    }

    @Override
    protected void init() {
        scale = Math.min(1f, Math.min((width - 8f) / W, (height - 8f) / cardH));
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partial) {
        if (sent && System.currentTimeMillis() - sentAt > Ui.PENDING_MS) {
            sent = false; // no answer came: the keys work again
        }
        renderBackground(g);
        hits.clear();
        g.pose().pushPose();
        g.pose().scale(scale, scale, 1);
        ItemStack hover = draw(g, (int) (mouseX / scale), (int) (mouseY / scale));
        g.pose().popPose();
        if (hover != null && !hover.isEmpty()) {
            g.renderTooltip(font, hover, mouseX, mouseY);
        }
    }

    @Nullable
    private ItemStack draw(GuiGraphics g, int mx, int my) {
        String hours = ReferralSettings.hoursText(card.minutes());
        List<String> lead = Ui.wrap(font, referrerSide() ? Tr.t("rewards.lead_referrer", card.otherName(), hours) : Tr.t("rewards.lead_new", hours, card.otherName()),
                W - 2 * PAD, BODY);
        List<String> done = doneLines();
        int rows = Math.max(1, (card.stacks().size() + COLS - 1) / COLS);
        int room = ClientRewards.room(card.stacks());
        boolean short_ = room < card.stacks().size();
        int wellH = card.stacks().isEmpty() ? 0 : rows * SLOT + 10;
        int h = PAD + 12 + lead.size() * 8 + 6 + (wellH > 0 ? wellH + 6 : 0) + done.size() * 8 + (short_ ? 18 : 0) + 6 + KEY_H + PAD;
        if (h != cardH) {
            cardH = h;
            scale = Math.min(1f, Math.min((width - 8f) / W, (height - 8f) / cardH));
        }
        int x = (int) ((width / scale - W) / 2), y = (int) ((height / scale - h) / 2);
        g.fill(x, y, x + W, y + h, Ui.PANEL);
        Ui.frame(g, x, y, W, h, Ui.GOLD);
        String title = Ui.fitBold(font, "★ " + Tr.t(referrerSide() ? "rewards.title_referrer" : "rewards.title_new"), W - 2 * PAD, 1f);
        Ui.text(g, font, Component.literal(title).withStyle(ChatFormatting.BOLD), x + PAD, y + PAD, Ui.GOLD, 1f);
        int cy = y + PAD + 12;
        for (String line : lead) {
            Ui.text(g, font, line, x + PAD, cy, Ui.TEXT, BODY);
            cy += 8;
        }
        cy += 6;
        ItemStack hover = null;
        if (wellH > 0) {
            Ui.inset(g, x + PAD, cy, W - 2 * PAD, wellH);
            hover = slots(g, font, x + PAD + 5, cy + 5, COLS, card.stacks(), mx, my, hits, sent ? null : id -> take(List.of(id)));
            String hint = Ui.fit(font, Tr.t("rewards.click"), W - 2 * PAD - COLS * SLOT - 18, SMALL);
            Ui.text(g, font, hint, x + PAD + 5 + COLS * SLOT + 8, cy + 6, Ui.MUTED, SMALL);
            cy += wellH + 6;
        }
        for (String line : done) {
            Ui.text(g, font, Component.literal("✓ ").withStyle(s -> s.withColor(GREEN & 0xFFFFFF)).append(Component.literal(line).withStyle(s -> s.withColor(Ui.TEXT & 0xFFFFFF))),
                    x + PAD, cy, Ui.TEXT, SMALL);
            cy += 8;
        }
        if (short_) {
            String text = room == 0 ? Tr.t("rewards.room_none") : room == 1 ? Tr.t("rewards.room_one") : Tr.t("rewards.room", room);
            int ly = cy + 2;
            for (String line : Ui.wrap(font, text, W - 2 * PAD, SMALL)) {
                Ui.text(g, font, line, x + PAD, ly, Ui.GOLD, SMALL);
                ly += 7;
            }
            cy += 18;
        }
        cy += 6;
        int ky = y + h - PAD - KEY_H;
        if (card.stacks().isEmpty()) {
            String ok = Tr.t("rewards.close");
            int kw = keyWidth(ok);
            key(g, x + W - PAD - kw, ky, kw, ok, Ui.GOLD & 0xFFFFFF, true, mx, my, ClientRewards::next);
        } else {
            String later = Tr.t("rewards.later"), all = Tr.t("rewards.take_all");
            int lw = keyWidth(later), aw = keyWidth(all);
            key(g, x + PAD, ky, lw, later, 0x2A2F3A, true, mx, my, ClientRewards::next);
            key(g, x + W - PAD - aw, ky, aw, all, Ui.GOLD & 0xFFFFFF, !sent && room > 0, mx, my,
                    () -> take(card.stacks().stream().map(RewardCard.Stack::id).toList()));
        }
        return hover;
    }

    /** What was paid at once (pieces, points, the kit): the ✓ lines. */
    private List<String> doneLines() {
        List<String> out = new ArrayList<>();
        if (card.pieces() > 0) {
            out.add(Tr.t("rewards.pieces", String.format(Locale.ROOT, "%,d", card.pieces())));
        }
        if (card.points() > 0) {
            out.add(Tr.t("rewards.points", String.format(Locale.ROOT, "%,d", card.points())));
        }
        if (!card.kit().isEmpty()) {
            out.add(Tr.t("rewards.kit", card.kit()));
        }
        return out;
    }

    private void take(List<Long> ids) {
        if (!sent) {
            sent = true;
            sentAt = System.currentTimeMillis();
            ClientRewards.take(ids, false);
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

    /**
     * Stacks in a grid of slots (also Perks › REWARDS): each a click target when {@code onTake} is given, teal-framed under
     * the mouse. Returns the stack under the mouse, for its tooltip.
     */
    @Nullable
    static ItemStack slots(GuiGraphics g, Font font, int x, int y, int cols, List<RewardCard.Stack> stacks, int mx, int my, List<Ui.Hit> hits, @Nullable LongConsumer onTake) {
        ItemStack hover = null;
        for (int i = 0; i < stacks.size(); i++) {
            int sx = x + (i % cols) * SLOT, sy = y + (i / cols) * SLOT;
            boolean hot = mx >= sx && mx < sx + 16 && my >= sy && my < sy + 16;
            g.fill(sx, sy, sx + 16, sy + 16, Ui.SLOT);
            Ui.frame(g, sx, sy, 16, 16, hot && onTake != null ? Ui.TEAL : Ui.DIM);
            ItemStack s = stacks.get(i).item();
            g.renderItem(s, sx, sy);
            g.renderItemDecorations(font, s, sx, sy);
            if (hot) {
                hover = s;
            }
            if (onTake != null) {
                long id = stacks.get(i).id();
                hits.add(new Ui.Hit(sx, sy, 16, 16, () -> onTake.accept(id)));
            }
        }
        return hover;
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            onClose();
        }
        return true;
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
