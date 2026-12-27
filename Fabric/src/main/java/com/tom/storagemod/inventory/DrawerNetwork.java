package com.tom.storagemod.inventory;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

import io.github.mattidragon.extendeddrawers.storage.CompactingDrawerStorage;
import io.github.mattidragon.extendeddrawers.storage.DrawerStorage;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.fabricmc.fabric.api.transfer.v1.storage.Storage;
import net.fabricmc.fabric.api.transfer.v1.storage.StorageView;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.fabricmc.fabric.api.transfer.v1.transaction.TransactionContext;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.state.BlockState;

import com.tom.storagemod.Config;
import com.tom.storagemod.StorageTags;
import com.tom.storagemod.inventory.PlatformInventoryAccess.BlockInventoryAccess;
import com.tom.storagemod.util.Priority;
import com.tom.storagemod.util.Priority.IPriority;

import it.unimi.dsi.fastutil.objects.Object2LongMap;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;

/**
 * Fills connected Extended Drawers before other storage, and gives their empty slots to the most abundant items.
 * Only load this class when Extended Drawers is installed.
 */
final class DrawerNetwork {
	private static final Identifier ACCESS_POINT = Identifier.tryBuild(PlatformMultiInventoryAccess.EXTENDED_DRAWERS, "access_point");
	static final int CHECK_INTERVAL = 20;
	private static final int MIN_DELAY = 60;
	private static final int MAX_DELAY = 200;
	private static final int SLOTS_PER_TICK = 2048;
	private static final int MOVE_COST = 32;
	private static final int MAX_CLAIM_TRIES = 64;
	/** Comparing layouts takes longer with more slots, so large networks do it less often: 1000 slots wait about 6 seconds. */
	private static final int REORGANIZE_SLOTS_PER_TICK = 8;
	// Up to a stack is just as well off in a single chest slot.
	private static final int MIN_CLAIM_AMOUNT = 64;

	private enum Step { IDLE, COUNT, MOVE }

	private record Target(DrawerStorage slot, Priority priority) {}
	private record Candidate(ItemVariant item, long amount) {}
	private record EmptySlot(DrawerStorage slot, DrawerInventoryAccess drawer) {}
	/** A slot that may be given another item. The item is null when it's empty. */
	private record MovableSlot(DrawerStorage slot, DrawerInventoryAccess drawer, ItemVariant item, long amount, long capacity) {}
	private record SlotKind(long capacity, ItemVariant item) {}
	private record Plan(ItemVariant[] items, long stored, int used) {}

	private List<DrawerInventoryAccess> drawers = List.of();
	private List<IInventoryAccess> sources = List.of();
	private int slotCount;

	private Step step = Step.IDLE;
	private List<IInventoryAccess> scan = List.of();
	private int scanIndex;
	private final Object2LongOpenHashMap<ItemVariant> counts = new Object2LongOpenHashMap<>();
	private final Map<ItemVariant, List<Target>> targets = new HashMap<>();
	private final Set<ItemVariant> held = new HashSet<>();
	private Set<DrawerStorage> presentSlots;
	private boolean moved, reorganized;
	private int delay = MIN_DELAY;
	private long nextScan = Long.MAX_VALUE;
	private long lastLayout;
	private long nextReorganize;

	boolean isActive() {
		return !drawers.isEmpty();
	}

	/** Drawer networks change without the connectors noticing, and that decides which drawers are reached twice. */
	boolean isOutdated() {
		return slotCount != countSlots(drawers);
	}

	private static int countSlots(List<DrawerInventoryAccess> drawers) {
		int count = 0;
		for (DrawerInventoryAccess drawer : drawers)count += drawer.slots().size();
		return count;
	}

