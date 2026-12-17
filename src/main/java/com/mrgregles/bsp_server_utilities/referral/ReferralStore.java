package com.mrgregles.bsp_server_utilities.referral;

import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.UUID;

/**
 * Where referrals are kept (owner decisions D1002 to D1012): the shared tables {@code <prefix>referral_settings},
 * {@code <prefix>referral_codes} and {@code <prefix>referrals} on the network ({@code JdbcBackend}), a table in memory for
 * tests ({@code MemoryBackend}), or this world's save on a server without shared storage ({@link ReferralData}). Every
 * method is called from one thread at a time (the storage's worker, or the server thread for the save). Changes of state
 * are guarded (the row must still be in the state the change starts from), so two servers never both make one.
 */
public interface ReferralStore {
    /** A player's code (one per player, D1002): who has it, their name when it was made, the code, and when. */
    record Code(UUID player, String name, String code, long madeAt) {
    }

    /**
     * Where a player new to the network stands.
     * <ul>
     *   <li>{@code ASKING}: asked for a code after the rules and not answered yet (asked again at the next login);</li>
     *   <li>{@code NONE}: answered NO CODE (a code can still be entered until the hours are played, D1004);</li>
     *   <li>{@code PLAYING}: a code was entered and the new player is playing toward the hours;</li>
     *   <li>{@code PAID}: the hours were reached and both players were paid;</li>
     *   <li>{@code CANCELLED}: staff cancelled it while it was playing.</li>
     * </ul>
     */
    enum State {
        ASKING, NONE, PLAYING, PAID, CANCELLED;

        public String id() {
            return name().toLowerCase(Locale.ROOT);
        }

        public static State of(String id) {
            try {
                return valueOf(id.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                return NONE;
            }
        }
    }

    /**
     * One row per player new to the network, keyed by them: their name, who referred them ({@code referrer} null and the
     * name and code empty until a code is in), when they were first asked, when the code went in (0: not yet), the
     * minutes played toward the hours, the state, the tries left at the question, when it was paid (0: not yet), who
     * cancelled it (empty: nobody), and the rewards as they were set when it was paid ({@link ReferralSettings#rewardsNow},
     * D1009; empty until then).
     */
    record Referral(UUID player, String name, @Nullable UUID referrer, String referrerName, String code, long askedAt, long usedAt, int minutes, State state,
                    int tries, long paidAt, String cancelledBy, String rewards) {
        public static Referral asking(UUID player, String name, long at, int tries) {
            return new Referral(player, name, null, "", "", at, 0, 0, State.ASKING, tries, 0, "", "");
        }

        public Referral withState(State s) {
            return new Referral(player, name, referrer, referrerName, code, askedAt, usedAt, minutes, s, tries, paidAt, cancelledBy, rewards);
        }

        public Referral withTries(int t) {
            return new Referral(player, name, referrer, referrerName, code, askedAt, usedAt, minutes, state, t, paidAt, cancelledBy, rewards);
        }

        public Referral withMinutes(int m) {
            return new Referral(player, name, referrer, referrerName, code, askedAt, usedAt, m, state, tries, paidAt, cancelledBy, rewards);
        }

        public Referral withCode(UUID by, String byName, String c, long at) {
            return new Referral(player, name, by, byName, c, askedAt, at, minutes, State.PLAYING, tries, paidAt, cancelledBy, rewards);
        }

        public Referral paid(long at, String kept) {
            return new Referral(player, name, referrer, referrerName, code, askedAt, usedAt, minutes, State.PAID, tries, at, cancelledBy, kept);
        }

        public Referral cancelled(String by) {
            return new Referral(player, name, referrer, referrerName, code, askedAt, usedAt, minutes, State.CANCELLED, tries, paidAt, by, rewards);
        }
    }

    /** A side of a referral: the player who shared the code, or the new player. */
    String SIDE_REFERRER = "referrer", SIDE_NEW = "new";

    /**
     * One item stack owed from a paid referral (D1011): whose it is, which referral (the new player's id) and side, the
     * stack (Base64 NBT, as {@link ReferralReward#items}), when it was made and when it is gone. Taken once only.
     */
    record Claim(long id, UUID owner, UUID referral, String side, String item, long madeAt, long expiresAt) {
    }

    // ------------------------------------------------------------------ settings

    @Nullable
    ReferralSettings loadReferralSettings() throws Exception;

    /** Writes the settings (a stored row with a newer revision is kept instead). */
    void saveReferralSettings(ReferralSettings settings) throws Exception;

    /** Writes {@code fresh} only when no settings are stored yet, then gives the stored ones: one start for the network. */
    ReferralSettings startReferralSettings(ReferralSettings fresh) throws Exception;

    // ------------------------------------------------------------------ codes

    @Nullable
    Code referralCode(UUID player) throws Exception;

    /** The player whose code this is now (a code given up for a new one belongs to nobody), or null. */
    @Nullable
    Code referralCodeByText(String code) throws Exception;

    /** Adds a player's first code; false when they already have one or another player has that code. */
    boolean insertReferralCode(Code code) throws Exception;

    /** Gives a player a new code in place of their old one (which stops working); false when it is taken or they have none. */
    boolean changeReferralCode(UUID player, String code, long at) throws Exception;

