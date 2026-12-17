package com.mrgregles.bsp_server_utilities.web;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mrgregles.bsp_server_utilities.access.Staff;
import com.mrgregles.bsp_server_utilities.afk.AfkService;
import com.mrgregles.bsp_server_utilities.compat.BspCore;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;

import java.util.Collection;

/**
 * What one game server tells the staff web panel every few seconds (owner decisions D251 to D253): each player online
 * here, where they are, what is above their hotbar (health, armour, hunger, XP, air), their potion effects, how long they
 * have been AFK, their ping, game mode, staff role and BSP-Core team. The JSON is the contract with the panel, documented
 * in docs/API.md ("Staff web panel"); version {@link #VERSION} changes only when a field changes meaning or goes away.
 *
 * <p>Built on the server thread (the players are read there), as plain numbers and strings: no inventories, nothing
 * that walks the world.
 */
public final class WebSnapshot {
    public static final int VERSION = 1;

    private WebSnapshot() {
    }

    /** The whole snapshot for this server. */
    public static JsonObject build(MinecraftServer server, String serverId, Collection<ServerPlayer> players, long nowMs) {
        JsonObject o = new JsonObject();
        o.addProperty("v", VERSION);
        o.addProperty("server", serverId);
        o.addProperty("at", nowMs);
        o.addProperty("mspt", round1(server.getAverageTickTime()));
        o.addProperty("max", server.getMaxPlayers());
        String addr = address(System.getenv("SERVER_IP"), System.getenv("SERVER_PORT"), server.getLocalIp(), server.getPort());
        if (!addr.isEmpty()) {
            o.addProperty("addr", addr); // where the panel checks this server's port when it goes quiet (SU-169, D832)
        }
        com.mrgregles.bsp_server_utilities.compat.InventorySync.Graves graves = com.mrgregles.bsp_server_utilities.compat.InventorySync.graves();
        o.addProperty("graves", graves != null); // where the panel asks about graves (audit)
        o.addProperty("allGraves", graves != null && graves.listsAll()); // where the panel asks for the map's grave pins (SU-242): BSP-InventorySync 0.10.0
        o.addProperty("items", com.mrgregles.bsp_server_utilities.compat.InventorySync.items() != null); // where the panel reads items (SU-39)
        com.mrgregles.bsp_server_utilities.compat.BspTeleport.Api tp = com.mrgregles.bsp_server_utilities.compat.BspTeleport.api();
        o.addProperty("tp", tp != null); // where the panel moves players (SU-43)
        if (tp != null) {
            o.addProperty("tpName", tp.serverName()); // the name BSP-Teleport and the proxy know this server by
        }
        WebMarket.addTo(o); // the market and the lottery's phase (SU-50)
        WebTotems.addTo(o); // where the panel reads BSP-Core's board (SU-96)
        WebTalk.addTo(o); // which servers take private staff messages from the panel (SU-109)
        WebRegions.addTo(o); // which servers answer for their regions, and when they last changed (SU-158)
        WebShops.addTo(server, o); // which servers answer for the shops, and when shops and their own stalls last changed (SU-165)
        WebKits.addTo(server, o); // which servers answer for the kits, whether kits are on here, and when a kit last changed (SU-171)
        WebArenas.addTo(server, o); // this server's arenas in a few numbers, its next starts, and when an arena or raid kit last changed (SU-186)
        o.addProperty("modList", WebMods.written()); // this start's mod list is in web_mods, for the MODS tab (SU-246)
        WebMaintenance.addTo(o); // a maintenance countdown running here, and when it ends (SU-246, D1048)
        JsonArray list = new JsonArray();
        for (ServerPlayer p : players) {
            list.add(player(server, p));
        }
        o.add("players", list);
        return o;
    }

    /**
     * This server's address for the panel's port check (SU-169, D832): Pterodactyl's {@code SERVER_IP} and
     * {@code SERVER_PORT} first, else the server's own {@code server-ip} and port; "" when neither names a host (blank or
     * an any-address such as 0.0.0.0, which says where the server listens, not where it is reached, or a loopback address) with a
     * port of 1 to 65535 ({@code SERVER_PORT} unset: the server's own port).
     * An IPv6 host is put in brackets.
     */
    public static String address(@org.jetbrains.annotations.Nullable String envIp, @org.jetbrains.annotations.Nullable String envPort, @org.jetbrains.annotations.Nullable String ownIp, int ownPort) {
        int port = -1;
        try {
            port = envPort == null ? -1 : Integer.parseInt(envPort.trim());
        } catch (NumberFormatException e) {
            port = -1;
        }
        String a = hostPort(envIp, port > 0 ? port : ownPort); // SERVER_PORT unset: the port the server listens on (audit)
        return a.isEmpty() ? hostPort(ownIp, ownPort) : a;
    }