	List<IInventoryAccess> arrange(List<IInventoryAccess> connections) {
		List<DrawerInventoryAccess> newDrawers = new ArrayList<>();
		List<IInventoryAccess> others = new ArrayList<>(connections.size());
		Set<Object> covered = Collections.newSetFromMap(new IdentityHashMap<>());
		// Access points go first, they include every drawer that the connectors could also reach directly.
		List<IInventoryAccess> single = new ArrayList<>();
		for (IInventoryAccess a : connections) {
			BlockInventoryAccess block = blockOf(a);
			BlockState state = block == null ? null : block.getLoadedState();
			if (state == null || !isExtendedDrawers(state)) {
				others.add(a);
				continue;
			}
			if (!blockId(state).equals(ACCESS_POINT)) {
				single.add(a);
				continue;
			}
			Storage<ItemVariant> storage = block.get();
			if (storage == null || !covered.add(storage) || isCovered(storage, covered))continue;
			addViews(storage, covered);
			newDrawers.add(new DrawerInventoryAccess(a, block));
		}
		for (IInventoryAccess a : single) {
			BlockInventoryAccess block = blockOf(a);
			Storage<ItemVariant> storage = block.get();
			if (storage == null || isCovered(storage, covered))continue;
			if (DrawerInventoryAccess.slotsOf(storage).isEmpty()) {
				others.add(a);
				continue;
			}
			addViews(storage, covered);
			newDrawers.add(new DrawerInventoryAccess(a, block));
		}
		drawers = newDrawers;
		sources = others;
		int slots = countSlots(newDrawers);
		// Added or removed drawers are worth a look right away.
		if (slots != slotCount)nextReorganize = 0;
		slotCount = slots;
		if (newDrawers.isEmpty())return connections;

		List<IInventoryAccess> result = new ArrayList<>(newDrawers);
		result.addAll(others);
		// The sort is stable, so drawers stay in front of everything else with the same priority.
		result.sort(IPriority.<IInventoryAccess>compare().reversed());
		result.add(new Overflow(newDrawers));
		return result;
	}

	private static BlockInventoryAccess blockOf(IInventoryAccess access) {
		if (access instanceof PlatformFilteredInventoryAccess f)access = f.getActualInventory();
		return access instanceof BlockInventoryAccess block ? block : null;
	}

	private static Identifier blockId(BlockState state) {
		return state.getBlock().builtInRegistryHolder().key().identifier();
	}

	private static boolean isExtendedDrawers(BlockState state) {
		return blockId(state).getNamespace().startsWith(PlatformMultiInventoryAccess.EXTENDED_DRAWERS);
	}

	private static void addViews(Storage<ItemVariant> storage, Set<Object> views) {
		for (StorageView<ItemVariant> view : storage)views.add(view.getUnderlyingView());
	}

	private static boolean isCovered(Storage<ItemVariant> storage, Set<Object> views) {
		boolean any = false;
		for (StorageView<ItemVariant> view : storage) {
			if (!views.contains(view.getUnderlyingView()))return false;
			any = true;
		}
		return any;
	}

	void tick(long time) {
		if (step == Step.IDLE) {
			if (drawers.isEmpty())return;
			if (time % CHECK_INTERVAL == 0) {
				long layout = getLayout();
				if (layout != lastLayout) {
					lastLayout = layout;
					delay = MIN_DELAY;
					nextScan = Math.min(nextScan, time + MIN_DELAY);
				}
			}
			if (time < nextScan)return;
			begin(time);
		} else {
			int budget = SLOTS_PER_TICK;
			presentSlots = null;
			while (budget > 0 && scanIndex < scan.size()) {
				if (step == Step.MOVE && targets.isEmpty()) {
					scanIndex = scan.size();
					break;
				}
				IInventoryAccess source = scan.get(scanIndex++);
				if (isSource(source))budget -= step == Step.COUNT ? count(source) : move(source);
				else budget--;
			}
			if (scanIndex < scan.size())return;
			if (step == Step.COUNT) {
				reorganized = !reorganized && Config.get().reorganizeDrawers && time >= nextReorganize && reorganize(time);
				if (reorganized) {
					// The contents changed, so the next scan starts over to fill the new layout.
					step = Step.IDLE;
				} else {
					assignEmptySlots();
					startMoving();
				}
			} else {
				step = Step.IDLE;
			}
		}
		if (step == Step.IDLE) {
			counts.clear();
			targets.clear();
			held.clear();
			presentSlots = null;
			scan = List.of();
			delay = moved ? MIN_DELAY : Math.min(delay * 2, MAX_DELAY);
			nextScan = time + (reorganized ? 1 : delay);
		}
	}

