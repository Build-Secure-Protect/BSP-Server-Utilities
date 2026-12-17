package com.mrgregles.bsp_server_utilities.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.mrgregles.bsp_server_utilities.BSPServerUtilities;
import com.mrgregles.bsp_server_utilities.network.PerksActionPacket;
import com.mrgregles.bsp_server_utilities.network.PerksViewPacket;
import com.mrgregles.bsp_server_utilities.network.ServerUtilsNetwork;
import com.mrgregles.bsp_server_utilities.referral.Perks;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.settings.KeyConflictContext;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.jetbrains.annotations.Nullable;

/**
 * The player's side of Server Perks (SU-237; D1014 to D1019): asks the server for the screen (the PERKS key in the
 * inventory, the Controls key, which starts unassigned) and opens it when the view comes, over the inventory it was asked
 * from, so Escape goes back there. A view for a screen already open updates it in place.
 */
@Mod.EventBusSubscriber(modid = BSPServerUtilities.MODID, value = Dist.CLIENT)
public final class ClientPerks {
    public static final KeyMapping KEY = new KeyMapping("key.bsp_server_utilities.perks", KeyConflictContext.IN_GAME, InputConstants.UNKNOWN, ClientTutorialAdmin.CATEGORY);
    /** The screen the PERKS key was pressed on (the inventory), to go back to; null when asked from the game itself. */
    @Nullable
    private static Screen returnTo;

    private ClientPerks() {
    }

    /** Whether the server has this mod (the key is shown and asks only then). */
    static boolean available() {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && mc.getConnection() != null && ServerUtilsNetwork.CHANNEL.isRemotePresent(mc.getConnection().getConnection());
    }

    /** Asks for the screen on a page; {@code from} is the screen to return to when it closes. */
    static void request(Perks.Page page, @Nullable Screen from) {
        if (!available()) {
            return;
        }
        returnTo = from;
        ServerUtilsNetwork.CHANNEL.sendToServer(new PerksActionPacket(PerksActionPacket.Action.OPEN, page, ""));
    }

    /** ENTER on the REFERRALS page: a code entered late (D1004); the answer comes back as a new view. */
    static void use(String code) {
        ServerUtilsNetwork.CHANNEL.sendToServer(new PerksActionPacket(PerksActionPacket.Action.USE, Perks.Page.REFERRALS, code));
    }

    public static void view(PerksViewPacket p) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return;
        }
        if (p.rewards().size() < com.mrgregles.bsp_server_utilities.network.PerksViewPacket.MAX_REWARDS) {
            ClientRewards.owed(p.rewards()); // the whole list: stacks taken here leave the popups waiting
        }
        if (mc.screen instanceof PerksScreen s) {
            s.update(p);
            return;
        }
        if (mc.screen instanceof RulesScreen || mc.screen instanceof ReferralQuestionScreen) {
            return; // never over the rules or the question
        }
        Screen parent = returnTo != null && mc.screen == returnTo ? returnTo : null;
        returnTo = null;
        mc.setScreen(new PerksScreen(p, parent));
    }

    @SubscribeEvent
    public static void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        while (KEY.consumeClick()) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.screen == null) {
                request(ClientRewards.stacks() > 0 ? Perks.Page.REWARDS : Perks.Page.REFERRALS, null); // as the inventory key (D1015)
            }
        }
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        returnTo = null;
    }
}
