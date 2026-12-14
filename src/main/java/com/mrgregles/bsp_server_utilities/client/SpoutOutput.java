package com.mrgregles.bsp_server_utilities.client;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mrgregles.bsp_server_utilities.BSPServerUtilities;
import com.mrgregles.bsp_server_utilities.streamer.SpoutWatch;
import com.mrgregles.bsp_server_utilities.streamer.StreamerRules;
import com.sun.jna.Function;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.HexFormat;

/**
 * Streamer Mode's Spout2 output (owner decisions D701, D717): the stream picture sent as the Spout sender "BSP Stream",
 * which OBS takes with Off-World-Live's Spout2 plugin ("Spout2 Capture"), with no window. Windows 64-bit (Intel/AMD) only.
 *
 * <p>It uses Spout's own {@code SpoutLibrary.dll} (Spout SDK 2.007.018, BSD-2-Clause, the statically linked "MT" build that
 * needs only Windows' own libraries), shipped unchanged in the jar under {@code natives/windows-x64/} with its licence. On
 * first use it is copied to {@code <game folder>/bsp_server_utilities/natives/} (checked against its SHA-256 every time)
 * and loaded through JNA, which Minecraft carries. {@code GetSpout()} gives the Spout object; its methods are called
 * through its method table, using only slots declared before the first overloaded name in {@code SpoutLibrary.h}
 * (0 SetSenderName, 2 ReleaseSender, 4 SendTexture, 6 IsInitialized), whose places do not depend on how the compiler
 * orders overloads; then 12 GetFrame and 40 IsFrameCountEnabled, read from the shipped DLL itself (SU-230: its method table
 * disassembled from {@code GetSpout}). SU-160 called slot 11 as GetFrame, but MSVC put the second {@code GetName} (declared
 * near the end of the header) beside the first at slot 7, so every later slot moved down one and slot 11 is {@code GetFps},
 * which returns a double in XMM0 and leaves RAX as it was: the "frame count" read was a fixed leftover value for the whole
 * session. When its low 32 bits read as a positive number the watch took it for a frame count stuck from the first frame,
 * remade the sender after 60 sends and gave up after 60 more, the flicker and the switch to the stream window the owner
 * saw; when negative it never fired, which is why the same setup sometimes worked after a restart. The object is kept for the session ({@code Release} is never called), and
 * so is JNA's {@code NativeLibrary}: JNA holds loaded libraries only weakly and frees one ({@code FreeLibrary}) once it is
 * collected, which would leave the Spout object's method table pointing into freed memory (audit, SU-160). The sender is
 * released when the game shuts down, so no stale "BSP Stream" is left in Spout's list of senders.
 *
 * <p>Spout draws with OpenGL in Minecraft's own context, so the bindings it may change (framebuffers, the texture unit
 * and its 2D texture, buffers, the program, the vertex array, the viewport, pixel packing) are read before each send and
 * put back after it: Minecraft's cached GL state stays true. Spout copies the picture with {@code glBlitFramebuffer}, which
 * the scissor test, rasterizer discard and the colour write mask can turn into a copy of nothing, so for the send those are
 * set to plain values (and put back), and the host framebuffer is bound, as Spout expects.
 *
 * <p>Each send's answer, whether the sender is initialised and its frame count go to a {@link SpoutWatch} (SU-160, SU-230):
 * only hard failures stop Spout (the sender cannot be made, or every frame is refused for {@link SpoutWatch#HARD_MS}, or a
 * call throws), and
 * Streamer Mode then turns off with the reason (D992, D993); the sender is never remade behind OBS's back, since OBS's
 * Spout2 plugin before 1.15 keeps the old shared texture when a sender comes back at the same size, and freezes. Spout's own
 * log goes to {@code logs/bsp-spout.log} in the game folder (its exported {@code spoututils} functions, called by name), with
 * the native details (the GL/DX interop lock's error, a failed shared texture) that the reason in the menu sums up.
 */
final class SpoutOutput {
    static final String SENDER = "BSP Stream";
    static final String VERSION = StreamerRules.SPOUT_VERSION, SHA256 = StreamerRules.SPOUT_SHA256, RESOURCE = StreamerRules.SPOUT_RESOURCE;
    private static final int SET_SENDER_NAME = 0, RELEASE_SENDER = 2, SEND_TEXTURE = 4, IS_INITIALIZED = 6, GET_FRAME = 12,
            IS_FRAME_COUNT_ENABLED = 40;
    /** Spout's log functions, exported by name from the shipped DLL (namespace {@code spoututils}). */
    private static final String LOG_FILE_FN = "?EnableSpoutLogFile@spoututils@@YAXPEBD_N@Z",
            LOG_LEVEL_FN = "?SetSpoutLogLevel@spoututils@@YAXW4SpoutLogLevel@1@@Z";
    /** {@code SPOUT_LOG_NOTICE}: notices, warnings, errors and fatal errors (Spout never writes its verbose level to a file). */
    private static final int LOG_NOTICE = 2;
    private static final SpoutWatch WATCH = new SpoutWatch();
    private static final ByteBuffer MASK = BufferUtils.createByteBuffer(16);