	/** Changes when slots are added, removed, emptied or unlocked, regardless of their order. */
	private long getLayout() {
		long layout = 0;
		for (DrawerInventoryAccess drawer : drawers) {
			for (DrawerStorage slot : drawer.slots()) {
				layout += DrawerInventoryAccess.isAssignable(slot) ? (1L << 32) + 1 : 1;
			}
		}
		return layout;
	}

	/** Only looked up once per tick, and only when there is something to move. Large networks have thousands of slots. */
	private boolean isPresent(DrawerStorage slot) {
		if (presentSlots == null) {
			presentSlots = Collections.newSetFromMap(new IdentityHashMap<>(countSlots(drawers)));
			for (DrawerInventoryAccess drawer : drawers)presentSlots.addAll(drawer.slots());
		}
		return presentSlots.contains(slot);
	}

	private void begin(long time) {
		moved = false;
		boolean hasEmpty = false;
		for (DrawerInventoryAccess drawer : drawers) {
			for (DrawerStorage slot : drawer.slots()) {
				if (slot.isBlank()) {
					hasEmpty |= DrawerInventoryAccess.isAssignable(slot);
				} else {
					for (StorageView<ItemVariant> view : slot) {
						if (view.isResourceBlank())continue;
						held.add(view.getResource());
						if (!slot.isDuping() && view.getCapacity() > view.getAmount() && drawer.accepts(view.getResource(), 1))
							addTarget(view.getResource(), slot, drawer);
					}
				}
			}
		}
		scan = sources;
		scanIndex = 0;
		if (hasEmpty || canReorganize(time))step = Step.COUNT;
		else startMoving();
	}

	private void startMoving() {
		scanIndex = 0;
		step = targets.isEmpty() ? Step.IDLE : Step.MOVE;
	}

	private void addTarget(ItemVariant item, DrawerStorage slot, DrawerInventoryAccess drawer) {
		targets.computeIfAbsent(item, i -> new ArrayList<>()).add(new Target(slot, drawer.getPriority()));
	}

	/** Machines and hoppers must keep their contents, so items are only taken from plain storage blocks. */
	private static boolean isSource(IInventoryAccess access) {
		BlockInventoryAccess block = blockOf(access);
		BlockState state = block == null ? null : block.getLoadedState();
		return state != null && state.is(StorageTags.DRAWER_SOURCES);
	}

	private int count(IInventoryAccess source) {
		Priority priority = IPriority.get(source);
		if (drawers.stream().noneMatch(d -> priority.compareTo(d.getPriority()) <= 0))return 1;
		int visited = 1;
		for (StorageView<ItemVariant> view : source.<Storage<ItemVariant>>getPlatformHandler()) {
			visited++;
			if (!view.isResourceBlank())counts.addTo(view.getResource(), view.getAmount());
		}
		return visited;
	}