    // ------------------------------------------------------------------ referrals

    @Nullable
    Referral referral(UUID player) throws Exception;

    /**
     * A minute of play for each of these players (D1005): added to a row that is {@code playing}, or {@code none} (still
     * in time to enter a code late), while it has fewer than {@code maxMinutes}. Returns the players whose row is now
     * {@code playing} with the minutes reached: they are due to be paid.
     */
    java.util.List<UUID> addReferralMinute(java.util.Collection<UUID> players, int maxMinutes) throws Exception;

    /**
     * Pays a referral (D1009): {@code playing} for {@code referrer} with {@code maxMinutes} reached becomes {@code paid}
     * at {@code at}, keeping {@code rewards}, not handed over yet ({@link #handed} 0), with the stacks owed in
     * {@code claims}, unless the referrer has {@code weekCap} or more referrals paid since {@code weekStart} (D1007; 0: no
     * cap). One change, all or nothing, and two payouts for one referrer are counted one after the other: false when
     * another server paid it, it is not due, or the cap holds it back.
     */
    boolean payReferral(UUID player, UUID referrer, int maxMinutes, long at, String rewards, int weekCap, long weekStart, java.util.List<Claim> claims) throws Exception;

    /**
     * What a paid referral's handover did, as bits: {@link #HANDED_CLAIMED} a server took the handover on,
     * {@link #HANDED_DONE} it finished, and one bit for each part paid at once on each side. 0: paid, not handed over yet.
     */
    int HANDED_CLAIMED = 1, HANDED_DONE = 2, HANDED_REFERRER = 4, HANDED_NEW = 32, HANDED_PIECES = 1, HANDED_POINTS = 2, HANDED_KIT = 4;
    /** A payout from before the handover was kept: taken as handed over in full. */
    int HANDED_ALL = 255;

    /** Takes a paid referral's handover on (0 becomes {@link #HANDED_CLAIMED}): true only once across the network. */
    boolean claimReferralHandover(UUID player) throws Exception;

    /** Writes what a handover did ({@link #HANDED_DONE} with the parts paid). */
    void setReferralHanded(UUID player, int handed) throws Exception;

    /** What a paid referral's handover did, or -1 when the row is not paid. */
    int referralHanded(UUID player) throws Exception;

    /** Paid referrals never handed over (their server stopped or failed first), paid at or before {@code paidBefore}, oldest first. */
    java.util.List<Referral> unhandedReferrals(long paidBefore, int limit) throws Exception;

    /** How many of a referrer's referrals were paid at or after {@code since}. */
    int paidReferralsSince(UUID referrer, long since) throws Exception;

    /** Staff's CANCEL (D1007, R4): {@code playing} becomes {@code cancelled} by {@code by}; false in any other state. */
    boolean cancelReferral(UUID player, String by) throws Exception;

    // ------------------------------------------------------------------ claims (SU-239)

    /** Adds stacks owed (their ids are given by the store). */
    void insertReferralClaims(java.util.List<Claim> claims) throws Exception;

    /** A player's stacks still owed at {@code now} (not taken, not expired), oldest first. */
    java.util.List<Claim> referralClaimsOf(UUID owner, long now) throws Exception;

    /** Takes one stack, once only across the network: true when it was still there for this owner and not expired. */
    boolean takeReferralClaim(long id, UUID owner, long now) throws Exception;

    /** Drops stacks expired before {@code now}; how many went. */
    int pruneReferralClaims(long now) throws Exception;

    /** Paid referrals whose popup the player has not been shown yet, on either side. */
    java.util.List<Referral> untoldReferralPayouts(UUID player) throws Exception;

    /** Marks a payout's popup as shown for one side ({@link #SIDE_REFERRER} or {@link #SIDE_NEW}); true only the first time. */
    boolean markReferralTold(UUID referral, String side) throws Exception;

    /** The newest referrals with a code in (any state), newest code first, at most {@code limit}: the REFERRALS tab's list. */
    java.util.List<Referral> recentReferrals(int limit) throws Exception;

    /** The stacks still owed at {@code now} from these referrals (both sides): the tab's "waiting" chips. */
    java.util.List<Claim> referralClaimsFor(java.util.Collection<UUID> referrals, long now) throws Exception;

    /** Every referral made with a player's codes (any state), newest code first. */
    java.util.List<Referral> referralsBy(UUID referrer) throws Exception;

    /** Adds a player's row; false when they have one already. */
    boolean insertReferral(Referral referral) throws Exception;

    /** The tries left at the question, while it is still {@code ASKING}; false otherwise. */
    boolean setReferralTries(UUID player, int tries) throws Exception;

    /** NO CODE: {@code ASKING} becomes {@code NONE}; false when the row was not asking. */
    boolean referralNoCode(UUID player) throws Exception;

    /**
     * A code goes in: {@code ASKING} or {@code NONE}, with fewer than {@code maxMinutes} played, becomes {@code PLAYING}
     * with the referrer, their name, the code and the time; false when the row was in another state or past the time.
     */
    boolean useReferralCode(UUID player, UUID referrer, String referrerName, String code, long at, int maxMinutes) throws Exception;
}
