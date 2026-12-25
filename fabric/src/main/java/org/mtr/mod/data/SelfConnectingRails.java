package org.mtr.mod.data;

import org.mtr.core.data.Position;
import org.mtr.core.data.Rail;
import org.mtr.core.data.TransportMode;
import org.mtr.core.data.TwoPositionsBase;
import org.mtr.core.tool.Angle;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectObjectImmutablePair;
import org.mtr.mapping.holder.*;
import org.mtr.mod.Init;
import org.mtr.mod.block.BlockNode;
import org.mtr.mod.block.BlockSelfConnectingNode;
import org.mtr.mod.block.IBlock;
import org.mtr.mod.client.CustomResourceLoader;
import org.mtr.mod.packet.PacketDeleteData;
import org.mtr.mod.packet.PacketUpdateData;

import javax.annotation.Nullable;
import java.util.Comparator;

/**
 * Lays rails by itself for {@link BlockSelfConnectingNode}s placed by a structure:
 * <ol>
 * <li>the rails that were there when the structure was saved, then</li>
 * <li>a rail from each open end to the open end of the piece next to it.</li>
 * </ol>
 * Runs on the server thread only. Normal rail nodes are never changed, except when a saved rail ends at one.
 */
public final class SelfConnectingRails {

	private static final int CHECK_INTERVAL = 20;
	private static final Object2ObjectOpenHashMap<String, ObjectArrayList<BlockSelfConnectingNode.BlockEntity>> NODES = new Object2ObjectOpenHashMap<>();

	public static void clear() {
		NODES.clear();
	}

	/**
	 * Called every tick by every loaded node.
	 */
	public static void submit(World world, BlockSelfConnectingNode.BlockEntity node) {
		if (world.getTime() % CHECK_INTERVAL == 0) {
			NODES.computeIfAbsent(Init.getWorldId(world), key -> new ObjectArrayList<>()).add(node);
		}
	}

	/**
	 * Called at the end of every tick, when all loaded nodes had a chance to submit themselves.
	 */
	public static void tick(ServerWorld serverWorld) {
		if (NODES.isEmpty()) {
			return;
		}

		final World world = new World(serverWorld.data);
		final ObjectArrayList<BlockSelfConnectingNode.BlockEntity> nodes = NODES.remove(Init.getWorldId(world));
		if (nodes != null) {
			nodes.removeIf(node -> getNode(world, node.getPos2()) != node);
			nodes.forEach(node -> checkOwnRails(world, node));
			joinOpenEnds(world, nodes);
		}
	}

	/**
	 * Called when a player connects two nodes with a rail connector.
	 */
	public static void onConnect(World world, BlockPos posStart, BlockPos posEnd, RailType railType, boolean isOneWay) {
		final SelfConnectingRailLink link = createLink(posStart, posEnd, SelfConnectingRailLink.Type.fromRailType(railType), isOneWay ? 0 : railType.speedLimit, railType.speedLimit);
		addLink(world, posStart, link);
		addLink(world, posEnd, link.reverse());
	}

	/**
	 * Called when a player removes a rail.
	 */
	public static void onRemove(World world, BlockPos posStart, BlockPos posEnd) {
		final SelfConnectingRailLink link = createLink(posStart, posEnd, SelfConnectingRailLink.Type.NORMAL, 0, 0);
		removeLink(getNode(world, posStart), link);
		removeLink(getNode(world, posEnd), link.reverse());
	}

	/**
	 * Called when a node is about to disappear. The nodes it was connected to get an open end again.
	 */
	public static void onNodeRemoved(World world, BlockPos blockPos) {
		final BlockSelfConnectingNode.BlockEntity node = getNode(world, blockPos);
		if (node != null && !node.isNewlyPlaced()) {
			node.getLinks().forEach(link -> {
				final BlockPos targetPos = getTarget(blockPos, link);
				if (isLoaded(world, targetPos)) {
					removeLink(getNode(world, targetPos), link.reverse());
				}
			});
		}
	}

