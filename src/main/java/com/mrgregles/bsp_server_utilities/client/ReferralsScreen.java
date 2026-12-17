package com.mrgregles.bsp_server_utilities.client;

import com.mrgregles.bsp_server_utilities.network.AdminReferralsPacket;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The REFERRALS tab in a window of its own ({@code /su referrals}, SU-240): how Moderators, who can't open {@code /su},
 * see the referrals read-only (D1010, set CE 4b). Admins get it editable here too. Escape closes it.
 */
public class ReferralsScreen extends Screen {
    private static final int MIN_W = 470, MIN_H = 260, TITLE_H = 16;
    private final List<Ui.Hit> hits = new ArrayList<>();
    private final ReferralsTab tab = new ReferralsTab(new ReferralsTab.Host() {
        public Font font() {
            return font;
        }

        public void addBox(EditBox box) {
            addRenderableWidget(box);
        }

        public int pageW() {
            return w();
        }

        public int pageH() {
            return h() - TITLE_H;
        }

        public void rebuild() {
            if (minecraft != null) { // not before the screen has its font (the first view comes in the constructor)
                ReferralsScreen.this.rebuildWidgets();
            }
        }
    });

    ReferralsScreen(AdminReferralsPacket first) {
        super(Component.literal(Tr.t("referrals.tab.title")));
        tab.accept(first);
    }

    void accept(AdminReferralsPacket p) {
        tab.accept(p);
    }

    private int w() {
        return Math.min(width - 8, Math.max(MIN_W, width - 40));
    }

    private int h() {
        return Math.min(height - 8, Math.max(MIN_H, height - 40));
    }

    private int x0() {
        return (width - w()) / 2;
    }

    private int y0() {
        return (height - h()) / 2;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void init() {
        tab.addWidgets(x0(), y0() + TITLE_H);
    }

    @Override
    public void tick() {
        tab.tick();
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partial) {
        renderBackground(g);
        hits.clear();
        int x = x0(), y = y0();
        g.fill(x, y, x + w(), y + h(), Ui.PANEL);
        Ui.frame(g, x, y, w(), h(), Ui.VIOLET);
        Ui.text(g, font, Component.literal(Tr.t("referrals.tab.window").toUpperCase(Locale.ROOT)).withStyle(ChatFormatting.BOLD), x + 8, y + 5, Ui.VIOLET, 0.8f);
        super.render(g, mx, my, partial);
        tab.render(g, x, y + TITLE_H, mx, my, hits);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button == 0) {
            for (Ui.Hit hit : List.copyOf(hits)) {
                if (hit.contains(mx, my)) {
                    setFocused(null);
                    hit.action().run();
                    return true;
                }
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double delta) {
        return tab.scroll(mx, my, x0(), y0() + TITLE_H, delta) || super.mouseScrolled(mx, my, delta);
    }
}
