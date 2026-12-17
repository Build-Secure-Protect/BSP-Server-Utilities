package com.mrgregles.bsp_server_utilities.client;

import com.mrgregles.bsp_server_utilities.BSPServerUtilities;
import com.mrgregles.bsp_server_utilities.compat.BspCore;
import com.mrgregles.bsp_server_utilities.network.LogViewPacket;
import com.mrgregles.bsp_server_utilities.network.StaffViewPacket;
import com.mrgregles.bsp_server_utilities.registry.ModBlocks;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

import java.util.ArrayList;
import java.util.List;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Client-only registrations on the mod bus: the Display Panel's face renderer, the boards on BSP-Core's Score Screens and the client check. */
@Mod.EventBusSubscriber(modid = BSPServerUtilities.MODID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class ClientSetup {
    private ClientSetup() {
    }

    @SubscribeEvent
    public static void onRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(ModBlocks.DISPLAY_PANEL_ENTITY.get(), PanelRenderer::new);
    }

    /** The STAFF ONLINE board on BSP-Core's Score Screens (D60), from the roster the server keeps sending. */
    /** The client check (D127): a resource reload means looking at the packs again. */
    @SubscribeEvent
    public static void onReloadListeners(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) manager -> ClientCheck.onReload());
    }

    /** Server images in chat (D189): the in-memory pack that serves their font. */
    @SubscribeEvent
    public static void onAddPacks(net.minecraftforge.event.AddPackFindersEvent event) {
        if (event.getPackType() == net.minecraft.server.packs.PackType.CLIENT_RESOURCES) {
            event.addRepositorySource(add -> add.accept(ServerImagePack.pack()));
        }
    }

    /** Streamer Mode's key (D704: unbound until the player sets one). */
    @SubscribeEvent
    public static void onKeys(net.minecraftforge.client.event.RegisterKeyMappingsEvent event) {
        StreamerMode.onKeys(event);
        ClientTutorialAdmin.onKeys(event); // path and area mode's keys (D742)
        event.register(ClientPerks.KEY); // Server Perks, unassigned at first (D1018)
    }

    @SubscribeEvent
    public static void onClientSetup(FMLClientSetupEvent event) {
        // the client check: read the mods' files in the background, and look again after reloads
        ClientCheck.start();
        MinecraftForge.EVENT_BUS.addListener(ClientCheck::onTick);
        // the setup card in the corner (D155)
        ClientSetupGuide.register();
        // the presence check's card (D220, D222)
        ClientAfkCheck.register();
        ClientSupport.register();
        ClientTalk.register(); // private staff messages (SU-106)
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener((net.minecraftforge.client.event.ClientPlayerNetworkEvent.LoggingOut e) -> ClientLag.clear()); // the LAG tab's answers (SU-149)
        StreamerMode.register(); // Streamer Mode's stream picture, key and /streamer (SU-131)
        event.enqueueWork(() -> BspCore.registerBoard("staff_online", "gui.bsp_server_utilities.staff.title", () -> {
            List<BspCore.Line> out = new ArrayList<>();
            for (StaffViewPacket.Row r : ClientStaff.rows()) {
                String value = switch (r.state()) {
                    case ONLINE -> r.server();
                    case AWAY -> Tr.t("staff.away");
                    case OFFLINE -> ClientStaff.agoMs(r) > 0 ? StaffFace.ago(ClientStaff.agoMs(r)) : "";
                };
                int colour = switch (r.state()) {
                    case ONLINE -> 0x8FE04A;
                    case AWAY -> 0xF2B544;
                    case OFFLINE -> 0x9AA3B5;
                };
                out.add(new BspCore.Line(r.name() + " \u00b7 " + r.label(), value, colour));
            }
            return out;
        }));
        // ACTION LOG (D60): the newest entries as players read them, who in their role's colour, how long ago at the right
        event.enqueueWork(() -> BspCore.registerBoard("action_log", "gui.bsp_server_utilities.log.title", () -> {
            List<BspCore.Line> out = new ArrayList<>();
            List<LogViewPacket.Row> rows = ClientLog.rows();
            for (LogViewPacket.Row r : rows.subList(0, Math.min(BOARD_LINES, rows.size()))) {
                out.add(new BspCore.Line(r.actor(), r.colour(), r.text(), StaffFace.ago(ClientLog.agoMs(r)), 0x9AA3B5));
            }
            return out;
        }));
        // PLAYERS (D168): the player counter, under the title admins type
        event.enqueueWork(ClientPlayers::registerDefaultBoard);
    }

    /** How many entries the ACTION LOG board offers (BSP-Core shows as many as its screen holds). */
    private static final int BOARD_LINES = 12;
}