	private static void checkOwnRails(World world, BlockSelfConnectingNode.BlockEntity node) {
		final BlockPos blockPos = node.getPos2();
		final boolean newlyPlaced = node.isNewlyPlaced();

		if (newlyPlaced) {
			straighten(world, node);
		}

		boolean waiting = false;
		for (final SelfConnectingRailLink link : new ObjectArrayList<>(node.getLinks())) {
			final BlockPos targetPos = getTarget(blockPos, link);
			if (!isLoaded(world, targetPos)) {
				waiting = true;
			} else if (!hasTarget(world, targetPos, link) || newlyPlaced && !layRail(world, blockPos, targetPos, link)) {
				// The other end isn't part of this structure or is gone, so this side is an open end now
				removeLink(node, link);
				PacketDeleteData.sendDirectlyToServerRailId(ServerWorld.cast(world), TwoPositionsBase.getHexId(Init.blockPosToPosition(blockPos), Init.blockPosToPosition(targetPos)));
			} else if (newlyPlaced) {
				addLink(world, targetPos, link.reverse());
			}
		}

		if (newlyPlaced && !waiting) {
			node.setStatus(false, true);
		}

		setConnected(world, blockPos, !node.getLinks().isEmpty());
	}

	/**
	 * If the structure was turned or mirrored, do the same to the rails.
	 */
	private static void straighten(World world, BlockSelfConnectingNode.BlockEntity node) {
		final BlockState state = world.getBlockState(node.getPos2());
		final int turn = IBlock.getStatePropertySafe(state, BlockSelfConnectingNode.TURN);
		final boolean mirrored = IBlock.getStatePropertySafe(state, BlockSelfConnectingNode.MIRRORED);
		if (turn != 0 || mirrored) {
			final ObjectArrayList<SelfConnectingRailLink> newLinks = new ObjectArrayList<>();
			node.getLinks().forEach(link -> newLinks.add(link.transform(mirrored, turn)));
			node.setLinks(newLinks);
			world.setBlockState(node.getPos2(), state.with(new Property<>(BlockSelfConnectingNode.TURN.data), 0).with(new Property<>(BlockSelfConnectingNode.MIRRORED.data), false));
		}
	}

	private static void joinOpenEnds(World world, ObjectArrayList<BlockSelfConnectingNode.BlockEntity> nodes) {
		final ObjectArrayList<OpenEnd> openEnds = new ObjectArrayList<>();
		nodes.forEach(node -> {
			if (!node.isNewlyPlaced()) {
				addOpenEnds(world, node, openEnds);
			}
		});

		final ObjectArrayList<ObjectObjectImmutablePair<OpenEnd, OpenEnd>> pairs = new ObjectArrayList<>();
		for (int i = 0; i < openEnds.size(); i++) {
			for (int j = i + 1; j < openEnds.size(); j++) {
				final OpenEnd openEnd1 = openEnds.get(i);
				final OpenEnd openEnd2 = openEnds.get(j);
				if (openEnd1.node != openEnd2.node && (openEnd1.canTake(openEnd2) || openEnd2.canTake(openEnd1)) && openEnd1.end.canJoin(openEnd2.end)) {
					pairs.add(new ObjectObjectImmutablePair<>(openEnd1, openEnd2));
				}
			}
		}

		// Closest first, so that tracks next to each other don't get mixed up
		pairs.sort(Comparator.comparingDouble(pair -> pair.left().end.getDistance(pair.right().end)));
		pairs.forEach(pair -> {
			final OpenEnd openEnd1 = pair.left();
			final OpenEnd openEnd2 = pair.right();
			if (!openEnd1.used && !openEnd2.used) {
				final BlockPos blockPos1 = openEnd1.node.getPos2();
				final BlockPos blockPos2 = openEnd2.node.getPos2();
				final SelfConnectingRailLink link = createLink(
						blockPos1, blockPos2, SelfConnectingRailLink.Type.JOIN,
						SelfConnectingRailEnd.getJoinSpeed(openEnd1.end.speedOut, openEnd2.end.speedIn),
						SelfConnectingRailEnd.getJoinSpeed(openEnd2.end.speedOut, openEnd1.end.speedIn)
				);
				// There can only be one rail between two nodes
				if (openEnd1.node.getLinks().stream().noneMatch(link::hasSameTarget) && layRail(world, blockPos1, blockPos2, link)) {
					openEnd1.used = true;
					openEnd2.used = true;
					removeOldJoin(world, openEnd1);
					removeOldJoin(world, openEnd2);
					openEnd1.node.addLink(link);
					openEnd2.node.addLink(link.reverse());
				}
			}
		});
	}

