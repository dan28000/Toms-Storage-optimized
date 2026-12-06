package com.tom.storagemod.screen;

import java.util.Locale;
import java.util.function.Consumer;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;

import com.tom.storagemod.StorageMod;
import com.tom.storagemod.item.IItemFilter;
import com.tom.storagemod.menu.InventoryConfiguratorMenu;
import com.tom.storagemod.menu.slot.ItemFilterSlot;
import com.tom.storagemod.screen.widget.EnumCycleButton;
import com.tom.storagemod.screen.widget.IconButton;
import com.tom.storagemod.screen.widget.ToggleButton;
import com.tom.storagemod.util.Priority;

public class InventoryConfiguratorScreen extends TSContainerScreen<InventoryConfiguratorMenu> {
	private static final Identifier GUI_TEXTURES = Identifier.tryBuild(StorageMod.modid, "textures/gui/inventory_configurator.png");
	protected EnumCycleButton<Priority> buttonPriority;
	protected EnumCycleButton<Direction> buttonSide;
	protected IconButton buttonAddConnected, buttonRemoveAll, buttonRemoveFilter;
	protected ToggleButton buttonSkip, buttonKeepLast;
	private EditBox minimumCount;
	private Button applyMinimumCount;
	private Button routingMode;
	private Button moveStock;
	private int displayedMinimumCount;

	public InventoryConfiguratorScreen(InventoryConfiguratorMenu menu, Inventory p_97742_, Component p_97743_) {
		super(menu, p_97742_, p_97743_);
	}

	@Override
	protected void init() {
		super.init();

		buttonPriority = addRenderableWidget(new EnumCycleButton<>(leftPos - 18, topPos + 5, Component.translatable("narrator.toms_storage.priority"), "priority", Priority.VALUES, n -> {
			buttonPriority.setState(n);
			click(n.ordinal() << 3);
		}));

		buttonAddConnected = addRenderableWidget(new IconButton(leftPos - 18, topPos + 5 + 18, Component.translatable("narrator.toms_storage.add"), Identifier.tryBuild(StorageMod.modid, "icons/add"), () -> {
			click(1);
		}));
		buttonAddConnected.setTooltip(Tooltip.create(Component.translatable("tooltip.toms_storage.inv_config.add_connected")));

		buttonRemoveAll = addRenderableWidget(new IconButton(leftPos - 18, topPos + 5 + 18 * 2, Component.translatable("narrator.toms_storage.removeAll"), Identifier.tryBuild(StorageMod.modid, "icons/deny"), () -> {
			click(2);
		}));
		buttonRemoveAll.setTooltip(Tooltip.create(Component.translatable("tooltip.toms_storage.inv_config.remove_all_connected")));

		buttonSide = addRenderableWidget(new EnumCycleButton<>(leftPos - 18, topPos + 5 + 18 * 3, Component.translatable("narrator.toms_storage.side"), "side", Direction.values(), n -> {
			buttonSide.setState(n);
			click((n.ordinal() << 3) | 3);
		}));

		buttonSkip = addRenderableWidget(ToggleButton.builder(leftPos - 18, topPos + 5 + 18 * 4).
				name(Component.translatable("narrator.toms_storage.skip")).
				iconOff(Identifier.tryBuild(StorageMod.modid, "icons/include_inv")).
				iconOn(Identifier.tryBuild(StorageMod.modid, "icons/skip_inv")).
				build(s -> {
					click(((s ? 1 : 0) << 3) | 4);
				}));
		buttonSkip.setTooltip(
				Tooltip.create(Component.translatable("tooltip.toms_storage.inv_config.include")),
				Tooltip.create(Component.translatable("tooltip.toms_storage.inv_config.skip")));

		buttonKeepLast = addRenderableWidget(ToggleButton.builder(leftPos - 18, topPos + 5 + 18 * 5).
				name(Component.translatable("narrator.toms_storage.skip")).
				iconOff(Identifier.tryBuild(StorageMod.modid, "icons/keep_last_off")).
				iconOn(Identifier.tryBuild(StorageMod.modid, "icons/keep_last_1")).
				build(s -> {
					click(((s ? 1 : 0) << 3) | 5);
				}));
		buttonKeepLast.setTooltip(
				Tooltip.create(Component.translatable("tooltip.toms_storage.keepLast_off")),
				Tooltip.create(Component.translatable("tooltip.toms_storage.keepLast_on")));

		buttonPriority.tooltipFactory = s -> Tooltip.create(Component.translatable("tooltip.toms_storage.priority_" + s.name().toLowerCase(Locale.ROOT)));
		buttonSide.tooltipFactory = s -> Tooltip.create(Component.translatable("tooltip.toms_storage.side_" + s.name().toLowerCase(Locale.ROOT)));

		buttonRemoveFilter = addRenderableWidget(new IconButton(leftPos + imageWidth - 22, topPos - 22, Component.translatable("narrator.toms_storage.removeFilter"), Identifier.tryBuild(StorageMod.modid, "icons/deny"), () -> {
			click(7);
		}));
		buttonRemoveFilter.setTooltip(Tooltip.create(Component.translatable("tooltip.toms_storage.inv_config.remove_filter")));

		Component countLabel = Component.translatable("label.toms_storage.inv_config.minimum_network_count");
		minimumCount = addRenderableWidget(new EditBox(font, leftPos + 64, topPos + 53, 62, 16, countLabel));
		minimumCount.setMaxLength(10);
		minimumCount.setTooltip(Tooltip.create(Component.translatable("tooltip.toms_storage.inv_config.minimum_network_count")));
		applyMinimumCount = addRenderableWidget(Button.builder(Component.translatable("button.toms_storage.inv_config.apply"), button ->
			menu.sendMinimumNetworkCount(parseMinimumCount(minimumCount.getValue())))
				.bounds(leftPos + 130, topPos + 53, 38, 16).build());
		minimumCount.setResponder(this::updateApplyMinimumCount);
		syncMinimumCount();

		routingMode = addRenderableWidget(Button.builder(Component.empty(), button -> menu.sendAutomaticRouting(!menu.automaticRouting))
				.bounds(leftPos + 103, topPos + 31, 65, 18).build());
		routingMode.setTooltip(Tooltip.create(Component.translatable("tooltip.toms_storage.inv_config.routing_mode")));
		moveStock = addRenderableWidget(Button.builder(Component.empty(), button -> menu.sendMoveExistingStock(!menu.moveExistingStock))
				.bounds(leftPos + 8, topPos + 31, 69, 18).build());
		moveStock.setTooltip(Tooltip.create(Component.translatable("tooltip.toms_storage.inv_config.move_stock")));
		updateRoutingButtons();
	}

