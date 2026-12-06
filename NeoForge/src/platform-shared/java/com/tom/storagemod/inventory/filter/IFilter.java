package com.tom.storagemod.inventory.filter;

import java.util.ArrayList;
import java.util.List;

import com.tom.storagemod.inventory.BlockFilter.StockMove;
import com.tom.storagemod.inventory.StoredItemStack;
import com.tom.storagemod.util.Priority;

public interface IFilter {
	ItemPredicate getItemPred();
	boolean isKeepLast();
	Priority getPriority();

	default int getMinimumNetworkCount() {
		return 0;
	}

	default boolean isAutomaticRouting() {
		return false;
	}

	default StockMove getStockMove() {
		return null;
	}

	public static class MultiFilter implements IFilter, ItemPredicate {
		private List<IFilter> filters = new ArrayList<>();

		public MultiFilter(IFilter... filters) {
			for (IFilter f : filters) {
				if (f instanceof MultiFilter mf) {
					for (IFilter nf : mf.filters) {
						add(nf);
					}
				} else {
					add(f);
				}
			}
		}

		private void add(IFilter nf) {
			if (!filters.contains(nf)) {
				filters.add(nf);
			}
		}

		@Override
		public ItemPredicate getItemPred() {
			return this;
		}

		@Override
		public boolean isKeepLast() {
			for (IFilter f : filters) {
				if (f.isKeepLast())return true;
			}
			return false;
		}

		@Override
		public Priority getPriority() {
			int s = 0;
			for (IFilter f : filters) {
				s += f.getPriority().getSorting();
			}
			return Priority.fromSorting(s);
		}

		@Override
		public int getMinimumNetworkCount() {
			int minimum = 0;
			for (IFilter f : filters) {
				minimum = Math.max(minimum, f.getMinimumNetworkCount());
			}
			return minimum;
		}

		@Override
		public boolean isAutomaticRouting() {
			return filters.stream().anyMatch(IFilter::isAutomaticRouting);
		}

		@Override
		public StockMove getStockMove() {
			for (IFilter filter : filters) {
				StockMove move = filter.getStockMove();
				if (move != null)return move;
			}
			return null;
		}

		@Override
		public boolean test(StoredItemStack stack) {
			for (IFilter f : filters) {
				if(!f.getItemPred().test(stack))
					return false;
			}
			return true;
		}

		@Override
		public void updateState() {
			for (IFilter f : filters) {
				f.getItemPred().updateState();
			}
		}

		@Override
		public String toString() {
			return filters.toString();
		}
	}
}
