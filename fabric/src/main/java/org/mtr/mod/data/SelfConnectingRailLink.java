package org.mtr.mod.data;

import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;

import javax.annotation.Nullable;
import java.util.List;

/**
 * One rail remembered by a self-connecting rail node: where the other end is (relative to the node) and what kind of rail it is.
 * <br>
 * Text form: {@code x,y,z,TYPE,speedOut,speedIn}, with several rails separated by {@code ;}. This is what is stored in structure files.
 */
public final class SelfConnectingRailLink {

	public final int offsetX;
	public final int offsetY;
	public final int offsetZ;
	public final Type type;
	/**
	 * Speed limit in km/h for travelling from the node to the other end; {@code 0} means that direction is closed
	 */
	public final int speedOut;
	/**
	 * Speed limit in km/h for travelling from the other end to the node; {@code 0} means that direction is closed
	 */
	public final int speedIn;

	public SelfConnectingRailLink(int offsetX, int offsetY, int offsetZ, Type type, int speedOut, int speedIn) {
		this.offsetX = offsetX;
		this.offsetY = offsetY;
		this.offsetZ = offsetZ;
		this.type = type;
		this.speedOut = speedOut;
		this.speedIn = speedIn;
	}

	/**
	 * @return the same rail, seen from the other end
	 */
	public SelfConnectingRailLink reverse() {
		return new SelfConnectingRailLink(-offsetX, -offsetY, -offsetZ, type, speedIn, speedOut);
	}

	/**
	 * Structures can be mirrored and turned when they are placed, but the text inside a block isn't changed by that, so it has to be done here.
	 *
	 * @param mirrored whether to flip east and west (done first)
	 * @param turn     the number of clockwise quarter turns (done second)
	 */
	public SelfConnectingRailLink transform(boolean mirrored, int turn) {
		int newX = mirrored ? -offsetX : offsetX;
		int newZ = offsetZ;
		for (int i = 0; i < turn; i++) {
			final int oldX = newX;
			newX = -newZ;
			newZ = oldX;
		}
		return new SelfConnectingRailLink(newX, offsetY, newZ, type, speedOut, speedIn);
	}

	public boolean hasSameTarget(SelfConnectingRailLink other) {
		return offsetX == other.offsetX && offsetY == other.offsetY && offsetZ == other.offsetZ;
	}

	public double getLength() {
		return Math.sqrt((double) offsetX * offsetX + (double) offsetY * offsetY + (double) offsetZ * offsetZ);
	}

	@Override
	public String toString() {
		return String.format("%s,%s,%s,%s,%s,%s", offsetX, offsetY, offsetZ, type, speedOut, speedIn);
	}

	public static String write(List<SelfConnectingRailLink> links) {
		final StringBuilder stringBuilder = new StringBuilder();
		links.forEach(link -> stringBuilder.append(stringBuilder.length() == 0 ? "" : ";").append(link));
		return stringBuilder.toString();
	}

	public static ObjectArrayList<SelfConnectingRailLink> read(String text) {
		final ObjectArrayList<SelfConnectingRailLink> links = new ObjectArrayList<>();
		for (final String linkText : text.split(";")) {
			final SelfConnectingRailLink link = readSingle(linkText);
			if (link != null && links.stream().noneMatch(link::hasSameTarget)) {
				links.add(link);
			}
		}
		return links;
	}

	/**
	 * Structure files can be written by hand, so anything that doesn't make sense is skipped rather than crashing the world.
	 */
	@Nullable
	private static SelfConnectingRailLink readSingle(String text) {
		final String[] parts = text.trim().split("\\s*,\\s*");
		if (parts.length != 6) {
			return null;
		}
		try {
			final SelfConnectingRailLink link = new SelfConnectingRailLink(
					Integer.parseInt(parts[0]),
					Integer.parseInt(parts[1]),
					Integer.parseInt(parts[2]),
					Type.valueOf(parts[3]),
					Math.max(0, Integer.parseInt(parts[4])),
					Math.max(0, Integer.parseInt(parts[5]))
			);
			return link.offsetX == 0 && link.offsetZ == 0 || link.speedOut == 0 && link.speedIn == 0 ? null : link;
		} catch (IllegalArgumentException ignored) {
			return null;
		}
	}

	public enum Type {
		NORMAL, PLATFORM, SIDING, TURN_BACK,
		/**
		 * A normal rail laid between two pieces. If another piece is placed in between, it's replaced.
		 */
		JOIN;

		public boolean hasSpeedLimit() {
			return this == NORMAL || this == JOIN;
		}

		public static Type fromRailType(RailType railType) {
			switch (railType) {
				case PLATFORM:
					return PLATFORM;
				case SIDING:
					return SIDING;
				case TURN_BACK:
					return TURN_BACK;
				default:
					return NORMAL;
			}
		}
	}
}