    private static String hostPort(@org.jetbrains.annotations.Nullable String ip, int port) {
        String h = ip == null ? "" : ip.trim();
        if (h.startsWith("[") && h.endsWith("]")) {
            h = h.substring(1, h.length() - 1);
        }
        String low = h.toLowerCase(java.util.Locale.ROOT);
        long colons = h.chars().filter(c -> c == ':').count();
        if (h.isEmpty() || port < 1 || port > 65535 || colons == 1 // "host:port" in the host: not a host (audit)
                || low.equals("0.0.0.0") || low.equals("::") || low.equals("0:0:0:0:0:0:0:0") // where it listens, not where it is reached
                || low.equals("localhost") || low.startsWith("127.") || low.equals("::1") || low.equals("0:0:0:0:0:0:0:1") // only this machine (audit)
                || !h.matches("[A-Za-z0-9.:\\-]{1,253}")) {
            return "";
        }
        return (colons >= 2 ? "[" + h + "]" : h) + ":" + port;
    }

    /** One player's entry. */
    public static JsonObject player(MinecraftServer server, ServerPlayer p) {
        JsonObject o = new JsonObject();
        o.addProperty("id", p.getUUID().toString());
        o.addProperty("name", p.getGameProfile().getName());
        o.addProperty("dim", p.level().dimension().location().toString());
        o.addProperty("x", round1(p.getX()));
        o.addProperty("y", round1(p.getY()));
        o.addProperty("z", round1(p.getZ()));
        o.addProperty("yaw", Math.round(p.getYRot()));
        o.addProperty("mode", p.gameMode.getGameModeForPlayer().getName());
        o.addProperty("hp", round1(p.getHealth()));
        o.addProperty("maxHp", round1(p.getMaxHealth()));
        o.addProperty("armor", p.getArmorValue());
        o.addProperty("food", p.getFoodData().getFoodLevel());
        o.addProperty("sat", round1(p.getFoodData().getSaturationLevel()));
        o.addProperty("level", p.experienceLevel);
        o.addProperty("xp", Math.round(p.experienceProgress * 100) / 100.0);
        o.addProperty("air", Math.max(0, p.getAirSupply()));
        o.addProperty("maxAir", p.getMaxAirSupply());
        JsonArray effects = new JsonArray();
        for (MobEffectInstance e : p.getActiveEffects()) {
            JsonObject fx = new JsonObject();
            ResourceLocation id = BuiltInRegistries.MOB_EFFECT.getKey(e.getEffect());
            fx.addProperty("id", id == null ? "unknown" : id.toString());
            fx.addProperty("amp", e.getAmplifier());
            fx.addProperty("sec", e.isInfiniteDuration() ? -1 : e.getDuration() / 20);
            effects.add(fx);
        }
        o.add("effects", effects);
        o.addProperty("skin", skinUrl(p.getGameProfile()));
        o.addProperty("afkMs", AfkService.afkForMs(p.getUUID()));
        o.addProperty("ping", p.latency);
        if (com.mrgregles.bsp_server_utilities.compat.InventorySync.isSyncing(p.getUUID())) {
            o.addProperty("arriving", true); // their data is still arriving here: no teleport yet (D366)
        }
        Staff.roleOf(p).ifPresentOrElse(r -> o.addProperty("role", r.label()), () -> o.add("role", null));
        BspCore.team(server, p.getUUID()).ifPresentOrElse(t -> {
            JsonObject team = new JsonObject();
            team.addProperty("id", t.id().toString());
            team.addProperty("name", t.name());
            team.addProperty("colour", String.format("#%06X", t.colour() & 0xFFFFFF));
            o.add("team", team);
        }, () -> o.add("team", null));
        return o;
    }

    /**
     * The player's skin texture address from their profile's {@code textures} property (Mojang's
     * {@code textures.minecraft.net} only), so the panel can draw their head; null when there is none (an offline-mode
     * profile) or it points anywhere else.
     */
    @org.jetbrains.annotations.Nullable
    public static String skinUrl(com.mojang.authlib.GameProfile profile) {
        try {
            for (com.mojang.authlib.properties.Property prop : profile.getProperties().get("textures")) {
                String json = new String(java.util.Base64.getDecoder().decode(prop.getValue()), java.nio.charset.StandardCharsets.UTF_8);
                JsonObject t = com.google.gson.JsonParser.parseString(json).getAsJsonObject().getAsJsonObject("textures");
                if (t == null || !t.has("SKIN")) {
                    continue;
                }
                String url = t.getAsJsonObject("SKIN").get("url").getAsString();
                java.net.URI u = java.net.URI.create(url);
                if (("http".equals(u.getScheme()) || "https".equals(u.getScheme())) && "textures.minecraft.net".equals(u.getHost())
                        && u.getRawPath() != null && u.getRawPath().matches("/texture/[0-9a-fA-F]{20,80}") && u.getRawQuery() == null) {
                    return "https://textures.minecraft.net" + u.getRawPath();
                }
            }
        } catch (RuntimeException ignored) {
            // a property we cannot read: no head
        }
        return null;
    }

    private static double round1(double v) {
        return Math.round(v * 10) / 10.0;
    }
}
