package org.mtr.test;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.mtr.core.data.Position;
import org.mtr.core.tool.Angle;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.mod.data.SelfConnectingRailEnd;
import org.mtr.mod.data.SelfConnectingRailLink;

public final class SelfConnectingRailTest {

	private static final int ANY = SelfConnectingRailEnd.ANY_SPEED;

	@Test
	public void linksSurviveSavingAndLoading() {
		final String text = "0,0,45,PLATFORM,80,80;-3,1,20,NORMAL,0,120";
		final ObjectArrayList<SelfConnectingRailLink> links = SelfConnectingRailLink.read(text);
		Assertions.assertEquals(2, links.size());
		Assertions.assertEquals(text, SelfConnectingRailLink.write(links));
		Assertions.assertEquals("3,-1,-20,NORMAL,120,0", links.get(1).reverse().toString());
	}

	@Test
	public void brokenLinksAreSkipped() {
		Assertions.assertTrue(SelfConnectingRailLink.read("").isEmpty());
		Assertions.assertEquals(
				"0,0,5,NORMAL,80,80",
				SelfConnectingRailLink.write(SelfConnectingRailLink.read("hello;1,2,3;0,0,x,NORMAL,80,80;0,0,9,MONORAIL,80,80;0,4,0,NORMAL,80,80;0,0,9,NORMAL,0,0; 0, 0, 5, NORMAL, 80, 80 ;0,0,5,SIDING,40,40"))
		);
	}

	@Test
	public void linksTurnWithTheStructure() {
		final SelfConnectingRailLink link = SelfConnectingRailLink.read("2,1,10,NORMAL,80,0").get(0);
		// Same results as net.minecraft.structure.StructureTemplate.transformAround
		Assertions.assertEquals("2,1,10,NORMAL,80,0", link.transform(false, 0).toString());
		Assertions.assertEquals("-10,1,2,NORMAL,80,0", link.transform(false, 1).toString());
		Assertions.assertEquals("-2,1,-10,NORMAL,80,0", link.transform(false, 2).toString());
		Assertions.assertEquals("10,1,-2,NORMAL,80,0", link.transform(false, 3).toString());
		Assertions.assertEquals("-2,1,10,NORMAL,80,0", link.transform(true, 0).toString());
		Assertions.assertEquals("-10,1,-2,NORMAL,80,0", link.transform(true, 1).toString());
	}

	@Test
	public void straightJoins() {
		final SelfConnectingRailEnd end = end(0, 0, 0, Angle.S);
		Assertions.assertTrue(canJoin(end, end(0, 0, 1, Angle.N)));
		Assertions.assertTrue(canJoin(end, end(0, 0, 32, Angle.N)));
		Assertions.assertFalse(canJoin(end, end(0, 0, 33, Angle.N)), "too far");
		Assertions.assertFalse(canJoin(end, end(0, 0, -3, Angle.N)), "behind");
		Assertions.assertFalse(canJoin(end, end(0, 0, 3, Angle.S)), "facing away");
		Assertions.assertFalse(canJoin(end, end(5, 0, 0, Angle.S)), "the track next to it");
		Assertions.assertFalse(canJoin(end, end(5, 0, 3, Angle.N)), "the other track of the next piece");
		Assertions.assertTrue(canJoin(end, end(5, 0, 20, Angle.N)), "gentle sideways step");
		Assertions.assertFalse(canJoin(end, end(0, 2, 3, Angle.N)), "too steep");
		Assertions.assertTrue(canJoin(end, end(0, 2, 12, Angle.N)), "gentle slope");
	}

	@Test
	public void curvedJoins() {
		final SelfConnectingRailEnd end = end(0, 0, 0, Angle.S);
		Assertions.assertTrue(canJoin(end, end(10, 0, 10, Angle.W)), "quarter circle");
		Assertions.assertTrue(canJoin(end, end(-20, 0, 10, Angle.E)), "straight and a quarter circle");
		Assertions.assertFalse(canJoin(end, end(2, 0, 2, Angle.W)), "too tight");
		Assertions.assertFalse(canJoin(end, end(10, 0, 10, Angle.E)), "facing away");
		Assertions.assertTrue(canJoin(end, end(8, 0, 20, Angle.NW)), "45 degrees");
		Assertions.assertFalse(canJoin(end, end(10, 0, 10, Angle.SW)), "more than a quarter turn");
	}

	@Test
	public void oneWayTracksOnlyJoinTheRightWayAround() {
		final SelfConnectingRailEnd trainsLeave = new SelfConnectingRailEnd(new Position(0, 0, 0), Angle.S, 80, 0);
		Assertions.assertTrue(canJoin(trainsLeave, new SelfConnectingRailEnd(new Position(0, 0, 3), Angle.N, 0, 60)));
		Assertions.assertTrue(canJoin(trainsLeave, new SelfConnectingRailEnd(new Position(0, 0, 3), Angle.N, 60, 60)));
		Assertions.assertTrue(canJoin(trainsLeave, end(0, 0, 3, Angle.N)));
		Assertions.assertFalse(canJoin(trainsLeave, new SelfConnectingRailEnd(new Position(0, 0, 3), Angle.N, 60, 0)));

		Assertions.assertEquals(60, SelfConnectingRailEnd.getJoinSpeed(80, 60));
		Assertions.assertEquals(60, SelfConnectingRailEnd.getJoinSpeed(ANY, 60));
		Assertions.assertEquals(0, SelfConnectingRailEnd.getJoinSpeed(0, ANY));
		Assertions.assertEquals(SelfConnectingRailEnd.DEFAULT_SPEED, SelfConnectingRailEnd.getJoinSpeed(ANY, ANY));
	}

	private static SelfConnectingRailEnd end(int x, int y, int z, Angle direction) {
		return new SelfConnectingRailEnd(new Position(x, y, z), direction, ANY, ANY);
	}

	/**
	 * The order must never matter
	 */
	private static boolean canJoin(SelfConnectingRailEnd end1, SelfConnectingRailEnd end2) {
		Assertions.assertEquals(end1.canJoin(end2), end2.canJoin(end1));
		return end1.canJoin(end2);
	}
}
