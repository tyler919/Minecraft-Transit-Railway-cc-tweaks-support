package org.mtr.mod.block;

import org.mtr.core.data.TransportMode;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.mapping.holder.*;
import org.mtr.mapping.mapper.BlockEntityExtension;
import org.mtr.mapping.mapper.BlockWithEntity;
import org.mtr.mapping.mapper.TextHelper;
import org.mtr.mapping.tool.HolderBase;
import org.mtr.mod.BlockEntityTypes;
import org.mtr.mod.Init;
import org.mtr.mod.data.SelfConnectingRailLink;
import org.mtr.mod.data.SelfConnectingRails;
import org.mtr.mod.packet.PacketDeleteData;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;

/**
 * A rail node that remembers its rails, so they come back when the node is placed as part of a structure. Rails aren't blocks, so a structure
 * file can't hold them otherwise. It works with every rail tool, just like a normal rail node.
 *
 * @see SelfConnectingRails
 */
public class BlockSelfConnectingNode extends BlockNode implements BlockWithEntity {

	/**
	 * Clockwise quarter turns and mirroring since the rails were written down. Structures turn block states but not block entities.
	 */
	public static final IntegerProperty TURN = IntegerProperty.of("turn", 0, 3);
	public static final BooleanProperty MIRRORED = BooleanProperty.of("mirrored");

	public BlockSelfConnectingNode() {
		super(TransportMode.TRAIN);
		setDefaultState2(getDefaultState2().with(new Property<>(TURN.data), 0).with(new Property<>(MIRRORED.data), false));
	}

	@Nonnull
	@Override
	public BlockEntityExtension createBlockEntity(BlockPos blockPos, BlockState blockState) {
		return new BlockEntity(blockPos, blockState);
	}

	@Nonnull
	@Override
	public BlockState rotate2(BlockState state, BlockRotation rotation) {
		final int turn = rotation == BlockRotation.CLOCKWISE_90 ? 1 : rotation == BlockRotation.CLOCKWISE_180 ? 2 : rotation == BlockRotation.COUNTERCLOCKWISE_90 ? 3 : 0;
		final int oldTurn = IBlock.getStatePropertySafe(state, TURN);
		return withAngle(state, getAngle(state) + turn * 90).with(new Property<>(TURN.data), (oldTurn + turn) % 4);
	}

	@Nonnull
	@Override
	public BlockState mirror2(BlockState state, Mirror mirror) {
		if (mirror == Mirror.NONE) {
			return state;
		}
		// Flipping north and south is the same as flipping east and west, then turning around
		final int oldTurn = IBlock.getStatePropertySafe(state, TURN);
		return withAngle(state, 180 - getAngle(state))
				.with(new Property<>(TURN.data), ((mirror == Mirror.LEFT_RIGHT ? 6 : 4) - oldTurn) % 4)
				.with(new Property<>(MIRRORED.data), !IBlock.getStatePropertySafe(state, MIRRORED));
	}

	@Override
	public void onStateReplaced2(BlockState state, World world, BlockPos pos, BlockState newState, boolean moved) {
		if (!world.isClient() && !(newState.getBlock().data instanceof BlockSelfConnectingNode)) {
			// Unlike normal nodes, these are often removed by commands or by placing another structure on top, so don't leave rails behind
			SelfConnectingRails.onNodeRemoved(world, pos);
			PacketDeleteData.sendDirectlyToServerRailNodePosition(ServerWorld.cast(world), Init.blockPosToPosition(pos));
		}
		super.onStateReplaced2(state, world, pos, newState, moved);
	}

	@Override
	public void addBlockProperties(List<HolderBase<?>> properties) {
		super.addBlockProperties(properties);
		properties.add(TURN);
		properties.add(MIRRORED);
	}

	@Override
	public void addTooltips(ItemStack stack, @Nullable BlockView world, List<MutableText> tooltip, TooltipContext options) {
		for (int i = 1; i <= 3; i++) {
			tooltip.add(TextHelper.translatable("tooltip.mtr.self_connecting_rail_" + i).formatted(TextFormatting.GRAY));
		}
	}

