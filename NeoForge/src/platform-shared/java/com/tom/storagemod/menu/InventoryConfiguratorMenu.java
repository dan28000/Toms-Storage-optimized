package com.tom.storagemod.menu;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.ValueInput;

import com.mojang.serialization.Codec;

import com.tom.storagemod.Content;
import com.tom.storagemod.components.ConfiguratorComponent;
import com.tom.storagemod.inventory.BlockFilter;
import com.tom.storagemod.inventory.PlatformInventoryAccess;
import com.tom.storagemod.item.IItemFilter;
import com.tom.storagemod.menu.slot.ItemFilterSlot;
import com.tom.storagemod.network.NetworkHandler;
import com.tom.storagemod.util.DataSlots;
import com.tom.storagemod.util.IDataReceiver;
import com.tom.storagemod.util.IntDataSlots;
import com.tom.storagemod.util.NetworkDirtyPropagation;
import com.tom.storagemod.util.Priority;

public class InventoryConfiguratorMenu extends AbstractContainerMenu implements IDataReceiver {
	private static final String MINIMUM_NETWORK_COUNT = "minimum_network_count";
	private static final String AUTOMATIC_ROUTING = "automatic_routing";
	private static final String MOVE_EXISTING_STOCK = "move_existing_stock";
	private final Player player;
	private BlockPos pos;
	private BlockFilter filter;
	private InteractionHand hand;
	public Direction side = Direction.DOWN;
	public Priority priority = Priority.NORMAL;
	public boolean skip, keepLast;
	public int minimumNetworkCount;
	public boolean supportsAutomaticRouting, automaticRouting;
	public boolean supportsStockMoves, moveExistingStock;
	private boolean isClosed = false;

	public InventoryConfiguratorMenu(int wid, Inventory pinv) {
		this(wid, pinv, null, null, null);
	}

	public InventoryConfiguratorMenu(int wid, Inventory pinv, BlockPos te, BlockFilter f, InteractionHand hand) {
		super(Content.invConfigMenu.get(), wid);
		player = pinv.player;
		this.pos = te;
		this.filter = f;
		this.hand = hand;

		Container inv = f == null ? new SimpleContainer(1) : f.filter;

		addSlot(new ItemFilterSlot(inv, 0, 80, 32));

		for(int k = 0; k < 3; ++k) {
			for(int i1 = 0; i1 < 9; ++i1) {
				this.addSlot(new Slot(pinv, i1 + k * 9 + 9, 8 + i1 * 18, 84 + k * 18));
			}
		}

		for(int l = 0; l < 9; ++l) {
			this.addSlot(new Slot(pinv, l, 8 + l * 18, 142));
		}

		addDataSlot(DataSlots.create(v -> priority = Priority.VALUES[v % Priority.VALUES.length], () -> f.getPriority().ordinal()));
		addDataSlot(DataSlots.create(v -> side = Direction.from3DDataValue(v), () -> f.getSide().ordinal()));
		addDataSlot(DataSlots.create(v -> skip = v != 0, () -> f.skip() ? 1 : 0));
		addDataSlot(DataSlots.create(v -> keepLast = v != 0, () -> f.isKeepLast() ? 1 : 0));
		addDataSlots(IntDataSlots.create(v -> minimumNetworkCount = v, () -> f == null ? 0 : f.getMinimumNetworkCount()));
		addDataSlot(DataSlots.create(v -> supportsAutomaticRouting = v != 0,
				() -> f != null && PlatformInventoryAccess.supportsAutomaticRouting(player.level(), pos) ? 1 : 0));
		addDataSlot(DataSlots.create(v -> automaticRouting = v != 0, () -> f != null && f.isAutomaticRouting() ? 1 : 0));
		addDataSlot(DataSlots.create(v -> supportsStockMoves = v != 0,
				() -> f != null && PlatformInventoryAccess.supportsStockMoves(player.level(), pos) ? 1 : 0));
		addDataSlot(DataSlots.create(v -> moveExistingStock = v != 0, () -> f != null && f.getStockMove() != null ? 1 : 0));
	}

	public void sendMinimumNetworkCount(int count) {
		CompoundTag tag = new CompoundTag();
		tag.putInt("menu_id", containerId);
		tag.putInt(MINIMUM_NETWORK_COUNT, count);
		NetworkHandler.sendDataToServer(tag);
	}