	private void assignEmptySlots() {
		List<EmptySlot> empty = new ArrayList<>();
		for (DrawerInventoryAccess drawer : drawers) {
			for (DrawerStorage slot : drawer.slots()) {
				if (DrawerInventoryAccess.isAssignable(slot))empty.add(new EmptySlot(slot, drawer));
			}
		}
		if (empty.isEmpty())return;
		empty.sort(Comparator.<EmptySlot, Boolean>comparing(e -> !(e.slot() instanceof CompactingDrawerStorage))
				.thenComparing(e -> getCapacity(e.slot()), Comparator.reverseOrder()));

		Comparator<Candidate> mostAbundant = Comparator.comparingLong(Candidate::amount).reversed();
		PriorityQueue<Candidate> unassigned = new PriorityQueue<>(mostAbundant);
		PriorityQueue<Candidate> assigned = new PriorityQueue<>(mostAbundant);
		for (Object2LongMap.Entry<ItemVariant> e : counts.object2LongEntrySet()) {
			ItemVariant item = e.getKey();
			long amount = e.getLongValue();
			for (Target target : targets.getOrDefault(item, List.of()))amount -= getRoom(target.slot(), item);
			if (amount > MIN_CLAIM_AMOUNT)(held.contains(item) ? assigned : unassigned).add(new Candidate(item, amount));
		}

		List<Candidate> rejected = new ArrayList<>();
		for (EmptySlot e : empty) {
			long capacity = getCapacity(e.slot());
			for (int i = 0;i<MAX_CLAIM_TRIES;i++) {
				Candidate candidate = pollBest(unassigned, assigned, capacity);
				if (candidate == null)break;
				long fits = simulateClaim(e, candidate);
				if (fits <= 0) {
					rejected.add(candidate);
					continue;
				}
				addTarget(candidate.item(), e.slot(), e.drawer());
				held.add(candidate.item());
				long left = candidate.amount() - fits;
				if (left > MIN_CLAIM_AMOUNT)assigned.add(new Candidate(candidate.item(), left));
				break;
			}
			for (Candidate c : rejected)(held.contains(c.item()) ? assigned : unassigned).add(c);
			rejected.clear();
		}
	}

	/** Items without a drawer win when they would fill the slot just as well as one that already has a drawer. */
	private static Candidate pollBest(PriorityQueue<Candidate> unassigned, PriorityQueue<Candidate> assigned, long capacity) {
		if (unassigned.isEmpty())return assigned.poll();
		if (assigned.isEmpty())return unassigned.poll();
		return Math.min(unassigned.peek().amount(), capacity) >= Math.min(assigned.peek().amount(), capacity) ? unassigned.poll() : assigned.poll();
	}

	private static long simulateClaim(EmptySlot e, Candidate candidate) {
		if (!e.drawer().accepts(candidate.item(), candidate.amount()))return 0;
		try (Transaction tr = Transaction.openOuter()) {
			long fits = e.slot().insert(candidate.item(), candidate.amount(), tr);
			// Without a compression recipe a compacting drawer is just a small drawer.
			return e.slot() instanceof CompactingDrawerStorage c && c.getActiveSlotCount() < 2 ? 0 : fits;
		}
	}

	/** Locked, voiding, creative and compacting drawers were set up by hand, so they stay as they are. */
	private Map<Priority, List<MovableSlot>> getMovableSlots() {
		Map<Priority, List<MovableSlot>> movable = new EnumMap<>(Priority.class);
		for (DrawerInventoryAccess drawer : drawers) {
			for (DrawerStorage slot : drawer.slots()) {
				if (slot instanceof CompactingDrawerStorage || slot.isLocked() || slot.isVoiding() || slot.isDuping())continue;
				ItemVariant item = null;
				long amount = 0;
				for (StorageView<ItemVariant> view : slot) {
					if (view.isResourceBlank())continue;
					item = view.getResource();
					amount = view.getAmount();
				}
				long capacity = getCapacity(slot);
				if (amount > capacity)continue;
				movable.computeIfAbsent(drawer.getPriority(), p -> new ArrayList<>()).add(new MovableSlot(slot, drawer, item, amount, capacity));
			}
		}
		return movable;
	}

	/** Moving items can only help when the slots differ in size, or when an item uses more than one of them. */
	private static boolean canReorganize(List<MovableSlot> slots) {
		Set<ItemVariant> items = new HashSet<>();
		boolean differs = false, repeats = false;
		for (MovableSlot slot : slots) {
			differs |= slot.capacity() != slots.getFirst().capacity();
			if (slot.item() != null)repeats |= !items.add(slot.item());
		}
		return !items.isEmpty() && (differs || repeats);
	}