	private static BlockState withAngle(BlockState state, float angle) {
		final float newAngle = angle % 180;
		return state
				.with(new Property<>(FACING.data), newAngle < 90)
				.with(new Property<>(IS_45.data), newAngle % 90 >= 45)
				.with(new Property<>(IS_22_5.data), newAngle % 45 != 0);
	}

	public static class BlockEntity extends BlockEntityExtension {

		private boolean newlyPlaced;
		private boolean looking;
		private final ObjectArrayList<SelfConnectingRailLink> links = new ObjectArrayList<>();

		private static final String KEY_RAILS = "rails";
		private static final String KEY_NEWLY_PLACED = "newly_placed";
		private static final String KEY_LOOKING = "looking";
		private static final String KEY_SAVED_AT = "saved_at";

		public BlockEntity(BlockPos pos, BlockState state) {
			super(BlockEntityTypes.SELF_CONNECTING_RAIL.get(), pos, state);
		}

		@Override
		public void readCompoundTag(CompoundTag compoundTag) {
			links.clear();
			links.addAll(SelfConnectingRailLink.read(compoundTag.getString(KEY_RAILS)));
			looking = compoundTag.getBoolean(KEY_LOOKING);
			// A chunk always writes down where the block is, while a structure never does. Some building tools do, but then the place is different.
			final boolean isCopy = !compoundTag.contains("x") || !compoundTag.contains(KEY_SAVED_AT) || compoundTag.getLong(KEY_SAVED_AT) != getPos2().asLong();
			newlyPlaced = isCopy || compoundTag.getBoolean(KEY_NEWLY_PLACED);
			super.readCompoundTag(compoundTag);
		}

		@Override
		public void writeCompoundTag(CompoundTag compoundTag) {
			compoundTag.putString(KEY_RAILS, SelfConnectingRailLink.write(links));
			compoundTag.putBoolean(KEY_LOOKING, looking);
			compoundTag.putBoolean(KEY_NEWLY_PLACED, newlyPlaced);
			compoundTag.putLong(KEY_SAVED_AT, getPos2().asLong());
			super.writeCompoundTag(compoundTag);
		}

		@Override
		public void blockEntityTick() {
			final World world = getWorld2();
			if (world != null && !world.isClient()) {
				SelfConnectingRails.submit(world, this);
			}
		}

		public ObjectArrayList<SelfConnectingRailLink> getLinks() {
			return links;
		}

		/**
		 * Adds a rail, or replaces the one that goes to the same place.
		 */
		public void addLink(SelfConnectingRailLink link) {
			links.removeIf(link::hasSameTarget);
			links.add(link);
			markDirty2();
		}

		public void setLinks(ObjectArrayList<SelfConnectingRailLink> newLinks) {
			final ObjectArrayList<SelfConnectingRailLink> copy = new ObjectArrayList<>(newLinks);
			links.clear();
			links.addAll(copy);
			markDirty2();
		}

		public boolean removeLink(SelfConnectingRailLink link) {
			final boolean removed = links.removeIf(link::hasSameTarget);
			if (removed) {
				markDirty2();
			}
			return removed;
		}

		/**
		 * @return whether the node was just placed by a structure and its own rails still have to be laid
		 */
		public boolean isNewlyPlaced() {
			return newlyPlaced;
		}

		/**
		 * @return whether the node actively joins its open ends to other pieces. Two ends are only joined if at least one of them is looking. Nodes from a
		 * structure start out looking; nodes placed by hand and nodes that lost a rail don't look, but can still be found.
		 */
		public boolean isLooking() {
			return looking;
		}

		public void setStatus(boolean newlyPlaced, boolean looking) {
			this.newlyPlaced = newlyPlaced;
			this.looking = looking;
			markDirty2();
		}
	}
}
