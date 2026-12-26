package net.runelite.client.owo.logics;

import java.util.Arrays;
import java.awt.Rectangle;
import java.util.List;
import net.runelite.api.Point;
import net.runelite.client.owo.instruction.InstructionFactory;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.coords.LocalPoint;

import net.runelite.api.gameval.ObjectID;
import org.junit.Test;
import static org.junit.Assert.*;

public class ValeTotemsTest {
    @Test
    public void sceneClicksAvoidPanelsAndViewportEdges() {
        Rectangle viewport = new Rectangle(0, 0, 100, 100);
        Rectangle target = new Rectangle(60, 60, 60, 60);
        Rectangle inventory = new Rectangle(70, 50, 30, 50);
        Point point = ValeTotems.exposedPoint(target, viewport, List.of(inventory));
        assertNotNull(point);
        assertTrue(point.getX() >= 60 && point.getX() < 70 && point.getY() < 100);
        assertNull(ValeTotems.exposedPoint(target, viewport, List.of(inventory, new Rectangle(0, 50, 70, 50))));
        assertNull(ValeTotems.exposedPoint(new Rectangle(105, 20, 10, 10), viewport, List.of()));
    }

    @Test
    public void lookaheadStopsAtBanksShortcutsAndTotems() {
        assertEquals(1, ValeTotems.nextObjective(1));
        assertEquals(3, ValeTotems.nextObjective(2));
        assertEquals(5, ValeTotems.nextObjective(4));
        assertEquals(7, ValeTotems.nextObjective(7));
        assertEquals(9, ValeTotems.nextObjective(9));
        assertEquals(11, ValeTotems.nextObjective(10));
        assertEquals(0, ValeTotems.nextObjective(16));
    }

    @Test
    public void firstWalkMarkersAreOmitted() {
        assertArrayEquals(new int[]{0,1,2,3,5,6,8,11,10,11,12,13,15,16,18,19,21}, ValeTotems.ROUTE);
    }

    @Test
    public void movementWithinTileAndActivePoseBlockClicks() {
        LocalPoint start = new LocalPoint(64, 64);
        assertTrue(ValeTotems.moving(false, start, new LocalPoint(80, 64), 1, 1));
        assertTrue(ValeTotems.moving(false, start, start, 2, 1));
        assertFalse(ValeTotems.moving(false, start, start, 1, 1));
    }

    @Test
    public void restockLeavesRoomForCarriedKnife() {
        assertTrue(ValeTotems.canFitRestock(1, 4, 16));
        assertTrue(ValeTotems.canFitRestock(8, 4, 16));
        assertFalse(ValeTotems.canFitRestock(9, 4, 16));
    }

    @Test
    public void walkVariesWithinClearTilesAndKeepsShortcutApproachesExact() {
        java.util.Random random = new java.util.Random(45);
        WorldPoint start = ValeTotems.AUBURN_BANK;
        WorldPoint near = start.dx(10);
        java.util.Set<WorldPoint> destinations = new java.util.HashSet<>();
        java.util.Set<Integer> strides = new java.util.HashSet<>();
        for (int i = 0; i < 100; i++) {
            WorldPoint p = ValeTotems.waypoint(start, near, false, random, t -> t.getY() >= near.getY());
            assertTrue(p.distanceTo(near) <= 1 && p.getY() >= near.getY());
            destinations.add(p);
            assertEquals(near, ValeTotems.waypoint(start, near, true, random, t -> true));
            WorldPoint far = start.dx(-30).dy(15);
            WorldPoint step = ValeTotems.waypoint(start, far, true, random, t -> true);
            assertTrue(step.distanceTo(far) < start.distanceTo(far));
            assertTrue(start.distanceTo(step) >= 8 && start.distanceTo(step) <= 12);
            strides.add(start.distanceTo(step));
        }
        assertTrue(destinations.size() > 1 && strides.size() > 1);
        assertNull(ValeTotems.waypoint(start, near, false, random, t -> false));
    }

    @Test
    public void routeSiteIdsMatchCachedWorldLocations() {
        assertArrayEquals(new int[]{6,5,4,3,2,1,0,7}, ValeTotems.GAME_SITES);
        // The first route site is cache site 7; the northwest site is cache site 1.
        assertEquals(ObjectID.ENT_TOTEMS_SITE_7_BASE,
            ObjectID.ENT_TOTEMS_SITE_1_BASE + ValeTotems.GAME_SITES[0] * 6);
        assertEquals(ObjectID.ENT_TOTEMS_SITE_1_BASE,
            ObjectID.ENT_TOTEMS_SITE_1_BASE + ValeTotems.GAME_SITES[6] * 6);
    }

    @Test
    public void shortcutDirectionChangesForHalfwayBankDetour() {
        assertEquals(-1, ValeTotems.shortcutForMarker(9,11));
        assertEquals(-1, ValeTotems.shortcutForMarker(11,10));
        assertEquals(ObjectID.AV_BALANCE_2, ValeTotems.shortcutForMarker(1,2));
        assertEquals(ObjectID.AV_LOWWALL_CLIMB_1, ValeTotems.shortcutForMarker(11,12));
    }

