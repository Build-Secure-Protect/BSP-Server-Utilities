package com.mrgregles.bsp_server_utilities.referral;

import org.jetbrains.annotations.Nullable;

import java.security.SecureRandom;
import java.util.Locale;
import java.util.Random;

/**
 * Referral codes (owner decision D1002): 6 characters from letters and digits that cannot be mistaken for one another, so
 * never 0, O, 1, I or L, such as {@code K7QM4X}. What a player types is read in any case, with spaces and dashes left out.
 */
public final class ReferralCodes {
    public static final String ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    public static final int LENGTH = 6;
    private static final Random RANDOM = new SecureRandom();

    private ReferralCodes() {
    }

    /** A new code, not yet checked against the codes already given. */
    public static String make() {
        return make(RANDOM);
    }

    public static String make(Random random) {
        StringBuilder b = new StringBuilder(LENGTH);
        for (int i = 0; i < LENGTH; i++) {
            b.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        }
        return b.toString();
    }

    /** What a player typed, in capitals without spaces or dashes; null when it cannot be a code. */
    @Nullable
    public static String normalise(@Nullable String typed) {
        if (typed == null) {
            return null;
        }
        String s = typed.toUpperCase(Locale.ROOT).replace(" ", "").replace("-", "");
        return valid(s) ? s : null;
    }

    /** Whether the text is a code as made here: 6 characters, each from {@link #ALPHABET}. */
    public static boolean valid(@Nullable String code) {
        if (code == null || code.length() != LENGTH) {
            return false;
        }
        for (int i = 0; i < LENGTH; i++) {
            if (ALPHABET.indexOf(code.charAt(i)) < 0) {
                return false;
            }
        }
        return true;
    }

    /** Whether a typed character belongs in a code (the question card takes only these). */
    public static boolean allowed(char c) {
        return ALPHABET.indexOf(Character.toUpperCase(c)) >= 0;
    }
}
