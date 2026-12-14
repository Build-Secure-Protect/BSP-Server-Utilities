package com.mrgregles.bsp_server_utilities.streamer;

/**
 * Whether Spout2 is still sending Streamer Mode's frames, and if not, why (SU-160, SU-230; owner decisions D992, D993).
 *
 * <p>Only hard failures stop Spout (D992): the sender cannot be made ({@code SendTexture} refuses and {@code IsInitialized}
 * stays false), or Spout refuses every frame while its sender exists. In Spout 2.007.018 the latter means its GL/DX interop
 * objects are gone: {@code CreateInterop} failed when the sender was remade for a new size (the window resized), which
 * sticks until the sender is released. Either must last {@link #HARD_MS} and {@link #HARD_SENDS} sends in a row, measured in
 * time and not only in sends, so the frame rate (Match, 60 or 30) does not change how long Spout is given. One frame
 * accepted ends the run.
 *
 * <p>A frame Spout accepts while its frame count does not move is a <em>stall</em>: Spout skipped the copy because its wait
 * for the shared texture timed out (67 ms, OBS holding it), the GL/DX interop lock failed, or the copy failed; 2.007.018
 * still answers true for all three. A stall never stops Spout and never remakes the sender: SU-160 did both, and its
 * restart (OBS losing the sender and finding it again) turned into the flicker and the switch to the stream window
 * (SU-230). A stall of {@link #STALL_MS} is reported once for the log, and its end with its length. Stalls can be seen only
 * while Spout counts frames ({@link #counting(boolean)}, from {@code IsFrameCountEnabled}); its frame counting is off unless
 * SpoutSettings turns it on, and then only refusals can be seen.
 *
 * <p>Pure arithmetic, no client classes: GameTested.
 */
public final class SpoutWatch {
    /** How long, and how many sends in a row, a hard failure must last before Spout is given up. */
    public static final long HARD_MS = 3000;
    public static final int HARD_SENDS = 10;
    /** How long a stall lasts before the log is told. */
    public static final long STALL_MS = 3000;

    /** Why Spout was given up: each has a plain-words line in the language file ({@code ...streamer.spout_why.<key>}). */
    public enum Reason {
        /** The library could not be copied or loaded, or gave no Spout object. */
        LIBRARY("library"),
        /** Spout could not make its sender: it refused frames and never became initialised. */
        NO_SENDER("no_sender"),
        /** Spout's sender exists but refuses every frame: its link between OpenGL and DirectX (GL/DX interop) failed. */
        LINK_LOST("link_lost"),
        /** A call into Spout's library threw (a Java or native error). */
        CALL_FAILED("call_failed");

        private final String key;

        Reason(String key) {
            this.key = key;
        }

        public String key() {
            return key;
        }
    }

    public enum Verdict {
        /** Carry on sending. */
        OK,
        /** Accepted frames have not been published for {@link #STALL_MS}: tell the log once, carry on. */
        STALL_BEGAN,
        /** A reported stall is over: tell the log, carry on. */
        STALL_ENDED,
        /** A hard failure lasted {@link #HARD_MS}: stop using Spout ({@link #reason()} says why). */
        GIVE_UP
    }

    private long last = -1; // the frame count last seen; -1 before the first send
    private boolean counting; // Spout counts frames (IsFrameCountEnabled): only then can a skipped frame be seen
    private long lastStallMs;
    private long refusedSince = -1, stallSince = -1;
    private int refusedRun;
    private boolean refusedInit; // in the current refused run, whether the sender was ever initialised
    private boolean stallReported;
    private long stallFrame;
    private int sends, published, stalls;
    private boolean publishedEver;
    private Reason reason;

    /** Forgets everything: a new sender. */
    public void reset() {
        last = -1;
        counting = false;
        refusedSince = stallSince = -1;
        refusedRun = 0;
        refusedInit = stallReported = false;
        stallFrame = lastStallMs = 0;
        sends = published = stalls = 0;
        publishedEver = false;
        reason = null;
    }

    /** Whether Spout counts frames (its {@code IsFrameCountEnabled}), set after {@link #reset()} for a new sender. */
    public void counting(boolean on) {
        counting = on;
    }

    /**
     * One send at {@code nowMs} (a monotonic clock): whether {@code SendTexture} accepted the picture, whether the sender is initialised, and
     * its frame count right after.
     */
    public Verdict record(long nowMs, boolean accepted, boolean initialised, long frame) {
        sends++;
        if (!accepted) {
            if (refusedRun++ == 0) {
                refusedSince = nowMs;
                refusedInit = false;
            }
            refusedInit |= initialised;
            if (refusedRun >= HARD_SENDS && nowMs - refusedSince >= HARD_MS) {
                reason = refusedInit ? Reason.LINK_LOST : Reason.NO_SENDER;
                return Verdict.GIVE_UP;
            }
            return Verdict.OK;
        }
        refusedRun = 0;
        refusedSince = -1;
        boolean moved = !counting || frame != last; // a count that goes back (a remade sender, a wrap) has moved too
        last = frame;
        if (moved) {
            published++;
            publishedEver = true;
            lastStallMs = stallSince < 0 ? 0 : nowMs - stallSince;
            stallSince = -1;
            if (stallReported) {
                stallReported = false;
                return Verdict.STALL_ENDED;
            }
            return Verdict.OK;
        }
        if (stallSince < 0) {
            stallSince = nowMs;
            stallFrame = frame;
        }
        if (!stallReported && nowMs - stallSince >= STALL_MS) {
            stallReported = true;
            stalls++;
            return Verdict.STALL_BEGAN;
        }
        return Verdict.OK;
    }

    /** A call into Spout threw: give up with that reason. */
    public Verdict callFailed() {
        reason = Reason.CALL_FAILED;
        return Verdict.GIVE_UP;
    }

    /** Why Spout was given up; null until it was. */
    public Reason reason() {
        return reason;
    }

    /** How long the stall that just ended lasted (for {@link Verdict#STALL_ENDED}), 0 when there was none. */
    public long lastStallMs() {
        return lastStallMs;
    }

    /** The frame count the current stall is stuck on. */
    public long stallFrame() {
        return stallFrame;
    }

    /** Whether a frame has been published since the sender was opened (a later failure is a stop, not a failed start). */
    public boolean everPublished() {
        return publishedEver;
    }

    /** Sends, published frames and stalls reported since the last call, for the log's minute line: {sends, published, stalls}. */
    public int[] takeCounts() {
        int[] c = {sends, published, stalls};
        sends = published = stalls = 0;
        return c;
    }
}
