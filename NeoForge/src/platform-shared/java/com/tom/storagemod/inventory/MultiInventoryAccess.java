package com.tom.storagemod.inventory;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;

import com.tom.storagemod.Config;
import com.tom.storagemod.block.InventoryCableConnectorBlock;
import com.tom.storagemod.block.entity.IInventoryConnector;
import com.tom.storagemod.inventory.BlockFilter.StockMove;
import com.tom.storagemod.inventory.PlatformInventoryAccess.BlockInventoryAccess;
import com.tom.storagemod.inventory.VanillaMultiblockInventories.ChestKey;
import com.tom.storagemod.inventory.filter.ItemPredicate;
import com.tom.storagemod.util.Priority;
import com.tom.storagemod.util.Priority.IPriority;
import com.tom.storagemod.util.WorldStates;

public abstract class MultiInventoryAccess implements IInventoryAccess {
	private static final int STOCK_MOVE_INTERVAL = 20;
	private static final int STOCK_MOVE_ITEMS = 64;
	private static final int STOCK_MOVE_SLOTS = 32;
	protected List<IInventoryAccess> connected = new ArrayList<>();
	protected MultiChangeTracker tracker = new MultiChangeTracker();
	private Map<StoredItemStack, Long> routingCounts = Map.of();
	private long routingCountVersion = Long.MIN_VALUE;

	public MultiInventoryAccess() {
		WorldStates.trackers.put(getPlatformHandler(), tracker());
	}

	public void build(IInventoryConnector self, Collection<IInventoryConnector> connectors) {
		List<IInventoryAccess> newConnections = new ArrayList<>();
		Queue<IInventoryConnector> q = new ArrayDeque<>();
		q.add(self);
		q.addAll(connectors);
		Set<IInventoryConnector> all = new HashSet<>();
		while (!q.isEmpty()) {
			IInventoryConnector ic = q.poll();
			if (ic instanceof BlockEntity be && be.isRemoved())continue;
			if (all.add(ic)) {
				q.addAll(ic.getConnectedConnectors());
			}
		}
		var map = all.stream().flatMap(c -> c.getConnectedInventories().stream()).
				collect(Collectors.groupingBy(IPriority.GETTER, () -> new EnumMap<>(Priority.class), Collectors.toList()));
		Set<Object> seenHandlers = new HashSet<>();
		Set<ChestKey> seenChests = new HashSet<>();
		Set<IInventoryAccess> allRoots = new HashSet<>();
		allRoots.add(this);
		Set<IProxy> dejaVu = Collections.newSetFromMap(new IdentityHashMap<>());
		for (int i = Priority.VALUES.length - 1; i >= 0; i--) {
			for (IInventoryAccess a : map.getOrDefault(Priority.VALUES[i], Collections.emptyList())) {
				Object platformHandler = a.get();
				if (!seenHandlers.add(platformHandler))continue;
				IInventoryAccess root = a.getRootHandler(dejaVu);
				if (root instanceof MultiInventoryAccess || !allRoots.add(root))continue;
				if (platformHandler != null && root instanceof BlockInventoryAccess block) {
					ChestKey chest = block.getChestKey();
					if (chest != null && !seenChests.add(chest))continue;
				}
				newConnections.add(a);
			}
		}
		List<IInventoryAccess> routedConnections = filterRoutingConnections(newConnections);
		if (!connected.equals(routedConnections)) {
			connected = routedConnections;
		}
		refresh();
	}

	protected List<IInventoryAccess> filterRoutingConnections(List<IInventoryAccess> inventories) {
		return inventories;
	}

	@Override
	public ItemStack pullMatchingStack(ItemStack st, long max) {
		ItemStack res = ItemStack.EMPTY;
		int c = 0;
		for (int i = 0;i<connected.size();i++) {
			ItemStack p = connected.get(i).pullMatchingStack(st, max - c);
			if (p.isEmpty())continue;
			if (res.isEmpty())res = p;
			c += p.getCount();
			if (c >= max)break;
		}
		res.setCount(c);
		return res;
	}

	@Override
	public ItemStack pushStack(ItemStack stack) {
		for (IInventoryAccess inventory : connected) {
			stack = pushInto(inventory, stack);
			if (stack.isEmpty())return ItemStack.EMPTY;
		}
		return stack;
	}

	protected ItemStack pushInto(IInventoryAccess inventory, ItemStack stack) {
		return canInsertInto(inventory, () -> stack) ? inventory.pushStack(stack) : stack;
	}

	protected InventorySlot findDestination(IInventoryAccess inventory, InventorySlot previous, StoredItemStack stack, boolean loop) {
		return canInsertInto(inventory, stack::getStack) ? inventory.tracker().findSlotDestAfter(previous, stack, loop) : null;
	}

	protected static int minimumNetworkCount(IInventoryAccess inventory) {
		return inventory instanceof PlatformFilteredInventoryAccess filtered ? filtered.getFilter().getMinimumNetworkCount() : 0;
	}

