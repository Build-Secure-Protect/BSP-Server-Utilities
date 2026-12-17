package com.mrgregles.bsp_server_utilities.client;

import com.mrgregles.bsp_server_utilities.BSPServerUtilities;
import com.mrgregles.bsp_server_utilities.network.RewardCard;
import com.mrgregles.bsp_server_utilities.network.RewardPopupPacket;
import com.mrgregles.bsp_server_utilities.network.RewardStatePacket;
import com.mrgregles.bsp_server_utilities.network.RewardTakePacket;
import com.mrgregles.bsp_server_utilities.network.ServerUtilsNetwork;
import com.mrgregles.bsp_server_utilities.referral.ReferralRewards;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * The player's side of referral rewards (SU-239): the count for the gold PERKS key, and the payout popups, shown one at a
 * time once no other screen is open (a chat box open does not count, as for tutorial popups).
 */
@Mod.EventBusSubscriber(modid = BSPServerUtilities.MODID, value = Dist.CLIENT)
public final class ClientRewards {
    private static final long DAY_MS = 24L * 60 * 60 * 1000;
    private static int stacks;
    private static long firstGoneAt;
    private static final Deque<RewardCard> QUEUE = new ArrayDeque<>();

    private ClientRewards() {
    }

    public static void state(RewardStatePacket p) {
        stacks = p.stacks();
        firstGoneAt = p.firstGoneAt();
        if (stacks == 0) {
            QUEUE.removeIf(c -> !c.stacks().isEmpty()); // every stack was taken (in Perks, or on another server)
        }
    }

    /**
     * What Server Perks lists as owed now: popups waiting, and the one open, keep only those stacks (the rest were taken
     * in Perks › REWARDS); a popup whose stacks are all gone goes.
     */
    static void owed(List<RewardCard> cards) {
        java.util.Set<Long> ids = new java.util.HashSet<>();
        cards.forEach(c -> c.stacks().forEach(s -> ids.add(s.id())));
        List<RewardCard> kept = new ArrayList<>();
        for (RewardCard q : QUEUE) {
            RewardCard left = only(q, ids);
            if (left != null) {
                kept.add(left);
            }
        }
        QUEUE.clear();
        QUEUE.addAll(kept);
        if (Minecraft.getInstance().screen instanceof RewardPopupScreen s && !s.card().stacks().isEmpty()) {
            RewardCard left = only(s.card(), ids);
            s.update(left != null ? left : withStacks(s.card(), List.of()));
        }
    }

    /** The card with only these stacks, or null when it had stacks and none is left. */
    @org.jetbrains.annotations.Nullable
    private static RewardCard only(RewardCard c, java.util.Set<Long> ids) {
        if (c.stacks().isEmpty()) {
            return c; // a payout with nothing to take: its card is the news
        }
        List<RewardCard.Stack> left = c.stacks().stream().filter(s -> ids.contains(s.id())).toList();
        return left.isEmpty() ? null : left.size() == c.stacks().size() ? c : withStacks(c, left);
    }

    private static RewardCard withStacks(RewardCard c, List<RewardCard.Stack> stacks) {
        return new RewardCard(c.referral(), c.side(), c.otherName(), c.paidAt(), c.expiresAt(), stacks, c.pieces(), c.points(), c.kit(), c.minutes());
    }

    /** Stacks waiting (the key's count). */
    static int stacks() {
        return stacks;
    }

    /** Whole days until the first stack is gone, at least 0. */
    static int daysLeft(long goneAt) {
        return (int) Math.max(0, (goneAt - System.currentTimeMillis() + DAY_MS - 1) / DAY_MS);
    }

    static int firstDaysLeft() {
        return daysLeft(firstGoneAt);
    }

    public static void popup(RewardPopupPacket p) {
        Minecraft mc = Minecraft.getInstance();
        if (!p.update()) {
            QUEUE.addAll(p.cards());
            tryOpen();
            return;
        }
        boolean mine = false;
        for (RewardCard c : p.cards()) {
            if (mc.screen instanceof RewardPopupScreen s && s.same(c)) {
                mine = true;
                s.update(c);
            }
            List<RewardCard> kept = new ArrayList<>();
            for (RewardCard q : QUEUE) {
                kept.add(q.referral().equals(c.referral()) && q.side().equals(c.side()) ? c : q);
            }
            QUEUE.clear();
            QUEUE.addAll(kept);
        }
        if (!mine && mc.screen instanceof RewardPopupScreen s && s.waiting()) {
            s.update(withStacks(s.card(), List.of())); // the answer to its take has no card for it: its stacks were taken already
        }
    }

    /** The next popup, when the screen is free. */
    static void tryOpen() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.screen != null || QUEUE.isEmpty()) {
            return;
        }
        mc.setScreen(new RewardPopupScreen(QUEUE.poll()));
    }

    /** The popup closed: the next one in turn. */
    static void next() {
        Minecraft mc = Minecraft.getInstance();
        mc.setScreen(null);
        tryOpen();
    }

    static void take(List<Long> ids, boolean fromPerks) {
        if (!ids.isEmpty()) {
            ServerUtilsNetwork.CHANNEL.sendToServer(new RewardTakePacket(fromPerks, ids));
        }
    }

    /** How many of these stacks fit whole in the player's inventory now, in order (the gold line, the keys). */
    static int room(List<RewardCard.Stack> list) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return 0;
        }
        List<ItemStack> copy = new ArrayList<>();
        for (ItemStack s : mc.player.getInventory().items) {
            copy.add(s.copy());
        }
        int n = 0;
        for (RewardCard.Stack s : list) {
            if (ReferralRewards.fits(copy, s.item())) {
                n++;
            }
        }
        return n;
    }

    @SubscribeEvent
    public static void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.END && !QUEUE.isEmpty()) {
            tryOpen();
        }
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        stacks = 0;
        firstGoneAt = 0;
        QUEUE.clear();
    }
}
