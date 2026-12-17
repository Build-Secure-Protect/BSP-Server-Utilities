package com.mrgregles.bsp_server_utilities.client;

import com.mrgregles.bsp_server_utilities.BSPServerUtilities;
import com.mrgregles.bsp_server_utilities.referral.Perks;
import com.mrgregles.bsp_server_utilities.support.CornerPlace;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * The PERKS key in the survival and creative inventory (SU-237; owner decisions D1014, D1019; set CE 3d): TEAM's dark
 * key with a star, 52 x 14, right after SUPPORT BSP (where SUPPORT BSP would stand when it is not shown) and before
 * MESSAGE STAFF; MESSAGE STAFF and Region Guard's BANNED step past it, SUPPORT BSP never does. Placed every frame as
 * SUPPORT BSP is: past every other widget, the inventory panel with its tab rows and the open recipe book, down a row when
 * the left half is full, not drawn when no place is left. It cannot be hidden; it shows on any server with this mod. A
 * click opens Server Perks over the inventory.
 */
@Mod.EventBusSubscriber(modid = BSPServerUtilities.MODID, value = Dist.CLIENT)
public final class PerksButton {
    static final int W = 52, H = CornerPlace.H, GAP = CornerPlace.GAP;
    /** This key's class name, for SUPPORT BSP (which does not step round it) and MESSAGE STAFF (which starts after it). */
    static final String CORNER = "com.mrgregles.bsp_server_utilities.client.PerksButton$Corner";
    private static final String SUPPORT_CORNER = "com.mrgregles.bsp_server_utilities.client.SupportButton$Corner";
    private static final int TAB_ROWS = 32;
    private static final int BG = 0xF010151C, TQ = 0xFF19D3B0, DIM = 0xFF2A2F3A, MUTED = 0xFF9AA3B5, GOLD = 0xFFFFD23A, GOLD_BG = 0xF02A2410;

    private PerksButton() {
    }

    @SubscribeEvent
    public static void onScreenInit(ScreenEvent.Init.Post event) {
        if (event.getScreen() instanceof InventoryScreen || event.getScreen() instanceof CreativeModeInventoryScreen) {
            event.addListener(new Corner((AbstractContainerScreen<?>) event.getScreen()));
        }
    }

    /** As SUPPORT BSP: hidden while the recipe book covers a narrow inventory (vanilla draws no widgets then). */
    @SubscribeEvent
    public static void onRenderPre(ScreenEvent.Render.Pre event) {
        if (event.getScreen() instanceof InventoryScreen inv && inv.width < 379 && inv.getRecipeBookComponent().isVisible()) {
            for (var child : inv.children()) {
                if (child instanceof Corner c) {
                    c.visible = false;
                    c.placed = false;
                }
            }
        }
    }

    /** Where the key stands now as {x, y, width, height}, or null when hidden: for JEI and EMI. */
    @Nullable
    public static int[] area(@Nullable Screen screen) {
        if (screen != null) {
            for (var child : screen.children()) {
                if (child instanceof Corner c && c.visible && c.placed) {
                    return new int[]{c.getX(), c.getY(), W, H};
                }
            }
        }
        return null;
    }

    @Nullable
    private static int[] place(AbstractContainerScreen<?> screen, AbstractWidget self) {
        List<int[]> blocked = new ArrayList<>();
        int rowY = Integer.MAX_VALUE, rowEnd = -1;
        for (var child : screen.children()) {
            if (child instanceof AbstractWidget w && w != self && w.visible) {
                String name = w.getClass().getName();
                if (name.equals(SupportButton.RG_CORNER) || name.equals(TalkButton.CORNER)) {
                    continue; // BANNED and MESSAGE STAFF step past this key, not the other way round
                }
                blocked.add(new int[]{w.getX(), w.getY(), w.getWidth(), w.getHeight()});
                if (name.equals(SupportButton.BSP_CORNER) || name.equals(SUPPORT_CORNER)) {
                    if (w.getY() < rowY) {
                        rowY = w.getY();
                        rowEnd = w.getX() + w.getWidth() + GAP;
                    } else if (w.getY() == rowY) {
                        rowEnd = Math.max(rowEnd, w.getX() + w.getWidth() + GAP);
                    }
                }
            }
        }
        blocked.add(new int[]{screen.getGuiLeft(), screen.getGuiTop() - TAB_ROWS, screen.getXSize(), screen.getYSize() + 2 * TAB_ROWS});
        if (screen instanceof InventoryScreen inv && inv.getRecipeBookComponent().isVisible()) {
            int bx = (screen.width - 147) / 2 - (screen.width < 379 ? 0 : 86);
            blocked.add(new int[]{bx - 32, (screen.height - 166) / 2, 147 + 32, 166});
        }
        return CornerPlace.place(blocked, rowEnd < 0 ? null : new int[]{rowEnd, rowY}, screen.width, screen.height, W);
    }