	protected boolean canInsertInto(IInventoryAccess inventory, Supplier<ItemStack> stack) {
		int minimum = minimumNetworkCount(inventory);
		return minimum == 0 || routingCounts.getOrDefault(new StoredItemStack(stack.get(), 0), 0L) > minimum;
	}

	protected Map<StoredItemStack, Long> getRoutingCounts() {
		return routingCounts;
	}

	protected boolean needsRoutingCounts(IInventoryAccess inventory) {
		return minimumNetworkCount(inventory) > 0;
	}

	public static BlockPos getRoutingTarget(Level level, BlockPos pos) {
		if (!level.isLoaded(pos))return pos;
		var state = level.getBlockState(pos);
		return state.getBlock() instanceof InventoryCableConnectorBlock
				? pos.relative(state.getValue(InventoryCableConnectorBlock.FACING)) : pos;
	}

	public static boolean isStockContainer(Level level, BlockPos pos) {
		if (!level.isLoaded(pos))return false;
		var state = level.getBlockState(pos);
		return state.is(Blocks.CHEST) || state.is(Blocks.TRAPPED_CHEST) || state.is(Blocks.BARREL);
	}

	public void tickRouting(Level level) {
		refreshRoutingCounts(level);
		long time = level.getGameTime();
		for (IInventoryAccess inventory : connected) {
			if (!(inventory instanceof PlatformFilteredInventoryAccess destination))continue;
			StockMove move = destination.getFilter().getStockMove();
			if (move == null || time < move.nextTick || !isStockDestination(destination))continue;
			move.nextTick = time + STOCK_MOVE_INTERVAL;
			consolidateStock(destination, move);
		}
	}

	private void consolidateStock(PlatformFilteredInventoryAccess destination, StockMove move) {
		int remaining = STOCK_MOVE_ITEMS;
		int checks = STOCK_MOVE_SLOTS;
		int inventoryCount = connected.size();
		move.sourceIndex %= inventoryCount;
		for (int visited = 0; visited < inventoryCount; visited++) {
			IInventoryAccess access = connected.get(move.sourceIndex);
			// Only draw from ordinary, unfiltered storage. Other destinations keep their own stock.
			if (access instanceof BlockInventoryAccess source && source.isStockContainer()
					&& IPriority.get(source).compareTo(IPriority.get(destination)) < 0) {
				int slots = stockSourceSlots(source);
				while (move.slot < slots) {
					remaining -= moveStock(source, move.slot++, destination, remaining);
					if (--checks == 0 || remaining == 0)return;
				}
			}
			move.slot = 0;
			move.sourceIndex = (move.sourceIndex + 1) % inventoryCount;
		}
	}

	protected boolean isStockDestination(PlatformFilteredInventoryAccess destination) {
		return destination.getActualInventory() instanceof BlockInventoryAccess block && block.isStockContainer();
	}

	protected abstract int stockSourceSlots(BlockInventoryAccess source);

	protected abstract int moveStock(BlockInventoryAccess source, int slot, PlatformFilteredInventoryAccess destination, int limit);

	private void refreshRoutingCounts(Level level) {
		if (connected.stream().noneMatch(this::needsRoutingCounts)) {
			routingCounts = Map.of();
			routingCountVersion = Long.MIN_VALUE;
			return;
		}

		// Read counts outside transfer transactions so simulated inserts never affect routing.
		long version = tracker.getChangeTracker(level);
		if (routingCountVersion == version)return;
		Map<StoredItemStack, Long> counts = new HashMap<>();
		tracker.streamWrappedStacks(false).filter(stack -> stack.getQuantity() > 0).forEach(stack ->
			counts.merge(new StoredItemStack(stack.getStack(), 0), stack.getQuantity(),
					(a, b) -> Long.MAX_VALUE - a < b ? Long.MAX_VALUE : a + b));
		routingCounts = counts;
		routingCountVersion = version;
	}

	@Override
	public IInventoryChangeTracker tracker() {
		return tracker;
	}

	@Override
	public int getFreeSlotCount() {
		int c = 0;
		for (int i = 0;i<connected.size();i++) {
			c += connected.get(i).getFreeSlotCount();
		}
		return c;
	}

	@Override
	public int getSlotCount() {
		int c = 0;
		for (int i = 0;i<connected.size();i++) {
			c += connected.get(i).getSlotCount();
		}
		return c;
	}

	public void clear() {
		connected = Collections.emptyList();
	}

	public int getInventoryCount() {
		return connected.size();
	}

	protected void refresh() {
	}

	@Override
	public IInventoryAccess getRootHandler(Set<IProxy> dejaVu) {
		return this;
	}

	private static class ItemList extends ArrayList<StoredItemStack> {
		private static final long serialVersionUID = 6690277901361998268L;
	}

	public static class TrackerInfo {
		private int id;
		private IMultiThreadedTracker<Object, Object> mt;
		private Object prep, result;
		private long tracker;

