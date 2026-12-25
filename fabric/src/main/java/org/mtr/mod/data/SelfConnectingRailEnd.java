package org.mtr.mod.data;

import org.mtr.core.data.Position;
import org.mtr.core.tool.Angle;

/**
 * An open end of a piece of track: a side of a self-connecting rail node with no rail on it.
 */
public final class SelfConnectingRailEnd {

	/**
	 * Two ends further apart than this (in blocks) are never joined
	 */
	public static final int MAX_GAP = 32;
	/**
	 * The speed limit in km/h for a join when neither piece has a normal rail to copy it from, for example two stations next to each other
	 */
	public static final int DEFAULT_SPEED = RailType.IRON.speedLimit;
	/**
	 * The piece has no opinion about the speed limit
	 */
	public static final int ANY_SPEED = -1;

	private static final double EPSILON = 0.001;

	public final Position position;
	/**
	 * The direction leading out of the piece
	 */
	public final Angle direction;
	/**
	 * Speed limit in km/h for trains leaving the piece here, {@code 0} if they can't, or {@link #ANY_SPEED}
	 */
	public final int speedOut;
	/**
	 * Speed limit in km/h for trains entering the piece here, {@code 0} if they can't, or {@link #ANY_SPEED}
	 */
	public final int speedIn;

	public SelfConnectingRailEnd(Position position, Angle direction, int speedOut, int speedIn) {
		this.position = position;
		this.direction = direction;
		this.speedOut = speedOut;
		this.speedIn = speedIn;
	}

	/**
	 * @return whether a rail between the two ends would look and work like a continuation of both pieces
	 */
	public boolean canJoin(SelfConnectingRailEnd other) {
		final double distance = getDistance(other);
		if (distance > MAX_GAP || Math.abs(other.position.getY() - position.getY()) > distance / 4) {
			return false;
		}

		// Both ends must point at each other
		final double forward1 = getForward(other);
		final double forward2 = other.getForward(this);
		if (forward1 < 1 - EPSILON || forward2 < 1 - EPSILON) {
			return false;
		}

		// How much the track has to turn, from 0 (straight on) to 180 (all the way back)
		final double turn = Math.abs(Math.IEEEremainder(other.direction.angleDegrees + 180 - direction.angleDegrees, 360));
		if (turn < EPSILON) {
			// Parallel tracks: a small sideways step is fine if there is enough room for it
			if (getSideways(other) > forward1 / 3 + EPSILON) {
				return false;
			}
		} else if (turn > 90 + EPSILON || Math.min(forward1, forward2) < turn / 22.5 - EPSILON) {
			// Curves: never tighter than a radius of around 4 blocks
			return false;
		}

		// Trains must be able to go through in at least one direction
		return getJoinSpeed(speedOut, other.speedIn) > 0 || getJoinSpeed(other.speedOut, speedIn) > 0;
	}

	public double getDistance(SelfConnectingRailEnd other) {
		final double x = other.position.getX() - position.getX();
		final double y = other.position.getY() - position.getY();
		final double z = other.position.getZ() - position.getZ();
		return Math.sqrt(x * x + y * y + z * z);
	}

	private double getForward(SelfConnectingRailEnd other) {
		return (other.position.getX() - position.getX()) * direction.cos + (other.position.getZ() - position.getZ()) * direction.sin;
	}

	private double getSideways(SelfConnectingRailEnd other) {
		return Math.abs((other.position.getZ() - position.getZ()) * direction.cos - (other.position.getX() - position.getX()) * direction.sin);
	}

	/**
	 * @return the lower of the two speed limits; {@code 0} means that direction is closed
	 */
	public static int getJoinSpeed(int speedOut, int speedIn) {
		if (speedOut == ANY_SPEED && speedIn == ANY_SPEED) {
			return DEFAULT_SPEED;
		} else if (speedOut == ANY_SPEED) {
			return speedIn;
		} else if (speedIn == ANY_SPEED) {
			return speedOut;
		} else {
			return Math.min(speedOut, speedIn);
		}
	}
}
