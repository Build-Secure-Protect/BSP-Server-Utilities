package com.mrgregles.bsp_server_utilities.referral;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mrgregles.bsp_server_utilities.BSPServerUtilities;
import com.mrgregles.bsp_server_utilities.network.PerksViewPacket;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Server Perks and settings (SU-237; owner decisions D1003, D1004, D1014 to D1019, D1026): the player screen where
 * referrals and later player features live, opened by the PERKS key in the inventory, {@code /perks}, {@code /referral}
 * (on REFERRALS) and a Controls key. Its REFERRALS page shows the player's own code (made the first time it is shown,
 * since everyone has one), how many used it and how they are doing, and, for a player new to the network who answered NO
 * CODE, a box to enter a code late: until they have played the hours, as {@code /referral use <code>} does (D1004).
 */
public final class Perks {
    /** The screen's pages, in the side list's order. */
    public enum Page { REFERRALS, REWARDS, SETTINGS }

    /** The answer to a code entered late, as the page and the chat say it ({@code NONE}: no code was entered). */
    public enum Late { NONE, TAKEN, WRONG, TOO_LATE, NOT_NEW, ALREADY, CLOSED, AT_QUESTION, OFF, BUSY, FAILED, WAIT }

    /** An answer, with the name it gives (whose code went in, or who invited them already). */
    public record Result(Late late, String name) {
        static final Result NONE = new Result(Late.NONE, "");
    }

    /** Players whose late code is being checked: one at a time. */
    private static final Set<UUID> CHECKING = new HashSet<>();
    /** After a late code that is nobody's, the next waits this long, so codes can't be guessed by the thousand (they have no tries). */
    public static final long WRONG_WAIT_MS = 3000;
    /** The screen asked for again sooner than this is not read again (each read is several queries on the shared worker). */
    public static final long OPEN_GAP_MS = 500;
    private static final java.util.Map<UUID, Long> WRONG_AT = new java.util.HashMap<>(), OPENED_AT = new java.util.HashMap<>();

    private Perks() {
    }

    // ------------------------------------------------------------------ the screen

    /** Sends the screen on a page, with the answer to a code just entered (or {@link Result#NONE}). */
    public static void open(ServerPlayer player, Page page) {
        open(player, page, Result.NONE);
    }

    /** The screen asked for by the client: at most once every {@value #OPEN_GAP_MS} ms. */
    public static void openAsked(ServerPlayer player, Page page) {
        long now = ReferralService.now();
        Long last = OPENED_AT.get(player.getUUID());
        if (last != null && now - last >= 0 && now - last < OPEN_GAP_MS) {
            return;
        }
        OPENED_AT.put(player.getUUID(), now);
        open(player, page);
    }

    static void open(ServerPlayer player, Page page, Result note) {
        view(player, page, note).whenComplete((v, e) -> {
            if (e != null) {
                BSPServerUtilities.LOGGER.warn("BSP-Server Utilities: Server Perks could not be read for {}: {}", player.getGameProfile().getName(), e.toString());
                player.sendSystemMessage(Component.translatable("message.bsp_server_utilities.perks.failed").withStyle(ChatFormatting.RED));
                return;
            }
            if (!player.hasDisconnected()) {
                ReferralService.send(player, v);
            }
        });
    }

