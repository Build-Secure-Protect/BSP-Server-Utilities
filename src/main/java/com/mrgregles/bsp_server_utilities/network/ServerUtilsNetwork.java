package com.mrgregles.bsp_server_utilities.network;

import com.mrgregles.bsp_server_utilities.BSPServerUtilities;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.HandshakeHandler;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;
import org.apache.commons.lang3.tuple.Pair;

import java.util.List;

/** The mod's channel: {@code bsp_server_utilities:main}. The server decides, the client displays. */
public final class ServerUtilsNetwork {
    private static final String PROTOCOL = "16"; // 16: referrals, the question after the rules and Server Perks (SU-236, SU-237); 15: copying tutorial points with what joins them (SU-204); 14: the LAG tab's loaded chunks (SU-149); 13: the staff screen's counts (SU-154); 12: tutorials (SU-138 to SU-144); 11: last seen in the staff window (SU-120); 10: private staff messages (SU-106); 9: Support BSP (SU-89); 8: the MOBS tab (SU-65); 7: Compact Machines rooms (SU-58, SU-59); 6: the staff web panel's notes counts (SU-38) and item pictures (SU-41)
    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            ResourceLocation.fromNamespaceAndPath(BSPServerUtilities.MODID, "main"), () -> PROTOCOL, PROTOCOL::equals, PROTOCOL::equals);

    private ServerUtilsNetwork() {
    }

    public static void register() {
        int id = 0;
        CHANNEL.messageBuilder(RulesOpenPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(RulesOpenPacket::encode).decoder(RulesOpenPacket::decode)
                .consumerMainThread(RulesOpenPacket::handle).add();
        CHANNEL.messageBuilder(RulesAnswerPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(RulesAnswerPacket::encode).decoder(RulesAnswerPacket::decode)
                .consumerMainThread(RulesAnswerPacket::handle).add();
        CHANNEL.messageBuilder(AdminViewPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(AdminViewPacket::encode).decoder(AdminViewPacket::decode)
                .consumerMainThread(AdminViewPacket::handle).add();
        CHANNEL.messageBuilder(AdminRulesPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(AdminRulesPacket::encode).decoder(AdminRulesPacket::decode)
                .consumerMainThread(AdminRulesPacket::handle).add();
        CHANNEL.messageBuilder(PanelOpenPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(PanelOpenPacket::encode).decoder(PanelOpenPacket::decode)
                .consumerMainThread(PanelOpenPacket::handle).add();
        CHANNEL.messageBuilder(PanelSavePacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(PanelSavePacket::encode).decoder(PanelSavePacket::decode)
                .consumerMainThread(PanelSavePacket::handle).add();
        CHANNEL.messageBuilder(PanelRefreshPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(PanelRefreshPacket::encode).decoder(PanelRefreshPacket::decode)
                .consumerMainThread(PanelRefreshPacket::handle).add();
        CHANNEL.messageBuilder(ImageRequestPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(ImageRequestPacket::encode).decoder(ImageRequestPacket::decode)
                .consumerMainThread(ImageRequestPacket::handle).add();
        CHANNEL.messageBuilder(ImageChunkPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(ImageChunkPacket::encode).decoder(ImageChunkPacket::decode)
                .consumerMainThread(ImageChunkPacket::handle).add();
        CHANNEL.messageBuilder(StaffViewPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(StaffViewPacket::encode).decoder(StaffViewPacket::decode)
                .consumerMainThread(StaffViewPacket::handle).add();
        CHANNEL.messageBuilder(AdminStaffPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(AdminStaffPacket::encode).decoder(AdminStaffPacket::decode)
                .consumerMainThread(AdminStaffPacket::handle).add();
        CHANNEL.messageBuilder(AdminStaffEditPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(AdminStaffEditPacket::encode).decoder(AdminStaffEditPacket::decode)
                .consumerMainThread(AdminStaffEditPacket::handle).add();
        CHANNEL.messageBuilder(LogViewPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(LogViewPacket::encode).decoder(LogViewPacket::decode)
                .consumerMainThread(LogViewPacket::handle).add();
        CHANNEL.messageBuilder(AdminLogPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(AdminLogPacket::encode).decoder(AdminLogPacket::decode)
                .consumerMainThread(AdminLogPacket::handle).add();
        CHANNEL.messageBuilder(AdminLogEditPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(AdminLogEditPacket::encode).decoder(AdminLogEditPacket::decode)
                .consumerMainThread(AdminLogEditPacket::handle).add();
        CHANNEL.messageBuilder(LogOpenPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(LogOpenPacket::encode).decoder(LogOpenPacket::decode)
                .consumerMainThread(LogOpenPacket::handle).add();
        CHANNEL.messageBuilder(AdminAfkPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(AdminAfkPacket::encode).decoder(AdminAfkPacket::decode)
                .consumerMainThread(AdminAfkPacket::handle).add();
        CHANNEL.messageBuilder(AdminAfkEditPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(AdminAfkEditPacket::encode).decoder(AdminAfkEditPacket::decode)
                .consumerMainThread(AdminAfkEditPacket::handle).add();
        CHANNEL.messageBuilder(AdminChunksPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(AdminChunksPacket::encode).decoder(AdminChunksPacket::decode)
                .consumerMainThread(AdminChunksPacket::handle).add();
        CHANNEL.messageBuilder(AdminChunksEditPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(AdminChunksEditPacket::encode).decoder(AdminChunksEditPacket::decode)
                .consumerMainThread(AdminChunksEditPacket::handle).add();
        CHANNEL.messageBuilder(AdminDropsPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(AdminDropsPacket::encode).decoder(AdminDropsPacket::decode)
                .consumerMainThread(AdminDropsPacket::handle).add();
        CHANNEL.messageBuilder(AdminDropsEditPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(AdminDropsEditPacket::encode).decoder(AdminDropsEditPacket::decode)
                .consumerMainThread(AdminDropsEditPacket::handle).add();
        // The client check (D120 to D127): the question and answer in Forge's login handshake, and the report again in game.
        CHANNEL.messageBuilder(CheckQueryPacket.class, id++, NetworkDirection.LOGIN_TO_CLIENT)
                .loginIndex(CheckQueryPacket::getAsInt, CheckQueryPacket::setLoginIndex)
                .encoder(CheckQueryPacket::encode).decoder(CheckQueryPacket::decode)
                .buildLoginPacketList(local -> local ? List.of() : List.of(Pair.of("bsp_server_utilities client check", new CheckQueryPacket())))
                .consumerNetworkThread(CheckQueryPacket::handle).add();
        CHANNEL.messageBuilder(CheckAnswerPacket.class, id++, NetworkDirection.LOGIN_TO_SERVER)
                .loginIndex(CheckAnswerPacket::getAsInt, CheckAnswerPacket::setLoginIndex)
                .encoder(CheckAnswerPacket::encode).decoder(CheckAnswerPacket::decode)
                .consumerNetworkThread(HandshakeHandler.indexFirst(CheckAnswerPacket::handle)).add();
        CHANNEL.messageBuilder(CheckReportPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(CheckReportPacket::encode).decoder(CheckReportPacket::decode)
                .consumerMainThread(CheckReportPacket::handle).add();
        CHANNEL.messageBuilder(AdminClientsPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(AdminClientsPacket::encode).decoder(AdminClientsPacket::decode)
                .consumerMainThread(AdminClientsPacket::handle).add();
        CHANNEL.messageBuilder(AdminClientsEditPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(AdminClientsEditPacket::encode).decoder(AdminClientsEditPacket::decode)
                .consumerMainThread(AdminClientsEditPacket::handle).add();
        // The setup guide (D143 to D161).
        CHANNEL.messageBuilder(SetupCardPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(SetupCardPacket::encode).decoder(SetupCardPacket::decode)
                .consumerMainThread(SetupCardPacket::handle).add();
        CHANNEL.messageBuilder(SetupFlagsPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(SetupFlagsPacket::encode).decoder(SetupFlagsPacket::decode)
                .consumerMainThread(SetupFlagsPacket::handle).add();
        CHANNEL.messageBuilder(SetupViewPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(SetupViewPacket::encode).decoder(SetupViewPacket::decode)
                .consumerMainThread(SetupViewPacket::handle).add();
        CHANNEL.messageBuilder(SetupEditPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(SetupEditPacket::encode).decoder(SetupEditPacket::decode)
                .consumerMainThread(SetupEditPacket::handle).add();
        // The player counter (D166 to D181).
        CHANNEL.messageBuilder(PlayersViewPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(PlayersViewPacket::encode).decoder(PlayersViewPacket::decode)
                .consumerMainThread(PlayersViewPacket::handle).add();
        // Server images in chat (D189 to D204).
        CHANNEL.messageBuilder(ServerImageListPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(ServerImageListPacket::encode).decoder(ServerImageListPacket::decode)
                .consumerMainThread(ServerImageListPacket::handle).add();
        CHANNEL.messageBuilder(ServerImagePacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(ServerImagePacket::encode).decoder(ServerImagePacket::decode)
                .consumerMainThread(ServerImagePacket::handle).add();
        CHANNEL.messageBuilder(AdminServersPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(AdminServersPacket::encode).decoder(AdminServersPacket::decode)
                .consumerMainThread(AdminServersPacket::handle).add();
        CHANNEL.messageBuilder(AdminServersEditPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(AdminServersEditPacket::encode).decoder(AdminServersEditPacket::decode)
                .consumerMainThread(AdminServersEditPacket::handle).add();
        // The presence check (D207 to D224).
        CHANNEL.messageBuilder(AfkCheckPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(AfkCheckPacket::encode).decoder(AfkCheckPacket::decode)
                .consumerMainThread(AfkCheckPacket::handle).add();
        CHANNEL.messageBuilder(AfkAnswerPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(AfkAnswerPacket::encode).decoder(AfkAnswerPacket::decode)
                .consumerMainThread(AfkAnswerPacket::handle).add();
        // The staff web panel's notes counts on hover (D321, protocol 6).
        CHANNEL.messageBuilder(NotesCountPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(NotesCountPacket::encode).decoder(NotesCountPacket::decode)
                .consumerMainThread(NotesCountPacket::handle).add();
        // The staff web panel's item pictures from an admin's game (SU-41, D340, D373).
        CHANNEL.messageBuilder(IconsAskPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(IconsAskPacket::encode).decoder(IconsAskPacket::decode)
                .consumerMainThread(IconsAskPacket::handle).add();
        CHANNEL.messageBuilder(IconsBeginPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(IconsBeginPacket::encode).decoder(IconsBeginPacket::decode)
                .consumerMainThread(IconsBeginPacket::handle).add();
        CHANNEL.messageBuilder(IconsPartPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(IconsPartPacket::encode).decoder(IconsPartPacket::decode)
                .consumerMainThread(IconsPartPacket::handle).add();
        // Compact Machines rooms: /su rooms and giving a room back (SU-58, D443, D448).
        CHANNEL.messageBuilder(RoomsViewPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(RoomsViewPacket::encode).decoder(RoomsViewPacket::decode)
                .consumerMainThread(RoomsViewPacket::handle).add();
        CHANNEL.messageBuilder(RoomGiveBackPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(RoomGiveBackPacket::encode).decoder(RoomGiveBackPacket::decode)
                .consumerMainThread(RoomGiveBackPacket::handle).add();
        // The admins' ROOMS tab (SU-59, D452 look A, D453 R4 to R7); protocol 7 already marks this release.
        CHANNEL.messageBuilder(AdminRoomsPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(AdminRoomsPacket::encode).decoder(AdminRoomsPacket::decode)
                .consumerMainThread(AdminRoomsPacket::handle).add();
        CHANNEL.messageBuilder(AdminRoomsEditPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(AdminRoomsEditPacket::encode).decoder(AdminRoomsEditPacket::decode)
                .consumerMainThread(AdminRoomsEditPacket::handle).add();
        // The MOBS tab (SU-65, D480 look A, D481 to D486); protocol 8.
        CHANNEL.messageBuilder(AdminMobsPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(AdminMobsPacket::encode).decoder(AdminMobsPacket::decode)
                .consumerMainThread(AdminMobsPacket::handle).add();
        CHANNEL.messageBuilder(AdminMobsEditPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(AdminMobsEditPacket::encode).decoder(AdminMobsEditPacket::decode)
                .consumerMainThread(AdminMobsEditPacket::handle).add();
        // Support BSP (SU-89, D587 to D612); protocol 9.
        CHANNEL.messageBuilder(SupportLinkPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(SupportLinkPacket::encode).decoder(SupportLinkPacket::decode)
                .consumerMainThread(SupportLinkPacket::handle).add();
        CHANNEL.messageBuilder(SupportOpenPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(SupportOpenPacket::encode).decoder(SupportOpenPacket::decode)
                .consumerMainThread(SupportOpenPacket::handle).add();
        // The SUPPORT tab (SU-92, D605, D609, D612); still protocol 9.
        CHANNEL.messageBuilder(AdminSupportPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(AdminSupportPacket::encode).decoder(AdminSupportPacket::decode)
                .consumerMainThread(AdminSupportPacket::handle).add();
        CHANNEL.messageBuilder(AdminSupportEditPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(AdminSupportEditPacket::encode).decoder(AdminSupportEditPacket::decode)
                .consumerMainThread(AdminSupportEditPacket::handle).add();
        // tutorials (SU-138 to SU-144, D719 to D744); protocol 12.
        CHANNEL.messageBuilder(TutorialOfferPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(TutorialOfferPacket::encode).decoder(TutorialOfferPacket::decode)
                .consumerMainThread(TutorialOfferPacket::handle).add();
        CHANNEL.messageBuilder(TutorialPopupPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(TutorialPopupPacket::encode).decoder(TutorialPopupPacket::decode)
                .consumerMainThread(TutorialPopupPacket::handle).add();
        CHANNEL.messageBuilder(TutorialGuidePacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(TutorialGuidePacket::encode).decoder(TutorialGuidePacket::decode)
                .consumerMainThread(TutorialGuidePacket::handle).add();
        CHANNEL.messageBuilder(TutorialAnswerPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(TutorialAnswerPacket::encode).decoder(TutorialAnswerPacket::decode)
                .consumerMainThread(TutorialAnswerPacket::handle).add();
        CHANNEL.messageBuilder(TutorialBlobPacket.class, id++) // both ways: the builder's view, and drafts to save
                .encoder(TutorialBlobPacket::encode).decoder(TutorialBlobPacket::decode)
                .consumerMainThread(TutorialBlobPacket::handle).add();
        CHANNEL.messageBuilder(TutorialEditPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(TutorialEditPacket::encode).decoder(TutorialEditPacket::decode)
                .consumerMainThread(TutorialEditPacket::handle).add();
        CHANNEL.messageBuilder(TutorialModePacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(TutorialModePacket::encode).decoder(TutorialModePacket::decode)
                .consumerMainThread(TutorialModePacket::handle).add();
        CHANNEL.messageBuilder(TutorialKeyPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(TutorialKeyPacket::encode).decoder(TutorialKeyPacket::decode)
                .consumerMainThread(TutorialKeyPacket::handle).add();
        // private staff messages (SU-106, D630 to D652); protocol 10.
        CHANNEL.messageBuilder(TalkStatePacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(TalkStatePacket::encode).decoder(TalkStatePacket::decode)
                .consumerMainThread(TalkStatePacket::handle).add();
        CHANNEL.messageBuilder(TalkPopupPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(TalkPopupPacket::encode).decoder(TalkPopupPacket::decode)
                .consumerMainThread(TalkPopupPacket::handle).add();
        CHANNEL.messageBuilder(TalkViewPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(TalkViewPacket::encode).decoder(TalkViewPacket::decode)
                .consumerMainThread(TalkViewPacket::handle).add();
        CHANNEL.messageBuilder(TalkLinePacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(TalkLinePacket::encode).decoder(TalkLinePacket::decode)
                .consumerMainThread(TalkLinePacket::handle).add();
        CHANNEL.messageBuilder(TalkAnswerPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(TalkAnswerPacket::encode).decoder(TalkAnswerPacket::decode)
                .consumerMainThread(TalkAnswerPacket::handle).add();
        CHANNEL.messageBuilder(TalkActionPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(TalkActionPacket::encode).decoder(TalkActionPacket::decode)
                .consumerMainThread(TalkActionPacket::handle).add();
        CHANNEL.messageBuilder(AdminCountsPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(AdminCountsPacket::encode).decoder(AdminCountsPacket::decode)
                .consumerMainThread(AdminCountsPacket::handle).add();
        CHANNEL.messageBuilder(AdminCountsAskPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(AdminCountsAskPacket::encode).decoder(AdminCountsAskPacket::decode)
                .consumerMainThread(AdminCountsAskPacket::handle).add();
        CHANNEL.messageBuilder(LagAskPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(LagAskPacket::encode).decoder(LagAskPacket::decode)
                .consumerMainThread(LagAskPacket::handle).add();
        CHANNEL.messageBuilder(LagAnswerPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(LagAnswerPacket::encode).decoder(LagAnswerPacket::decode)
                .consumerMainThread(LagAnswerPacket::handle).add();
        CHANNEL.messageBuilder(LagGoPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(LagGoPacket::encode).decoder(LagGoPacket::decode)
                .consumerMainThread(LagGoPacket::handle).add();
        CHANNEL.messageBuilder(LagSamplePacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(LagSamplePacket::encode).decoder(LagSamplePacket::decode)
                .consumerMainThread(LagSamplePacket::handle).add();
        // referrals (SU-236, D1002 to D1026); protocol 16.
        CHANNEL.messageBuilder(ReferralAskPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(ReferralAskPacket::encode).decoder(ReferralAskPacket::decode)
                .consumerMainThread(ReferralAskPacket::handle).add();
        CHANNEL.messageBuilder(ReferralAnswerPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(ReferralAnswerPacket::encode).decoder(ReferralAnswerPacket::decode)
                .consumerMainThread(ReferralAnswerPacket::handle).add();
        // Server Perks (SU-237, D1014 to D1019); still protocol 16.
        CHANNEL.messageBuilder(PerksViewPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(PerksViewPacket::encode).decoder(PerksViewPacket::decode)
                .consumerMainThread(PerksViewPacket::handle).add();
        CHANNEL.messageBuilder(PerksActionPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(PerksActionPacket::encode).decoder(PerksActionPacket::decode)
                .consumerMainThread(PerksActionPacket::handle).add();
        // referral rewards (SU-239, D1011, D1015, D1024); still protocol 16.
        CHANNEL.messageBuilder(RewardPopupPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(RewardPopupPacket::encode).decoder(RewardPopupPacket::decode)
                .consumerMainThread(RewardPopupPacket::handle).add();
        CHANNEL.messageBuilder(RewardStatePacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(RewardStatePacket::encode).decoder(RewardStatePacket::decode)
                .consumerMainThread(RewardStatePacket::handle).add();
        CHANNEL.messageBuilder(RewardTakePacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(RewardTakePacket::encode).decoder(RewardTakePacket::decode)
                .consumerMainThread(RewardTakePacket::handle).add();
        // the /su REFERRALS tab (SU-240, D1010, D1025, D1026); still protocol 16.
        CHANNEL.messageBuilder(AdminReferralsPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(AdminReferralsPacket::encode).decoder(AdminReferralsPacket::decode)
                .consumerMainThread(AdminReferralsPacket::handle).add();
        CHANNEL.messageBuilder(AdminReferralsEditPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(AdminReferralsEditPacket::encode).decoder(AdminReferralsEditPacket::decode)
                .consumerMainThread(AdminReferralsEditPacket::handle).add();
    }

    /** Client to server. */
    public static void sendToServer(Object packet) {
        CHANNEL.sendToServer(packet);
    }

    public static void sendTo(ServerPlayer player, Object packet) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet);
    }
}
