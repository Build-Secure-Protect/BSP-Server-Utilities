package com.mrgregles.bsp_server_utilities.web;

import com.google.gson.JsonObject;
import com.mrgregles.bsp_server_utilities.log.ActionLog;
import com.mrgregles.bsp_server_utilities.log.LogEntry;
import com.mrgregles.bsp_server_utilities.storage.Storage;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.LongSupplier;

/**
 * The maintenance countdown the staff panel's MODS tab starts before it stops a server (SU-246; D1048, D1062, D1063):
 * {@value #COUNTDOWN_SECONDS} seconds, with a title "Server going down" and the subtitle "Maintenance in N s: please leave
 * now", and the same in chat, at each of {@link #MARKS}. Owners only (checked here too). The action answers at once with
 * when the countdown ends; the panel stops the server then (Pterodactyl's stop), so this server never stops itself. The
 * snapshot carries {@code maintenanceUntil} while it runs. {@code maintenance_cancel} ends it early and tells the players
 * they can stay. Each start, cancel and end is in the Action Log (kind {@value LogEntry#MODS}).
 */
public final class WebMaintenance {
    public static final int COUNTDOWN_SECONDS = 60;
    /** When players are told, in seconds before the stop (D1048). */
    public static final int[] MARKS = {60, 30, 5, 4, 3, 2, 1};
    public static final String OWNERS_ONLY = "Refused: only Owners may start or cancel maintenance.";
    private static final int GOLD = 0xFFD23A;

    /** What players are shown at a mark: the seconds left, the title, the subtitle and the chat line. */
    public record Shown(int seconds, String title, String subtitle, String chat) {
    }

    private static LongSupplier clock = System::currentTimeMillis;
    private static BiConsumer<MinecraftServer, Shown> show = WebMaintenance::toEveryone;
    private static BiConsumer<MinecraftServer, String> say = WebMaintenance::chatToEveryone;
    private static long endsAt;
    private static int nextMark;
    private static String startedBy = "";

    private WebMaintenance() {
    }

    /** When the countdown running here ends (0: none). */
    public static long endsAt() {
        return endsAt;
    }

    /** The snapshot's {@code maintenanceUntil} while a countdown runs. */
    public static void addTo(JsonObject o) {
        long e = endsAt;
        if (e > 0) {
            o.addProperty("maintenanceUntil", e);
        }
    }

    /** What players read with {@code seconds} left. */
    public static Shown shown(int seconds) {
        return new Shown(seconds, "Server going down", "Maintenance in " + seconds + " s: please leave now",
                "[Maintenance] This server is going down in " + seconds + " s. Please leave now.");
    }

    /**
     * Which of {@link #MARKS} to show now, from {@code next} on, with {@code remainingMs} left: the last mark already
     * reached (a lag spike past two marks shows only the newer one), or -1 when none is due.
     */
    public static int dueMark(int next, long remainingMs) {
        int due = -1;
        for (int i = Math.max(0, next); i < MARKS.length; i++) {
            if (remainingMs <= MARKS[i] * 1000L) {
                due = i;
            }
        }
        return due;
    }

    /** {@code maintenance_warning}: starts the countdown here (Owners only); the answer's {@code data.endsAt} is when it ends. */
    public static WebActions.Answer start(MinecraftServer server, JsonObject a, String id, String by) {
        if (!"OWNER".equals(str(a, "rank"))) {
            return new WebActions.Answer(id, false, OWNERS_ONLY);
        }
        long now = clock.getAsLong();
        if (endsAt > 0) {
            return new WebActions.Answer(id, false, "A maintenance countdown is already running on " + Storage.currentServerId() + ": "
                    + Math.max(1, (endsAt - now + 999) / 1000) + " s left.");
        }
        endsAt = now + COUNTDOWN_SECONDS * 1000L;
        nextMark = 0;
        startedBy = by;
        ActionLog.record(server, ActionLog.entryForServer(by + " (panel)", LogEntry.MODS, "maintenance countdown started: " + COUNTDOWN_SECONDS + " s"));
        tick(server); // the first title at once
        JsonObject data = new JsonObject();
        data.addProperty("endsAt", endsAt);
        return new WebActions.Answer(id, true, "Players on " + Storage.currentServerId() + " are told: " + COUNTDOWN_SECONDS + " s until the stop.", data, null);
    }

