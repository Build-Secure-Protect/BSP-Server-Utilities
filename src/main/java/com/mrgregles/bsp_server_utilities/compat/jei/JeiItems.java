package com.mrgregles.bsp_server_utilities.compat.jei;

import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * JEI's item list for the staff panel's item pictures (SU-258, D1083, D1084): every item stack JEI's ingredient manager
 * holds, those hidden in JEI's settings included (hiding is only JEI's filter; checked against JEI 15.74), but not those a
 * plugin or the modpack removed from JEI. Loaded only when JEI is installed, in the exporting admin's game.
 */
public final class JeiItems {
    @Nullable
    static volatile IJeiRuntime runtime;

    private JeiItems() {
    }

    /** JEI's item stacks, or null when JEI has not finished loading in this world yet. */
    @Nullable
    public static List<ItemStack> all() {
        IJeiRuntime r = runtime;
        if (r == null) {
            return null;
        }
        return new ArrayList<>(r.getIngredientManager().getAllIngredients(VanillaTypes.ITEM_STACK));
    }
}
