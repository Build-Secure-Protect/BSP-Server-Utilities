package com.mrgregles.bsp_staff_panel.mods;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mrgregles.bsp_staff_panel.crypto.Signed;
import com.mrgregles.bsp_staff_panel.store.PanelStore;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * The game servers' mod lists (SU-248; D1043, D1044): each server's row in {@code <prefix>web_mods}, written at its start
 * by BSP-Server Utilities 0.34.0 and signed with the action key. A row whose signature does not hold, whose text cannot
 * be read, or whose signed server is not the row's own is left out and named in {@link Read#dropped}, so a row someone
 * wrote with database access alone cannot steer the MODS tab.
 */
public final class ModLists {
    private ModLists() {
    }

    /** One jar directly in a server's {@code mods} folder at its start. */
    public record Jar(String file, long size, long modifiedMs, List<JarReader.Mod> mods) {
    }

    /** One server's list: when it was written, its Pterodactyl UUID (lower case, empty when it has none) and its jars. */
    public record ModList(String server, long atMs, String ptero, List<Jar> jars) {
    }

    /** The lists that hold, by server name, and the servers whose row was left out. */
    public record Read(List<ModList> lists, List<String> dropped) {
        public ModList byPtero(String uuid) {
            // two rows on one Pterodactyl server (a server renamed before 0.34.0's clean-up): the newest, its name now (SU-252)
            return uuid == null || uuid.isEmpty() ? null : lists.stream().filter(l -> l.ptero().equalsIgnoreCase(uuid))
                    .max(java.util.Comparator.comparingLong(ModList::atMs)).orElse(null);
        }
    }

    public static Read read(PanelStore store, byte[] key) throws Exception {
        return read(store.webMods(), key);
    }

    public static Read read(List<PanelStore.WebModsRow> rows, byte[] key) {
        List<ModList> lists = new ArrayList<>();
        List<String> dropped = new ArrayList<>();
        for (PanelStore.WebModsRow r : rows) {
            ModList l = one(r, key);
            if (l == null) {
                dropped.add(r.server());
            } else {
                lists.add(l);
            }
        }
        lists.sort(Comparator.comparing(ModList::server, String.CASE_INSENSITIVE_ORDER));
        dropped.sort(String.CASE_INSENSITIVE_ORDER);
        return new Read(List.copyOf(lists), List.copyOf(dropped));
    }

    private static ModList one(PanelStore.WebModsRow r, byte[] key) {
        String text = Signed.open(key, r.mods());
        if (text == null) {
            return null;
        }
        try {
            JsonObject o = JsonParser.parseString(text).getAsJsonObject();
            if (o.get("v").getAsInt() != 1 || !o.get("server").getAsString().equals(r.server())) {
                return null;
            }
            List<Jar> jars = new ArrayList<>();
            for (JsonElement e : o.getAsJsonArray("jars")) {
                JsonObject j = e.getAsJsonObject();
                List<JarReader.Mod> mods = new ArrayList<>();
                for (JsonElement m : j.getAsJsonArray("mods")) {
                    JsonObject x = m.getAsJsonObject();
                    mods.add(new JarReader.Mod(x.get("id").getAsString(), x.has("version") ? x.get("version").getAsString() : ""));
                }
                jars.add(new Jar(j.get("file").getAsString(), j.get("size").getAsLong(), j.get("modified").getAsLong(), List.copyOf(mods)));
            }
            return new ModList(r.server(), o.get("at").getAsLong(), o.has("ptero") ? o.get("ptero").getAsString().toLowerCase(Locale.ROOT) : "", List.copyOf(jars));
        } catch (RuntimeException bad) {
            return null;
        }
    }
}