    @Nullable
    private static NativeLibrary lib; // kept: JNA frees a collected library
    @Nullable
    private static Pointer spout;
    private static boolean open, frameCounting;
    @Nullable
    private static String failure;
    @Nullable
    private static SpoutWatch.Reason reason;
    @Nullable
    private static Path spoutLog;

    private SpoutOutput() {
    }

    /** Whether this computer can use Spout2 at all (Windows on Intel or AMD, 64-bit). */
    static boolean available() {
        return StreamerRules.spoutAvailable(System.getProperty("os.name"), System.getProperty("os.arch"));
    }

    /** What went wrong, for the log (Spout's or Java's own words); null when it has not failed. */
    @Nullable
    static String failure() {
        return failure;
    }

    /** Where the details are, for the card and chat: Spout's own log only when it was really written. */
    static String detailsWhere() {
        return spoutLog == null ? "logs/latest.log" : "logs/" + spoutLog.getFileName() + ", logs/latest.log";
    }

    /** Why Spout2 could not start or stopped, in plain words for the menu's card and chat (D994). */
    static String failureWhy() {
        SpoutWatch.Reason r = reason == null ? SpoutWatch.Reason.CALL_FAILED : reason;
        String key = "streamer.spout_why." + r.key(); // each reason's line is checked by the GameTest, not check_lang
        return Tr.t(key);
    }

    private static boolean fail(SpoutWatch.Reason r, String detail) {
        reason = r;
        failure = detail;
        return false;
    }

