package com.tom.storagemod.inventory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;

import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.fabricmc.fabric.api.transfer.v1.storage.SlottedStorage;
import net.fabricmc.fabric.api.transfer.v1.storage.Storage;
import net.fabricmc.fabric.api.transfer.v1.storage.StoragePreconditions;
import net.fabricmc.fabric.api.transfer.v1.storage.StorageUtil;
import net.fabricmc.fabric.api.transfer.v1.storage.StorageView;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.fabricmc.fabric.api.transfer.v1.transaction.TransactionContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;

import com.tom.storagemod.inventory.PlatformInventoryAccess.BlockInventoryAccess;

public class PlatformMultiInventoryAccess extends MultiInventoryAccess implements Storage<ItemVariant> {
	private static final boolean EXTENDED_DRAWERS_LOADED = FabricLoader.getInstance().isModLoaded("extended_drawers");
	private boolean iterating;
	private boolean calling;
	private Map<StoredItemStack, Long> lastRankedCounts = Map.of();
	private List<Map.Entry<StoredItemStack, Long>> rankedItems = List.of();

	@Override
	public Storage<ItemVariant> get() {
		return this;
	}

	private PlatformFilteredInventoryAccess automaticDrawerFilter(IInventoryAccess inventory) {
		if (inventory instanceof PlatformFilteredInventoryAccess filtered
				&& filtered.getFilter().isAutomaticRouting() && isDrawerDestination(filtered)) {
			return filtered;
		}
		return null;
	}

	private boolean isDrawerDestination(PlatformFilteredInventoryAccess inventory) {
		return EXTENDED_DRAWERS_LOADED && inventory.getActualInventory() instanceof BlockInventoryAccess block
				&& block.isDrawerAccessPoint();
	}

	@Override
	protected List<IInventoryAccess> filterRoutingConnections(List<IInventoryAccess> inventories) {
		if (!EXTENDED_DRAWERS_LOADED)return inventories;
		Map<Storage<ItemVariant>, IInventoryAccess> managedAccessPoints = new IdentityHashMap<>();
		Set<Object> managedSlots = Collections.newSetFromMap(new IdentityHashMap<>());
		for (IInventoryAccess inventory : inventories) {
			if (inventory instanceof PlatformFilteredInventoryAccess filtered && isDrawerDestination(filtered)
					&& (filtered.getFilter().isAutomaticRouting() || filtered.getFilter().getStockMove() != null)) {
				Storage<ItemVariant> storage = filtered.getActualInventory().getPlatformHandler();
				if (!managedAccessPoints.containsKey(storage)) {
					managedAccessPoints.put(storage, inventory);
					ExtendedDrawerDestination.collectSlots(storage, managedSlots);
				}
			}
		}
		if (managedAccessPoints.isEmpty())return inventories;

		List<IInventoryAccess> result = new ArrayList<>(inventories.size());
		for (IInventoryAccess inventory : inventories) {
			IInventoryAccess actual = inventory instanceof PlatformFilteredInventoryAccess filtered
					? filtered.getActualInventory() : inventory;
			Storage<ItemVariant> storage = actual.getPlatformHandler();
			IInventoryAccess accessPoint = managedAccessPoints.get(storage);
			if (accessPoint != null ? accessPoint != inventory : ExtendedDrawerDestination.isCoveredDrawer(storage, managedSlots))continue;
			result.add(inventory);
		}
		return result;
	}

	@Override
	protected boolean needsRoutingCounts(IInventoryAccess inventory) {
		return super.needsRoutingCounts(inventory) || automaticDrawerFilter(inventory) != null;
	}

	private List<Map.Entry<StoredItemStack, Long>> getRankedItems() {
		var counts = getRoutingCounts();
		if (lastRankedCounts != counts) {
			rankedItems = counts.entrySet().stream()
					.sorted(Map.Entry.<StoredItemStack, Long>comparingByValue(Comparator.reverseOrder())
							.thenComparing(entry -> BuiltInRegistries.ITEM.getKey(entry.getKey().getStack().getItem()).toString())
							.thenComparing(entry -> entry.getKey().getStack().getComponentsPatch().toString()))
					.toList();
			lastRankedCounts = counts;
		}
		return rankedItems;
	}

	private Storage<ItemVariant> drawerDestination(IInventoryAccess inventory) {
		var filtered = automaticDrawerFilter(inventory);
		if (filtered == null)return null;
		return safeDrawerDestination(filtered);
	}

	private Storage<ItemVariant> safeDrawerDestination(PlatformFilteredInventoryAccess filtered) {
		return new ExtendedDrawerDestination(filtered.getActualInventory().getPlatformHandler(), filtered.getFilter(), this::getRankedItems);
	}

	@Override
	protected boolean isStockDestination(PlatformFilteredInventoryAccess destination) {
		return super.isStockDestination(destination) || isDrawerDestination(destination);
	}

	@Override
	protected int stockSourceSlots(BlockInventoryAccess source) {
		return source.get() instanceof SlottedStorage<ItemVariant> slots ? slots.getSlotCount() : 0;
	}