	private boolean canReorganize(long time) {
		return Config.get().reorganizeDrawers && time >= nextReorganize && getMovableSlots().values().stream().anyMatch(DrawerNetwork::canReorganize);
	}

	private boolean reorganize(long time) {
		nextReorganize = time + slotCount / REORGANIZE_SLOTS_PER_TICK;
		boolean changed = false;
		for (Map.Entry<Priority, List<MovableSlot>> e : getMovableSlots().entrySet()) {
			List<MovableSlot> slots = e.getValue();
			if (!canReorganize(slots))continue;
			slots.sort(Comparator.comparingLong(MovableSlot::capacity).reversed());
			ItemVariant[] layout = findBetterLayout(slots);
			if (layout != null)changed |= applyLayout(e.getKey(), slots, layout);
			changed |= fillLargestFirst(slots);
		}
		moved |= changed;
		return changed;
	}

	/** Moves items out of smaller slots while a larger one with the same item has space. The slots have to be sorted by size. */
	private static boolean fillLargestFirst(List<MovableSlot> slots) {
		// The layout may have just changed, so the contents are read again.
		Map<ItemVariant, List<MovableSlot>> byItem = new HashMap<>();
		for (MovableSlot slot : slots) {
			for (StorageView<ItemVariant> view : slot.slot()) {
				if (!view.isResourceBlank())byItem.computeIfAbsent(view.getResource(), i -> new ArrayList<>()).add(slot);
			}
		}
		boolean changed = false;
		try (Transaction tr = Transaction.openOuter()) {
			for (Map.Entry<ItemVariant, List<MovableSlot>> e : byItem.entrySet()) {
				ItemVariant item = e.getKey();
				List<MovableSlot> same = e.getValue();
				int from = same.size() - 1;
				for (int to = 0;to<from;to++) {
					MovableSlot large = same.get(to);
					if (!large.drawer().accepts(item, 1))continue;
					while (from > to && large.capacity() > same.get(from).capacity() && getRoom(large.slot(), item) > 0) {
						StorageView<ItemVariant> view = DrawerInventoryAccess.findView(same.get(from).slot(), item);
						if (view != null && !move(view, item, large.slot(), tr))break;
						changed |= view != null;
						if (view == null || view.isResourceBlank())from--;
					}
				}
			}
			if (changed)tr.commit();
		}
		return changed;
	}

	/** Returns the item for every slot, or null if the current layout is about as good. */
	private ItemVariant[] findBetterLayout(List<MovableSlot> slots) {
		Set<DrawerStorage> movable = Collections.newSetFromMap(new IdentityHashMap<>());
		Object2LongOpenHashMap<ItemVariant> totals = new Object2LongOpenHashMap<>(counts);
		for (MovableSlot slot : slots)movable.add(slot.slot());
		targets.forEach((item, list) -> {
			long total = totals.getLong(item);
			for (Target target : list) {
				if (!movable.contains(target.slot()))total -= getRoom(target.slot(), item);
			}
			totals.put(item, Math.max(0, total));
		});
		Set<ItemVariant> kept = new HashSet<>();
		for (MovableSlot slot : slots) {
			if (slot.item() == null)continue;
			kept.add(slot.item());
			totals.addTo(slot.item(), slot.amount());
		}

		Plan current, best;
		// Never committed, the slots are only emptied to see how much of an item they could hold.
		try (Transaction tr = Transaction.openOuter()) {
			for (MovableSlot slot : slots) {
				if (slot.item() != null && slot.slot().extract(slot.item(), slot.amount(), tr) != slot.amount())return null;
			}
			current = plan(slots, totals, kept, true, tr);
			best = plan(slots, totals, kept, false, tr);
		}
		if (best == null)return null;
		// The margin stops items with similar amounts from trading places over and over.
		boolean better = best.stored() >= current.stored() + MIN_CLAIM_AMOUNT || best.stored() >= current.stored() && best.used() < current.used();
		if (!better)return null;

		ItemVariant[] layout = best.items();
		keepInPlace(slots, layout);
		for (int i = 0;i<layout.length;i++) {
			ItemVariant item = slots.get(i).item();
			if (item != null && !item.equals(layout[i]))return layout;
		}
		return null;
	}