    /** What the screen shows for the player now; their code is made if they have none yet (while referrals are on). */
    public static CompletableFuture<PerksViewPacket> view(ServerPlayer player, Page page, Result note) {
        UUID id = player.getUUID();
        String name = player.getGameProfile().getName();
        long at = ReferralService.now();
        return ReferralService.run(player.server, st -> {
            ReferralSettings s = ReferralService.settings(st, at);
            String code = ReferralService.on(s) ? ReferralService.codeFor(st, id, name, at).code() : "";
            ReferralStore.Referral row = st.referral(id);
            PerksViewPacket.Own own = row == null ? PerksViewPacket.Own.NONE : new PerksViewPacket.Own(row.state().id(), row.referrerName(), row.code(), row.minutes(),
                    ReferralService.on(s) && canEnter(row, s));
            int used = 0, playing = 0, paid = 0;
            List<PerksViewPacket.Friend> friends = new ArrayList<>();
            for (ReferralStore.Referral r : st.referralsBy(id)) {
                if (r.state() == ReferralStore.State.CANCELLED) {
                    continue; // a cancelled referral leaves the list and the counts
                }
                used++;
                if (r.state() == ReferralStore.State.PLAYING) {
                    playing++;
                } else if (r.state() == ReferralStore.State.PAID) {
                    paid++;
                }
                if (friends.size() < PerksViewPacket.MAX_FRIENDS) {
                    friends.add(new PerksViewPacket.Friend(r.name(), r.state().id(), r.minutes(), r.paidAt()));
                }
            }
            List<ReferralStore.Claim> owed = st.referralClaimsOf(id, at);
            List<Object[]> groups = new ArrayList<>();
            for (var g : ReferralRewards.byPayout(owed).entrySet()) {
                ReferralStore.Claim first = g.getValue().get(0);
                groups.add(new Object[]{st.referral(first.referral()), first.referral(), first.side(), g.getValue(), st.referralHanded(first.referral())});
            }
            return new Object[]{new PerksViewPacket(page, ReferralService.on(s), s.minutes(), code, own, used, playing, paid, friends, note.late(), note.name(), List.of()), groups};
        }).thenApply(res -> {
            PerksViewPacket v = (PerksViewPacket) res[0];
            @SuppressWarnings("unchecked") List<Object[]> groups = (List<Object[]>) res[1];
            List<com.mrgregles.bsp_server_utilities.network.RewardCard> cards = new ArrayList<>();
            for (Object[] g : groups) {
                @SuppressWarnings("unchecked") List<ReferralStore.Claim> claims = (List<ReferralStore.Claim>) g[3];
                cards.add(ReferralRewards.listCard(player.server, (ReferralStore.Referral) g[0], (UUID) g[1], (String) g[2], claims, v.minutes(), (Integer) g[4])); // stacks read on the server thread
            }
            return new PerksViewPacket(v.page(), v.on(), v.minutes(), v.code(), v.own(), v.used(), v.playing(), v.paid(), v.friends(), v.note(), v.noteName(), cards);
        });
    }

    /** Whether a code can still go in (D1004): a new player with none yet, who has played less than the hours. */
    static boolean canEnter(ReferralStore.Referral row, ReferralSettings s) {
        return (row.state() == ReferralStore.State.NONE || row.state() == ReferralStore.State.ASKING) && row.minutes() < s.minutes();
    }

    // ------------------------------------------------------------------ a code entered late (D1004)

    /**
     * A code entered after the question: taken while the player is new to the network, has no code yet, and has played
     * less than the hours; the referrer is told as at the question (D1012). No tries are counted here.
     */
    public static CompletableFuture<Result> useLate(ServerPlayer player, String typed) {
        UUID id = player.getUUID();
        if (ReferralService.isAsking(id)) {
            return CompletableFuture.completedFuture(new Result(Late.AT_QUESTION, ""));
        }
        long at = ReferralService.now();
        Long wrongAt = WRONG_AT.get(id);
        if (wrongAt != null && at - wrongAt >= 0 && at - wrongAt < WRONG_WAIT_MS) {
            return CompletableFuture.completedFuture(new Result(Late.WAIT, ""));
        }
        if (!CHECKING.add(id)) {
            return CompletableFuture.completedFuture(new Result(Late.BUSY, ""));
        }
        String code = ReferralCodes.normalise(typed);
        CompletableFuture<Result> out = new CompletableFuture<>();
        ReferralService.run(player.server, st -> late(st, id, code, at)).whenComplete((r, e) -> {
            CHECKING.remove(id);
            if (e != null) {
                BSPServerUtilities.LOGGER.warn("BSP-Server Utilities: a late referral code could not be checked: {}", e.toString());
                out.complete(new Result(Late.FAILED, ""));
                return;
            }
            if (r.result().late() == Late.WRONG) {
                WRONG_AT.put(id, ReferralService.now());
            }
            if (r.result().late() == Late.TAKEN) {
                ReferralService.tellReferrer(player.server, r.referrer(), player.getGameProfile().getName(), r.minutes());
                ReferralService.post(new com.mrgregles.bsp_server_utilities.api.ReferralEvent.Used(player.server, id, player.getGameProfile().getName(),
                        r.referrer(), r.result().name(), code, r.minutes(), at));
            }
            out.complete(r.result());
        });
        return out;
    }

    /** The store's part of a late code: the answer, and for a code that went in its referrer and the hours. */
    record LateStep(Result result, @Nullable UUID referrer, int minutes) {
    }

