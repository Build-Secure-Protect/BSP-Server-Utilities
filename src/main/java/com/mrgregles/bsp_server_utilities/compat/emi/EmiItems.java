package com.mrgregles.bsp_server_utilities.compat.emi;

import dev.emi.emi.api.EmiApi;
import dev.emi.emi.api.stack.EmiStack;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * EMI's item list for the staff panel's item pictures (SU-258, D1083, D1084): its index as EMI builds it, which keeps the
 * stacks hidden in EMI's own settings (EMI leaves those out only when it shows the list) but not those a plugin or the
 * modpack removed. Read only once EMI says it has finished loading (checked against EMI 1.1.22: its reload runs on another
 * thread and fills the list in place), as a copy. Fluids and other stacks that are not items are left out. Loaded only when
 * EMI is installed, in the exporting admin's game.
 */
public final class EmiItems {
    private EmiItems() {
    }

    /** EMI's item stacks, or null when EMI has not finished loading its list yet. */
    @Nullable
    public static List<ItemStack> all() {
        if (!loaded()) {
            return null;
        }
        List<EmiStack> src;
        try {
            src = new ArrayList<>(EmiApi.getIndexStacks());
        } catch (java.util.ConcurrentModificationException | IndexOutOfBoundsException | java.util.NoSuchElementException e) {
            return null; // being made again right now
        }
        if (src.isEmpty()) {
            return null;
        }
        List<ItemStack> out = new ArrayList<>(src.size());
        for (EmiStack es : src) {
            if (es == null) {
                continue;
            }
            try {
                ItemStack st = es.getItemStack();
                if (st != null && !st.isEmpty()) {
                    out.add(st);
                }
            } catch (RuntimeException bad) {
                // a stack that cannot be made into an item is left out
            }
        }
        return out;
    }

    /** EMI's own word that its lists are made ({@code EmiReloadManager.isLoaded()}, not in its API); true when it cannot be asked. */
    private static boolean loaded() {
        try {
            Object v = Class.forName("dev.emi.emi.runtime.EmiReloadManager").getMethod("isLoaded").invoke(null);
            return !(v instanceof Boolean b) || b;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            return true;
        }
    }
}
