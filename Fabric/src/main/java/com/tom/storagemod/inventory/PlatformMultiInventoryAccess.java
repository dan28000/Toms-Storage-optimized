package com.tom.storagemod.inventory;

import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;

import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.fabricmc.fabric.api.transfer.v1.storage.Storage;
import net.fabricmc.fabric.api.transfer.v1.storage.StoragePreconditions;
import net.fabricmc.fabric.api.transfer.v1.storage.StorageView;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.fabricmc.fabric.api.transfer.v1.transaction.TransactionContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.world.level.Level;

import com.tom.storagemod.Config;

public class PlatformMultiInventoryAccess extends MultiInventoryAccess implements Storage<ItemVariant> {
	static final String EXTENDED_DRAWERS = "extended_drawers";
	static final boolean EXTENDED_DRAWERS_LOADED = FabricLoader.getInstance().isModLoaded(EXTENDED_DRAWERS);

	private DrawerNetwork drawers;
	private boolean iterating;
	private boolean calling;

	@Override
	public Storage<ItemVariant> get() {
		return this;
	}

	@Override
	protected List<IInventoryAccess> arrange(List<IInventoryAccess> connections) {
		if (!EXTENDED_DRAWERS_LOADED || !Config.get().fillDrawersFirst) {
			drawers = null;
			return connections;
		}
		if (drawers == null)drawers = new DrawerNetwork();
		return drawers.arrange(connections);
	}

	@Override
	public void updateServer(Level level) {
		if (drawers == null || !drawers.isActive())return;
		long time = level.getGameTime();
		if (time % DrawerNetwork.CHECK_INTERVAL == 0 && drawers.isOutdated())arrangeConnections();
		if (isLeader())drawers.tick(time);
	}

	@Override
	public int getInventoryCount() {
		// The drawer overflow entry isn't a real inventory.
		return drawers != null && drawers.isActive() && !connected.isEmpty() ? connected.size() - 1 : connected.size();
	}

	@Override
	public long insert(ItemVariant resource, long maxAmount, TransactionContext transaction) {
		StoragePreconditions.notNegative(maxAmount);
		if (calling || maxAmount == 0 || resource.isBlank())return 0L;
		calling = true;
		long amount = 0;

		try (Transaction iterationTransaction = Transaction.openNested(transaction)) {
			for (IInventoryAccess part : connected) {
				Storage<ItemVariant> h = part.getPlatformHandler();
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
