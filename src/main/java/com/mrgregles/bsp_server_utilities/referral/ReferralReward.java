package com.mrgregles.bsp_server_utilities.referral;

import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * What one side of a referral is paid (owner decision D1008): up to {@link #MAX_ITEMS} item stacks, each kept as its
 * stack's NBT in Base64 (count and data included, so a stack is given back exactly as an admin placed it), BSP-Core
 * Shatter Pieces to the bank, BSP-RankUp points and a BSP-Core kit by id (empty: none). Each part is optional, and a part
 * whose mod is missing is skipped when paid (SU-239).
 */
public record ReferralReward(List<String> items, long pieces, int points, String kit) {
    public static final int MAX_ITEMS = 9;
    public static final long MAX_PIECES = 1_000_000_000L;
    public static final int MAX_POINTS = 1_000_000;
    public static final ReferralReward NONE = new ReferralReward(List.of(), 0, 0, "");
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder D64 = Base64.getUrlDecoder();

    public ReferralReward {
        items = List.copyOf(items);
        kit = kit == null ? "" : kit;
    }

    /** The same reward within its limits: at most 9 stacks, no blank ones, pieces and points from 0 to their caps. */
    public ReferralReward sanitised() {
        List<String> kept = new ArrayList<>();
        for (String i : items) {
            if (i != null && !i.isBlank() && kept.size() < MAX_ITEMS) {
                kept.add(i.strip());
            }
        }
        String k = kit.strip();
        return new ReferralReward(kept, Math.max(0, Math.min(MAX_PIECES, pieces)), Math.max(0, Math.min(MAX_POINTS, points)), k.length() > 64 ? k.substring(0, 64) : k);
    }

    public boolean isEmpty() {
        return items.isEmpty() && pieces == 0 && points == 0 && kit.isEmpty();
    }

    /** {@code pieces;points;kit;item,item…}, the kit in Base64 so no separator can appear inside it. */
    public String encode() {
        return pieces + ";" + points + ";" + B64.encodeToString(kit.getBytes(StandardCharsets.UTF_8)) + ";" + String.join(",", items);
    }

    @Nullable
    public static ReferralReward decode(@Nullable String s) {
        if (s == null || s.isEmpty()) {
            return null;
        }
        String[] f = s.split(";", -1);
        if (f.length != 4) {
            return null;
        }
        try {
            List<String> items = f[3].isEmpty() ? List.of() : List.of(f[3].split(",", -1));
            return new ReferralReward(items, Long.parseLong(f[0]), Integer.parseInt(f[1]), new String(D64.decode(f[2]), StandardCharsets.UTF_8)).sanitised();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
