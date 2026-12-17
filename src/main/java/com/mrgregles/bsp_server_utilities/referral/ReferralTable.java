package com.mrgregles.bsp_server_utilities.referral;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Referrals in memory, as the shared tables hold them: the store of {@link ReferralData} (this world's save) and of the
 * tests' {@code MemoryBackend}. One code per player and one player per code, as the tables' keys keep it.
 */
public final class ReferralTable implements ReferralStore {
    @Nullable
    private ReferralSettings settings;
    private final Map<UUID, Code> codes = new LinkedHashMap<>();
    private final Map<UUID, Referral> referrals = new LinkedHashMap<>();
    private final Map<Long, Claim> claims = new LinkedHashMap<>();
    private final java.util.Set<String> told = new java.util.HashSet<>();
    /** What each payout's handover did; a paid row missing here is from before it was kept ({@link #HANDED_ALL}). */
    private final Map<UUID, Integer> handed = new LinkedHashMap<>();
    private long nextClaim = 1;
    @Nullable
    private Runnable changed;

    /** Called after every change (the save marks itself dirty). */
    public ReferralTable onChange(@Nullable Runnable r) {
        changed = r;
        return this;
    }

    private void changed() {
        if (changed != null) {
            changed.run();
        }
    }

    // ------------------------------------------------------------------ settings

    @Override
    @Nullable
    public synchronized ReferralSettings loadReferralSettings() {
        return settings;
    }

    @Override
    public synchronized void saveReferralSettings(ReferralSettings s) {
        if (settings == null || s.revision() >= settings.revision()) {
            settings = s;
            changed();
        }
    }

    @Override
    public synchronized ReferralSettings startReferralSettings(ReferralSettings fresh) {
        if (settings == null) {
            settings = fresh;
            changed();
        }
        return settings;
    }

    // ------------------------------------------------------------------ codes

    @Override
    @Nullable
    public synchronized Code referralCode(UUID player) {
        return codes.get(player);
    }

    @Override
    @Nullable
    public synchronized Code referralCodeByText(String code) {
        return codes.values().stream().filter(c -> c.code().equals(code)).findFirst().orElse(null);
    }

    @Override
    public synchronized boolean insertReferralCode(Code code) {
        if (codes.containsKey(code.player()) || referralCodeByText(code.code()) != null) {
            return false;
        }
        codes.put(code.player(), code);
        changed();
        return true;
    }

    @Override
    public synchronized boolean changeReferralCode(UUID player, String code, long at) {
        Code old = codes.get(player);
        Code holder = referralCodeByText(code);
        if (old == null || (holder != null && !holder.player().equals(player))) {
            return false;
        }
        codes.put(player, new Code(player, old.name(), code, at));
        changed();
        return true;
    }

    // ------------------------------------------------------------------ referrals

    @Override
    @Nullable
    public synchronized Referral referral(UUID player) {
        return referrals.get(player);
    }

    @Override
    public synchronized java.util.List<UUID> addReferralMinute(java.util.Collection<UUID> players, int maxMinutes) {
        java.util.List<UUID> due = new java.util.ArrayList<>();
        boolean any = false;
        for (UUID id : players) {
            Referral r = referrals.get(id);
            if (r == null || (r.state() != State.PLAYING && r.state() != State.NONE)) {
                continue;
            }
            if (r.minutes() < maxMinutes) {
                r = r.withMinutes(r.minutes() + 1);
                referrals.put(id, r);
                any = true;
            }
            if (r.state() == State.PLAYING && r.minutes() >= maxMinutes) {
                due.add(id);
            }
        }
        if (any) {
            changed();
        }
        return due;
    }

    @Override
    public synchronized boolean payReferral(UUID player, UUID referrer, int maxMinutes, long at, String rewards, int weekCap, long weekStart, java.util.List<Claim> owed) {
        Referral r = referrals.get(player);
        if (r == null || r.state() != State.PLAYING || r.minutes() < maxMinutes || !referrer.equals(r.referrer())) {
            return false;
        }
        if (weekCap > 0 && paidReferralsSince(r.referrer(), weekStart) >= weekCap) {
            return false;
        }
        referrals.put(player, r.paid(at, rewards));
        handed.put(player, 0);
        insertReferralClaims(owed);
        changed();
        return true;
    }

    @Override
    public synchronized boolean claimReferralHandover(UUID player) {
        Referral r = referrals.get(player);
        if (r == null || r.state() != State.PAID || handed.getOrDefault(player, HANDED_ALL) != 0) {
            return false;
        }
        handed.put(player, HANDED_CLAIMED);
        changed();
        return true;
    }

    @Override
    public synchronized void setReferralHanded(UUID player, int mask) {
        handed.put(player, mask);
        changed();
    }

    @Override
    public synchronized int referralHanded(UUID player) {
        Referral r = referrals.get(player);
        return r == null || r.state() != State.PAID ? -1 : handed.getOrDefault(player, HANDED_ALL);
    }

    @Override
    public synchronized java.util.List<Referral> unhandedReferrals(long paidBefore, int limit) {
        return referrals.values().stream().filter(r -> r.state() == State.PAID && r.paidAt() <= paidBefore && handed.getOrDefault(r.player(), HANDED_ALL) == 0)
                .sorted(java.util.Comparator.comparingLong(Referral::paidAt)).limit(limit).toList();
    }

    @Override
    public synchronized int paidReferralsSince(UUID referrer, long since) {
        int n = 0;
        for (Referral r : referrals.values()) {
            if (referrer.equals(r.referrer()) && r.state() == State.PAID && r.paidAt() >= since) {
                n++;
            }
        }
        return n;
    }

    @Override
    public synchronized boolean cancelReferral(UUID player, String by) {
        Referral r = referrals.get(player);
        if (r == null || r.state() != State.PLAYING) {
            return false;
        }
        referrals.put(player, r.cancelled(by));
        changed();
        return true;
    }

    @Override
    public synchronized void insertReferralClaims(java.util.List<Claim> list) {
        for (Claim c : list) {
            Claim stored = new Claim(nextClaim++, c.owner(), c.referral(), c.side(), c.item(), c.madeAt(), c.expiresAt());
            claims.put(stored.id(), stored);
        }
        if (!list.isEmpty()) {
            changed();
        }
    }

    @Override
    public synchronized java.util.List<Claim> referralClaimsOf(UUID owner, long now) {
        java.util.List<Claim> out = new java.util.ArrayList<>();
        for (Claim c : claims.values()) {
            if (c.owner().equals(owner) && c.expiresAt() > now) {
                out.add(c);
            }
        }
        return out;
    }

    @Override
    public synchronized boolean takeReferralClaim(long id, UUID owner, long now) {
        Claim c = claims.get(id);
        if (c == null || !c.owner().equals(owner) || c.expiresAt() <= now) {
            return false;
        }
        claims.remove(id);
        changed();
        return true;
    }

    @Override
    public synchronized int pruneReferralClaims(long now) {
        int before = claims.size();
        claims.values().removeIf(c -> c.expiresAt() <= now);
        if (claims.size() != before) {
            changed();
        }
        return before - claims.size();
    }

    @Override
    public synchronized java.util.List<Referral> untoldReferralPayouts(UUID player) {
        java.util.List<Referral> out = new java.util.ArrayList<>();
        for (Referral r : referrals.values()) {
            if (r.state() != State.PAID) {
                continue;
            }
            if ((r.player().equals(player) && !told.contains(r.player() + "|" + SIDE_NEW))
                    || (player.equals(r.referrer()) && !told.contains(r.player() + "|" + SIDE_REFERRER))) {
                out.add(r);
            }
        }
        out.sort(java.util.Comparator.comparingLong(Referral::paidAt));
        return out;
    }

    @Override
    public synchronized boolean markReferralTold(UUID referral, String side) {
        boolean added = told.add(referral + "|" + side);
        if (added) {
            changed();
        }
        return added;
    }

    @Override
    public synchronized java.util.List<Referral> recentReferrals(int limit) {
        return referrals.values().stream().filter(r -> r.referrer() != null)
                .sorted(java.util.Comparator.comparingLong(Referral::usedAt).reversed()).limit(limit).toList();
    }

    @Override
    public synchronized java.util.List<Claim> referralClaimsFor(java.util.Collection<UUID> refs, long now) {
        java.util.Set<UUID> want = new java.util.HashSet<>(refs);
        return claims.values().stream().filter(c -> want.contains(c.referral()) && c.expiresAt() > now).toList();
    }

    @Override
    public synchronized java.util.List<Referral> referralsBy(UUID referrer) {
        java.util.List<Referral> out = new java.util.ArrayList<>();
        for (Referral r : referrals.values()) {
            if (referrer.equals(r.referrer())) {
                out.add(r);
            }
        }
        out.sort(java.util.Comparator.comparingLong(Referral::usedAt).reversed());
        return out;
    }

    /** Tests (and the minute counter's own tests later): a row as given, replacing any. */
    public synchronized void putReferral(Referral r) {
        referrals.put(r.player(), r);
        changed();
    }

    @Override
    public synchronized boolean insertReferral(Referral r) {
        if (referrals.containsKey(r.player())) {
            return false;
        }
        referrals.put(r.player(), r);
        changed();
        return true;
    }

    @Override
    public synchronized boolean setReferralTries(UUID player, int tries) {
        Referral r = referrals.get(player);
        if (r == null || r.state() != State.ASKING) {
            return false;
        }
        referrals.put(player, r.withTries(tries));
        changed();
        return true;
    }

    @Override
    public synchronized boolean referralNoCode(UUID player) {
        Referral r = referrals.get(player);
        if (r == null || r.state() != State.ASKING) {
            return false;
        }
        referrals.put(player, r.withState(State.NONE));
        changed();
        return true;
    }

    @Override
    public synchronized boolean useReferralCode(UUID player, UUID referrer, String referrerName, String code, long at, int maxMinutes) {
        Referral r = referrals.get(player);
        if (r == null || (r.state() != State.ASKING && r.state() != State.NONE) || r.minutes() >= maxMinutes) {
            return false;
        }
        referrals.put(player, r.withCode(referrer, referrerName, code, at));
        changed();
        return true;
    }

    // ------------------------------------------------------------------ the save

    public synchronized CompoundTag save() {
        CompoundTag t = new CompoundTag();
        if (settings != null) {
            t.putString("settings", settings.encode());
        }
        ListTag cl = new ListTag();
        for (Code c : codes.values()) {
            CompoundTag e = new CompoundTag();
            e.putUUID("player", c.player());
            e.putString("name", c.name());
            e.putString("code", c.code());
            e.putLong("at", c.madeAt());
            cl.add(e);
        }
        t.put("codes", cl);
        ListTag rl = new ListTag();
        for (Referral r : referrals.values()) {
            CompoundTag e = new CompoundTag();
            e.putUUID("player", r.player());
            e.putString("name", r.name());
            if (r.referrer() != null) {
                e.putUUID("referrer", r.referrer());
            }
            e.putString("referrerName", r.referrerName());
            e.putString("code", r.code());
            e.putLong("askedAt", r.askedAt());
            e.putLong("usedAt", r.usedAt());
            e.putInt("minutes", r.minutes());
            e.putString("state", r.state().id());
            e.putInt("tries", r.tries());
            e.putLong("paidAt", r.paidAt());
            e.putString("cancelledBy", r.cancelledBy());
            e.putString("rewards", r.rewards());
            rl.add(e);
        }
        t.put("referrals", rl);
        ListTag kl = new ListTag();
        for (Claim c : claims.values()) {
            CompoundTag e = new CompoundTag();
            e.putLong("id", c.id());
            e.putUUID("owner", c.owner());
            e.putUUID("referral", c.referral());
            e.putString("side", c.side());
            e.putString("item", c.item());
            e.putLong("made", c.madeAt());
            e.putLong("expires", c.expiresAt());
            kl.add(e);
        }
        t.put("claims", kl);
        t.putLong("nextClaim", nextClaim);
        ListTag tl = new ListTag();
        for (String s : told) {
            tl.add(net.minecraft.nbt.StringTag.valueOf(s));
        }
        t.put("told", tl);
        ListTag hl = new ListTag();
        for (Map.Entry<UUID, Integer> h : handed.entrySet()) {
            CompoundTag e = new CompoundTag();
            e.putUUID("player", h.getKey());
            e.putInt("handed", h.getValue());
            hl.add(e);
        }
        t.put("handed", hl);
        return t;
    }

    public static ReferralTable load(CompoundTag t) {
        ReferralTable table = new ReferralTable();
        table.settings = ReferralSettings.decode(t.getString("settings"));
        for (Tag x : t.getList("codes", Tag.TAG_COMPOUND)) {
            CompoundTag e = (CompoundTag) x;
            if (e.hasUUID("player")) {
                Code c = new Code(e.getUUID("player"), e.getString("name"), e.getString("code"), e.getLong("at"));
                table.codes.put(c.player(), c);
            }
        }
        for (Tag x : t.getList("referrals", Tag.TAG_COMPOUND)) {
            CompoundTag e = (CompoundTag) x;
            if (e.hasUUID("player")) {
                Referral r = new Referral(e.getUUID("player"), e.getString("name"), e.hasUUID("referrer") ? e.getUUID("referrer") : null, e.getString("referrerName"),
                        e.getString("code"), e.getLong("askedAt"), e.getLong("usedAt"), e.getInt("minutes"), State.of(e.getString("state")), e.getInt("tries"),
                        e.getLong("paidAt"), e.getString("cancelledBy"), e.getString("rewards"));
                table.referrals.put(r.player(), r);
            }
        }
        for (Tag x : t.getList("claims", Tag.TAG_COMPOUND)) {
            CompoundTag e = (CompoundTag) x;
            if (e.hasUUID("owner") && e.hasUUID("referral")) {
                Claim c = new Claim(e.getLong("id"), e.getUUID("owner"), e.getUUID("referral"), e.getString("side"), e.getString("item"), e.getLong("made"), e.getLong("expires"));
                table.claims.put(c.id(), c);
            }
        }
        table.nextClaim = Math.max(t.getLong("nextClaim"), table.claims.keySet().stream().mapToLong(Long::longValue).max().orElse(0) + 1);
        for (Tag x : t.getList("told", Tag.TAG_STRING)) {
            table.told.add(x.getAsString());
        }
        for (Tag x : t.getList("handed", Tag.TAG_COMPOUND)) {
            CompoundTag e = (CompoundTag) x;
            if (e.hasUUID("player")) {
                table.handed.put(e.getUUID("player"), e.getInt("handed"));
            }
        }
        return table;
    }
}
