package com.mrgregles.bsp_server_utilities.client;

import com.mrgregles.bsp_server_utilities.BSPServerUtilities;
import com.mrgregles.bsp_server_utilities.network.ReferralAnswerPacket;
import com.mrgregles.bsp_server_utilities.network.ReferralAskPacket;
import com.mrgregles.bsp_server_utilities.network.ServerUtilsNetwork;
import net.minecraft.client.Minecraft;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.jetbrains.annotations.Nullable;

/**
 * The player's side of the referral question (SU-236): opens the card when the server asks, moves it to its next state
 * on each reply, and closes it when the server says so. While the question waits for an answer the card comes back by
 * itself if anything else closes it (as the rules popup does); it stops once the server closes it, or the player logs out.
 */
@Mod.EventBusSubscriber(modid = BSPServerUtilities.MODID, value = Dist.CLIENT)
public final class ClientReferral {
    /** The card's newest state while the question is open, or null. */
    @Nullable
    private static ReferralAskPacket pending;

    private ClientReferral() {
    }

    public static void ask(ReferralAskPacket p) {
        Minecraft mc = Minecraft.getInstance();
        if (p.step() == ReferralAskPacket.Step.CLOSE) {
            pending = null;
            if (mc.screen instanceof ReferralQuestionScreen) {
                mc.setScreen(null);
            }
            return;
        }
        pending = p;
        if (mc.screen instanceof ReferralQuestionScreen s) {
            s.update(p);
        } else if (mc.player != null && !(mc.screen instanceof RulesScreen)) {
            mc.setScreen(new ReferralQuestionScreen(p));
        }
    }

    static void send(ReferralAnswerPacket a) {
        ServerUtilsNetwork.CHANNEL.sendToServer(a);
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || pending == null) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && mc.screen == null) {
            mc.setScreen(new ReferralQuestionScreen(pending));
        }
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        pending = null;
    }

    /** A move to another server behind the proxy comes as a login without a logout: the new server asks again if it must. */
    @SubscribeEvent
    public static void onLoggingIn(ClientPlayerNetworkEvent.LoggingIn event) {
        pending = null;
    }
}