    @Test
    public void routeVisitsEverySiteClockwiseAndRestocksAfterFour() {
        int expectedSite = 0;
        int half = 0;
        assertEquals(ValeTotems.ROUTE.length, ValeTotems.SITES.length);
        for (int step = 0; step < ValeTotems.ROUTE.length; step++) {
            if (step == ValeTotems.HALF_BANK) {
                assertEquals(4, half);
                half = 0;
                assertEquals(11, ValeTotems.ROUTE[step]);
            }
            if (ValeTotems.SITES[step] >= 0) {
                assertEquals(expectedSite++, ValeTotems.SITES[step]);
                half++;
            }
        }
        assertEquals(8, expectedSite);
        assertEquals(4, half);
    }

    @Test
    public void bankExitGoesDirectlyToSiteFive() {
        assertArrayEquals(new int[]{8,11,10,11,12}, Arrays.copyOfRange(ValeTotems.ROUTE, 6, 11));
        assertEquals(4, ValeTotems.SITES[8]);
        assertEquals(new WorldPoint(1453,3342,0), ValeTotems.MARKERS[0]);
        assertEquals(new WorldPoint(1387,3301,0), ValeTotems.MARKERS[11]);
        assertEquals(new WorldPoint(1416,3353,0), ValeTotems.AUBURN_BANK);
        assertTrue(ValeTotems.AUBURN_BANK.distanceTo(ValeTotems.MARKERS[0]) > 30);
    }

    @Test
    public void carvingSelectsOnlyPresentUncarvedSpirits() {
        assertEquals(2, ValeTotems.nextAnimal(new int[]{4,2,5}, new int[]{13,3,3}));
        assertEquals(5, ValeTotems.nextAnimal(new int[]{4,2,5}, new int[]{11,13,3}));
        assertEquals(-1, ValeTotems.nextAnimal(new int[]{4,2,5}, new int[]{14,13,11}));
        assertEquals(4, ValeTotems.nextAnimal(new int[]{4,2,5}, new int[]{3,3,3}));
    }

    @Test
    public void changingOrMissingSpiritsNeverProducesAGuess() {
        assertEquals(-1, ValeTotems.nextAnimal(new int[]{0,2,5}, new int[]{0,0,0}));
        assertEquals(-1, ValeTotems.nextAnimal(new int[]{2,2,5}, new int[]{0,0,0}));
        assertEquals(-1, ValeTotems.nextAnimal(new int[]{6,2,5}, new int[]{0,0,0}));
        assertEquals(-1, ValeTotems.nextAnimal(new int[]{1,2}, new int[]{0,0,0}));
    }

    @Test
    public void existingClickAllCommandsKeepTheirFinalPause() {
        var points = java.util.List.of(new net.runelite.api.Point(10, 20), new net.runelite.api.Point(30, 40));
        var actions = InstructionFactory.createClickAllCommand(points, 100, 200).getInstructions();
        assertEquals(4, actions.size());
        assertEquals(Integer.valueOf(10), actions.get(0).getParameters().getX());
        assertEquals(Integer.valueOf(100), actions.get(1).getParameters().getWaitMinMillis());
        assertEquals(Integer.valueOf(30), actions.get(2).getParameters().getX());
        assertEquals(Integer.valueOf(200), actions.get(3).getParameters().getWaitMaxMillis());
        assertTrue(InstructionFactory.createClickAllCommand(java.util.List.of(), 100, 200).getInstructions().isEmpty());
    }

    @Test
    public void bankBatchesMissingLogsBeforeOneShiftClick() {
        var logs = new net.runelite.api.Point(120, 80);
        var bows = new net.runelite.api.Point(160, 80);
        for (int missing = 0; missing <= 4; missing++) {
            var clicks = ValeTotems.restockCommand(logs, missing, bows).getInstructions();
            assertEquals(2 * missing + 1, clicks.size());
            for (int i = 0; i < missing; i++) {
                var log = clicks.get(2 * i).getParameters();
                var delay = clicks.get(2 * i + 1);
                assertEquals(net.runelite.client.owo.instruction.InstructionType.SLEEP, delay.getType());
                assertEquals(Integer.valueOf(120), delay.getParameters().getWaitMinMillis());
                assertEquals(Integer.valueOf(180), delay.getParameters().getWaitMaxMillis());
                assertEquals(Integer.valueOf(120), log.getX());
                assertFalse(Integer.valueOf(1).equals(log.getIsShift()));
            }
            var bow = clicks.get(2 * missing).getParameters();
            assertEquals(Integer.valueOf(160), bow.getX());
            assertEquals(Integer.valueOf(1), bow.getIsShift());
        }
        assertEquals(7, ValeTotems.restockCommand(logs, 4, null).getInstructions().size());
    }

    @Test
    public void firstStationaryTickIsReservedForSettling() {
        int ready = ValeTotems.settleUntil(50, true, 0);
        ready = ValeTotems.settleUntil(51, true, ready);
        assertEquals(53, ValeTotems.settleUntil(52, false, ready));
        assertEquals(56, ValeTotems.settleUntil(52, true, 56));
    }
}
