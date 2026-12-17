package com.mrgregles.bsp_server_utilities.referral;

import com.mrgregles.bsp_server_utilities.BSPServerUtilities;
import com.mrgregles.bsp_server_utilities.network.ReferralAnswerPacket;
import com.mrgregles.bsp_server_utilities.network.ReferralAskPacket;
import com.mrgregles.bsp_server_utilities.network.ServerUtilsNetwork;
import com.mrgregles.bsp_server_utilities.players.Joined;
import com.mrgregles.bsp_server_utilities.players.PlayerCounter;
import com.mrgregles.bsp_server_utilities.players.PlayersData;
import com.mrgregles.bsp_server_utilities.storage.Storage;
import com.mrgregles.bsp_server_utilities.tutorial.TutorialRunner;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * Player referrals (SU-236; owner decisions D1002 to D1012, D1023, D1026), the code and the question after the rules, all
 * on the server thread with the store's work on the storage's worker (or at once on this world's save).
 *
 * <p><b>The question.</b> After AGREE (or straight after login when there are no rules), a player new to the network is
 * asked "Did a player invite you?" before the tutorial offer: new means their first join on the network is from the
 * moment referrals began ({@link ReferralSettings#sinceMs}), so nobody who joined before is ever asked; with the player
 * counter off nobody is known, so nobody counts as new. While asked they are held in place as the rules hold them. A code
 * that belongs to nobody costs one of 5 tries; after the fifth the card closes as NO CODE, with a chat line. A code that
 * belongs to another player goes in (the row becomes {@code playing}), the card names whose it is (R1), the referrer is
 * told in chat on whichever server they are (D1012), and START PLAYING lets the tutorial offer come. A player who logs out
 * while asked is asked again at the next login, with the tries they had left.
 *
 * <p><b>Codes.</b> One per player, made the first time it is asked for and kept; staff can give a player a new one, and
 * the old one stops working at once (D1002). A code is unique across the network (the table's key decides).
 */
public final class ReferralService {
    /** A code went in: the referrer, wherever they are, is told (payload: referrer's id, the new player's name, the minutes). */
    public static final String KIND_USED = "referral_used";
    public static final int TRIES = 5;
    private static final int MAKE_ATTEMPTS = 20;
    private static final String SEP = "\u001f";
    /** A move of this size while asked is a teleport (a landing), which moves the anchor instead of being undone (as the rules do). */
    private static final double TELEPORT_DISTANCE_SQ = 16.0;

    private static LongSupplier clock = System::currentTimeMillis;
    private static BiConsumer<ServerPlayer, Object> sender = ServerUtilsNetwork::sendTo;
    /** How the tutorial offer is let through once the question is behind the player; tests swap it. */
    private static Consumer<ServerPlayer> next = TutorialRunner::afterRules;

    /** A player looking at the question. */
    private static final class Asking {
        final ServerPlayer player;
        final int minutes;
        Vec3 anchor;
        ResourceKey<Level> dimension;
        int tries;
        /** A code is being checked: further answers wait. */
        boolean checking;
        /** The last code typed belonged to nobody: the card says so with the tries left. */
        boolean wrong;
        /** The code went in: the card says whose it is and waits for START PLAYING. */
        String takenBy = "", takenCode = "";

        Asking(ServerPlayer player, int tries, int minutes) {
            this.player = player;
            this.tries = tries;
            this.minutes = minutes;
            this.anchor = player.position();
            this.dimension = player.level().dimension();
        }

        boolean taken() {
            return !takenBy.isEmpty();
        }
    }

    private static final Map<UUID, Asking> ASKING = new HashMap<>();
    /**
     * Players past the rules whose row is being read, with the login it is read for (a check from an earlier login that
     * ends late finds another player object here and does nothing): the tutorial offer waits for the answer.
     */
    private static final Map<UUID, ServerPlayer> CHECKING = new HashMap<>();

    private ReferralService() {
    }

    // ------------------------------------------------------------------ the store

    /** Work on the network's tables (on the storage's worker) or on this world's save (at once); the result on the server thread. */
    static <T> CompletableFuture<T> run(MinecraftServer server, Step<T> step) {
        Storage s = Storage.active();
        CompletableFuture<T> out = new CompletableFuture<>();
        if (s == null) {
            try {
                out.complete(step.run(ReferralData.get(server).table()));
            } catch (Exception e) {
                out.completeExceptionally(e);
            }
            return out;
        }
        s.submit(() -> {
            T v = step.run(s.backend());
            server.execute(() -> out.complete(v));
        }, e -> server.execute(() -> out.completeExceptionally(e)));
        return out;
    }

    /** A unit of work on a store. */
    public interface Step<T> {
        T run(ReferralStore store) throws Exception;
    }

    static long now() {
        return clock.getAsLong();
    }

    /**
     * A {@link com.mrgregles.bsp_server_utilities.api.ReferralEvent} for other mods, on the server thread. A listener that
     * throws is logged and never stops the referral (the code is in, or the payout made, either way).
     */
    static void post(com.mrgregles.bsp_server_utilities.api.ReferralEvent event) {
        try {
            net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(event);
        } catch (RuntimeException e) {
            BSPServerUtilities.LOGGER.warn("BSP-Server Utilities: a listener of the referral event failed: {}", e.toString());
        }
    }

    /** A packet to a player (tests catch them). */
    static void send(ServerPlayer player, Object packet) {
        sender.accept(player, packet);
    }

    // ------------------------------------------------------------------ settings

    /** At server start: the network's settings are made once (referrals begin now on a network that never had them). */
    public static void onServerStarted(MinecraftServer server) {
        long at = now();
        run(server, st -> st.startReferralSettings(ReferralSettings.fresh(at))).exceptionally(e -> {
            BSPServerUtilities.LOGGER.warn("BSP-Server Utilities: the referral settings could not be read: {}", e.toString());
            return null;
        });
    }

    /**
     * Whether referrals work: the setup guide's REFERRALS switch (the tab's ON, SU-240) and the settings both say so. Read
     * on the storage's worker too (the switch is a volatile set).
     */
    public static boolean on(ReferralSettings s) {
        return s.on() && !com.mrgregles.bsp_server_utilities.setup.Switches.off(com.mrgregles.bsp_server_utilities.setup.Feature.REFERRALS);
    }

    /** The settings as the store has them, made now if there are none yet. */
    static ReferralSettings settings(ReferralStore st, long now) throws Exception {
        return st.startReferralSettings(ReferralSettings.fresh(now));
    }

    // ------------------------------------------------------------------ codes

    /** The player's code, made now if they have none (D1002). */
    public static CompletableFuture<ReferralStore.Code> codeFor(MinecraftServer server, UUID player, String name) {
        long at = now();
        return run(server, st -> codeFor(st, player, name, at));
    }

    static ReferralStore.Code codeFor(ReferralStore st, UUID player, String name, long at) throws Exception {
        for (int i = 0; i < MAKE_ATTEMPTS; i++) {
            ReferralStore.Code have = st.referralCode(player);
            if (have != null) {
                return have;
            }
            st.insertReferralCode(new ReferralStore.Code(player, name, ReferralCodes.make(), at)); // a taken code, or a code made on another server a moment ago: read again
        }
        throw new IllegalStateException("no free referral code after " + MAKE_ATTEMPTS + " tries");
    }

    /** A new code for a player in place of their old one (D1002, staff's NEW CODE): the old one stops working. Null when they never had one. */
    public static CompletableFuture<ReferralStore.Code> newCode(MinecraftServer server, UUID player) {
        long at = now();
        return run(server, st -> newCode(st, player, at));
    }

    @Nullable
    static ReferralStore.Code newCode(ReferralStore st, UUID player, long at) throws Exception {
        ReferralStore.Code old = st.referralCode(player);
        if (old == null) {
            return null;
        }
        for (int i = 0; i < MAKE_ATTEMPTS; i++) {
            String code = ReferralCodes.make();
            if (!code.equals(old.code()) && st.changeReferralCode(player, code, at)) {
                return st.referralCode(player);
            }
        }
        throw new IllegalStateException("no free referral code after " + MAKE_ATTEMPTS + " tries");
    }

    // ------------------------------------------------------------------ after the rules

    /** Whether the player is looking at the question (held in place, as the rules hold them). */
    public static boolean isAsking(UUID player) {
        return ASKING.containsKey(player);
    }

    /** Whether the question is still ahead of or in front of the player (other popups wait for it, as for the rules). */
    public static boolean busy(UUID player) {
        return ASKING.containsKey(player) || CHECKING.containsKey(player);
    }

    /**
     * The rules are behind the player (agreed, or nothing to agree to): a player new to the network is asked for a code,
     * and the tutorial offer comes after their answer; anyone else goes straight on to it.
     */
    public static void afterRules(ServerPlayer player) {
        UUID id = player.getUUID();
        if (ASKING.containsKey(id)) {
            show(ASKING.get(id)); // the rules were asked again while the card was up: it shows once more
            return;
        }
        if (CHECKING.get(id) == player) {
            return;
        }
        MinecraftServer server = player.server;
        Joined local = Storage.active() == null ? PlayersData.get(server).get(id) : null;
        boolean counterOn = !PlayerCounter.off();
        String name = player.getGameProfile().getName();
        long at = now();
        CHECKING.put(id, player);
        run(server, st -> decide(st, id, name, at, local, counterOn, Storage.active() != null)).whenComplete((d, e) -> {
            if (CHECKING.get(id) != player) {
                return; // logged out meanwhile (a later login has its own check)
            }
            CHECKING.remove(id);
            if (player.isRemoved() || player.hasDisconnected()) {
                return;
            }
            if (e != null) {
                BSPServerUtilities.LOGGER.warn("BSP-Server Utilities: the referral question was skipped for {}: {}", name, e.toString());
                next.accept(player); // asked again at the next login
                return;
            }
            if (d == null) {
                next.accept(player);
                return;
            }
            Asking a = new Asking(player, d.tries(), d.minutes());
            ASKING.put(id, a);
            show(a);
        });
    }

    /** The question to show: the tries left and the hours, or null when there is nothing to ask. */
    record Question(int tries, int minutes) {
    }

    /** On the store: asks a player whose question is unanswered, and makes the row of a player new to the network. */
    @Nullable
    static Question decide(ReferralStore st, UUID id, String name, long at, @Nullable Joined local, boolean counterOn, boolean shared) throws Exception {
        ReferralSettings s = settings(st, at);
        if (!on(s)) {
            return null;
        }
        ReferralStore.Referral row = st.referral(id);
        if (row == null) {
            Joined j = shared && st instanceof com.mrgregles.bsp_server_utilities.storage.StorageBackend b ? b.playerById(id) : local;
            if (!isNew(j, s.sinceMs(), counterOn)) {
                return null;
            }
            st.insertReferral(ReferralStore.Referral.asking(id, name, at, TRIES));
            row = st.referral(id);
            if (row == null) {
                return null;
            }
        }
        return row.state() == ReferralStore.State.ASKING && row.tries() > 0 ? new Question(row.tries(), s.minutes()) : null;
    }

    /**
     * New to the network for referrals: first joined since referrals began. A player the counter's list does not know is
     * new only while the counter runs (its row is written at this login); with the counter off nobody counts as new.
     */
    public static boolean isNew(@Nullable Joined j, long sinceMs, boolean counterOn) {
        return j != null ? j.atMs() >= sinceMs : counterOn;
    }

    private static void show(Asking a) {
        ReferralAskPacket.Step step = a.taken() ? ReferralAskPacket.Step.TAKEN : a.wrong ? ReferralAskPacket.Step.WRONG : ReferralAskPacket.Step.ASK;
        sender.accept(a.player, new ReferralAskPacket(step, a.tries, a.minutes, a.takenBy, a.takenCode));
    }

    // ------------------------------------------------------------------ the answer

    /** What an answer did. */
    public enum Outcome { NOT_ASKED, WAIT, NO_CODE, WRONG, LAST_TRY, TAKEN, PLAYING, FAILED }

    /** The player's answer from the client; anything that does not fit what the card shows is ignored. */
    public static CompletableFuture<Outcome> answer(ServerPlayer player, ReferralAnswerPacket packet) {
        UUID id = player.getUUID();
        Asking a = ASKING.get(id);
        if (a == null) {
            sender.accept(player, new ReferralAskPacket(ReferralAskPacket.Step.CLOSE, 0, 0, "", "")); // a card left open here (a lost answer, a server move) closes
            return CompletableFuture.completedFuture(Outcome.NOT_ASKED);
        }
        if (a.checking) {
            return CompletableFuture.completedFuture(Outcome.WAIT); // the code's answer comes
        }
        switch (packet.action()) {
            case NO_CODE -> {
                if (a.taken()) {
                    finish(a);
                    return CompletableFuture.completedFuture(Outcome.PLAYING);
                }
                noCode(a, false);
                return CompletableFuture.completedFuture(Outcome.NO_CODE);
            }
            case PLAY -> {
                if (!a.taken()) {
                    show(a); // the card as it stands, so it never waits for nothing
                    return CompletableFuture.completedFuture(Outcome.WAIT);
                }
                finish(a);
                return CompletableFuture.completedFuture(Outcome.PLAYING);
            }
            default -> {
                if (a.taken()) {
                    show(a);
                    return CompletableFuture.completedFuture(Outcome.WAIT);
                }
                return enter(a, packet.code());
            }
        }
    }

    /** A code that went in: whose it is, and whether it went in here (another server's was told there). */
    private record Taken(UUID referrer, String name, String code, boolean here) {
    }

    /** Referrals were turned off while the card was up: it closes as NO CODE. */
    private static final Taken OFF = new Taken(new UUID(0, 0), "", "", false);

    private static CompletableFuture<Outcome> enter(Asking a, String typed) {
        UUID id = a.player.getUUID();
        String code = ReferralCodes.normalise(typed);
        int left = a.tries - 1;
        a.checking = true;
        long at = now();
        CompletableFuture<Outcome> out = new CompletableFuture<>();
        run(a.player.server, st -> {
            if (!on(settings(st, at))) {
                return OFF;
            }
            ReferralStore.Code owner = code == null ? null : st.referralCodeByText(code);
            if (owner == null || owner.player().equals(id)) {
                st.setReferralTries(id, Math.max(0, left));
                return null;
            }
            if (st.useReferralCode(id, owner.player(), owner.name(), code, at, settings(st, at).minutes())) {
                return new Taken(owner.player(), owner.name(), code, true);
            }
            ReferralStore.Referral row = st.referral(id); // another server took a code for them a moment ago
            if (row != null && row.state() == ReferralStore.State.PLAYING && row.referrer() != null) {
                return new Taken(row.referrer(), row.referrerName(), row.code(), false);
            }
            st.setReferralTries(id, Math.max(0, left));
            return null;
        }).whenComplete((taken, e) -> {
            a.checking = false;
            if (e == null && taken != null && taken != OFF && taken.here()) { // the code is in: told and posted even if the player left meanwhile
                tellReferrer(a.player.server, taken.referrer(), a.player.getGameProfile().getName(), a.minutes); // else told, and posted, where it went in
                post(new com.mrgregles.bsp_server_utilities.api.ReferralEvent.Used(a.player.server, id, a.player.getGameProfile().getName(),
                        taken.referrer(), taken.name(), taken.code(), a.minutes, at));
            }
            if (ASKING.get(id) != a) {
                out.complete(Outcome.NOT_ASKED); // logged out meanwhile
                return;
            }
            if (e != null) {
                BSPServerUtilities.LOGGER.warn("BSP-Server Utilities: a referral code could not be checked: {}", e.toString());
                sender.accept(a.player, new ReferralAskPacket(ReferralAskPacket.Step.FAILED, a.tries, a.minutes, "", ""));
                out.complete(Outcome.FAILED);
                return;
            }
            if (taken == OFF) {
                noCode(a, false);
                out.complete(Outcome.NO_CODE);
                return;
            }
            if (taken == null) {
                a.tries = left;
                a.wrong = true;
                if (left <= 0) {
                    noCode(a, true);
                    out.complete(Outcome.LAST_TRY);
                } else {
                    show(a);
                    out.complete(Outcome.WRONG);
                }
                return;
            }
            a.takenBy = taken.name();
            a.takenCode = taken.code();
            show(a);
            out.complete(Outcome.TAKEN);
        });
        return out;
    }

    /** NO CODE, or the fifth wrong try (with a chat line): the row says so, the card goes and the tutorial offer comes. */
    private static void noCode(Asking a, boolean lastTry) {
        UUID id = a.player.getUUID();
        run(a.player.server, st -> st.referralNoCode(id)).exceptionally(e -> {
            BSPServerUtilities.LOGGER.warn("BSP-Server Utilities: a referral answer could not be saved: {}", e.toString());
            return false;
        });
        ASKING.remove(id);
        sender.accept(a.player, new ReferralAskPacket(ReferralAskPacket.Step.CLOSE, 0, a.minutes, "", ""));
        if (lastTry) {
            a.player.sendSystemMessage(Component.translatable("message.bsp_server_utilities.referral.later", ReferralSettings.hoursText(a.minutes)));
        }
        next.accept(a.player);
    }

    /** START PLAYING after a code went in. */
    private static void finish(Asking a) {
        ASKING.remove(a.player.getUUID());
        sender.accept(a.player, new ReferralAskPacket(ReferralAskPacket.Step.CLOSE, 0, a.minutes, "", ""));
        next.accept(a.player);
    }

    // ------------------------------------------------------------------ telling the referrer (D1012)

    static void tellReferrer(MinecraftServer server, UUID referrer, String newName, int minutes) {
        ServerPlayer here = server.getPlayerList().getPlayer(referrer);
        if (here != null) {
            here.sendSystemMessage(usedLine(newName, minutes));
        }
        Storage s = Storage.active();
        if (s != null) {
            s.publish(KIND_USED, String.join(SEP, referrer.toString(), newName, Integer.toString(minutes)));
        }
    }

    static Component usedLine(String newName, int minutes) {
        return Component.translatable("message.bsp_server_utilities.referral.used", newName, ReferralSettings.hoursText(minutes))
                .withStyle(net.minecraft.ChatFormatting.AQUA);
    }

    /** The notice handlers; once, when the mod is constructed. */
    public static void registerNotices() {
        Storage.on(KIND_USED, (server, n) -> {
            String[] f = n.payload().split(SEP, -1);
            if (f.length != 3) {
                return;
            }
            try {
                ServerPlayer p = server.getPlayerList().getPlayer(UUID.fromString(f[0]));
                if (p != null) {
                    p.sendSystemMessage(usedLine(f[1], Integer.parseInt(f[2])));
                }
            } catch (IllegalArgumentException ignored) {
                // not a player id or a number
            }
        });
    }

    // ------------------------------------------------------------------ the hold, logout

    /** Every server tick: players looking at the question are kept where they are. */
    public static void tick(MinecraftServer server) {
        for (Asking a : new ArrayList<>(ASKING.values())) {
            holdStill(a);
        }
    }

    private static void holdStill(Asking a) {
        ServerPlayer player = a.player;
        Vec3 pos = player.position();
        if (player.level().dimension() != a.dimension || pos.distanceToSqr(a.anchor) >= TELEPORT_DISTANCE_SQ) {
            a.anchor = pos;
            a.dimension = player.level().dimension();
            return;
        }
        if (pos.distanceToSqr(a.anchor) > 1.0e-4) {
            player.teleportTo(a.anchor.x, a.anchor.y, a.anchor.z);
        }
        player.setDeltaMovement(Vec3.ZERO);
    }

    public static void forget(UUID player) {
        ASKING.remove(player);
        CHECKING.remove(player);
        Perks.forget(player);
        ReferralRewards.forget(player);
    }

    // ------------------------------------------------------------------ tests

    /** Tests: packets to the sink, the clock, and what comes after the question. */
    public static void useForTests(LongSupplier c, BiConsumer<ServerPlayer, Object> s, Consumer<ServerPlayer> after) {
        clock = c;
        sender = s;
        next = after;
    }

    public static void useReal() {
        clock = System::currentTimeMillis;
        sender = ServerUtilsNetwork::sendTo;
        next = TutorialRunner::afterRules;
        ASKING.clear();
        CHECKING.clear();
    }

    /** Tests: the tries left for a player looking at the question, or -1. */
    public static int triesForTests(UUID player) {
        Asking a = ASKING.get(player);
        return a == null ? -1 : a.tries;
    }
}
