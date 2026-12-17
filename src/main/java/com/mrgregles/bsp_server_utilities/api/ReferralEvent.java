package com.mrgregles.bsp_server_utilities.api;

import net.minecraft.server.MinecraftServer;
import net.minecraftforge.eventbus.api.Event;

import java.util.UUID;

/**
 * Posted on the Forge bus ({@code MinecraftForge.EVENT_BUS}) on the server thread when a player referral changes: a new
 * player's code went in ({@link Used}) or the referral paid ({@link Paid}). Each is posted once for the whole network, on
 * the server where it happened. Notifications only: nothing can be cancelled, and the rewards set in the REFERRALS tab
 * are already handed out by Server Utilities. A staff CANCEL posts nothing.
 */
public abstract class ReferralEvent extends Event {
    private final MinecraftServer server;
    private final UUID player;
    private final String playerName;
    private final UUID referrer;
    private final String referrerName;
    private final String code;
    private final int minutes;
    private final long atMs;

    protected ReferralEvent(MinecraftServer server, UUID player, String playerName, UUID referrer, String referrerName, String code, int minutes, long atMs) {
        this.server = server;
        this.player = player;
        this.playerName = playerName;
        this.referrer = referrer;
        this.referrerName = referrerName;
        this.code = code;
        this.minutes = minutes;
        this.atMs = atMs;
    }

    public MinecraftServer getServer() {
        return server;
    }

    /** The new player, who entered the code. */
    public UUID getPlayer() {
        return player;
    }

    /** The new player's name at the time of the event. */
    public String getPlayerName() {
        return playerName;
    }

    /** The player whose code it is. */
    public UUID getReferrer() {
        return referrer;
    }

    /** The referrer's name as it was when their code was made. */
    public String getReferrerName() {
        return referrerName;
    }

    /** The code that went in: six characters, upper case, no dash. */
    public String getCode() {
        return code;
    }

    /** The hours the referral needs, in minutes, as set at the time of the event (for {@link Paid}, the minutes played). */
    public int getMinutes() {
        return minutes;
    }

    /** When it happened, in epoch milliseconds. */
    public long getAtMs() {
        return atMs;
    }

    /** A new player's code went in, at the question after the rules or later in Server Perks or {@code /referral use}. */
    public static class Used extends ReferralEvent {
        public Used(MinecraftServer server, UUID player, String playerName, UUID referrer, String referrerName, String code, int minutes, long atMs) {
            super(server, player, playerName, referrer, referrerName, code, minutes, atMs);
        }
    }

    /** The new player played the hours and the referral paid; posted on the server that paid it. */
    public static class Paid extends ReferralEvent {
        public Paid(MinecraftServer server, UUID player, String playerName, UUID referrer, String referrerName, String code, int minutes, long atMs) {
            super(server, player, playerName, referrer, referrerName, code, minutes, atMs);
        }
    }
}