	private static void addOpenEnds(World world, BlockSelfConnectingNode.BlockEntity node, ObjectArrayList<OpenEnd> openEnds) {
		final BlockPos blockPos = node.getPos2();
		final Position position = Init.blockPosToPosition(blockPos);
		final Angle angle = Angle.fromAngle(BlockNode.getAngle(world.getBlockState(blockPos)));
		final ObjectArrayList<SelfConnectingRailLink> linksFront = new ObjectArrayList<>();
		final ObjectArrayList<SelfConnectingRailLink> linksBack = new ObjectArrayList<>();

		node.getLinks().forEach(link -> {
			final Angle startAngle = Rail.getAngles(position, angle.angleDegrees, Init.blockPosToPosition(getTarget(blockPos, link)), 0).left();
			(startAngle == angle ? linksFront : linksBack).add(link);
		});

		addOpenEnd(node, position, angle, linksFront, linksBack, openEnds);
		addOpenEnd(node, position, angle.getOpposite(), linksBack, linksFront, openEnds);
	}

	/**
	 * @param linksAhead  the rails on this side of the node; it's an open end if there are none or if there is only a join that can be replaced
	 * @param linksBehind the rails on the other side of the node, which decide the speed limit and direction of travel
	 */
	private static void addOpenEnd(BlockSelfConnectingNode.BlockEntity node, Position position, Angle direction, ObjectArrayList<SelfConnectingRailLink> linksAhead, ObjectArrayList<SelfConnectingRailLink> linksBehind, ObjectArrayList<OpenEnd> openEnds) {
		if (linksAhead.stream().allMatch(link -> link.type == SelfConnectingRailLink.Type.JOIN)) {
			final boolean anySpeed = linksBehind.isEmpty() || linksBehind.stream().anyMatch(link -> !link.type.hasSpeedLimit());
			openEnds.add(new OpenEnd(node, new SelfConnectingRailEnd(
					position, direction,
					anySpeed ? SelfConnectingRailEnd.ANY_SPEED : linksBehind.stream().mapToInt(link -> link.speedIn).max().orElse(0),
					anySpeed ? SelfConnectingRailEnd.ANY_SPEED : linksBehind.stream().mapToInt(link -> link.speedOut).max().orElse(0)
			), linksAhead.isEmpty() ? null : linksAhead.get(0)));
		}
	}

	private static void removeOldJoin(World world, OpenEnd openEnd) {
		if (openEnd.oldJoin != null) {
			final BlockPos blockPos = openEnd.node.getPos2();
			final BlockPos targetPos = getTarget(blockPos, openEnd.oldJoin);
			removeLink(openEnd.node, openEnd.oldJoin);
			if (isLoaded(world, targetPos)) {
				removeLink(getNode(world, targetPos), openEnd.oldJoin.reverse());
			}
			PacketDeleteData.sendDirectlyToServerRailId(ServerWorld.cast(world), TwoPositionsBase.getHexId(Init.blockPosToPosition(blockPos), Init.blockPosToPosition(targetPos)));
		}
	}

	private static boolean layRail(World world, BlockPos posStart, BlockPos posEnd, SelfConnectingRailLink link) {
		final Position positionStart = Init.blockPosToPosition(posStart);
		final Position positionEnd = Init.blockPosToPosition(posEnd);
		final ObjectObjectImmutablePair<Angle, Angle> angles = Rail.getAngles(positionStart, BlockNode.getAngle(world.getBlockState(posStart)), positionEnd, BlockNode.getAngle(world.getBlockState(posEnd)));
		final ObjectArrayList<String> styles = ObjectArrayList.of(CustomResourceLoader.DEFAULT_RAIL_ID);
		final Rail rail;

		switch (link.type) {
			case PLATFORM:
				rail = Rail.newPlatformRail(positionStart, angles.left(), positionEnd, angles.right(), Rail.Shape.QUADRATIC, 0, styles, TransportMode.TRAIN);
				break;
			case SIDING:
				rail = Rail.newSidingRail(positionStart, angles.left(), positionEnd, angles.right(), Rail.Shape.QUADRATIC, 0, styles, TransportMode.TRAIN);
				break;
			case TURN_BACK:
				rail = Rail.newTurnBackRail(positionStart, angles.left(), positionEnd, angles.right(), Rail.Shape.QUADRATIC, 0, styles, TransportMode.TRAIN);
				break;
			default:
				rail = Rail.newRail(positionStart, angles.left(), positionEnd, angles.right(), Rail.Shape.QUADRATIC, 0, styles, link.speedOut, link.speedIn, false, false, true, false, true, TransportMode.TRAIN);
		}

		if (rail.isValid()) {
			setConnected(world, posStart, true);
			setConnected(world, posEnd, true);
			PacketUpdateData.sendDirectlyToServerRail(ServerWorld.cast(world), rail);
			return true;
		} else {
			return false;
		}
	}