    static LateStep late(ReferralStore st, UUID id, @Nullable String code, long at) throws Exception {
        ReferralSettings s = ReferralService.settings(st, at);
        if (!ReferralService.on(s)) {
            return new LateStep(new Result(Late.OFF, ""), null, s.minutes());
        }
        ReferralStore.Referral row = st.referral(id);
        if (row == null) {
            return new LateStep(new Result(Late.NOT_NEW, ""), null, s.minutes());
        }
        switch (row.state()) {
            case PLAYING, PAID -> {
                return new LateStep(new Result(Late.ALREADY, row.referrerName()), null, s.minutes());
            }
            case CANCELLED -> {
                return new LateStep(new Result(Late.CLOSED, ""), null, s.minutes());
            }
            default -> {
            }
        }
        if (row.minutes() >= s.minutes()) {
            return new LateStep(new Result(Late.TOO_LATE, ""), null, s.minutes());
        }
        ReferralStore.Code owner = code == null ? null : st.referralCodeByText(code);
        if (owner == null || owner.player().equals(id)) {
            return new LateStep(new Result(Late.WRONG, ""), null, s.minutes());
        }
        if (st.useReferralCode(id, owner.player(), owner.name(), code, at, s.minutes())) {
            return new LateStep(new Result(Late.TAKEN, owner.name()), owner.player(), s.minutes());
        }
        ReferralStore.Referral now = st.referral(id); // changed a moment ago on another server
        if (now != null && (now.state() == ReferralStore.State.PLAYING || now.state() == ReferralStore.State.PAID)) {
            return new LateStep(new Result(Late.ALREADY, now.referrerName()), null, s.minutes());
        }
        return new LateStep(new Result(now != null && now.minutes() >= s.minutes() ? Late.TOO_LATE : Late.CLOSED, ""), null, s.minutes());
    }

    /** The REFERRALS page's ENTER: the answer comes back on the page. */
    public static void useFromScreen(ServerPlayer player, String typed) {
        useLate(player, typed).thenAccept(r -> open(player, Page.REFERRALS, r));
    }

    /** {@code /referral use <code>}: the answer in chat. */
    static void useFromCommand(ServerPlayer player, String typed) {
        useLate(player, typed).thenAccept(r -> player.sendSystemMessage(line(r)));
    }

    /** The answer as a chat line (each key written out, for tools/check_lang.py). */
    static Component line(Result r) {
        String k = "message.bsp_server_utilities.referral.late.";
        Component c = switch (r.late()) {
            case TAKEN -> Component.translatable(k + "taken", r.name()).withStyle(ChatFormatting.AQUA);
            case WRONG -> Component.translatable(k + "wrong").withStyle(ChatFormatting.RED);
            case TOO_LATE -> Component.translatable(k + "too_late").withStyle(ChatFormatting.RED);
            case NOT_NEW -> Component.translatable(k + "not_new").withStyle(ChatFormatting.GRAY);
            case ALREADY -> Component.translatable(k + "already", r.name()).withStyle(ChatFormatting.GRAY);
            case CLOSED -> Component.translatable(k + "closed").withStyle(ChatFormatting.GRAY);
            case AT_QUESTION -> Component.translatable(k + "at_question").withStyle(ChatFormatting.GRAY);
            case OFF -> Component.translatable(k + "off").withStyle(ChatFormatting.GRAY);
            case BUSY -> Component.translatable(k + "busy").withStyle(ChatFormatting.GRAY);
            case WAIT -> Component.translatable(k + "wait").withStyle(ChatFormatting.RED);
            case FAILED, NONE -> Component.translatable(k + "failed").withStyle(ChatFormatting.RED);
        };
        return c;
    }

    // ------------------------------------------------------------------ commands (D1017, D1018, D1004)

    /** {@code /perks}, {@code /referral} and {@code /referral use <code>}, for every player. */
    public static void register(CommandDispatcher<CommandSourceStack> d) {
        d.register(Commands.literal("perks").executes(c -> {
            open(c.getSource().getPlayerOrException(), Page.REFERRALS);
            return 1;
        }));
        d.register(Commands.literal("referral").executes(c -> {
                    open(c.getSource().getPlayerOrException(), Page.REFERRALS);
                    return 1;
                })
                .then(Commands.literal("use").then(Commands.argument("code", StringArgumentType.word()).executes(c -> {
                    useFromCommand(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "code"));
                    return 1;
                }))));
    }

    /** A logout forgets a check under way. */
    public static void forget(UUID player) {
        CHECKING.remove(player);
        OPENED_AT.remove(player);
        // WRONG_AT stays until the server stops: logging out and in again doesn't skip the wait
    }

    /** Tests: forgets the waits. */
    public static void resetForTests() {
        WRONG_AT.clear();
        OPENED_AT.clear();
    }
}