    /** {@code maintenance_cancel}: ends the countdown early (Owners only); the players are told they can stay. */
    public static WebActions.Answer cancel(MinecraftServer server, JsonObject a, String id, String by) {
        if (!"OWNER".equals(str(a, "rank"))) {
            return new WebActions.Answer(id, false, OWNERS_ONLY);
        }
        if (endsAt == 0) {
            return new WebActions.Answer(id, false, "No maintenance countdown is running on " + Storage.currentServerId() + ".");
        }
        endsAt = 0;
        say.accept(server, "[Maintenance] Cancelled: this server is staying up.");
        ActionLog.record(server, ActionLog.entryForServer(by + " (panel)", LogEntry.MODS, "maintenance countdown cancelled"));
        return new WebActions.Answer(id, true, "The countdown on " + Storage.currentServerId() + " was cancelled.");
    }

    /** Every server tick: the titles at their marks; at the end the countdown is over (the panel stops the server). */
    public static void tick(MinecraftServer server) {
        if (endsAt == 0) {
            return;
        }
        long remaining = endsAt - clock.getAsLong();
        int due = dueMark(nextMark, remaining);
        if (due >= 0) {
            nextMark = due + 1;
            show.accept(server, shown(MARKS[due]));
        }
        if (remaining <= 0) {
            endsAt = 0;
            ActionLog.record(server, ActionLog.entryForServer(startedBy + " (panel)", LogEntry.MODS, "maintenance countdown ended"));
        }
    }

    private static void toEveryone(MinecraftServer server, Shown s) {
        Component title = Component.literal(s.title()).withStyle(st -> st.withColor(GOLD));
        Component sub = Component.literal(s.subtitle());
        Component chat = Component.literal(s.chat()).withStyle(ChatFormatting.GOLD);
        boolean big = s.seconds() > 5;
        for (ServerPlayer p : List.copyOf(server.getPlayerList().getPlayers())) {
            p.connection.send(new ClientboundSetTitlesAnimationPacket(big ? 10 : 2, big ? 70 : 22, big ? 20 : 2));
            p.connection.send(new ClientboundSetSubtitleTextPacket(sub));
            p.connection.send(new ClientboundSetTitleTextPacket(title));
            p.sendSystemMessage(chat);
        }
    }

    private static void chatToEveryone(MinecraftServer server, String line) {
        Component c = Component.literal(line).withStyle(ChatFormatting.GOLD);
        for (ServerPlayer p : List.copyOf(server.getPlayerList().getPlayers())) {
            p.sendSystemMessage(c);
        }
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : "";
    }

    // ------------------------------------------------------------------ tests

    /** Tests: the clock, and where the titles and chat lines go instead of every player (null leaves that one as it is). */
    public static void useForTests(@Nullable LongSupplier time, @Nullable BiConsumer<MinecraftServer, Shown> shownTo, @Nullable BiConsumer<MinecraftServer, String> chatTo) {
        if (time != null) {
            clock = time;
        }
        if (shownTo != null) {
            show = shownTo;
        }
        if (chatTo != null) {
            say = chatTo;
        }
    }

    /** The server stopping: a countdown still running ends with it, so a server reopened in the same game starts clean. */
    public static void onServerStopping() {
        endsAt = 0;
        nextMark = 0;
        startedBy = "";
    }

    public static void useReal() {
        clock = System::currentTimeMillis;
        show = WebMaintenance::toEveryone;
        say = WebMaintenance::chatToEveryone;
        endsAt = 0;
        nextMark = 0;
        startedBy = "";
    }
}