	@Override
	protected int moveStock(BlockInventoryAccess source, int index, PlatformFilteredInventoryAccess destination, int limit) {
		if (!(source.get() instanceof SlottedStorage<ItemVariant> slots))return 0;
		var slot = slots.getSlot(index);
		ItemVariant item = slot.getResource();
		if (item.isBlank())return 0;
		if (!destination.getFilter().isAutomaticRouting() && !canInsertInto(destination, item::toStack))return 0;

		Storage<ItemVariant> target = isDrawerDestination(destination)
				? safeDrawerDestination(destination) : destination.getPlatformHandler();
		try (Transaction transaction = Transaction.openOuter()) {
			long moved = StorageUtil.move(slot, target, item::equals, limit, transaction);
			transaction.commit();
			return (int) moved;
		}
	}

	@Override
	protected ItemStack pushInto(IInventoryAccess inventory, ItemStack stack) {
		var destination = drawerDestination(inventory);
		if (destination == null)return super.pushInto(inventory, stack);
		if (stack.isEmpty())return stack;
		return new InventorySlot(destination, null, slot -> {}, Collections.emptySet()).insert(stack);
	}

	@Override
	protected InventorySlot findDestination(IInventoryAccess inventory, InventorySlot previous, StoredItemStack stack, boolean loop) {
		var destination = drawerDestination(inventory);
		if (destination == null)return super.findDestination(inventory, previous, stack, loop);
		if (previous != null && !loop)return null;
		try (Transaction transaction = Transaction.openOuter()) {
			if (destination.insert(ItemVariant.of(stack.getStack()), stack.getQuantity(), transaction) == 0)return null;
			return new InventorySlot(destination, null, slot -> {}, Collections.emptySet());
		}
	}

	@Override
	public long insert(ItemVariant resource, long maxAmount, TransactionContext transaction) {
		StoragePreconditions.notNegative(maxAmount);
		if (calling || maxAmount == 0 || resource.isBlank())return 0L;
		calling = true;
		long amount = 0;

		try (Transaction iterationTransaction = Transaction.openNested(transaction)) {
			for (IInventoryAccess part : connected) {
				Storage<ItemVariant> h = drawerDestination(part);
				if (h == null) {
					if (!canInsertInto(part, resource::toStack))continue;
					h = part.getPlatformHandler();
				}
				if (h == null || !h.supportsInsertion())continue;
				amount += h.insert(resource, maxAmount - amount, iterationTransaction);
				if (amount == maxAmount) break;
			}

			iterationTransaction.commit();
		} finally {
			calling = false;
		}

		return amount;
	}

	@Override
	public long extract(ItemVariant resource, long maxAmount, TransactionContext transaction) {
		StoragePreconditions.notNegative(maxAmount);
		if (calling || maxAmount == 0 || resource.isBlank())return 0L;
		calling = true;
		long amount = 0;

		try (Transaction iterationTransaction = Transaction.openNested(transaction)) {
			for (IInventoryAccess part : connected) {
				Storage<ItemVariant> h = part.getPlatformHandler();
				if (h == null || !h.supportsExtraction())continue;
				amount += h.extract(resource, maxAmount - amount, iterationTransaction);
				if (amount == maxAmount) break;
			}
			iterationTransaction.commit();
		} finally {
			calling = false;
		}

		return amount;
	}

	@Override
	public Iterator<StorageView<ItemVariant>> iterator() {
		return createIterator(false);
	}

	@Override
	public Iterator<StorageView<ItemVariant>> nonEmptyIterator() {
		return createIterator(true);
	}

	private Iterator<StorageView<ItemVariant>> createIterator(boolean nonEmpty) {
		if(iterating) {
			new Throwable("Recursive storage access").printStackTrace();
			return Collections.emptyIterator();
		}
		return new MultiIterator(nonEmpty);
	}

	/**
	 * The combined iterator for multiple storages.
	 */
	private class MultiIterator implements Iterator<StorageView<ItemVariant>> {
		private final Iterator<IInventoryAccess> partIterator = connected.iterator();
		private final boolean nonEmpty;
		private Iterator<StorageView<ItemVariant>> currentPartIterator = Collections.emptyIterator();

		MultiIterator(boolean nonEmpty) {
			this.nonEmpty = nonEmpty;
		}

		@Override
		public boolean hasNext() {
			iterating = true;
			try {
				while (!currentPartIterator.hasNext()) {
					if (!partIterator.hasNext())return false;
					Storage<ItemVariant> handler = partIterator.next().getPlatformHandler();
					if (handler != null) {
						currentPartIterator = nonEmpty ? handler.nonEmptyIterator() : handler.iterator();
					}
				}
				return true;
			} finally {
				iterating = false;
			}
		}

		@Override
		public StorageView<ItemVariant> next() {
			if (!hasNext()) {
				throw new NoSuchElementException();
			}

			iterating = true;
			try {
				return currentPartIterator.next();
			} finally {
				iterating = false;
			}
		}
	}
}