    /** Starts sending as "BSP Stream"; false (with {@link #failure}) when Spout could not be loaded. */
    static boolean open() {
        if (open) {
            return true;
        }
        reason = null;
        failure = null;
        if (!available()) {
            return fail(SpoutWatch.Reason.LIBRARY, "not Windows 64-bit");
        }
        boolean loading = spout == null; // a throw while loading is the library's; after that it is a call's
        try {
            if (spout == null) {
                Path dll = extract();
                lib = NativeLibrary.getInstance(dll.toAbsolutePath().toString());
                startSpoutLog();
                spout = lib.getFunction("GetSpout").invokePointer(new Object[0]);
                if (spout == null) {
                    return fail(SpoutWatch.Reason.LIBRARY, "GetSpout gave nothing");
                }
            }
            call(SET_SENDER_NAME, Void.class, SENDER);
            frameCounting = callBool(IS_FRAME_COUNT_ENABLED);
            WATCH.reset();
            WATCH.counting(frameCounting);
            open = true;
            BSPServerUtilities.LOGGER.info("Streamer Mode: Spout {} loaded; sending as \"{}\"; Spout's frame counting {}; Spout's own log: {}", VERSION, SENDER,
                    frameCounting ? "on" : "off (SpoutSettings › Frame count), so only refused frames can be seen", spoutLog == null ? "none" : spoutLog);
            return true;
        } catch (Throwable e) {
            BSPServerUtilities.LOGGER.error("Streamer Mode: Spout2 could not start", e);
            return fail(loading ? SpoutWatch.Reason.LIBRARY : SpoutWatch.Reason.CALL_FAILED,
                    e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage()));
        }
    }

    /**
     * Spout's own log, to {@code logs/bsp-spout.log} in the game folder (written again each session), at notice level: what
     * Spout says about its DirectX device, the GL/DX interop, the shared texture and each lock that fails. Optional: if the
     * functions are missing, Spout just runs without it.
     */
    private static void startSpoutLog() {
        try {
            Path file = Minecraft.getInstance().gameDirectory.toPath().resolve("logs").resolve("bsp-spout.log").toAbsolutePath();
            Files.createDirectories(file.getParent());
            lib.getFunction(LOG_LEVEL_FN).invoke(Void.class, new Object[]{LOG_NOTICE});
            Files.deleteIfExists(file);
            lib.getFunction(LOG_FILE_FN).invoke(Void.class, new Object[]{file.toString(), 0}); // a full path; 0: a new file
            // Spout writes its header at once, or quietly gives up on the file (a path its narrow string could not
            // carry, a network folder): only a file that is there is named to the player
            if (Files.isRegularFile(file)) {
                spoutLog = file;
            } else {
                BSPServerUtilities.LOGGER.warn("Streamer Mode: Spout did not write its own log at {}", file);
            }
        } catch (Throwable e) {
            BSPServerUtilities.LOGGER.warn("Streamer Mode: Spout's own log could not be started: {}", e.toString());
        }
    }

    /**
     * Sends this frame's stream picture; false on a hard failure (D992), with {@link #failureWhy} and {@link #failure}
     * saying why: Streamer Mode then turns off (D993).
     */
    static boolean send(@Nullable RenderTarget picture) {
        if (!open || picture == null || spout == null) {
            return open;
        }
        int[] saved = saveGl();
        boolean[] state = saveState();
        try {
            // SendTexture(TextureID, TextureTarget, width, height, bInvert, HostFBO): the framebuffer texture is upside down
            // for Spout's DirectX side, so Spout flips it; HostFBO is the framebuffer Spout binds afterwards, so it is the
            // one bound while it runs
            int host = Minecraft.getInstance().getMainRenderTarget().frameBufferId;
            plainState(host);
            boolean accepted = callBool(SEND_TEXTURE, picture.getColorTextureId(), GL11.GL_TEXTURE_2D, picture.width, picture.height, 1, host);
            boolean initialised = accepted || callBool(IS_INITIALIZED);
            long frame = frameCounting ? callInt(GET_FRAME) : 0;
            long now = System.nanoTime() / 1_000_000; // monotonic: a clock change must not hurry or hold back a give-up
            switch (WATCH.record(now, accepted, initialised, frame)) {
                case OK -> {
                    return true;
                }
                case STALL_BEGAN -> {
                    BSPServerUtilities.LOGGER.warn("Streamer Mode: Spout accepted every frame for {} s but its frame count stayed at {}: it skipped the copy "
                                    + "(its wait for the shared texture timed out, or the GL/DX interop lock or the copy failed; {}). Spout carries on.",
                            SpoutWatch.STALL_MS / 1000, WATCH.stallFrame(), spoutLog == null ? "Spout's own log is off" : "see " + spoutLog);
                    return true;
                }
                case STALL_ENDED -> {
                    BSPServerUtilities.LOGGER.info("Streamer Mode: Spout's frame count moves again after {} ms", WATCH.lastStallMs());
                    return true;
                }
                default -> {
                    fail(WATCH.reason(), WATCH.reason() == SpoutWatch.Reason.NO_SENDER
                            ? "SendTexture refused every frame for " + SpoutWatch.HARD_MS / 1000 + " s and IsInitialized stayed false (the sender was never made)"
                            : "SendTexture refused every frame for " + SpoutWatch.HARD_MS / 1000 + " s while the sender was initialised (its GL/DX interop objects are gone, as after a failed CreateInterop on a resize)");
                    BSPServerUtilities.LOGGER.warn("Streamer Mode: {} ({} x {}, frame count {})", failure, picture.width, picture.height, frame);
                    return false;
                }
            }
        } catch (Throwable e) {
            BSPServerUtilities.LOGGER.error("Streamer Mode: a call into Spout failed", e);
            WATCH.callFailed();
            return fail(SpoutWatch.Reason.CALL_FAILED, e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage()));
        } finally {
            restoreState(state);
            restoreGl(saved);
        }
    }

    /** Sends, frames published and stalls since the last call, for the log's minute line: {sends, published, stalls}. */
    static int[] takeCounts() {
        return WATCH.takeCounts();
    }

    /** Whether Spout counts frames (SpoutSettings' "Frame count"); off by default, and then only refused frames can be seen. */
    static boolean countsFrames() {
        return frameCounting;
    }

    /** Whether any frame reached OBS since the sender was opened: a failure after that is a stop, not a failed start. */
    static boolean everPublished() {
        return WATCH.everPublished();
    }

    /** Stops sending: OBS's source goes empty. The Spout object stays for the next switch-on. */
    static void close() {
        if (open && spout != null) {
            // ReleaseSender deletes Spout's GL objects in the game's context: the game's bindings are kept as for a send
            int[] saved = saveGl();
            boolean[] state = saveState();
            try {
                call(RELEASE_SENDER, Void.class, 0);
            } catch (Throwable e) {
                BSPServerUtilities.LOGGER.warn("Streamer Mode: Spout's ReleaseSender failed: {}", e.toString());
            } finally {
                restoreState(state);
                restoreGl(saved);
            }
        }
        open = false;
    }

    // ------------------------------------------------------------------ the native side

    /** The library in the game folder, copied from the jar when missing or not the shipped file. */
    private static Path extract() throws IOException {
        Path dir = Minecraft.getInstance().gameDirectory.toPath().resolve("bsp_server_utilities").resolve("natives");
        Path dll = dir.resolve("SpoutLibrary-" + VERSION + ".dll");
        if (Files.isRegularFile(dll) && SHA256.equals(sha256(Files.readAllBytes(dll)))) {
            return dll;
        }
        byte[] bytes;
        try (InputStream in = SpoutOutput.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IOException("SpoutLibrary.dll is missing from the jar");
            }
            bytes = in.readAllBytes();
        }
        if (!SHA256.equals(sha256(bytes))) {
            throw new IOException("SpoutLibrary.dll in the jar is not the shipped file");
        }
        Files.createDirectories(dir);
        Path tmp = Files.createTempFile(dir, "SpoutLibrary", ".tmp");
        Files.write(tmp, bytes);
        Files.move(tmp, dll, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        return dll;
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Calls slot {@code slot} of the Spout object's method table, the object itself first (x64: one calling convention). */
    private static Object call(int slot, Class<?> returns, Object... args) {
        Pointer table = spout.getPointer(0);
        Function f = Function.getFunction(table.getPointer((long) slot * com.sun.jna.Native.POINTER_SIZE));
        Object[] all = new Object[args.length + 1];
        all[0] = spout;
        System.arraycopy(args, 0, all, 1, args.length);
        return f.invoke(returns, all);
    }

    /** A C++ {@code long} (32 bits on Windows). */
    private static long callInt(int slot) {
        Object r = call(slot, Integer.class);
        return r instanceof Integer i ? i : 0;
    }

    /** A C++ {@code bool} comes back in the lowest byte only. */
    private static boolean callBool(int slot, Object... args) {
        Object r = call(slot, Integer.class, args);
        return r instanceof Integer i && (i & 0xFF) != 0;
    }

    // ------------------------------------------------------------------ Minecraft's GL state around Spout

    private static int[] saveGl() {
        int unit = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        int[] vp = new int[4];
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, vp);
        return new int[]{
                unit,
                GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D),
                GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING),
                GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING),
                GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING),
                GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING),
                GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING),
                GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM),
                GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING),
                GL11.glGetInteger(GL11.GL_PACK_ALIGNMENT),
                GL11.glGetInteger(GL11.GL_UNPACK_ALIGNMENT),
                vp[0], vp[1], vp[2], vp[3]};
    }

    /** The switches and the write mask that decide whether a framebuffer blit writes anything. */
    private static boolean[] saveState() {
        MASK.clear();
        GL11.glGetBooleanv(GL11.GL_COLOR_WRITEMASK, MASK);
        return new boolean[]{
                GL11.glIsEnabled(GL11.GL_SCISSOR_TEST),
                GL11.glIsEnabled(GL30.GL_RASTERIZER_DISCARD),
                GL11.glIsEnabled(GL30.GL_FRAMEBUFFER_SRGB),
                MASK.get(0) != 0, MASK.get(1) != 0, MASK.get(2) != 0, MASK.get(3) != 0};
    }

    /** Plain values for Spout's copy: nothing clipped, nothing discarded, every channel written, no sRGB change. */
    private static void plainState(int host) {
        GL11.glDisable(GL11.GL_SCISSOR_TEST);
        GL11.glDisable(GL30.GL_RASTERIZER_DISCARD);
        GL11.glDisable(GL30.GL_FRAMEBUFFER_SRGB);
        GL11.glColorMask(true, true, true, true);
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, host);
    }

    private static void restoreState(boolean[] s) {
        enable(GL11.GL_SCISSOR_TEST, s[0]);
        enable(GL30.GL_RASTERIZER_DISCARD, s[1]);
        enable(GL30.GL_FRAMEBUFFER_SRGB, s[2]);
        GL11.glColorMask(s[3], s[4], s[5], s[6]);
    }

    private static void enable(int cap, boolean on) {
        if (on) {
            GL11.glEnable(cap);
        } else {
            GL11.glDisable(cap);
        }
    }

    private static void restoreGl(int[] s) {
        GL13.glActiveTexture(s[0]);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, s[1]);
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, s[2]);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, s[3]);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, s[4]);
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, s[5]);
        GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, s[6]);
        GL20.glUseProgram(s[7]);
        GL30.glBindVertexArray(s[8]);
        GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, s[9]);
        GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, s[10]);
        GL11.glViewport(s[11], s[12], s[13], s[14]);
    }
}
