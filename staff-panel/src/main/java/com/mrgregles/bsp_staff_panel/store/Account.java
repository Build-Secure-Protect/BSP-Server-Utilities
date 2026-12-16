package com.mrgregles.bsp_staff_panel.store;

import com.mrgregles.bsp_staff_panel.auth.Rank;

import java.util.ArrayList;
import java.util.List;

/**
 * A staff member's panel account. Secrets are never held in the clear: {@code password} is a {@link
 * com.mrgregles.bsp_staff_panel.crypto.Passwords} hash, {@code totp} the authenticator secret sealed with the panel's key,
 * {@code backup} the fingerprints of the unused backup codes. A copy: change it, then save it through the store.
 */
public final class Account {
    public long id;
    public String email = "", mcName = "", createdBy = "";
    public Rank rank = Rank.MODERATOR;
    /** Null until the staff member sets one (through their one-time link). */
    public String password;
    /** Null until an authenticator is set up, and again after an Owner resets it (D283). */
    public String totp;
    /** The last authenticator step used, so a code never works twice. */
    public long totpStep = -1;
    public List<String> backup = new ArrayList<>();
    public int failed;
    public long lockedUntil, createdAt, lastLoginAt, previousLoginAt;
    public boolean active = true;
    /** A Moderator an Owner trusts to add and remove players' items (D335, D363); Admins and Owners always may. */
    public boolean itemsPower;
    /** A Moderator an Owner trusts to refund bank rows and cancel market lots and requests (D504); Admins and Owners always may. */
    public boolean bankPower;
    /** A Moderator an Owner trusts to add, remove, extend and blank bounties (D527); Admins and Owners always may. */
    public boolean bountyPower;
    /**
     * An Owner's visits (D1021): when they last had the panel open, and where "since your last visit" counts from (the
     * end of their previous visit). Kept apart from the other fields: {@link PanelStore#saveVisit} writes them, never
     * {@link PanelStore#update}. 0 for an account never seen this way.
     */
    public long seenAt, visitSince;

    /** How long a login lasts (D281): 48 hours for Admins and Owners, and for a Moderator with the items or bank power (D428, D504), else 7 days. */
    public java.time.Duration session() {
        return itemsPower || bankPower || bountyPower ? com.mrgregles.bsp_staff_panel.auth.Rank.ADMIN.session().compareTo(rank.session()) < 0 ? com.mrgregles.bsp_staff_panel.auth.Rank.ADMIN.session() : rank.session() : rank.session();
    }

    /** Whether this account may refund bank rows and cancel market lots and requests (D503, D504). */
    public boolean mayActOnBank() {
        return rank.atLeast(Rank.ADMIN) || bankPower;
    }

    /** Whether this account may add, remove, extend and blank bounties (D526, D527). */
    public boolean mayActOnBounties() {
        return rank.atLeast(Rank.ADMIN) || bountyPower;
    }

    /** Whether this account may add and remove players' items. */
    public boolean mayEditItems() {
        return rank.atLeast(Rank.ADMIN) || itemsPower;
    }

    public boolean setUp() {
        return password != null && totp != null;
    }

    public Account copy() {
        Account a = new Account();
        a.id = id;
        a.email = email;
        a.mcName = mcName;
        a.createdBy = createdBy;
        a.rank = rank;
        a.password = password;
        a.totp = totp;
        a.totpStep = totpStep;
        a.backup = new ArrayList<>(backup);
        a.failed = failed;
        a.lockedUntil = lockedUntil;
        a.createdAt = createdAt;
        a.lastLoginAt = lastLoginAt;
        a.previousLoginAt = previousLoginAt;
        a.active = active;
        a.itemsPower = itemsPower;
        a.bankPower = bankPower;
        a.bountyPower = bountyPower;
        a.seenAt = seenAt;
        a.visitSince = visitSince;
        return a;
    }
}
