package com.tom.storagemod.util;

import java.util.ArrayDeque;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import com.tom.storagemod.Config;
import com.tom.storagemod.StorageTags;
import com.tom.storagemod.block.IInventoryCable;
import com.tom.storagemod.block.IInventoryNode;
import com.tom.storagemod.block.entity.InventoryConnectorBlockEntity;
import com.tom.storagemod.inventory.InventoryCableNetwork;
import com.tom.storagemod.inventory.PlatformInventoryAccess.BlockInventoryAccess;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

public final class NetworkDirtyPropagation {
	private NetworkDirtyPropagation() {}

	// Call with the placed state, or with the old state before a block is broken.
	public static void onBlockChanged(Level level, BlockPos pos, BlockState state) {
		if (level.isClientSide() || !level.isLoaded(pos))return;
		Block block = state.getBlock();
		if (!(block instanceof IInventoryCable) && !(block instanceof IInventoryNode)
				&& !state.is(StorageTags.TRIMS) && !hasInventoryAccess(level, pos, state))return;

		if (block instanceof IInventoryCable) {
			InventoryCableNetwork.getNetwork(level).getNetworkNodes(pos).forEach(node -> markConnector(level, node));
		}

		int range = Config.get().invConnectorScanRange;
		double rangeSquared = (double) range * range;
		ArrayDeque<BlockPos> queue = new ArrayDeque<>();
		LongOpenHashSet visited = new LongOpenHashSet();
		enqueue(pos, queue, visited);
		enqueueNeighbors(pos, queue, visited);

		while (!queue.isEmpty()) {
			BlockPos current = queue.removeFirst();
			if (current.distSqr(pos) >= rangeSquared || !level.isLoaded(current))continue;

			markConnector(level, current);
			BlockState currentState = level.getBlockState(current);
			Block currentBlock = currentState.getBlock();
			if (currentBlock instanceof IInventoryCable cable) {
				for (BlockFace face : cable.nextScan(level, currentState, current)) {
					enqueue(face.pos(), queue, visited);
				}
			}
			if (currentBlock instanceof IInventoryNode || currentState.is(StorageTags.TRIMS)
					|| hasInventoryAccess(level, current, currentState)) {
				enqueueNeighbors(current, queue, visited);
			}
		}
	}

	private static void markConnector(Level level, BlockPos pos) {
		if (level.isLoaded(pos) && level.getBlockEntity(pos) instanceof InventoryConnectorBlockEntity connector) {
			connector.markNetworkDirty();
		}
	}

	private static boolean hasInventoryAccess(Level level, BlockPos pos, BlockState state) {
		if (!InventoryConnectorConfigUtil.canConnect(state))return false;
		for (Direction direction : Direction.values()) {
			if (BlockInventoryAccess.hasInventoryAt(level, pos, state, direction))return true;
		}
		return false;
	}

	private static void enqueueNeighbors(BlockPos pos, ArrayDeque<BlockPos> queue, LongOpenHashSet visited) {
		for (Direction direction : Direction.values()) {
			enqueue(pos.relative(direction), queue, visited);
		}
	}

	private static void enqueue(BlockPos pos, ArrayDeque<BlockPos> queue, LongOpenHashSet visited) {
		if (visited.add(pos.asLong())) {
			queue.addLast(pos);
		}
	}
}
