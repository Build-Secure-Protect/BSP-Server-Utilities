package com.mrgregles.bsp_server_utilities.client;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexSorting;
import com.mrgregles.bsp_server_utilities.BSPServerUtilities;
import com.mrgregles.bsp_server_utilities.network.IconsBeginPacket;
import com.mrgregles.bsp_server_utilities.network.IconsPartPacket;
import com.mrgregles.bsp_server_utilities.network.ServerUtilsNetwork;
import com.mrgregles.bsp_server_utilities.web.ItemExportList;
import com.mrgregles.bsp_server_utilities.web.WebItemsUpload;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * The item pictures for the staff web panel, drawn by an admin's own game (SU-41; D271, D340, D373). Asked by the server
 * after {@code /su icons}: every item of every creative tab, then everything JEI and EMI list that no creative tab has
 * (SU-258, D1083 to D1085; hidden ones too), then every other item under "Other", drawn at 32 pixels into sheets of
 * 64 x 64, a few hundred a frame so the game keeps running; then a zip of {@code items.json} (each item's id, tags, English
 * name, tooltip lines and tab; see {@link ItemExportList}), {@code names.json} (English for item keys, enchantments and
 * effects) and {@code sheet<n>.png}, sent back in pieces of {@link WebItemsUpload#PIECE} bytes a few a tick. Progress shows
 * on the action bar.
 */
@Mod.EventBusSubscriber(modid = BSPServerUtilities.MODID, value = Dist.CLIENT)
public final class IconExport {
    public static final int CELL = 32, SHEET = 2048, PER_ROW = SHEET / CELL, PER_SHEET = PER_ROW * PER_ROW, PER_FRAME = 256, PIECES_PER_TICK = 3;
    private static final Gson GSON = ItemExportList.GSON;

    private static final class Job {
        final String ticket;
        final ItemExportList list = new ItemExportList();
        final List<ItemExportList.Entry> entries = list.entries();
        final List<List<String>> lines = new ArrayList<>();
        final List<byte[]> sheets = new ArrayList<>();
        int drawn;
        @Nullable
        TextureTarget target;
        @Nullable
        byte[] zip;
        int sent;

        Job(String ticket) {
            this.ticket = ticket;
        }
    }

    @Nullable
    private static Job job;

    private IconExport() {
    }

    private static void say(String key, String fallback, boolean bar, Object... args) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.player.displayClientMessage(Component.translatableWithFallback("message.bsp_server_utilities.icons." + key, fallback, args).withStyle(ChatFormatting.GOLD), bar);
        }
    }

    /** The server asked (after {@code /su icons}): collect the items now, draw them over the next frames. */
    public static void start(String ticket) {
        if (job != null) {
            say("busy", "The item pictures are already being made.", false);
            return;
        }
        try {
            Job j = new Job(ticket);
            int extra = collect(j);
            job = j;
            say("sources", "Items to draw: %s, %s of them from JEI and EMI that no creative tab has.", false, j.entries.size(), extra);
            say("drawing", "Drawing item pictures: %s / %s", false, 0, j.entries.size());
        } catch (RuntimeException e) {
            BSPServerUtilities.LOGGER.warn("Item pictures for the staff panel: {}", e.toString());
            say("failed", "The item pictures could not be drawn: %s", false, e.toString());
        }
    }

    /** Fills the job's list; answers how many items JEI and EMI added that no creative tab has. */
    private static int collect(Job j) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            throw new IllegalStateException("not in a world");
        }
        CreativeModeTabs.tryRebuildTabContents(mc.player.connection.enabledFeatures(), true, mc.level.registryAccess());
        ItemExportList list = j.list;
        for (CreativeModeTab tab : CreativeModeTabs.tabs()) {
            if (tab.getType() == CreativeModeTab.Type.CATEGORY) {
                list.tab(tab.getDisplayName().getString(), tab.getDisplayItems(), tab.getIconItem(), false);
            }
        }
        List<ItemStack> more = new ArrayList<>();
        if (ModList.get().isLoaded("jei")) {
            try {
                List<ItemStack> jei = com.mrgregles.bsp_server_utilities.compat.jei.JeiItems.all();
                if (jei == null) {
                    say("jei_wait", "JEI has not finished loading: its extra items are left out. Run /su icons again in a minute.", false);
                } else {
                    more.addAll(jei);
                }
            } catch (RuntimeException | LinkageError e) {
                BSPServerUtilities.LOGGER.warn("Item pictures: JEI's item list could not be read: {}", e.toString());
                say("list_failed", "%s's item list could not be read, so its extra items are left out: the game log says why.", false, "JEI");
            }
        }
        if (ModList.get().isLoaded("emi")) {
            try {
                List<ItemStack> emi = com.mrgregles.bsp_server_utilities.compat.emi.EmiItems.all();
                if (emi == null) {
                    say("emi_wait", "EMI has not finished loading: its extra items are left out. Run /su icons again in a minute.", false);
                } else {
                    more.addAll(emi);
                }
            } catch (RuntimeException | LinkageError e) {
                BSPServerUtilities.LOGGER.warn("Item pictures: EMI's item list could not be read: {}", e.toString());
                say("list_failed", "%s's item list could not be read, so its extra items are left out: the game log says why.", false, "EMI");
            }
        }
        int before = list.size();
        list.tab(ItemExportList.JEI_EMI_TAB, more, null, true);
        int extra = list.size() - before;
        List<ItemStack> other = new ArrayList<>(CreativeModeTabs.searchTab().getDisplayItems()); // the search tab's extras, then every item in no tab
        for (Item it : ForgeRegistries.ITEMS) {
            other.add(new ItemStack(it));
        }
        list.tab(ItemExportList.OTHER_TAB, other, null, true);
        return extra;
    }

    /** An item's tooltip lines for the panel (the name left out), or none when its tooltip cannot be made. */
    private static List<String> tooltip(ItemStack st) {
        try {
            List<Component> l = st.getTooltipLines(Minecraft.getInstance().player, TooltipFlag.Default.NORMAL);
            List<String> raw = new ArrayList<>(l.size());
            for (Component c : l) {
                raw.add(c.getString());
            }
            return ItemExportList.cleanLines(raw);
        } catch (RuntimeException | LinkageError | StackOverflowError e) { // a mod's tooltip that fails (a missing optional class, a loop): no lines
            return List.of();
        }
    }

    @SubscribeEvent
    public static void onRender(TickEvent.RenderTickEvent e) {
        Job j = job;
        if (e.phase != TickEvent.Phase.END || j == null || j.zip != null) {
            return;
        }
        if (Minecraft.getInstance().getConnection() == null) {
            stop(j); // left the server while drawing: nothing to send it to (audit)
            return;
        }
        try {
            drawSome(j);
            if (j.drawn >= j.entries.size()) {
                finishSheet(j);
                pack(j);
            }
        } catch (Exception | LinkageError | StackOverflowError x) {
            stop(j);
            BSPServerUtilities.LOGGER.warn("Item pictures for the staff panel: {}", x.toString());
            say("failed", "The item pictures could not be drawn: %s", false, x.toString());
        }
    }

    private static void drawSome(Job j) {
        Minecraft mc = Minecraft.getInstance();
        if (j.target == null) {
            j.target = new TextureTarget(SHEET, SHEET, true, Minecraft.ON_OSX);
            j.target.setClearColor(0, 0, 0, 0);
            j.target.clear(Minecraft.ON_OSX);
        }
        int end = Math.min(j.entries.size(), j.drawn + PER_FRAME);
        end = Math.min(end, (j.drawn / PER_SHEET + 1) * PER_SHEET); // never past this sheet
        for (int i = j.drawn; i < end; i++) { // this frame's tooltip lines, before the drawing state is set up
            if (j.lines.size() == i) {
                j.lines.add(tooltip(j.entries.get(i).stack()));
            }
        }
        j.target.bindWrite(true);
        RenderSystem.backupProjectionMatrix();
        RenderSystem.setProjectionMatrix(new Matrix4f().setOrtho(0, SHEET, SHEET, 0, 1000, 21000), VertexSorting.ORTHOGRAPHIC_Z);
        PoseStack mv = RenderSystem.getModelViewStack();
        mv.pushPose();
        mv.setIdentity();
        mv.translate(0, 0, -11000);
        RenderSystem.applyModelViewMatrix();
        Lighting.setupFor3DItems();
        try {
            GuiGraphics g = new GuiGraphics(mc, mc.renderBuffers().bufferSource());
            g.pose().scale(CELL / 16f, CELL / 16f, 1f);
            for (int i = j.drawn; i < end; i++) {
                int cell = i % PER_SHEET;
                try {
                    g.renderItem(j.entries.get(i).stack(), (cell % PER_ROW) * 16, (cell / PER_ROW) * 16);
                } catch (RuntimeException | LinkageError | StackOverflowError bad) {
                    // an item that cannot draw itself stays empty; the panel shows its letters
                }
            }
            g.flush();
        } finally {
            mv.popPose();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.restoreProjectionMatrix();
            mc.getMainRenderTarget().bindWrite(true);
        }
        j.drawn = end;
        if (j.drawn % PER_SHEET == 0 && j.drawn < j.entries.size()) {
            finishSheet(j);
        }
        say("drawing", "Drawing item pictures: %s / %s", true, j.drawn, j.entries.size());
    }

    /** The sheet so far as a PNG (cut to the rows used), and the target cleared for the next. */
    private static void finishSheet(Job j) throws RuntimeException {
        TextureTarget t = j.target;
        if (t == null) {
            return;
        }
        int onSheet = j.drawn - j.sheets.size() * PER_SHEET;
        if (onSheet <= 0) {
            return;
        }
        int rows = (onSheet + PER_ROW - 1) / PER_ROW;
        try (NativeImage full = new NativeImage(SHEET, SHEET, false); NativeImage cut = new NativeImage(SHEET, rows * CELL, false)) {
            RenderSystem.bindTexture(t.getColorTextureId());
            full.downloadTexture(0, false);
            full.flipY();
            full.copyRect(cut, 0, 0, 0, 0, SHEET, rows * CELL, false, false);
            j.sheets.add(cut.asByteArray());
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
        t.clear(Minecraft.ON_OSX);
    }

    private static void pack(Job j) throws java.io.IOException {
        stopTarget(j);
        JsonObject items = new JsonObject();
        items.addProperty("cell", CELL);
        items.addProperty("perRow", PER_ROW);
        items.addProperty("perSheet", PER_SHEET);
        Minecraft mc = Minecraft.getInstance();
        items.addProperty("by", mc.player == null ? "" : mc.player.getGameProfile().getName());
        items.addProperty("mods", ModList.get().size());
        items.add("tabs", j.list.tabs());
        List<String> itemNames = new ArrayList<>(j.entries.size());
        for (ItemExportList.Entry en : j.entries) {
            String n;
            try {
                n = en.stack().getHoverName().getString();
            } catch (RuntimeException | LinkageError | StackOverflowError e) {
                n = en.id();
            }
            itemNames.add(n);
        }
        // the list within what the panel reads (SU-258 audit): each item's data while it fits, the rest marked big
        ItemExportList.Packed packed = j.list.pack(itemNames, j.lines, ItemExportList.MAX_JSON_BYTES, ItemExportList.bytes(items) + 16);
        if (packed == null) {
            stop(j);
            say("failed", "The item pictures could not be drawn: %s", false, "too many items for the staff panel's list (" + j.entries.size() + ")");
            return;
        }
        items.add("items", packed.items());
        if (packed.big() > 0) {
            say("big", "%s items have more data than the staff panel can carry: it shows them but cannot add them with their data.", false, packed.big());
        }
        if (packed.linesLeftOut()) {
            say("no_lines", "The items' tooltip lines were left out to keep the list small enough for the staff panel.", false);
        }
        JsonObject names = new JsonObject(), keys = new JsonObject(), ench = new JsonObject(), fx = new JsonObject();
        for (Item it : ForgeRegistries.ITEMS) {
            ItemStack st = new ItemStack(it);
            keys.addProperty(st.getDescriptionId(), st.getHoverName().getString());
        }
        j.entries.forEach(en -> keys.addProperty(en.stack().getDescriptionId(), Component.translatable(en.stack().getDescriptionId()).getString()));
        for (Map.Entry<net.minecraft.resources.ResourceKey<Enchantment>, Enchantment> en : ForgeRegistries.ENCHANTMENTS.getEntries()) {
            ench.addProperty(en.getKey().location().toString(), Component.translatable(en.getValue().getDescriptionId()).getString());
        }
        for (Map.Entry<net.minecraft.resources.ResourceKey<MobEffect>, MobEffect> en : ForgeRegistries.MOB_EFFECTS.getEntries()) {
            fx.addProperty(en.getKey().location().toString(), en.getValue().getDisplayName().getString());
        }
        names.add("keys", keys);
        names.add("ench", ench);
        names.add("effects", fx);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(out)) {
            z.putNextEntry(new ZipEntry("items.json"));
            z.write(GSON.toJson(items).getBytes(StandardCharsets.UTF_8));
            z.closeEntry();
            z.putNextEntry(new ZipEntry("names.json"));
            z.write(GSON.toJson(names).getBytes(StandardCharsets.UTF_8));
            z.closeEntry();
            for (int i = 0; i < j.sheets.size(); i++) {
                z.putNextEntry(new ZipEntry("sheet" + i + ".png"));
                z.write(j.sheets.get(i));
                z.closeEntry();
            }
        }
        j.sheets.clear();
        j.zip = out.toByteArray();
        if (j.zip.length > WebItemsUpload.MAX_SIZE) {
            stop(j);
            say("failed", "The item pictures could not be drawn: %s", false, "too big (" + j.zip.length / 1048576 + " MB)");
            return;
        }
        ServerUtilsNetwork.sendToServer(new IconsBeginPacket(j.ticket, j.zip.length, WebItemsUpload.sha256(j.zip), j.entries.size(), j.list.tabs().size(), ModList.get().size()));
        say("sending", "Sending to the staff panel: %s / %s pieces", false, 0, pieces(j));
    }

    private static int pieces(Job j) {
        return j.zip == null ? 0 : (j.zip.length + WebItemsUpload.PIECE - 1) / WebItemsUpload.PIECE;
    }

    @SubscribeEvent
    public static void onTick(TickEvent.ClientTickEvent e) {
        Job j = job;
        if (e.phase != TickEvent.Phase.END || j == null || j.zip == null) {
            return;
        }
        if (Minecraft.getInstance().getConnection() == null) {
            stop(j);
            return;
        }
        int total = pieces(j);
        for (int k = 0; k < PIECES_PER_TICK && j.sent < total; k++) {
            int from = j.sent * WebItemsUpload.PIECE;
            byte[] part = java.util.Arrays.copyOfRange(j.zip, from, Math.min(j.zip.length, from + WebItemsUpload.PIECE));
            ServerUtilsNetwork.sendToServer(new IconsPartPacket(j.ticket, j.sent, part));
            j.sent++;
        }
        say("sending", "Sending to the staff panel: %s / %s pieces", true, j.sent, total);
        if (j.sent >= total) {
            job = null; // the server says when it is stored
        }
    }

    private static void stopTarget(Job j) {
        if (j.target != null) {
            j.target.destroyBuffers();
            j.target = null;
        }
    }

    private static void stop(Job j) {
        stopTarget(j);
        if (job == j) {
            job = null;
        }
    }
}