		public TrackerInfo(int id, IMultiThreadedTracker<?, ?> mt, Object prep) {
			this.id = id;
			this.mt = (IMultiThreadedTracker<Object, Object>) mt;
			this.prep = prep;
		}

		public void run() {
			result = mt.processOffThread(prep);
		}

		public void finish(Level level) {
			tracker = mt.finishOffThreadProcess(level, result);
		}
	}

	protected class MultiChangeTracker implements IInventoryChangeTracker {
		private long lastUpdate, lastChange;
		private List<IInventoryAccess> trackedConnections = List.of();
		private long[] trackers = new long[0];
		private ItemList[] items = new ItemList[0];

		private boolean multithreadProcessing(Level level) {
			int size = connected.size();
			List<TrackerInfo> infos = new ArrayList<>(size);
			boolean ch = false;
			for (int i = 0;i<connected.size();i++) {
				IInventoryChangeTracker tr = connected.get(i).tracker();
				if (tr instanceof IMultiThreadedTracker mt) {
					Object prep = mt.prepForOffThread(level);
					if (prep != null) {
						infos.add(new TrackerInfo(i, mt, prep));
						continue;
					}
				}
				long v = tr.getChangeTracker(level);
				if (v != trackers[i]) {
					ch |= true;
					items[i] = null;
					trackers[i] = v;
				}
			}
			infos.parallelStream().unordered().peek(TrackerInfo::run).toArray();
			for (TrackerInfo tr : infos) {
				tr.finish(level);

				int i = tr.id;
				long v = tr.tracker;
				if (v != trackers[i]) {
					ch |= true;
					items[i] = null;
					trackers[i] = v;
				}
			}
			return ch;
		}

		@Override
		public long getChangeTracker(Level level) {
			boolean topologyChanged = trackedConnections != connected && !trackedConnections.equals(connected);
			if (topologyChanged || lastUpdate != level.getGameTime()) {
				if (topologyChanged) {
					trackers = new long[connected.size()];
					items = new ItemList[connected.size()];
					for (int i = 0;i<connected.size();i++) {
						IInventoryChangeTracker tr = connected.get(i).tracker();
						trackers[i] = tr.getChangeTracker(level);
					}
					lastChange = System.nanoTime();
					lastUpdate = level.getGameTime();
					trackedConnections = connected;
					return lastChange;
				}
				boolean ch = false;
				if (Config.get().runMultithreaded) {
					ch = multithreadProcessing(level);
				} else {
					for (int i = 0;i<connected.size();i++) {
						IInventoryAccess ia = connected.get(i);
						long v = ia.tracker().getChangeTracker(level);
						if (v != trackers[i]) {
							ch |= true;
							items[i] = null;
							trackers[i] = v;
						}
					}
				}
				if (ch)lastChange = System.nanoTime();
				lastUpdate = level.getGameTime();
				trackedConnections = connected;
			}
			return lastChange;
		}

		@Override
		public Stream<StoredItemStack> streamWrappedStacks(boolean parallel) {
			var str = IntStream.range(0, items.length).mapToObj(i -> {
				if (items[i] == null) {
					items[i] = connected.get(i).tracker().streamWrappedStacks(false).collect(Collectors.toCollection(ItemList::new));
				}
				return items[i];
			});
			if (parallel)return str.toList().parallelStream().flatMap(List::parallelStream).unordered();
			else return str.flatMap(List::stream);
		}

		@Override
		public long countItems(StoredItemStack filter) {
			long c = 0;
			for (int i = 0;i<connected.size();i++) {
				IInventoryAccess ia = connected.get(i);
				c += ia.tracker().countItems(filter);
			}
			return c;
		}

		@Override
		public InventorySlot findSlot(ItemPredicate filter, boolean findEmpty) {
			for (int i = 0;i<connected.size();i++) {
				IInventoryAccess ia = connected.get(i);
				InventorySlot is = ia.tracker().findSlot(filter, findEmpty);
				if (is != null)return is;
			}
			return null;
		}

		@Override
		public InventorySlot findSlotDest(StoredItemStack forStack) {
			for (int i = 0;i<connected.size();i++) {
				InventorySlot is = findDestination(connected.get(i), null, forStack, false);
				if (is != null)return is;
			}
			return null;
		}

		@Override
		public InventorySlot findSlotAfter(InventorySlot slot, ItemPredicate filter, boolean findEmpty, boolean loop) {
			for (int i = 0;i<connected.size();i++) {
				IInventoryAccess ia = connected.get(i);
				InventorySlot is = ia.tracker().findSlotAfter(slot, filter, findEmpty, loop);
				if (is != null)return is;
			}
			return null;
		}

		@Override
		public InventorySlot findSlotDestAfter(InventorySlot slot, StoredItemStack forStack, boolean loop) {
			for (int i = 0;i<connected.size();i++) {
				InventorySlot is = findDestination(connected.get(i), slot, forStack, loop);
				if (is != null)return is;
			}
			return null;
		}
	}

	public Collection<IInventoryAccess> getConnected() {
		return connected;
	}
}
