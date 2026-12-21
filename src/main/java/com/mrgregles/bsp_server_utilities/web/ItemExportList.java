package com.mrgregles.bsp_server_utilities.web;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.registries.ForgeRegistries;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The list of items the picture export sends to the staff panel (SU-41; SU-258, D1079 to D1085), kept apart from the
 * drawing so its rules can be tested on a server: each item once (same id and same data), the creative tabs first, then
 * one tab for what JEI and EMI show that no creative tab has, then "Other" for the rest of the registry. Each item's data
 * goes with it up to {@link WebItemEdits#MAX_SNBT} characters (what the server takes when it gives an item), in list
 * order while the list stays under {@link #MAX_JSON_BYTES} as written (escaped, UTF-8): the panel reads no file in the
 * export over 24 MB. An item whose data is left out is marked {@code big}, so the panel can say it cannot be added with
 * its data rather than give a bare item. Tooltip lines go with each item, cleaned.
 */
public final class ItemExportList {
    /** What {@code items.json} may take, written: under the panel's 24 MB for one file, with room to spare (SU-258 audit). */
    public static final int MAX_JSON_BYTES = 22 * 1024 * 1024;
    public static final int MAX_LINES = 6, MAX_LINE = 120;
    public static final String JEI_EMI_TAB = "More from JEI and EMI", OTHER_TAB = "Other";
    /** The export's own writer: the same one measures the list and writes it. */
    public static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final int BIG = 11; // ,"big":true

    public record Entry(ItemStack stack, String id, String nbt) {
    }

    /** The list as written: its items, how many were marked big, whether the tooltip lines had to be left out, and its size. */
    public record Packed(JsonArray items, int big, boolean linesLeftOut, long bytes) {
    }

    private final List<Entry> entries = new ArrayList<>();
    private final Map<String, Integer> seen = new LinkedHashMap<>();
    private final JsonArray tabs = new JsonArray();

    public List<Entry> entries() {
        return entries;
    }

    public JsonArray tabs() {
        return tabs;
    }

    /** How many items the list holds so far. */
    public int size() {
        return entries.size();
    }

    /** The entry's index: a new one, an earlier one for the same item and data, or -1 for nothing (empty, air, unknown). */
    public int add(ItemStack st) {
        if (st == null || st.isEmpty() || st.is(Items.AIR)) {
            return -1;
        }
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(st.getItem());
        if (id == null) {
            return -1;
        }
        String nbt = st.getTag() == null || st.getTag().isEmpty() ? "" : st.getTag().toString();
        String key = id + "|" + nbt;
        Integer at = seen.get(key);
        if (at != null) {
            return at;
        }
        entries.add(new Entry(st.copyWithCount(1), id.toString(), nbt));
        seen.put(key, entries.size() - 1);
        return entries.size() - 1;
    }

    /**
     * A tab of the given stacks, those already in an earlier tab left out when {@code onlyNew} (the JEI and EMI tab, and
     * Other); nothing added when no stack is left. The icon is the given stack's entry, else the tab's first.
     */
    public void tab(String name, Iterable<ItemStack> stacks, ItemStack icon, boolean onlyNew) {
        JsonArray items = new JsonArray();
        java.util.Set<Integer> inTab = new java.util.HashSet<>();
        for (ItemStack st : stacks) {
            int before = entries.size(), i = add(st);
            if (i < 0 || (onlyNew && i < before) || !inTab.add(i)) {
                continue;
            }
            items.add(i);
        }
        if (items.isEmpty()) {
            return;
        }
        int ic = icon == null ? -1 : add(icon);
        JsonObject t = new JsonObject();
        t.addProperty("name", name);
        t.addProperty("icon", ic >= 0 ? ic : items.get(0).getAsInt());
        t.add("items", items);
        tabs.add(t);
    }

    /**
     * A tooltip's lines as the panel shows them: the first (the name) left out, formatting codes taken off, blank lines
     * dropped, at most {@link #MAX_LINES} lines of at most {@link #MAX_LINE} characters (never cut inside a character).
     */
    public static List<String> cleanLines(List<String> raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) {
            return out;
        }
        for (int i = 1; i < raw.size() && out.size() < MAX_LINES; i++) {
            String s = raw.get(i);
            if (s == null) {
                continue;
            }
            s = s.replaceAll("(?s)\u00a7.?", "").replaceAll("\\p{Cntrl}", " ").strip();
            if (s.isEmpty()) {
                continue;
            }
            if (s.length() > MAX_LINE) {
                int cut = MAX_LINE - 1;
                if (Character.isHighSurrogate(s.charAt(cut - 1))) {
                    cut--;
                }
                s = s.substring(0, cut) + "\u2026";
            }
            out.add(s);
        }
        return out;
    }

    /** How many bytes something takes as the export writes it. */
    public static long bytes(Object o) {
        return GSON.toJson(o).getBytes(StandardCharsets.UTF_8).length;
    }

    private JsonObject base(int i, String name, List<String> lines) {
        Entry en = entries.get(i);
        JsonObject o = new JsonObject();
        o.addProperty("id", en.id());
        o.addProperty("name", name);
        if (en.stack().getTag() != null && en.stack().getTag().contains("Potion")) {
            o.addProperty("v", en.stack().getTag().getString("Potion"));
        }
        if (lines != null && !lines.isEmpty()) {
            JsonArray a = new JsonArray();
            lines.forEach(a::add);
            o.add("lines", a);
        }
        return o;
    }

    /**
     * The items as {@code items.json} lists them, within {@code maxBytes} written: first each item's id, name, potion and
     * tooltip lines (the lines all left out if they would not fit), then each item's data in list order (the creative tabs
     * first) while it fits; data over {@link WebItemEdits#MAX_SNBT} characters, or past the room left, is left out and the
     * item marked {@code big}. {@code reserve} is what the rest of the file takes (the tabs and the few other fields). Null
     * when even the items without data and lines do not fit.
     */
    public Packed pack(List<String> names, List<List<String>> lines, long maxBytes, long reserve) {
        JsonObject[] out = new JsonObject[entries.size()];
        boolean withLines = true;
        long used = 0;
        for (int pass = 0; pass < 2; pass++) {
            used = reserve + 2; // [ ]
            for (int i = 0; i < out.length; i++) {
                out[i] = base(i, i < names.size() ? names.get(i) : "", withLines && i < lines.size() ? lines.get(i) : List.of());
                used += bytes(out[i]) + 1; // and a comma
                if (!entries.get(i).nbt().isEmpty()) {
                    used += BIG; // room kept for ,"big":true should its data not fit
                }
            }
            if (used <= maxBytes) {
                break;
            }
            withLines = false;
        }
        if (used > maxBytes) {
            return null;
        }
        int big = 0;
        for (int i = 0; i < out.length; i++) {
            String nbt = entries.get(i).nbt();
            if (nbt.isEmpty()) {
                continue;
            }
            long more = nbt.length() > WebItemEdits.MAX_SNBT ? Long.MAX_VALUE : bytes(nbt) + 7 - BIG; // ,"nbt":"…" in place of ,"big":true
            if (more <= maxBytes - used) {
                out[i].addProperty("nbt", nbt);
                used += more;
            } else {
                out[i].addProperty("big", true);
                big++;
            }
        }
        JsonArray a = new JsonArray();
        for (JsonObject o : out) {
            a.add(o);
        }
        return new Packed(a, big, !withLines, used);
    }
}