	/** Gives the largest slots to the most abundant items. Kept items get at least one slot, returns null if that's impossible. */
	private static Plan plan(List<MovableSlot> slots, Object2LongMap<ItemVariant> totals, Set<ItemVariant> kept, boolean onlyEmpty, Transaction tr) {
		ItemVariant[] items = new ItemVariant[slots.size()];
		Object2LongOpenHashMap<ItemVariant> left = new Object2LongOpenHashMap<>(totals);
		long stored = 0;
		int used = 0, free = 0;
		for (int i = 0;i<items.length;i++) {
			ItemVariant item = onlyEmpty ? slots.get(i).item() : null;
			if (item == null) {
				free++;
				continue;
			}
			items[i] = item;
			long fits = Math.min(left.getLong(item), getCapacity(slots.get(i), item, tr));
			left.addTo(item, -fits);
			stored += fits;
			used++;
		}

		Comparator<Candidate> mostAbundant = Comparator.comparingLong(Candidate::amount).reversed();
		PriorityQueue<Candidate> required = new PriorityQueue<>(mostAbundant);
		PriorityQueue<Candidate> unassigned = new PriorityQueue<>(mostAbundant);
		PriorityQueue<Candidate> assigned = new PriorityQueue<>(mostAbundant);
		for (Object2LongMap.Entry<ItemVariant> e : left.object2LongEntrySet()) {
			boolean keep = kept.contains(e.getKey());
			Candidate candidate = new Candidate(e.getKey(), e.getLongValue());
			if (keep && !onlyEmpty)required.add(candidate);
			else if (candidate.amount() > MIN_CLAIM_AMOUNT)(keep ? assigned : unassigned).add(candidate);
		}

		List<Candidate> rejected = new ArrayList<>();
		for (int i = 0;i<items.length;i++) {
			if (items[i] != null)continue;
			MovableSlot slot = slots.get(i);
			boolean onlyRequired = required.size() >= free--;
			for (int j = 0;j<MAX_CLAIM_TRIES;j++) {
				PriorityQueue<Candidate> fresh = !onlyRequired && (required.isEmpty() || !unassigned.isEmpty()
						&& unassigned.peek().amount() > required.peek().amount()) ? unassigned : required;
				Candidate candidate = onlyRequired ? required.poll() : pollBest(fresh, assigned, slot.capacity());
				if (candidate == null)break;
				ItemVariant item = candidate.item();
				long fits = slot.drawer().accepts(item, candidate.amount()) ? Math.min(candidate.amount(), getCapacity(slot, item, tr)) : 0;
				if (fits <= 0) {
					rejected.add(candidate);
					continue;
				}
				items[i] = item;
				stored += fits;
				used++;
				long rest = candidate.amount() - fits;
				if (rest > (kept.contains(item) && !onlyEmpty ? 0 : MIN_CLAIM_AMOUNT))assigned.add(new Candidate(item, rest));
				break;
			}
			for (Candidate c : rejected) {
				boolean placed = Arrays.asList(items).contains(c.item());
				(placed ? assigned : kept.contains(c.item()) ? required : unassigned).add(c);
			}
			rejected.clear();
		}
		return required.isEmpty() ? new Plan(items, stored, used) : null;
	}

