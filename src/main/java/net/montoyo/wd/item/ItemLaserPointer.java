/*
 * Copyright (C) 2018 BARBOTIN Nicolas
 */

// Recovered for KrkrCraft from the installed WebDisplays REMASTER 2.1.0 (MIT).
package net.montoyo.wd.item;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

// NeoForge constructs the item on both distributions, including servers without MCEF.
public class ItemLaserPointer extends Item implements WDItem {
    public ItemLaserPointer(Properties properties) {
        super(properties.stacksTo(1));
    }

    @Nullable
    @Override
    public String getWikiName(@Nonnull ItemStack is) {
        return is.getItem().getName(is).getString();
    }
}