	private void updateRoutingButtons() {
		routingMode.visible = menu.supportsAutomaticRouting;
		routingMode.setMessage(Component.translatable(menu.automaticRouting
				? "button.toms_storage.inv_config.automatic" : "button.toms_storage.inv_config.manual"));
		moveStock.visible = menu.supportsStockMoves;
		moveStock.setMessage(Component.translatable(menu.moveExistingStock
				? "button.toms_storage.inv_config.move_stock_on" : "button.toms_storage.inv_config.move_stock_off"));
	}

	private static int parseMinimumCount(String value) {
		if (value.isEmpty() || !value.chars().allMatch(c -> c >= '0' && c <= '9'))return -1;
		try {
			return Integer.parseInt(value);
		} catch (NumberFormatException e) {
			return -1;
		}
	}

	private void updateApplyMinimumCount(String value) {
		int count = parseMinimumCount(value);
		applyMinimumCount.active = count >= 0 && count != displayedMinimumCount;
	}

	private void syncMinimumCount() {
		displayedMinimumCount = menu.minimumNetworkCount;
		minimumCount.setValue(Integer.toString(displayedMinimumCount));
		updateApplyMinimumCount(minimumCount.getValue());
	}

	@Override
	protected void containerTick() {
		super.containerTick();
		if (displayedMinimumCount != menu.minimumNetworkCount)syncMinimumCount();
		updateRoutingButtons();
	}

	@Override
	protected void extractLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
		super.extractLabels(graphics, mouseX, mouseY);
		graphics.text(font, Component.translatable("label.toms_storage.inv_config.minimum_network_count"), 8, 57, 0xFF404040, false);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a) {
		buttonPriority.setState(menu.priority);
		buttonSide.setState(menu.side);
		buttonSkip.setState(menu.skip);
		buttonKeepLast.setState(menu.keepLast);
		super.extractRenderState(graphics, mouseX, mouseY, a);
	}

	@Override
	public void extractBackground(final GuiGraphicsExtractor gr, final int mouseX, final int mouseY,
			final float a) {
		super.extractBackground(gr, mouseX, mouseY, a);
		int i = (this.width - this.imageWidth) / 2;
		int j = (this.height - this.imageHeight) / 2;
		gr.blit(RenderPipelines.GUI_TEXTURED, GUI_TEXTURES, i, j, 0, 0, this.imageWidth, this.imageHeight, 256, 256);
	}

	private void click(int id) {
		this.minecraft.gameMode.handleInventoryButtonClick(this.menu.containerId, id);
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent mouseButtonEvent, boolean bl) {
		if (mouseButtonEvent.button() == 1 && hoveredSlot instanceof ItemFilterSlot && hoveredSlot.getItem().getItem() instanceof IItemFilter) {
			click((hoveredSlot.index << 3) | 6);
			return true;
		}
		return super.mouseClicked(mouseButtonEvent, bl);
	}

	@Override
	public void getExclusionAreas(Consumer<Box> consumer) {
		consumer.accept(new Box(leftPos - 20, topPos, 25, 110));
	}
}