	/** Slots of the same size are interchangeable, so items stay where they are if possible. */
	private static void keepInPlace(List<MovableSlot> slots, ItemVariant[] layout) {
		Map<SlotKind, ArrayDeque<Integer>> misplaced = new HashMap<>();
		for (int i = 0;i<layout.length;i++) {
			if (layout[i] != null && !layout[i].equals(slots.get(i).item()))
				misplaced.computeIfAbsent(new SlotKind(slots.get(i).capacity(), layout[i]), k -> new ArrayDeque<>()).add(i);
		}
		for (int i = 0;i<layout.length;i++) {
			MovableSlot slot = slots.get(i);
			if (slot.item() == null || slot.item().equals(layout[i]))continue;
			ArrayDeque<Integer> others = misplaced.get(new SlotKind(slot.capacity(), slot.item()));
			Integer other = others == null ? null : others.poll();
			if (other == null)continue;
			ItemVariant item = layout[i];
			if (!slot.drawer().accepts(slot.item(), slot.amount()) || item != null && !slots.get(other).drawer().accepts(item, 1))continue;
			layout[i] = slot.item();
			layout[other] = item;
			if (item != null) {
				ArrayDeque<Integer> same = misplaced.get(new SlotKind(slot.capacity(), item));
				same.remove(i);
				if (!item.equals(slots.get(other).item()))same.add(other);
			}
		}
	}

	/** Does everything in a single transaction, so nothing moves unless every item has a place to go. */
	private boolean applyLayout(Priority priority, List<MovableSlot> slots, ItemVariant[] layout) {
		Object2LongOpenHashMap<ItemVariant> loose = new Object2LongOpenHashMap<>();
		Map<ItemVariant, List<DrawerStorage>> destinations = new HashMap<>();
		try (Transaction tr = Transaction.openOuter()) {
			for (int i = 0;i<layout.length;i++) {
				MovableSlot slot = slots.get(i);
				if (layout[i] != null)destinations.computeIfAbsent(layout[i], k -> new ArrayList<>()).add(slot.slot());
				if (slot.item() == null || slot.item().equals(layout[i]))continue;
				if (slot.slot().extract(slot.item(), slot.amount(), tr) != slot.amount() || !slot.slot().isBlank())return false;
				loose.addTo(slot.item(), slot.amount());
			}
			loose.replaceAll((item, amount) -> amount - insertAll(destinations.getOrDefault(item, List.of()), item, amount, tr));
			if (!storeLoose(loose, priority, destinations, tr))return false;
			tr.commit();
			return true;
		}
	}

	/** What doesn't fit in the drawers anymore goes to the chests, taking the place of items that now have more room in the drawers. */
	private boolean storeLoose(Object2LongOpenHashMap<ItemVariant> loose, Priority priority, Map<ItemVariant, List<DrawerStorage>> destinations, Transaction tr) {
		loose.values().removeIf((long amount) -> amount == 0);
		for (int pass = 0;pass<2;pass++) {
			for (IInventoryAccess source : sources) {
				if (loose.isEmpty())return true;
				if (!isSource(source))continue;
				Storage<ItemVariant> storage = source.getPlatformHandler();
				if (pass == 1) {
					if (IPriority.get(source).compareTo(priority) > 0)continue;
					for (StorageView<ItemVariant> view : storage) {
						if (view.isResourceBlank())continue;
						ItemVariant item = view.getResource();
						for (DrawerStorage slot : destinations.getOrDefault(item, List.of())) {
							move(view, item, slot, tr);
							if (view.isResourceBlank())break;
						}
					}
				}
				loose.replaceAll((item, amount) -> amount - storage.insert(item, amount, tr));
				loose.values().removeIf((long amount) -> amount == 0);
			}
		}
		return loose.isEmpty();
	}

	private static long insertAll(List<DrawerStorage> slots, ItemVariant item, long amount, Transaction tr) {
		long inserted = 0;
		for (DrawerStorage slot : slots) {
			if (inserted == amount)break;
			inserted += slot.insert(item, amount - inserted, tr);
		}
		return inserted;
	}

	/** The capacity can depend on the item, the slot has to be empty. */
	private static long getCapacity(MovableSlot slot, ItemVariant item, Transaction outer) {
		try (Transaction tr = outer.openNested()) {
			return slot.slot().insert(item, Long.MAX_VALUE, tr);
		}
	}