	public void sendAutomaticRouting(boolean automatic) {
		sendRoutingToggle(AUTOMATIC_ROUTING, automatic);
	}

	public void sendMoveExistingStock(boolean enabled) {
		sendRoutingToggle(MOVE_EXISTING_STOCK, enabled);
	}

	private void sendRoutingToggle(String key, boolean enabled) {
		CompoundTag tag = new CompoundTag();
		tag.putInt("menu_id", containerId);
		tag.putBoolean(key, enabled);
		NetworkHandler.sendDataToServer(tag);
	}

	@Override
	public void receive(ValueInput tag) {
		if (filter == null || player.isSpectator() || !stillValid(player) || tag.getIntOr("menu_id", -1) != containerId)return;
		var level = player.level();
		if (!level.isLoaded(pos) || BlockFilter.getFilterAt(level, pos) != filter)return;
		int count = tag.getIntOr(MINIMUM_NETWORK_COUNT, -1);
		if (count >= 0) {
			filter.setMinimumNetworkCount(count);
			level.blockEntityChanged(pos);
		}
		if (PlatformInventoryAccess.supportsAutomaticRouting(level, pos)) {
			tag.read(AUTOMATIC_ROUTING, Codec.BOOL).ifPresent(automatic -> {
				if (filter.isAutomaticRouting() == automatic)return;
				filter.setAutomaticRouting(automatic);
				level.blockEntityChanged(pos);
				NetworkDirtyPropagation.onBlockChanged(level, pos, level.getBlockState(pos));
			});
		}
		if (PlatformInventoryAccess.supportsStockMoves(level, pos)) {
			tag.read(MOVE_EXISTING_STOCK, Codec.BOOL).ifPresent(enabled -> {
				if ((filter.getStockMove() != null) == enabled)return;
				filter.setMoveExistingStock(enabled);
				level.blockEntityChanged(pos);
				NetworkDirtyPropagation.onBlockChanged(level, pos, level.getBlockState(pos));
			});
		}
	}

	@Override
	public ItemStack quickMoveStack(Player p_38941_, int p_38942_) {
		return ItemStack.EMPTY;
	}

	@Override
	public boolean stillValid(Player player) {
		return (pos == null || player.distanceToSqr(pos.getX(), pos.getY(), pos.getZ()) < 256) && !isClosed;
	}

	@Override
	public boolean clickMenuButton(Player player, int id) {
		int mode = id & 0b111;
		int arg = id >> 3;
		switch (mode) {
		case 0:
			filter.setPriority(Priority.VALUES[arg % Priority.VALUES.length]);
			break;

		case 1:
		{
			ItemStack is = player.getItemInHand(hand);
			if (is.is(Content.invConfig.get())) {
				var c = new ConfiguratorComponent.Configurator(is, player.level().getGameTime());
				c.startSelection(pos, filter.getConnectedBlocks());
				isClosed = true;
			}
		}
		break;

		case 2:
		{
			filter.getConnectedBlocks().clear();
			filter.getConnectedBlocks().add(filter.getMainPos());
			ItemStack is = player.getItemInHand(hand);
			if (is.is(Content.invConfig.get())) {
				var c = new ConfiguratorComponent.Configurator(is, player.level().getGameTime());
				c.setSelection(filter.getConnectedBlocks());
			}
		}
		break;

		case 3:
			filter.setSide(Direction.from3DDataValue(arg));
			break;

		case 4:
			filter.setSkip(arg != 0);
			break;

		case 5:
			filter.setKeepLast(arg != 0);
			break;

		case 6:
		{
			if (arg >= 0 && arg < slots.size()) {
				Slot s = slots.get(arg);
				if (s instanceof ItemFilterSlot && s.getItem().getItem() instanceof IItemFilter f) {
					f.openGui(s.getItem(), player, () -> s.getItem().getItem() == f, filter::markFilterDirty);
				}
			}
		}
		break;

		case 7: {
			isClosed = true;
			PlatformInventoryAccess.removeBlockFilterAt(player.level(), pos);
		}
		break;

		default:
			break;
		}

		player.level().blockEntityChanged(pos);

		return true;
	}

	@Override
	public void removed(Player player) {
		super.removed(player);
		if (!player.level().isClientSide())
			player.level().blockEntityChanged(pos);
	}
}