	/**
	 * @return whether the other end of a remembered rail is still there
	 */
	private static boolean hasTarget(World world, BlockPos targetPos, SelfConnectingRailLink link) {
		final Block block = world.getBlockState(targetPos).getBlock();
		if (!(block.data instanceof BlockNode) || ((BlockNode) block.data).transportMode != TransportMode.TRAIN) {
			return false;
		}
		// If something else was placed there in the meantime, it doesn't know about this rail
		final BlockSelfConnectingNode.BlockEntity targetNode = getNode(world, targetPos);
		return targetNode == null || targetNode.isNewlyPlaced() || targetNode.getLinks().stream().anyMatch(link.reverse()::hasSameTarget);
	}

	private static void setConnected(World world, BlockPos blockPos, boolean connected) {
		final BlockState state = world.getBlockState(blockPos);
		if (state.getBlock().data instanceof BlockNode && IBlock.getStatePropertySafe(state, BlockNode.IS_CONNECTED) != connected) {
			world.setBlockState(blockPos, state.with(new Property<>(BlockNode.IS_CONNECTED.data), connected));
		}
	}

	private static void addLink(World world, BlockPos blockPos, SelfConnectingRailLink link) {
		final BlockSelfConnectingNode.BlockEntity node = getNode(world, blockPos);
		// A newly placed node knows its own rails, but they might have to be turned first
		if (node != null && !node.isNewlyPlaced()) {
			node.addLink(link);
		}
	}

	/**
	 * The node also stops looking. Otherwise a rail removed by a player would come straight back, and when a piece is removed, its neighbours would
	 * join each other across the hole, so a replacement couldn't be joined any more.
	 */
	private static void removeLink(@Nullable BlockSelfConnectingNode.BlockEntity node, SelfConnectingRailLink link) {
		if (node != null && node.removeLink(link)) {
			node.setStatus(node.isNewlyPlaced(), false);
		}
	}

	private static SelfConnectingRailLink createLink(BlockPos posStart, BlockPos posEnd, SelfConnectingRailLink.Type type, int speedOut, int speedIn) {
		return new SelfConnectingRailLink(posEnd.getX() - posStart.getX(), posEnd.getY() - posStart.getY(), posEnd.getZ() - posStart.getZ(), type, speedOut, speedIn);
	}

	private static BlockPos getTarget(BlockPos blockPos, SelfConnectingRailLink link) {
		return blockPos.add(link.offsetX, link.offsetY, link.offsetZ);
	}

	private static boolean isLoaded(World world, BlockPos blockPos) {
		return world.isChunkLoaded(blockPos.getX() >> 4, blockPos.getZ() >> 4);
	}

	@Nullable
	private static BlockSelfConnectingNode.BlockEntity getNode(World world, BlockPos blockPos) {
		final BlockEntity blockEntity = world.getBlockEntity(blockPos);
		return blockEntity != null && blockEntity.data instanceof BlockSelfConnectingNode.BlockEntity ? (BlockSelfConnectingNode.BlockEntity) blockEntity.data : null;
	}

	private static class OpenEnd {

		private boolean used;
		private final BlockSelfConnectingNode.BlockEntity node;
		private final SelfConnectingRailEnd end;
		/**
		 * The rail that was laid here earlier to join another piece, if any
		 */
		@Nullable
		private final SelfConnectingRailLink oldJoin;

		private OpenEnd(BlockSelfConnectingNode.BlockEntity node, SelfConnectingRailEnd end, @Nullable SelfConnectingRailLink oldJoin) {
			this.node = node;
			this.end = end;
			this.oldJoin = oldJoin;
		}

		/**
		 * @return whether this end may start a join with the other end. If the other end is joined already, this one has to be closer, which means that
		 * this piece was placed in between.
		 */
		private boolean canTake(OpenEnd other) {
			return oldJoin == null && node.isLooking() && (other.oldJoin == null || end.getDistance(other.end) < other.oldJoin.getLength());
		}
	}
}
