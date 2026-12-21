package com.mrgregles.bsp_server_utilities.gametest;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mrgregles.bsp_server_utilities.BSPServerUtilities;
import com.mrgregles.bsp_server_utilities.web.ItemExportList;
import com.mrgregles.bsp_server_utilities.web.WebItemEdits;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.EnchantedBookItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionUtils;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.enchantment.EnchantmentInstance;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;

/**
 * The list the item pictures send to the staff panel (SU-258, D1079 to D1085): each item once by id and data, the
 * creative tabs first, then one tab for what JEI and EMI add, then Other; each item's data up to the size the server
 * gives, long data within a budget, the rest marked big; tooltip lines cleaned. JEI's and EMI's lists themselves are read
 * only in a player's game, so here they are stand-in lists of stacks.
 */
@GameTestHolder(BSPServerUtilities.MODID)
@PrefixGameTestTemplate(false)
public class ItemExportGameTests {
    private static final String EMPTY = SetupGameTests.EMPTY;

    private static ItemStack book(int level) {
        return EnchantedBookItem.createForEnchantment(new EnchantmentInstance(Enchantments.SHARPNESS, level));
    }

    /** A stone whose data is a text of quotes, a backslash and letters that take more than a byte each, n times over. */
    private static ItemStack padded(int n) {
        ItemStack st = new ItemStack(Items.STONE);
        st.getOrCreateTag().putString("p", "\"'\\é漢".repeat(n));
        return st;
    }

    private static List<Integer> ints(JsonArray a) {
        List<Integer> out = new ArrayList<>();
        a.forEach(e -> out.add(e.getAsInt()));
        return out;
    }

