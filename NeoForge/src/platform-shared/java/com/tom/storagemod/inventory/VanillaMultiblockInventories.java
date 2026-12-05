package com.tom.storagemod.inventory;

import java.util.function.Consumer;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;

public class VanillaMultiblockInventories {

	public static void checkChest(Level level, BlockPos p, BlockState state, Consumer<BlockPos> extra) {
		if (state.getBlock() instanceof ChestBlock && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
			BlockPos other = getOtherChest(level, p, state);
			if (other != null)extra.accept(other);
		}
	}

	static ChestKey getChestKey(Level level, BlockPos pos) {
		if (!level.isLoaded(pos))return null;
		BlockState state = level.getBlockState(pos);
		if (!(state.getBlock() instanceof ChestBlock))return null;
		// Both halves expose the full inventory. Use the left half for either access path.
		if (state.getValue(ChestBlock.TYPE) == ChestType.RIGHT) {
			BlockPos other = getOtherChest(level, pos, state);
			if (other != null)pos = other;
		}
		return new ChestKey(level, pos.asLong());
	}

	private static BlockPos getOtherChest(Level level, BlockPos pos, BlockState state) {
		BlockPos other = pos.relative(ChestBlock.getConnectedDirection(state));
		if (!level.isLoaded(other))return null;
		BlockState otherState = level.getBlockState(other);
		if (state.getBlock() != otherState.getBlock())return null;
		ChestType otherType = otherState.getValue(ChestBlock.TYPE);
		return otherType != ChestType.SINGLE && otherType != state.getValue(ChestBlock.TYPE)
				&& otherState.getValue(ChestBlock.FACING) == state.getValue(ChestBlock.FACING) ? other : null;
	}

	record ChestKey(Level level, long pos) {}
}