	private static long getCapacity(DrawerStorage slot) {
		long capacity = 0;
		for (StorageView<ItemVariant> view : slot)capacity = Math.max(capacity, view.getCapacity());
		return capacity;
	}

	/** Voiding slots accept anything, so the free space has to be checked to not delete stored items. */
	private static long getRoom(DrawerStorage slot, ItemVariant item) {
		if (slot.isBlank())return DrawerInventoryAccess.isAssignable(slot) ? Long.MAX_VALUE : 0;
		if (slot.isDuping())return 0;
		StorageView<ItemVariant> view = DrawerInventoryAccess.findView(slot, item);
		return view == null ? 0 : Math.max(0, view.getCapacity() - view.getAmount());
	}

	private int move(IInventoryAccess source) {
		Priority priority = IPriority.get(source);
		int cost = 1;
		boolean changed = false;
		try (Transaction tr = Transaction.openOuter()) {
			for (StorageView<ItemVariant> view : source.<Storage<ItemVariant>>getPlatformHandler()) {
				cost++;
				if (view.isResourceBlank())continue;
				ItemVariant item = view.getResource();
				List<Target> slots = targets.get(item);
				if (slots == null)continue;
				for (Iterator<Target> itr = slots.iterator();itr.hasNext();) {
					Target target = itr.next();
					// Full slots are dropped, an abundant item can have hundreds of them.
					if (getRoom(target.slot(), item) <= 0 || !isPresent(target.slot())) {
						itr.remove();
						continue;
					}
					if (priority.compareTo(target.priority()) > 0)continue;
					if (move(view, item, target.slot(), tr)) {
						cost += MOVE_COST;
						changed = true;
					}
					if (view.isResourceBlank())break;
				}
				if (slots.isEmpty())targets.remove(item);
			}
			if (changed)tr.commit();
		}
		moved |= changed;
		return cost;
	}

	private static boolean move(StorageView<ItemVariant> from, ItemVariant item, DrawerStorage to, Transaction outer) {
		long max = Math.min(from.getAmount(), getRoom(to, item));
		if (max <= 0)return false;
		try (Transaction tr = outer.openNested()) {
			long fits;
			try (Transaction simulation = tr.openNested()) {
				fits = to.insert(item, max, simulation);
			}
			if (fits <= 0)return false;
			long extracted = from.extract(item, fits, tr);
			if (extracted <= 0 || to.insert(item, extracted, tr) != extracted)return false;
			tr.commit();
			return true;
		}
	}

	/** Goes last in the network: when nothing else has space, any item may start a new drawer slot. */
	private static final class Overflow implements PlatformInventoryAccess, Storage<ItemVariant> {
		private final List<DrawerInventoryAccess> drawers;
		private final IInventoryChangeTracker tracker = new DrawerInventoryAccess.DestinationTracker(this);

		private Overflow(List<DrawerInventoryAccess> drawers) {
			this.drawers = drawers;
		}

		@Override
		public long insert(ItemVariant item, long maxAmount, TransactionContext transaction) {
			long inserted = 0;
			for (DrawerInventoryAccess drawer : drawers) {
				inserted += drawer.insertEmpty(item, maxAmount - inserted, transaction);
				if (inserted == maxAmount)break;
			}
			return inserted;
		}

		@Override
		public boolean supportsExtraction() {
			return false;
		}

		@Override
		public long extract(ItemVariant item, long maxAmount, TransactionContext transaction) {
			return 0;
		}

		@Override
		public Iterator<StorageView<ItemVariant>> iterator() {
			return Collections.emptyIterator();
		}

		@Override
		public Storage<ItemVariant> get() {
			return this;
		}

		@Override
		public IInventoryChangeTracker tracker() {
			return tracker;
		}

		@Override
		public IInventoryAccess getRootHandler(Set<IProxy> dejaVu) {
			return this;
		}

		@Override
		public boolean equals(Object obj) {
			return obj instanceof Overflow other && drawers.equals(other.drawers);
		}

		@Override
		public int hashCode() {
			return drawers.hashCode();
		}
	}
}