    /**
     * Drawn as TEAM with a star before the word; the edge and words teal under the mouse. While rewards wait (D1015, 3c)
     * it is gold, on a dark gold ground, with the count of stacks in a gold badge.
     */
    static void drawKey(GuiGraphics g, int x, int y, boolean hot, int waiting) {
        boolean gold = waiting > 0;
        g.fill(x, y, x + W, y + H, gold ? GOLD : hot ? TQ : DIM);
        g.fill(x + 1, y + 1, x + W - 1, y + H - 1, gold ? GOLD_BG : BG);
        var font = Minecraft.getInstance().font;
        String star = "★", label = Tr.t("perks.button"), n = gold ? Integer.toString(Math.min(99, waiting)) : "";
        float s = 0.75f;
        int colour = (gold ? GOLD : hot ? TQ : MUTED) & 0xFFFFFF;
        int badge = gold ? font.width(n) + 4 : 0;
        int total = (int) Math.ceil((font.width(star) + 2 + font.width(label) + (gold ? 3 + badge : 0)) * s);
        g.pose().pushPose();
        g.pose().translate(x + (W - total) / 2f, y + 4, 0);
        g.pose().scale(s, s, 1f);
        g.drawString(font, star, 0, 0, colour, false);
        g.drawString(font, label, font.width(star) + 2, 0, colour, false);
        if (gold) {
            int bx = font.width(star) + 2 + font.width(label) + 3;
            g.fill(bx, -1, bx + badge, 8, GOLD);
            g.drawString(font, n, bx + 2, 0, 0x231C02, false);
        }
        g.pose().popPose();
    }

    static final class Corner extends Button {
        private final AbstractContainerScreen<?> screen;
        boolean placed;

        Corner(AbstractContainerScreen<?> screen) {
            super(CornerPlace.MARGIN, CornerPlace.MARGIN, W, H, Component.literal(Tr.t("perks.button")),
                    b -> ClientPerks.request(ClientRewards.stacks() > 0 ? Perks.Page.REWARDS : Perks.Page.REFERRALS, screen), DEFAULT_NARRATION); // on REWARDS while some wait (D1015)
            this.screen = screen;
            this.visible = false; // until placed
            tip();
        }

        private int tipFor = -1;

        /** The hover line: what PERKS holds, or (gold) how many stacks wait and when the first is gone (3c). */
        private void tip() {
            int n = ClientRewards.stacks();
            tipFor = n;
            int days = ClientRewards.firstDaysLeft();
            String text = n == 0 ? Tr.t("perks.button.tip") : n == 1 ? Tr.t("perks.button.tip_one", days) : Tr.t("perks.button.tip_waiting", n, days);
            setTooltip(Tooltip.create(Component.literal(text)));
        }

        @Override
        public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            visible = ClientPerks.available();
            placed = false;
            if (tipFor != ClientRewards.stacks()) {
                tip();
            }
            if (visible) {
                int[] at = place(screen, this);
                if (at == null) {
                    visible = false;
                } else {
                    setX(at[0]);
                    setY(at[1]);
                    placed = true;
                }
            }
            super.render(g, mouseX, mouseY, partialTick);
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            drawKey(g, getX(), getY(), isHoveredOrFocused(), ClientRewards.stacks());
        }
    }
}
