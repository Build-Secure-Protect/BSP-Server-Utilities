package com.mrgregles.bsp_staff_panel;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mrgregles.bsp_staff_panel.web.MapLive;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The map's live data (SU-46): map ids from a server and dimension, every player on every map but shown only on their
 * own (BlueMap's {@code foreign}), names that are not plain left out, warps and spawns as pins on their own map with
 * labels made safe; graves standing in the world as their own pins (SU-243), labelled with the owner and the age.
 */
class MapLiveTest {
    @Test
    void map_ids_name_the_server_and_dimension() {
        assertEquals("frostwarf__overworld", MapLive.mapId("Frostwarf", "minecraft:overworld"));
        assertEquals("bsp_spawn__nether", MapLive.mapId("BSP-Spawn", "minecraft:the_nether"));
        assertEquals("moongrove__end", MapLive.mapId("Moongrove", "minecraft:the_end"));
        assertEquals("stormfall__allthemodium_mining", MapLive.mapId("Stormfall", "allthemodium:mining"));
        assertEquals("unknown__unknown", MapLive.mapId("", null));
    }

    @Test
    void every_player_is_on_every_map_but_foreign_off_their_own() {
        JsonArray feed = JsonParser.parseString("[{\"id\":\"11111111-2222-3333-4444-555555555555\",\"name\":\"Vexa\",\"server\":\"Moongrove\",\"dim\":\"minecraft:overworld\",\"x\":-2210.5,\"y\":12,\"z\":905,\"yaw\":90},"
                + "{\"id\":\"21111111-2222-3333-4444-555555555555\",\"name\":\"Mossy_Fen\",\"server\":\"Frostwarf\",\"dim\":\"minecraft:the_nether\",\"x\":176,\"y\":33,\"z\":-49,\"yaw\":-45},"
                + "{\"id\":\"31111111-2222-3333-4444-555555555555\",\"name\":\"<img src=x>\",\"server\":\"Moongrove\",\"dim\":\"minecraft:overworld\"},"
                + "{\"id\":\"not-a-uuid\",\"name\":\"Pixl\",\"server\":\"Moongrove\",\"dim\":\"minecraft:overworld\"}]").getAsJsonArray();
        JsonArray on = MapLive.players(feed, "moongrove__overworld").getAsJsonArray("players");
        assertEquals(2, on.size(), "names that are not plain, and ids that are not ids, are left out (the page puts names in as markup)");
        JsonArray bedrock = JsonParser.parseString("[{\"id\":\"41111111-2222-3333-4444-555555555555\",\"name\":\".Steve_BE\",\"server\":\"Moongrove\",\"dim\":\"minecraft:overworld\"}]").getAsJsonArray();
        assertEquals(1, MapLive.players(bedrock, "moongrove__overworld").getAsJsonArray("players").size(), "a Bedrock name (\".\" first) is plain enough");
        JsonObject vexa = on.get(0).getAsJsonObject(), mossy = on.get(1).getAsJsonObject();
        assertFalse(vexa.get("foreign").getAsBoolean(), "on her own map");
        assertEquals(-2210.5, vexa.getAsJsonObject("position").get("x").getAsDouble());
        assertEquals(12, vexa.getAsJsonObject("position").get("y").getAsDouble(), "at the feet: BlueMap's page lifts the head itself");
        assertEquals(90, vexa.getAsJsonObject("rotation").get("yaw").getAsDouble());
        assertTrue(mossy.get("foreign").getAsBoolean(), "on another server and dimension: listed, hidden there");
        assertFalse(MapLive.players(feed, "frostwarf__nether").getAsJsonArray("players").get(1).getAsJsonObject().get("foreign").getAsBoolean());
    }

    @Test
    void warps_and_spawns_are_pins_on_their_own_map_with_safe_labels() {
        JsonObject places = JsonParser.parseString("{\"warps\":[{\"name\":\"my-shop\",\"server\":\"moongrove-tp\",\"world\":\"minecraft:overworld\",\"x\":0,\"y\":0,\"z\":0,\"restricted\":null,\"portal\":null},"
                + "{\"name\":\"my_shop\",\"server\":\"moongrove-tp\",\"world\":\"minecraft:overworld\",\"x\":0,\"y\":0,\"z\":0},"
                + "{\"name\":\"grove\",\"server\":\"moongrove-tp\",\"world\":\"minecraft:overworld\",\"x\":-2120,\"y\":70,\"z\":840,\"restricted\":true,\"portal\":false},"
                + "{\"name\":\"<b>hub</b>\",\"server\":\"moongrove-tp\",\"world\":\"minecraft:overworld\",\"x\":1,\"y\":2,\"z\":3,\"restricted\":false,\"portal\":true},"
                + "{\"name\":\"mine\",\"server\":\"Frostwarf\",\"world\":\"minecraft:overworld\",\"x\":1500,\"y\":40,\"z\":-600}],"
                + "\"spawns\":[{\"server\":\"Moongrove\",\"world\":\"minecraft:overworld\",\"x\":-2300.5,\"y\":64,\"z\":962.5},{\"server\":\"Moongrove\",\"world\":\"minecraft:the_nether\",\"x\":0,\"y\":64,\"z\":0}]}").getAsJsonObject();
        JsonObject m = MapLive.markers(places, n -> n.equals("moongrove-tp") ? "Moongrove" : n, "moongrove__overworld");
        JsonObject warps = m.getAsJsonObject("bsp-warps").getAsJsonObject("markers");
        assertEquals(3, warps.size(), "only this map's warps, two names alike kept apart, null fields read as false (audit): " + warps);
        JsonObject grove = warps.entrySet().stream().filter(e -> e.getValue().getAsJsonObject().get("label").getAsString().equals("grove")).findFirst().orElseThrow().getValue().getAsJsonObject();
        assertEquals("poi", grove.get("type").getAsString());
        assertTrue(grove.has("classes") && grove.get("classes").isJsonArray(), "BlueMap's page refuses a pin without its classes list (seen in the browser)");
        assertEquals(-2120, grove.getAsJsonObject("position").get("x").getAsInt());
        assertTrue(grove.get("detail").getAsString().contains("restricted") && grove.get("detail").getAsString().contains("Moongrove"), "by the panel's server name");
        JsonObject portals = m.getAsJsonObject("bsp-portal-warps");
        assertTrue(portals.get("defaultHidden").getAsBoolean(), "portal warps folded away at first (D344)");
        JsonObject hub = portals.getAsJsonObject("markers").entrySet().iterator().next().getValue().getAsJsonObject();
        assertEquals("<b>hub</b>", hub.get("label").getAsString(), "the label as written: BlueMap shows it as text");
        assertFalse(hub.get("detail").getAsString().contains("<b>hub"), "the detail goes in as markup: the name escaped there (audit): " + hub.get("detail"));
        assertTrue(hub.get("detail").getAsString().contains("&lt;b&gt;hub"));
        assertEquals(1, m.getAsJsonObject("bsp-spawns").getAsJsonObject("markers").size(), "the overworld spawn only");
        assertEquals(0, MapLive.markers(null, n -> n, "x_overworld").getAsJsonObject("bsp-warps").getAsJsonObject("markers").size(), "no places: empty sets");
    }

    @Test
    void graves_are_pins_on_their_own_map_with_the_owner_and_age_under_them_and_the_box_s_lines() {
        long now = 1_800_000_000_000L;
        JsonArray graves = JsonParser.parseString("["
                + "{\"owner\":\"0A0A0A0A-1111-2222-3333-444444444444\",\"ownerName\":\"Vexa\",\"shortId\":\"a3c09e71\",\"serverId\":\"Moongrove\",\"dimension\":\"minecraft:overworld\",\"x\":-2244,\"y\":58,\"z\":936,\"diedAt\":" + (now - 7_200_000L) + ",\"stacks\":14,\"xp\":35},"
                + "{\"owner\":\"0b\",\"ownerName\":\"<i>Kes</i>\",\"shortId\":\"5d2b8f10\",\"serverId\":\"MOONGROVE\",\"dimension\":\"minecraft:overworld\",\"x\":1,\"y\":2,\"z\":3,\"diedAt\":" + (now + 30_000L) + ",\"stacks\":1,\"xp\":7},"
                + "{\"owner\":\"0c\",\"ownerName\":\"\",\"shortId\":\"0f8a6c55\",\"serverId\":\"Moongrove\",\"dimension\":\"minecraft:overworld\",\"x\":5,\"y\":6,\"z\":7,\"diedAt\":" + (now - 3 * 86_400_000L) + ",\"stacks\":2,\"xp\":0},"
                + "{\"owner\":\"0d\",\"ownerName\":\"Vexa\",\"shortId\":\"b71e04d9\",\"serverId\":\"Moongrove\",\"dimension\":\"minecraft:the_nether\",\"x\":112,\"y\":31,\"z\":-40,\"diedAt\":" + now + ",\"stacks\":6,\"xp\":5},"
                + "{\"owner\":\"0e\",\"ownerName\":\"Pixl\",\"shortId\":\"c41f7a02\",\"serverId\":\"Stormfall\",\"dimension\":\"minecraft:overworld\",\"x\":0,\"y\":0,\"z\":0,\"diedAt\":" + now + ",\"stacks\":1,\"xp\":1},"
                + "{\"owner\":\"0f\",\"ownerName\":\"Twin\",\"shortId\":\"5d2b8f10\",\"serverId\":\"Moongrove\",\"dimension\":\"minecraft:overworld\",\"x\":9,\"y\":9,\"z\":9,\"diedAt\":" + now + ",\"stacks\":1,\"xp\":0},"
                + "\"odd\"]").getAsJsonArray();
        JsonObject m = MapLive.markers(null, graves, now, n -> n, "moongrove__overworld");
        JsonObject set = m.getAsJsonObject("bsp-graves");
        assertFalse(set.get("defaultHidden").getAsBoolean(), "graves shown at first (D1037)");
        JsonObject pins = set.getAsJsonObject("markers");
        assertEquals(4, pins.size(), "only this map's graves (its server in any case, its dimension), the odd entry skipped, a key twice kept apart: " + pins.keySet());
        assertTrue(pins.has("grave-a3c09e71-0a0a0a0a-1111-2222-3333-444444444444"), "a grave's key is its own, the owner's id last (D1035), never its place in the list (audit): " + pins.keySet());
        assertTrue(pins.has("grave-5d2b8f10") && pins.has("grave-5d2b8f10-2"), "an owner that is not an id: left out of the key; the same key again: -2");
        JsonObject vexa = pins.getAsJsonObject("grave-a3c09e71-0a0a0a0a-1111-2222-3333-444444444444");
        assertEquals("Vexa · 2 h", vexa.get("detail").getAsString(), "under the pin, as BlueMap writes the detail there: the owner and the age (D1036, audit)");
        assertEquals("Vexa's grave\nMoongrove · -2244, 58, 936\n2 hours ago · 14 stacks · 35 XP · in the world", vexa.get("label").getAsString(),
                "the box's lines as D395 R1 drew them, the XP as the Graves page shows it");
        assertEquals("/static/map-grave.svg", vexa.get("icon").getAsString());
        assertTrue(vexa.getAsJsonArray("classes").toString().contains("bsp-grave"), vexa.toString());
        assertEquals(936, vexa.getAsJsonObject("position").get("z").getAsInt());
        JsonObject kes = pins.getAsJsonObject("grave-5d2b8f10");
        assertEquals("&lt;i&gt;Kes&lt;/i&gt; · 1 min", kes.get("detail").getAsString(), "the detail is markup: escaped; a death in the future reads as a minute (clocks differ)");
        assertTrue(kes.get("label").getAsString().startsWith("<i>Kes</i>'s grave\n") && kes.get("label").getAsString().endsWith("1 minute ago · 1 stack · 7 XP · in the world"), "the label is text: as written");
        JsonObject nobody = pins.getAsJsonObject("grave-0f8a6c55");
        assertEquals("Someone · 3 d", nobody.get("detail").getAsString(), "no name known: never blank");
        assertTrue(nobody.get("label").getAsString().endsWith("3 days ago · 2 stacks · in the world"), "no XP: left out");
        assertEquals(1, MapLive.markers(null, graves, now, n -> n, "moongrove__nether").getAsJsonObject("bsp-graves").getAsJsonObject("markers").size(), "the Nether's own");
        assertEquals(0, MapLive.markers(null, null, now, n -> n, "moongrove__overworld").getAsJsonObject("bsp-graves").getAsJsonObject("markers").size(), "no graves read: an empty set");
        assertTrue(MapLive.markers(null, n -> n, "x_overworld").has("bsp-graves"), "the set is always there for the page's switch");
    }

    @Test
    void ages_round_as_the_graves_page_rounds_them() {
        long min = 60_000L, h = 60 * min;
        JsonObject[] seen = new JsonObject[1];
        java.util.function.LongFunction<String> under = (ago) -> {
            JsonArray one = JsonParser.parseString("[{\"ownerName\":\"Vexa\",\"shortId\":\"a\",\"serverId\":\"S\",\"dimension\":\"overworld\",\"diedAt\":0,\"stacks\":1,\"xp\":0}]").getAsJsonArray();
            seen[0] = MapLive.markers(null, one, ago, n -> n, "s__overworld").getAsJsonObject("bsp-graves").getAsJsonObject("markers").getAsJsonObject("grave-a");
            return seen[0].get("detail").getAsString().substring("Vexa · ".length());
        };
        java.util.function.Supplier<String> line = () -> seen[0].get("label").getAsString().split("\n")[2].split(" · ")[0];
        assertEquals("1 min", under.apply(10_000L), "under a minute: 1 min");
        assertEquals("1 minute ago", line.get());
        assertEquals("59 min", under.apply(59 * min + 29_000L));
        assertEquals("1 h", under.apply(59 * min + 31_000L), "rounded, as the Graves page: 59.5 minutes is an hour");
        assertEquals("1 hour ago", line.get());
        assertEquals("2 h", under.apply(110 * min), "1 h 50 min is 2 h, as on the Graves page (audit)");
        assertEquals("47 h", under.apply(47 * h), "hours up to two days");
        assertEquals("47 hours ago", line.get());
        assertEquals("2 d", under.apply(48 * h));
        assertEquals("2 days ago", line.get());
    }
}
