package com.tom.storagemod.inventory;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

import io.github.mattidragon.extendeddrawers.storage.CombinedDrawerStorage;
import io.github.mattidragon.extendeddrawers.storage.CompactingDrawerStorage;
import io.github.mattidragon.extendeddrawers.storage.DrawerStorage;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.fabricmc.fabric.api.transfer.v1.storage.Storage;
import net.fabricmc.fabric.api.transfer.v1.storage.StorageView;
import net.fabricmc.fabric.api.transfer.v1.storage.base.CombinedStorage;
import net.fabricmc.fabric.api.transfer.v1.transaction.TransactionContext;
import net.minecraft.world.item.ItemStack;

import com.tom.storagemod.util.Priority;
import com.tom.storagemod.util.Priority.IPriority;

/**
 * Extended Drawers storage that only accepts items it already holds.
 * Empty slots are assigned by {@link DrawerNetwork}. Only load this class when Extended Drawers is installed.
 */
final class DrawerInventoryAccess implements PlatformInventoryAccess, Storage<ItemVariant>, IPriority {
	private final IInventoryAccess access;
	private final BlockInventoryAccess block;
	private final DestinationTracker tracker = new DestinationTracker(this);

	DrawerInventoryAccess(IInventoryAccess access, BlockInventoryAccess block) {
		this.access = access;
		this.block = block;
	}

	@SuppressWarnings("unchecked")
	static List<DrawerStorage> slotsOf(Storage<ItemVariant> storage) {
		if (storage instanceof CombinedStorage<?, ?> network) {
			// Access points expose the live slot list of their drawer network.
			return !network.parts.isEmpty() && network.parts.getFirst() instanceof DrawerStorage ? (List<DrawerStorage>) network.parts : List.of();
		} else if (storage instanceof CombinedDrawerStorage drawer) {
			List<DrawerStorage> slots = new ArrayList<>(drawer.getSlotCount());
			for (int i = 0;i<drawer.getSlotCount();i++) {
				if (drawer.getSlot(i) instanceof DrawerStorage slot)slots.add(slot);
			}
			return slots;
		} else if (storage instanceof CompactingDrawerStorage drawer) {
			return List.of(drawer);
		}
		return List.of();
	}

	List<DrawerStorage> slots() {
		return block.isLoaded() ? slotsOf(block.get()) : List.of();
	}

	static StorageView<ItemVariant> findView(DrawerStorage slot, ItemVariant item) {
		for (StorageView<ItemVariant> view : slot) {
			if (!view.isResourceBlank() && view.getResource().equals(item))return view;
		}
		return null;
	}

	boolean accepts(ItemVariant item, long amount) {
		return !item.isBlank() && (!(access instanceof PlatformFilteredInventoryAccess f)
				|| f.getFilter().getItemPred().test(new StoredItemStack(item.toStack(), amount, item.hashCode())));
	}

	@Override
	public long insert(ItemVariant item, long maxAmount, TransactionContext transaction) {
		if (maxAmount <= 0 || !accepts(item, maxAmount))return 0;
		List<DrawerStorage> slots = slots();
		long inserted = 0;
		boolean voiding = false;
		for (int i = 0;i<slots.size();i++) {
			DrawerStorage slot = slots.get(i);
			if (slot.isBlank() || findView(slot, item) == null)continue;
			if (slot.isVoiding()) {
				voiding = true;
				continue;
			}
			inserted += slot.insert(item, maxAmount - inserted, transaction);
			if (inserted == maxAmount)return inserted;
		}
		if (voiding) {
			for (int i = 0;i<slots.size();i++) {
				DrawerStorage slot = slots.get(i);
				if (!slot.isVoiding() || slot.isBlank() || findView(slot, item) == null)continue;
				inserted += slot.insert(item, maxAmount - inserted, transaction);
				if (inserted == maxAmount)break;
			}
		}
		return inserted;
	}

	long insertEmpty(ItemVariant item, long maxAmount, TransactionContext transaction) {
		if (maxAmount <= 0 || !accepts(item, maxAmount))return 0;
		List<DrawerStorage> slots = slots();
		long inserted = 0;
		// Compacting drawers are kept for last, most items can't make use of them.
		for (int pass = 0;pass<2;pass++) {
			for (int i = 0;i<slots.size();i++) {
				DrawerStorage slot = slots.get(i);
				if (!isAssignable(slot) || slot instanceof CompactingDrawerStorage != (pass == 1))continue;
				inserted += slot.insert(item, maxAmount - inserted, transaction);
				if (inserted == maxAmount)return inserted;
			}
		}
		return inserted;
	}

	static boolean isAssignable(DrawerStorage slot) {
		return slot.isBlank() && !slot.isLocked() && !slot.isVoiding() && !slot.isDuping();
	}

	@Override
	public Storage<ItemVariant> get() {
		return this;
	}

	private Storage<ItemVariant> storage() {
		return access.getPlatformHandler();
	}

	@Override
	public long extract(ItemVariant item, long maxAmount, TransactionContext transaction) {
		return storage().extract(item, maxAmount, transaction);
	}

	@Override
	public Iterator<StorageView<ItemVariant>> iterator() {
		return storage().iterator();
	}

	@Override
	public Iterator<StorageView<ItemVariant>> nonEmptyIterator() {
		return storage().nonEmptyIterator();
	}

	@Override
	public ItemStack pullMatchingStack(ItemStack st, long max) {
		return access.pullMatchingStack(st, max);
	}

	@Override
	public IInventoryChangeTracker tracker() {
		tracker.setDelegate(access.tracker());
		return tracker;
	}

	@Override
	public int getFreeSlotCount() {
		return access.getFreeSlotCount();
	}

	@Override
	public int getSlotCount() {
		return access.getSlotCount();
	}

	@Override
	public Priority getPriority() {
		return IPriority.get(access);
	}

	@Override
	public IInventoryAccess getRootHandler(Set<IProxy> dejaVu) {
		return access.getRootHandler(dejaVu);
	}

	@Override
	public boolean equals(Object obj) {
		return obj instanceof DrawerInventoryAccess other && access.equals(other.access) && block == other.block;
	}

	@Override
	public int hashCode() {
		return access.hashCode();
	}

	/** Reads through the delegate, but looks for insertion targets in the given storage. */
	static class DestinationTracker extends IInventoryChangeTracker.Delegate {
		private final InventoryChangeTracker destination;

		DestinationTracker(Storage<ItemVariant> destination) {
			this.destination = new InventoryChangeTracker(destination);
			setDelegate(InventoryChangeTracker.NULL);
		}

		@Override
		public InventorySlot findSlotDest(StoredItemStack forStack) {
			return destination.findSlotDest(forStack);
		}

		@Override
		public InventorySlot findSlotDestAfter(InventorySlot slot, StoredItemStack forStack, boolean loop) {
			return slot == null || loop ? destination.findSlotDest(forStack) : null;
		}
	}
}
