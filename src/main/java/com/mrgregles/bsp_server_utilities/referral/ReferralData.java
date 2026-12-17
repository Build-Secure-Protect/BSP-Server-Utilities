package com.mrgregles.bsp_server_utilities.referral;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * Referrals kept in the world (SavedData {@code bsp_server_utilities_referrals}): the record on a server without shared
 * storage. With shared storage it stays empty; the network's tables are the record.
 */
public final class ReferralData extends SavedData {
    private static final String NAME = "bsp_server_utilities_referrals";
    private ReferralTable table = new ReferralTable();

    public ReferralData() {
        table.onChange(this::setDirty);
    }

    public static ReferralData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(ReferralData::load, ReferralData::new, NAME);
    }

    public ReferralTable table() {
        return table;
    }

    /** Tests: forgets everything in this world's copy. */
    public void clear() {
        table = new ReferralTable().onChange(this::setDirty);
        setDirty();
    }

    private static ReferralData load(CompoundTag tag) {
        ReferralData d = new ReferralData();
        d.table = ReferralTable.load(tag.getCompound("table")).onChange(d::setDirty);
        return d;
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        tag.put("table", table.save());
        return tag;
    }
}
