package com.tom.storagemod.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.tom.storagemod.item.BlockItemTSS;
import com.tom.storagemod.util.NetworkDirtyPropagation;

@Mixin(BlockItem.class)
public abstract class BlockItemMixin {
	@Inject(method = "placeBlock(Lnet/minecraft/world/item/context/BlockPlaceContext;Lnet/minecraft/world/level/block/state/BlockState;)Z", at = @At("RETURN"))
	private void tomsStorage$onBlockPlaced(BlockPlaceContext context, BlockState placementState, CallbackInfoReturnable<Boolean> callback) {
		Level level = context.getLevel();
		if (callback.getReturnValueZ() && !level.isClientSide() && !((Object) this instanceof BlockItemTSS)) {
			BlockPos pos = context.getClickedPos();
			NetworkDirtyPropagation.onBlockChanged(level, pos, level.getBlockState(pos));
		}
	}
}
