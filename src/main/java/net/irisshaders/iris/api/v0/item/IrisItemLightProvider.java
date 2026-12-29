package net.irisshaders.iris.api.v0.item;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import org.joml.Vector3f;

/**
 * Aetherion Core's implementation of the public Iris item light interface (see
 * {@link net.irisshaders.iris.api.v0.IrisApi}). Items may implement it to say how much light they
 * give off when held; the defaults follow the block an item places.
 */
public interface IrisItemLightProvider {
    default int getLightEmission(Player player, ItemStack stack) {
        if (stack.getItem() instanceof BlockItem blockItem) {
            return blockItem.getBlock().defaultBlockState().getLightEmission();
        }
        return 0;
    }

    default Vector3f getLightColor(Player player, ItemStack stack) {
        return new Vector3f(1.0F, 1.0F, 1.0F);
    }
}
