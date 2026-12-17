package com.mrgregles.bsp_server_utilities.referral;

import com.mrgregles.bsp_server_utilities.BSPServerUtilities;
import com.mrgregles.bsp_server_utilities.compat.BspCore;
import com.mrgregles.bsp_server_utilities.compat.RankUp;
import com.mrgregles.bsp_server_utilities.network.RewardCard;
import com.mrgregles.bsp_server_utilities.network.RewardPopupPacket;
import com.mrgregles.bsp_server_utilities.network.RewardStatePacket;
import com.mrgregles.bsp_server_utilities.rules.RulesService;
import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Referral rewards handed over (SU-239; owner decisions D1008, D1011, D1012, D1015, D1024; set CC A).
 *
 * <p><b>At the payout</b> (on the server that paid it, once): the item stacks become claims, one row per stack, owed to
 * each player for 30 days (made in the same store step as the payout); Shatter Pieces go to the bank, rank points to
 * BSP-RankUp and a kit to BSP-Core, each skipped when its mod is missing.
 *
 * <p><b>The popup.</b> Each player gets a popup for each payout, once only across the network: at once on whichever
 * server they are (unless the rules or the referral question hold them), or after the rules at their next login (which
 * waits for BSP-InventorySync's restore). It shows the stacks still owed, what was paid at once, and TAKE ALL; what doesn't
 * fit waits in Perks › REWARDS. The PERKS key turns gold with the count of stacks waiting.
 *
 * <p><b>Taking</b> gives only stacks that fit whole, each row taken in the database before its item is given, so a stack
 * is never given twice. Stacks not taken in 30 days are gone.
 */
public final class ReferralRewards {
    public static final long KEEP_MS = 30L * 24 * 60 * 60 * 1000;
    private static final int CHECK_TICKS = 20, PRUNE_TICKS = 20 * 60 * 60;
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder D64 = Base64.getUrlDecoder();

    /** What is paid at once, through the optional mods; tests swap it. */
    public interface Gifts {
        boolean pieces(MinecraftServer server, UUID player, long pieces, String reason);

        boolean points(MinecraftServer server, UUID player, long points, String reason);

        boolean kit(MinecraftServer server, UUID player, String kit);

        /** Whether each part can be paid here (its mod is loaded): what the popup lists as done. */
        boolean hasPieces();

        boolean hasPoints();

        boolean hasKits();

        String kitName(MinecraftServer server, String kit);
    }

    private static final Gifts REAL = new Gifts() {
        public boolean pieces(MinecraftServer server, UUID player, long pieces, String reason) {
            return BspCore.creditPieces(server, player, pieces, reason);
        }

        public boolean points(MinecraftServer server, UUID player, long points, String reason) {
            return RankUp.addPoints(server, player, points, reason);
        }

        public boolean kit(MinecraftServer server, UUID player, String kit) {
            return BspCore.giveKit(server, player, kit);
        }

        public boolean hasPieces() {
            return BspCore.isLoaded();
        }

        public boolean hasPoints() {
            return RankUp.isLoaded();
        }

        public boolean hasKits() {
            return BspCore.isLoaded();
        }

        public String kitName(MinecraftServer server, String kit) {
            return BspCore.kitName(server, kit);
        }
    };

    private static Gifts gifts = REAL;
    /**
     * Players logged in whose popups wait: for BSP-InventorySync's restore (the ticks left, 0 once restored or without
     * it), then for the rules and the question to let them through. A take waits too.
     */
    private static final Map<UUID, Integer> WAITING = new java.util.HashMap<>();
    /** Players with a take under way: one at a time. */
    private static final Set<UUID> TAKING = new HashSet<>();
    private static int ticks;

    private ReferralRewards() {
    }

    // ------------------------------------------------------------------ stacks as text

    /** A stack as the rewards keep it: its NBT (count and data) in Base64. Empty for an empty stack. */
    public static String encode(ItemStack stack) {
        if (stack.isEmpty()) {
            return "";
        }
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            NbtIo.write(stack.save(new CompoundTag()), new DataOutputStream(out));
            return B64.encodeToString(out.toByteArray());
        } catch (IOException e) {
            return "";
        }
    }

    /** The stack kept as text, or empty when it can't be read (an item from a mod no longer loaded reads as air). */
    public static ItemStack stack(String kept) {
        if (kept == null || kept.isEmpty()) {
            return ItemStack.EMPTY;
        }
        try {
            CompoundTag tag = NbtIo.read(new DataInputStream(new ByteArrayInputStream(D64.decode(kept))), new NbtAccounter(2_097_152L));
            return ItemStack.of(tag);
        } catch (IOException | RuntimeException e) {
            return ItemStack.EMPTY;
        }
    }

    // ------------------------------------------------------------------ at the payout

    /** The claims a payout makes, one per stack of each side, gone 30 days after {@code at} (D1011). */
    static List<ReferralStore.Claim> claimsFor(UUID newPlayer, UUID referrer, String kept, long at) {
        ReferralReward[] r = ReferralSettings.rewardsOf(kept);
        List<ReferralStore.Claim> out = new ArrayList<>();
        for (String item : r[0].items()) {
            out.add(new ReferralStore.Claim(0, referrer, newPlayer, ReferralStore.SIDE_REFERRER, item, at, at + KEEP_MS));
        }
        for (String item : r[1].items()) {
            out.add(new ReferralStore.Claim(0, newPlayer, newPlayer, ReferralStore.SIDE_NEW, item, at, at + KEEP_MS));
        }
        return out;
    }

    /**
     * On the server that took the handover on, once: pieces, points and the kit for both players (D1008). What was paid,
     * as {@link ReferralStore#referralHanded} keeps it for the popups.
     */
    static int handOver(MinecraftServer server, ReferralPayout.Paid p) {
        ReferralReward[] r = ReferralSettings.rewardsOf(p.rewards());
        return ReferralStore.HANDED_DONE
                | ReferralStore.HANDED_REFERRER * give(server, p.referrer(), r[0], "Referral: " + p.name() + " joined with your code")
                | ReferralStore.HANDED_NEW * give(server, p.player(), r[1], "Referral: joined with " + p.referrerName() + "'s code");
    }

    /** One side's parts; which were paid, as {@code HANDED_PIECES | HANDED_POINTS | HANDED_KIT}. */
    private static int give(MinecraftServer server, UUID player, ReferralReward r, String reason) {
        int done = 0;
        if (r.pieces() > 0) {
            if (gifts.pieces(server, player, r.pieces(), reason)) {
                done |= ReferralStore.HANDED_PIECES;
            } else {
                BSPServerUtilities.LOGGER.info("Referral reward: {} pieces for {} skipped (BSP-Core's bank is not here)", r.pieces(), player);
            }
        }
        if (r.points() > 0) {
            if (gifts.points(server, player, r.points(), reason)) {
                done |= ReferralStore.HANDED_POINTS;
            } else {
                BSPServerUtilities.LOGGER.info("Referral reward: {} points for {} skipped (BSP-RankUp is not here)", r.points(), player);
            }
        }
        if (!r.kit().isEmpty()) {
            if (gifts.kit(server, player, r.kit())) {
                done |= ReferralStore.HANDED_KIT;
            } else {
                BSPServerUtilities.LOGGER.info("Referral reward: kit {} for {} skipped (BSP-Core or the kit is not here)", r.kit(), player);
            }
        }
        return done;
    }

    // ------------------------------------------------------------------ the popup

    /** A referral paid (here or elsewhere): its two players get their popups here when they are here and free. */
    static void paid(MinecraftServer server, ReferralPayout.Paid p) {
        for (UUID id : List.of(p.player(), p.referrer())) {
            ServerPlayer sp = server.getPlayerList().getPlayer(id);
            if (sp != null && !WAITING.containsKey(id) && !RulesService.busy(id)) {
                deliver(sp);
            }
        }
    }

    /**
     * At login: the popups and the key's state wait for the inventory's restore (with the rules off too) and until the
     * rules (and the question) let the player through.
     */
    public static void onLogin(ServerPlayer player) {
        WAITING.put(player.getUUID(), RulesService.restoreWaitTicks());
    }

    /** BSP-InventorySync restored the player's inventory: only the rules and the question are left to wait for. */
    public static void restored(UUID player) {
        WAITING.computeIfPresent(player, (k, v) -> 0);
    }

    public static void forget(UUID player) {
        WAITING.remove(player);
        TAKING.remove(player);
    }

    /** Every tick: players through the rules get their popups; once an hour expired stacks are dropped. */
    public static void tick(MinecraftServer server) {
        ticks++;
        if (ticks % PRUNE_TICKS == 0) {
            long at = ReferralService.now();
            ReferralService.run(server, st -> st.pruneReferralClaims(at));
        }
        if (ticks % CHECK_TICKS != 0 || WAITING.isEmpty()) {
            return;
        }
        for (UUID id : List.copyOf(WAITING.keySet())) {
            ServerPlayer p = server.getPlayerList().getPlayer(id);
            int left = WAITING.getOrDefault(id, 0);
            if (p == null) {
                WAITING.remove(id);
            } else if (left > 0) {
                WAITING.put(id, Math.max(0, left - CHECK_TICKS)); // the restore not seen yet (or never coming: the timeout)
            } else if (!RulesService.busy(id)) {
                WAITING.remove(id);
                deliver(p);
            }
        }
    }

    /** A payout not shown yet, with its side and the stacks still owed from it. */
    record Untold(ReferralStore.Referral referral, String side, List<ReferralStore.Claim> claims, int minutes, int handed) {
    }

    /** Sends the player every payout popup not shown yet (each marked shown, once across the network), and the key's state. */
    public static void deliver(ServerPlayer player) {
        UUID id = player.getUUID();
        long at = ReferralService.now();
        ReferralService.run(player.server, st -> {
            List<ReferralStore.Claim> owed = st.referralClaimsOf(id, at);
            int minutes = ReferralService.settings(st, at).minutes();
            List<Untold> out = new ArrayList<>();
            for (ReferralStore.Referral r : st.untoldReferralPayouts(id)) {
                String side = r.player().equals(id) ? ReferralStore.SIDE_NEW : ReferralStore.SIDE_REFERRER;
                if (st.markReferralTold(r.player(), side)) {
                    out.add(new Untold(r, side, owed.stream().filter(c -> c.referral().equals(r.player()) && c.side().equals(side)).toList(), minutes,
                            st.referralHanded(r.player())));
                }
            }
            return new Object[]{out, owed};
        }).whenComplete((res, e) -> {
            if (e != null) {
                BSPServerUtilities.LOGGER.warn("BSP-Server Utilities: referral rewards could not be read for {}: {}", player.getGameProfile().getName(), e.toString());
                return;
            }
            @SuppressWarnings("unchecked") List<Untold> untold = (List<Untold>) res[0];
            @SuppressWarnings("unchecked") List<ReferralStore.Claim> owed = (List<ReferralStore.Claim>) res[1];
            if (player.hasDisconnected()) {
                return;
            }
            List<RewardCard> cards = new ArrayList<>();
            for (Untold u : untold) {
                cards.add(popupCard(player.server, u.referral(), u.side(), u.claims(), u.minutes(), u.handed()));
                if (u.side().equals(ReferralStore.SIDE_NEW)) {
                    player.sendSystemMessage(Component.translatable("message.bsp_server_utilities.referral.too", u.referral().referrerName()).withStyle(ChatFormatting.GOLD));
                }
            }
            if (!cards.isEmpty()) {
                ReferralService.send(player, new RewardPopupPacket(false, cards));
            }
            ReferralService.send(player, state(owed));
        });
    }

    /**
     * The popup's card: the stacks owed, and what was paid at once, as the handover kept it ({@code handed}); while the
     * handover isn't done yet, what this server's mods could pay.
     */
    public static RewardCard popupCard(MinecraftServer server, ReferralStore.Referral r, String side, List<ReferralStore.Claim> claims, int minutes, int handed) {
        boolean referrer = side.equals(ReferralStore.SIDE_REFERRER);
        ReferralReward reward = ReferralSettings.rewardsOf(r.rewards())[referrer ? 0 : 1];
        boolean done = handed >= 0 && (handed & ReferralStore.HANDED_DONE) != 0;
        int mine = done ? handed / (referrer ? ReferralStore.HANDED_REFERRER : ReferralStore.HANDED_NEW) : 0;
        boolean pieces = done ? (mine & ReferralStore.HANDED_PIECES) != 0 : gifts.hasPieces();
        boolean points = done ? (mine & ReferralStore.HANDED_POINTS) != 0 : gifts.hasPoints();
        boolean kit = done ? (mine & ReferralStore.HANDED_KIT) != 0 : gifts.hasKits();
        return new RewardCard(r.player(), side, referrer ? r.name() : r.referrerName(), r.paidAt(), r.paidAt() + KEEP_MS,
                stacks(claims), pieces ? reward.pieces() : 0, points ? reward.points() : 0,
                kit && !reward.kit().isEmpty() ? gifts.kitName(server, reward.kit()) : "", minutes);
    }

    /** A card for Perks › REWARDS (2d): the stacks owed, with what was paid at once beside them. */
    static RewardCard listCard(MinecraftServer server, @Nullable ReferralStore.Referral r, UUID referral, String side, List<ReferralStore.Claim> claims, int minutes, int handed) {
        if (r != null) {
            return popupCard(server, r, side, claims, minutes, handed);
        }
        String other = "";
        long made = claims.isEmpty() ? 0 : claims.get(0).madeAt();
        long gone = claims.stream().mapToLong(ReferralStore.Claim::expiresAt).min().orElse(0);
        return new RewardCard(referral, side, other, made, gone, stacks(claims), 0, 0, "", minutes);
    }

    private static List<RewardCard.Stack> stacks(List<ReferralStore.Claim> claims) {
        List<RewardCard.Stack> out = new ArrayList<>();
        for (ReferralStore.Claim c : claims) {
            ItemStack s = stack(c.item());
            if (!s.isEmpty() && out.size() < RewardCard.MAX_STACKS) {
                out.add(new RewardCard.Stack(c.id(), s));
            }
        }
        return out;
    }

    /** Groups stacks owed by payout and side, newest payout first (Perks › REWARDS, 2d). */
    static Map<String, List<ReferralStore.Claim>> byPayout(List<ReferralStore.Claim> owed) {
        Map<String, List<ReferralStore.Claim>> groups = new LinkedHashMap<>();
        List<ReferralStore.Claim> newest = new ArrayList<>(owed);
        newest.sort((a, b) -> Long.compare(b.madeAt(), a.madeAt()));
        for (ReferralStore.Claim c : newest) {
            groups.computeIfAbsent(c.referral() + "|" + c.side(), k -> new ArrayList<>()).add(c);
        }
        return groups;
    }

    static RewardStatePacket state(List<ReferralStore.Claim> owed) {
        return new RewardStatePacket(owed.size(), owed.stream().mapToLong(ReferralStore.Claim::expiresAt).min().orElse(0));
    }

    /** Sends the key's state (the count of stacks waiting and the first to go). */
    public static void sendState(ServerPlayer player) {
        long at = ReferralService.now();
        ReferralService.run(player.server, st -> st.referralClaimsOf(player.getUUID(), at)).whenComplete((owed, e) -> {
            if (e == null && !player.hasDisconnected()) {
                ReferralService.send(player, state(owed));
            }
        });
    }

    // ------------------------------------------------------------------ taking

    /**
     * Takes these stacks as far as they fit whole: each is taken in the database first, so it is given once only; one that
     * no longer fits when it arrives (the inventory changed meanwhile) is owed again. The answer goes to the screen asked
     * from: the popup's cards, or Perks › REWARDS. The number of stacks given, on the server thread.
     */
    public static java.util.concurrent.CompletableFuture<Integer> take(ServerPlayer player, List<Long> ids, boolean fromPerks) {
        UUID id = player.getUUID();
        java.util.concurrent.CompletableFuture<Integer> out = new java.util.concurrent.CompletableFuture<>();
        if (ids.isEmpty() || WAITING.getOrDefault(id, 0) > 0 || !TAKING.add(id)) {
            out.complete(0); // nothing asked, the inventory not restored yet, or a take under way
            return out;
        }
        Set<Long> wanted = new HashSet<>(ids);
        long at = ReferralService.now();
        ReferralService.run(player.server, st -> st.referralClaimsOf(id, at).stream().filter(c -> wanted.contains(c.id())).toList()).thenCompose(asked -> {
            List<ItemStack> room = new ArrayList<>();
            for (ItemStack s : player.getInventory().items) {
                room.add(s.copy());
            }
            List<ReferralStore.Claim> fit = new ArrayList<>();
            for (ReferralStore.Claim c : asked) {
                ItemStack s = stack(c.item());
                if (!s.isEmpty() && fits(room, s)) {
                    fit.add(c);
                }
            }
            return ReferralService.run(player.server, st -> {
                List<ReferralStore.Claim> taken = new ArrayList<>();
                for (ReferralStore.Claim c : fit) {
                    if (st.takeReferralClaim(c.id(), id, at)) {
                        taken.add(c);
                    }
                }
                return new Object[]{taken, asked};
            });
        }).whenComplete((res, e) -> {
            TAKING.remove(id);
            if (e != null) {
                BSPServerUtilities.LOGGER.warn("BSP-Server Utilities: referral rewards could not be taken: {}", e.toString());
                out.complete(0);
                return;
            }
            @SuppressWarnings("unchecked") List<ReferralStore.Claim> taken = (List<ReferralStore.Claim>) res[0];
            @SuppressWarnings("unchecked") List<ReferralStore.Claim> asked = (List<ReferralStore.Claim>) res[1];
            List<ReferralStore.Claim> back = new ArrayList<>();
            boolean gone = player.hasDisconnected() || player.isRemoved(); // logged out meanwhile: their inventory is saved already
            List<ItemStack> room = new ArrayList<>();
            for (ItemStack s : player.getInventory().items) {
                room.add(s.copy());
            }
            int given = 0;
            for (ReferralStore.Claim c : taken) {
                ItemStack s = stack(c.item());
                if (s.isEmpty()) {
                    continue; // an item from a mod no longer loaded: nothing to give or owe
                }
                if (gone || !fits(room, s)) {
                    back.add(new ReferralStore.Claim(0, c.owner(), c.referral(), c.side(), c.item(), c.madeAt(), c.expiresAt())); // owed again, whole
                    continue;
                }
                player.getInventory().add(s); // fits whole, so nothing is left over (nor cut away in creative)
                given++;
            }
            if (!back.isEmpty()) {
                ReferralService.run(player.server, st -> {
                    st.insertReferralClaims(back);
                    return null;
                }).exceptionally(x -> {
                    BSPServerUtilities.LOGGER.error("BSP-Server Utilities: {} referral reward stack(s) for {} could not be owed again and are lost: {}", back.size(),
                            player.getGameProfile().getName(), x.toString());
                    return null;
                });
            }
            out.complete(given);
            if (!gone) {
                answer(player, asked, fromPerks);
            }
        });
        return out;
    }

    /** After a take: the popup's cards with what is left (or Perks › REWARDS), and the key's state. */
    private static void answer(ServerPlayer player, List<ReferralStore.Claim> asked, boolean fromPerks) {
        if (fromPerks) {
            Perks.open(player, Perks.Page.REWARDS);
            sendState(player);
            return;
        }
        UUID id = player.getUUID();
        Set<UUID> referrals = new HashSet<>();
        asked.forEach(c -> referrals.add(c.referral()));
        long at = ReferralService.now();
        ReferralService.run(player.server, st -> {
            List<ReferralStore.Claim> owed = st.referralClaimsOf(id, at);
            int minutes = ReferralService.settings(st, at).minutes();
            List<Object[]> rows = new ArrayList<>();
            for (UUID r : referrals) {
                rows.add(new Object[]{st.referral(r), r, st.referralHanded(r)});
            }
            return new Object[]{owed, rows, minutes};
        }).whenComplete((res, e) -> {
            if (e != null || player.hasDisconnected()) {
                return;
            }
            @SuppressWarnings("unchecked") List<ReferralStore.Claim> owed = (List<ReferralStore.Claim>) res[0];
            @SuppressWarnings("unchecked") List<Object[]> rows = (List<Object[]>) res[1];
            List<RewardCard> cards = new ArrayList<>();
            for (Object[] row : rows) {
                ReferralStore.Referral r = (ReferralStore.Referral) row[0];
                UUID ref = (UUID) row[1];
                for (String side : List.of(ReferralStore.SIDE_REFERRER, ReferralStore.SIDE_NEW)) {
                    List<ReferralStore.Claim> left = owed.stream().filter(c -> c.referral().equals(ref) && c.side().equals(side)).toList();
                    boolean mine = side.equals(ReferralStore.SIDE_NEW) ? ref.equals(id) : r != null && id.equals(r.referrer());
                    if (mine && r != null) {
                        cards.add(popupCard(player.server, r, side, left, (Integer) res[2], (Integer) row[2]));
                    }
                }
            }
            ReferralService.send(player, new RewardPopupPacket(true, cards));
            ReferralService.send(player, state(owed));
        });
    }

    /** Whether the stack fits whole into the copy of the inventory's 36 slots; when it does, the copy takes it. */
    public static boolean fits(List<ItemStack> room, ItemStack stack) {
        int left = stack.getCount();
        int max = Math.min(stack.getMaxStackSize(), 64);
        List<int[]> plan = new ArrayList<>();
        for (int i = 0; i < room.size() && left > 0; i++) {
            ItemStack s = room.get(i);
            if (!s.isEmpty() && ItemStack.isSameItemSameTags(s, stack) && s.getCount() < max) {
                int put = Math.min(left, max - s.getCount());
                plan.add(new int[]{i, put});
                left -= put;
            }
        }
        for (int i = 0; i < room.size() && left > 0; i++) {
            if (room.get(i).isEmpty()) {
                int put = Math.min(left, max);
                plan.add(new int[]{i, -put});
                left -= put;
            }
        }
        if (left > 0) {
            return false;
        }
        for (int[] p : plan) {
            if (p[1] > 0) {
                room.get(p[0]).grow(p[1]);
            } else {
                room.set(p[0], stack.copyWithCount(-p[1]));
            }
        }
        return true;
    }

    // ------------------------------------------------------------------ tests

    public static void useForTests(@Nullable Gifts g) {
        gifts = g == null ? REAL : g;
    }

    /** Tests: the player's popups wait as at a login, with this many ticks for the inventory's restore. */
    public static void waitForTests(UUID player, int restoreTicks) {
        WAITING.put(player, restoreTicks);
    }

    public static void useReal() {
        gifts = REAL;
        WAITING.clear();
        TAKING.clear();
    }
}
