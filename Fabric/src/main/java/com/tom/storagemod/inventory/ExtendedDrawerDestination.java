package com.tom.storagemod.inventory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import io.github.mattidragon.extendeddrawers.misc.ItemUtils;
import io.github.mattidragon.extendeddrawers.storage.CombinedDrawerStorage;
import io.github.mattidragon.extendeddrawers.storage.DrawerSlot;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.fabricmc.fabric.api.transfer.v1.storage.Storage;
import net.fabricmc.fabric.api.transfer.v1.storage.StorageView;
import net.fabricmc.fabric.api.transfer.v1.storage.base.CombinedStorage;
import net.fabricmc.fabric.api.transfer.v1.transaction.TransactionContext;

import com.tom.storagemod.inventory.filter.IFilter;

record ExtendedDrawerDestination(Storage<ItemVariant> storage, IFilter filter,
		Supplier<List<Map.Entry<StoredItemStack, Long>>> rankedItems) implements Storage<ItemVariant> {

	@Override
	public long insert(ItemVariant resource, long maxAmount, TransactionContext transaction) {
		if (maxAmount <= 0 || !matchesFilter(resource, maxAmount) || !(storage instanceof CombinedStorage<?, ?> accessPoint))return 0;

		List<DrawerSlot> empty = new ArrayList<>();
		Set<ItemVariant> assigned = new HashSet<>();
		boolean hasMatchingSlot = false;
		long inserted = 0;
		for (Object part : accessPoint.parts) {
			if (!(part instanceof DrawerSlot slot))continue;
			if (slot.isResourceBlank()) {
				if (!slot.isLocked() && !slot.isVoiding() && !slot.isDuping() && slot.getCapacity() > 0)empty.add(slot);
				continue;
			}
			assigned.add(slot.getResource());
			if (!resource.equals(slot.getResource()))continue;
			hasMatchingSlot = true;
			if (!slot.isVoiding() && !slot.isDuping()) {
				inserted += slot.insert(resource, maxAmount - inserted, transaction);
				if (inserted == maxAmount)return inserted;
			}
		}

		if (empty.isEmpty())return inserted;
		if (filter.isAutomaticRouting() && (hasMatchingSlot || !canClaimSlot(resource, empty.size(), assigned)))return inserted;
		for (DrawerSlot slot : empty) {
			long amount = slot.insert(resource, maxAmount - inserted, transaction);
			if (amount > 0)return inserted + amount;
		}
		return inserted;
	}

	private boolean matchesFilter(ItemVariant resource, long amount) {
		return !resource.isBlank() && filter.getItemPred().test(new StoredItemStack(resource.toStack(), amount));
	}

	static void collectSlots(Storage<ItemVariant> storage, Set<Object> slots) {
		if (storage instanceof CombinedStorage<?, ?> accessPoint) {
			for (Object part : accessPoint.parts) {
				if (part instanceof DrawerSlot)slots.add(part);
			}
		}
	}

	static boolean isCoveredDrawer(Storage<ItemVariant> storage, Set<Object> slots) {
		if (!(storage instanceof CombinedDrawerStorage drawer) || drawer.getSlotCount() == 0)return false;
		for (int i = 0; i < drawer.getSlotCount(); i++) {
			if (!slots.contains(drawer.getSlot(i)))return false;
		}
		return true;
	}

	private boolean canClaimSlot(ItemVariant resource, int available, Set<ItemVariant> assigned) {
		int minimum = filter.getMinimumNetworkCount();
		for (var entry : rankedItems.get()) {
			if (entry.getValue() <= minimum)break;
			StoredItemStack stack = entry.getKey();
			if (stack.getMaxStackSize() <= 1 || !filter.getItemPred().test(new StoredItemStack(stack.getStack(), entry.getValue())))continue;
			ItemVariant candidate = ItemVariant.of(stack.getStack());
			if (assigned.contains(candidate) || !ItemUtils.canStoreInDrawer(candidate))continue;
			if (resource.equals(candidate))return true;
			if (--available == 0)break;
		}
		return false;
	}

	@Override
	public boolean supportsExtraction() {
		return false;
	}

	@Override
	public long extract(ItemVariant resource, long maxAmount, TransactionContext transaction) {
		return 0;
	}

	@Override
	public Iterator<StorageView<ItemVariant>> iterator() {
		return Collections.emptyIterator();
	}
}
