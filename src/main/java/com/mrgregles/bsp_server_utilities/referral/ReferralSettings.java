package com.mrgregles.bsp_server_utilities.referral;

import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;

/**
 * Referrals' settings, one set for the network: on or off, when referrals began ({@code sinceMs}: only players whose
 * first join on the network is from then are asked for a code, so nobody who joined before is ever asked), the minutes a
 * new player plays before both are paid (D1006: 1 h 30 m to start), the most referrals one player may be paid for in 7
 * days ({@code weekCap}, D1007; 0: no cap), what the player who shared the code and the new player are each paid
 * (D1008), and a revision that marks every save (the newest wins). Kept as {@code key=value} pairs, so a later field
 * reads as its default from a row written before it.
 */
public record ReferralSettings(boolean on, long sinceMs, int minutes, int weekCap, ReferralReward forReferrer, ReferralReward forNew, long revision) {
    public static final int DEFAULT_MINUTES = 90, MIN_MINUTES = 1, MAX_MINUTES = 100 * 60, MAX_WEEK_CAP = 1000;
    public static final long WEEK_MS = 7L * 24 * 60 * 60 * 1000;
    private static final String SEP = "\u001f";

    /** The settings a network starts with, referrals beginning at {@code now}, with no rewards set yet. */
    public static ReferralSettings fresh(long now) {
        return new ReferralSettings(true, now, DEFAULT_MINUTES, 0, ReferralReward.NONE, ReferralReward.NONE, now);
    }

    public ReferralSettings sanitised() {
        return new ReferralSettings(on, sinceMs, Math.max(MIN_MINUTES, Math.min(MAX_MINUTES, minutes)), Math.max(0, Math.min(MAX_WEEK_CAP, weekCap)),
                (forReferrer == null ? ReferralReward.NONE : forReferrer).sanitised(), (forNew == null ? ReferralReward.NONE : forNew).sanitised(), revision);
    }

    public ReferralSettings withOn(boolean o) {
        return new ReferralSettings(o, sinceMs, minutes, weekCap, forReferrer, forNew, revision);
    }

    public ReferralSettings withMinutes(int m) {
        return new ReferralSettings(on, sinceMs, m, weekCap, forReferrer, forNew, revision);
    }

    public ReferralSettings withWeekCap(int c) {
        return new ReferralSettings(on, sinceMs, minutes, c, forReferrer, forNew, revision);
    }

    public ReferralSettings withRewards(ReferralReward referrer, ReferralReward newPlayer) {
        return new ReferralSettings(on, sinceMs, minutes, weekCap, referrer, newPlayer, revision);
    }

    public ReferralSettings withRevision(long r) {
        return new ReferralSettings(on, sinceMs, minutes, weekCap, forReferrer, forNew, r);
    }

    /** Both rewards as they are now, to keep with a referral when it pays (D1009): later edits do not change it. */
    public String rewardsNow() {
        return String.join(SEP, "rref=" + forReferrer.encode(), "rnew=" + forNew.encode());
    }

    /** The two rewards a paid referral kept ({@link #rewardsNow}): [the referrer's, the new player's]; none when unreadable. */
    public static ReferralReward[] rewardsOf(@Nullable String kept) {
        Map<String, String> f = fields(kept);
        ReferralReward r = ReferralReward.decode(f.get("rref")), n = ReferralReward.decode(f.get("rnew"));
        return new ReferralReward[]{r == null ? ReferralReward.NONE : r, n == null ? ReferralReward.NONE : n};
    }

    public String encode() {
        return String.join(SEP, "on=" + (on ? 1 : 0), "since=" + sinceMs, "minutes=" + minutes, "cap=" + weekCap,
                "rref=" + forReferrer.encode(), "rnew=" + forNew.encode(), "revision=" + revision);
    }

    private static Map<String, String> fields(@Nullable String s) {
        Map<String, String> f = new HashMap<>();
        if (s == null) {
            return f;
        }
        for (String part : s.split(SEP, -1)) {
            int eq = part.indexOf('=');
            if (eq > 0) {
                f.put(part.substring(0, eq), part.substring(eq + 1));
            }
        }
        return f;
    }

    @Nullable
    public static ReferralSettings decode(@Nullable String s) {
        ReferralSettings raw = decodeRaw(s);
        return raw == null ? null : raw.sanitised();
    }

    /** As {@link #decode}, without keeping the numbers to their limits: for checking what an admin sent (the tab's SAVE). */
    @Nullable
    public static ReferralSettings decodeRaw(@Nullable String s) {
        if (s == null || s.isEmpty()) {
            return null;
        }
        Map<String, String> f = fields(s);
        try {
            ReferralReward r = ReferralReward.decode(f.get("rref")), n = ReferralReward.decode(f.get("rnew"));
            return new ReferralSettings(!"0".equals(f.getOrDefault("on", "1")), Long.parseLong(f.getOrDefault("since", "0")),
                    Integer.parseInt(f.getOrDefault("minutes", Integer.toString(DEFAULT_MINUTES))), Integer.parseInt(f.getOrDefault("cap", "0")),
                    r == null ? ReferralReward.NONE : r, n == null ? ReferralReward.NONE : n, Long.parseLong(f.getOrDefault("revision", "0")));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** "1 h 30 m", "45 m", "2 h": the hours as the card and chat lines write them. */
    public static String hoursText(int minutes) {
        int h = minutes / 60, m = minutes % 60;
        if (h == 0) {
            return m + " m";
        }
        return m == 0 ? h + " h" : h + " h " + m + " m";
    }
}