    @GameTest(template = EMPTY)
    public void each_item_once_and_jei_emi_add_only_what_no_tab_has(GameTestHelper h) {
        ItemExportList l = new ItemExportList();
        l.tab("Combat", List.of(new ItemStack(Items.DIAMOND_SWORD), book(4), book(4)), new ItemStack(Items.DIAMOND_SWORD), false);
        l.tab("Ingredients", List.of(book(4), new ItemStack(Items.STICK)), new ItemStack(Items.STICK), false);
        int before = l.size();
        h.assertTrue(before == 3, "sword, Sharpness IV once (twice in Combat, again in Ingredients) and the stick: " + before);
        l.tab(ItemExportList.JEI_EMI_TAB, List.of(book(4), book(5), book(6), book(5), new ItemStack(Items.STICK), ItemStack.EMPTY), null, true);
        h.assertTrue(l.size() == before + 2, "JEI and EMI add Sharpness V and VI only, each once, nothing for an empty stack: " + l.size());
        l.tab(ItemExportList.OTHER_TAB, List.of(new ItemStack(Items.STICK), book(5)), null, true);
        h.assertTrue(l.tabs().size() == 3, "Other has nothing new, so it is not made: " + l.tabs());
        JsonObject combat = l.tabs().get(0).getAsJsonObject(), ingredients = l.tabs().get(1).getAsJsonObject(), more = l.tabs().get(2).getAsJsonObject();
        h.assertTrue(ints(combat.getAsJsonArray("items")).equals(List.of(0, 1)), "a tab lists an item once: " + combat);
        h.assertTrue(ints(ingredients.getAsJsonArray("items")).equals(List.of(1, 2)), "a creative tab still lists an item another tab has: " + ingredients);
        h.assertTrue(more.get("name").getAsString().equals("More from JEI and EMI") && ints(more.getAsJsonArray("items")).equals(List.of(3, 4)),
                "the JEI and EMI tab, only its new items: " + more);
        h.assertTrue(ingredients.get("icon").getAsInt() == 2 && more.get("icon").getAsInt() == 3, "the icon given (the stick, not the tab's first item), else the tab's first item: " + ingredients + more);
        h.assertTrue(!l.entries().get(3).nbt().equals(l.entries().get(4).nbt()) && l.entries().get(3).id().equals("minecraft:enchanted_book"),
                "Sharpness V and VI are two items with their own data");
        l.tab(ItemExportList.OTHER_TAB, List.of(new ItemStack(Items.APPLE)), null, true);
        h.assertTrue(l.tabs().size() == 4 && l.tabs().get(3).getAsJsonObject().get("name").getAsString().equals("Other"), "Other comes last, with what is left");
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void data_goes_in_list_order_while_the_written_list_fits_and_the_rest_is_marked_big(GameTestHelper h) {
        ItemExportList l = new ItemExportList();
        int first = l.add(padded(400)), second = l.add(padded(401)), third = l.add(padded(402)), plain = l.add(new ItemStack(Items.STONE)),
                tooLong = l.add(padded(WebItemEdits.MAX_SNBT / 5 + 1));
        h.assertTrue(first != second && second != third && l.size() == 5, "five different items");
        h.assertTrue(l.entries().get(tooLong).nbt().length() > WebItemEdits.MAX_SNBT, "the last one's data is over the server's limit");
        long one = ItemExportList.bytes(l.entries().get(first).nbt());
        h.assertTrue(one > l.entries().get(first).nbt().length() * 3L / 2, "written, this data takes more bytes than characters (escaped quotes, UTF-8): " + one);
        List<String> names = List.of("Stone", "Stone", "Stone", "Stone", "Stone");
        List<List<String>> lines = List.of(List.of("A line"), List.of(), List.of(), List.of(), List.of());
        long reserve = 100;
        ItemExportList.Packed all = l.pack(names, lines, 10_000_000, reserve);
        h.assertTrue(all.big() == 1 && all.items().get(tooLong).getAsJsonObject().get("big").getAsBoolean() && !all.items().get(tooLong).getAsJsonObject().has("nbt"),
                "room for all: only the data over the server's limit is left out, marked big: " + all.big());
        long room = reserve + 2 + 5 * 60 + 2 * (one + 7) + 600; // room for the items, two of the three data and not the third
        ItemExportList.Packed p = l.pack(names, lines, room, reserve);
        JsonArray a = p.items();
        h.assertTrue(a.get(first).getAsJsonObject().has("nbt") && a.get(second).getAsJsonObject().has("nbt"), "data goes in list order (the creative tabs first) while it fits");
        h.assertTrue(!a.get(third).getAsJsonObject().has("nbt") && a.get(third).getAsJsonObject().get("big").getAsBoolean(), "past the room left: no data, marked big");
        h.assertTrue(!a.get(plain).getAsJsonObject().has("nbt") && !a.get(plain).getAsJsonObject().has("big"), "no data: neither");
        long written = ItemExportList.bytes(a) + reserve;
        h.assertTrue(written <= room && p.bytes() <= room, "the list as written stays within its room: " + written + " of " + room + " (counted " + p.bytes() + ")");
        h.assertTrue(a.get(0).getAsJsonObject().getAsJsonArray("lines").get(0).getAsString().equals("A line") && !p.linesLeftOut(), "the lines fit, so they stay");
        ItemExportList.Packed tight = l.pack(names, List.of(List.of("x".repeat(500)), List.of(), List.of(), List.of(), List.of()), reserve + 2 + 5 * 70 + 5 * 11, reserve);
        h.assertTrue(tight != null && tight.linesLeftOut() && !tight.items().get(0).getAsJsonObject().has("lines") && tight.big() == 4,
                "when the lines alone would not fit, they are all left out, and data that does not fit is marked big: " + (tight == null ? "null" : tight.big()));
        h.assertTrue(l.pack(names, lines, 50, reserve) == null, "not even the bare items fit: nothing, so the export says so instead of sending a list the panel refuses");
        h.assertTrue(ItemExportList.MAX_JSON_BYTES < 24 * 1024 * 1024, "the real room is under the panel's 24 MB for one file");
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void tooltip_lines_are_cleaned_for_the_panel(GameTestHelper h) {
        List<String> raw = new ArrayList<>(List.of("Enchanted Book", "\u00a77Sharpness V", "  ", "\u00a7oHold \u00a7eShift\u00a7r for more", "a\tb", "end \u00a7", "\u00a7\nnext"));
        List<String> clean = ItemExportList.cleanLines(raw);
        h.assertTrue(clean.equals(List.of("Sharpness V", "Hold Shift for more", "a b", "end", "next")),
                "the name left out, colours taken off (also a lone one at the end or before a line break), blank lines dropped, control characters made spaces: " + clean);
        List<String> many = new ArrayList<>(List.of("Name"));
        for (int i = 0; i < 10; i++) {
            many.add("line " + i);
        }
        h.assertTrue(ItemExportList.cleanLines(many).size() == ItemExportList.MAX_LINES, "at most six lines");
        String cut = ItemExportList.cleanLines(List.of("Name", "z".repeat(300))).get(0);
        h.assertTrue(cut.length() == ItemExportList.MAX_LINE && cut.endsWith("\u2026"), "a long line is cut with an ellipsis: " + cut.length());
        String emoji = ItemExportList.cleanLines(List.of("Name", "z".repeat(117) + "\ud83d\ude00" + "z".repeat(50))).get(0);
        h.assertTrue(!Character.isHighSurrogate(emoji.charAt(emoji.length() - 2)) && emoji.endsWith("\u2026"), "never cut inside a character: " + emoji.length());
        h.assertTrue(ItemExportList.cleanLines(null).isEmpty() && ItemExportList.cleanLines(List.of("Only the name")).isEmpty(), "nothing: no lines");
        ItemExportList l = new ItemExportList();
        l.add(PotionUtils.setPotion(new ItemStack(Items.POTION), Potions.SWIFTNESS));
        l.add(new ItemStack(Items.APPLE));
        JsonArray a = l.pack(List.of("Potion of Swiftness", "Apple"), List.of(List.of("Speed (03:00)"), List.of()), 1_000_000, 0).items();
        JsonObject o = a.get(0).getAsJsonObject();
        h.assertTrue(o.getAsJsonArray("lines").size() == 1 && o.get("v").getAsString().equals("minecraft:swiftness") && o.get("name").getAsString().equals("Potion of Swiftness") && o.has("nbt"),
                "lines, the potion, the name and the data go with the item: " + o);
        h.assertTrue(!a.get(1).getAsJsonObject().has("lines"), "no lines: the field is left out");
        h.succeed();
    }
}
