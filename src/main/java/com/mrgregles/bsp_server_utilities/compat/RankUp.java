package com.mrgregles.bsp_server_utilities.compat;

import com.mrgregles.bsp_server_utilities.BSPServerUtilities;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.fml.ModList;

import java.lang.reflect.Method;
import java.util.UUID;

/**
 * BSP-RankUp, optional, through its api by name (this mod is not built against it): rank points as a referral reward
 * (SU-239, D1008), {@code RankUpApi.addPoints}. RankUp keeps points per server's ledger, so they are given on the server
 * that pays the referral, and only when RankUp runs there.
 */
public final class RankUp {
    public static final String MODID = "bsp_rankup";
    private static final String API = "com.mrgregles.bsp_rankup.api.RankUpApi";
    private static Method addPoints;
    private static boolean looked;

    private RankUp() {
    }

    public static boolean isLoaded() {
        return ModList.get() != null && ModList.get().isLoaded(MODID);
    }

    /** Gives rank points for a reason (RankUp's log); false when RankUp is missing here or the call failed. */
    public static boolean addPoints(MinecraftServer server, UUID player, long points, String reason) {
        if (points <= 0 || !isLoaded()) {
            return false;
        }
        try {
            if (!looked) {
                looked = true;
                addPoints = Class.forName(API).getMethod("addPoints", MinecraftServer.class, UUID.class, long.class, String.class);
            }
            if (addPoints == null) {
                return false;
            }
            addPoints.invoke(null, server, player, points, reason);
            return true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            BSPServerUtilities.LOGGER.warn("BSP-Server Utilities: BSP-RankUp could not give referral points: {}", e.toString());
            return false;
        }
    }
}
