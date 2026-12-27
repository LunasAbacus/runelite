package net.runelite.client.owo.logics;

import net.runelite.client.owo.logics.ValeTotems.Stop;
import java.awt.Rectangle;
import java.util.List;
import net.runelite.api.NPC;
import net.runelite.api.Point;
import net.runelite.client.owo.instruction.InstructionFactory;
import net.runelite.client.owo.instruction.InstructionType;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.coords.LocalPoint;

import net.runelite.api.gameval.ObjectID;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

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
    public void routeLoopsThroughBothBanksAndCrossings() {
        Stop[] expected = {Stop.AUBURN, Stop.ONE, Stop.LOG, Stop.TWO, Stop.THREE, Stop.FOUR,
            Stop.NEMUS, Stop.FIVE, Stop.SIX, Stop.SEVEN, Stop.EIGHT};
        Stop current = Stop.AUBURN;
        for (Stop stop : expected) {
            assertEquals(stop, current);
            current = current.next();
        }
        assertEquals(Stop.AUBURN, current);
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
    public void southernBankerIgnoresOtherNpcsAndDistantBanks() {
        WorldPoint bank = ValeTotems.AUBURN_BANK;
        NPC north = npc("Banker", bank.dy(3));
        NPC south = npc("Banker", bank.dy(-2));
        NPC other = npc("Guard", bank.dy(-4));
        NPC distant = npc("Banker", bank.dy(-20));
        assertSame(south, ValeTotems.southernBanker(List.of(north, south, other, distant), bank));
        assertSame(south, ValeTotems.southernBanker(List.of(south, north), bank));
    }

    private NPC npc(String name, WorldPoint location) {
        NPC npc = mock(NPC.class);
        when(npc.getName()).thenReturn(name);
        when(npc.getWorldLocation()).thenReturn(location);
        return npc;
    }

    @Test
    public void approachFromFourStopsSouthOfTheWallEvenWhenTheTargetIsBlocked() {
        WorldPoint four = Stop.FOUR.estimate;
        WorldPoint first = ValeTotems.wallApproachClick(four, p -> p.distanceTo(four) <= 14);
        assertTrue(first.getX() < four.getX());
        assertTrue(first.getY() > four.getY());
        WorldPoint approach = new WorldPoint(1387, 3298, 0);
        assertEquals(approach, ValeTotems.wallApproachClick(first, p -> true));
        WorldPoint fallback = ValeTotems.wallApproachClick(first, p -> !p.equals(approach));
        assertTrue(fallback.getY() <= approach.getY());
        assertNull(ValeTotems.wallApproachClick(first, p -> p.getY() > approach.getY()));
    }

    @Test
    public void enterNemusThenLeaveSouthForFive() {
        WorldPoint south = new WorldPoint(1387, 3301, 0);
        WorldPoint north = new WorldPoint(1387, 3304, 0);
        assertTrue(ValeTotems.needsWallCrossing(south, false));
        assertFalse(ValeTotems.needsWallCrossing(north, false));
        assertTrue(ValeTotems.needsWallCrossing(north, true));
        assertFalse(ValeTotems.needsWallCrossing(south, true));
    }

    @Test
    public void firstClickAfterFiveHeadsNorthwestDirectlyTowardSix() {
        WorldPoint five = Stop.FIVE.estimate;
        Stop next = Stop.FIVE.next();
        assertEquals(Stop.SIX, next);
        WorldPoint aim = next.approach(five, five, next.estimate);
        WorldPoint click = ValeTotems.farthestClick(five, aim, p -> p.distanceTo(five) <= 14);
        assertTrue(click.getX() < five.getX());
        assertTrue(click.getY() > five.getY());
        assertTrue(click.distanceTo(next.estimate) < five.distanceTo(next.estimate));
    }

    @Test
    public void firstLongClickUsesBearingThenTracksLiveTarget() {
        WorldPoint start = ValeTotems.AUBURN_BANK;
        WorldPoint target = start.dx(37).dy(-11);
        WorldPoint aim = Stop.ONE.approach(start, start, target);
        assertEquals(start.dx(14).dy(-6), ValeTotems.farthestClick(start, aim, p -> p.distanceTo(start) <= 14));
        assertEquals(target, Stop.ONE.approach(start.dx(15), start, target));
    }

    @Test
    public void firstClicksClearBuildingsAndHeadSouthOfTheLogLanding() {
        WorldPoint bank = ValeTotems.AUBURN_BANK;
        WorldPoint landing = new WorldPoint(1453, 3329, 0);
        WorldPoint seven = Stop.SEVEN.estimate;
        assertEquals(bank.dx(14).dy(-5), firstMapClick(bank, Stop.ONE));
        assertEquals(landing.dx(12).dy(-8), firstMapClick(landing, Stop.TWO));
        assertEquals(seven.dx(7).dy(-13), firstMapClick(seven, Stop.EIGHT));
    }

    private static WorldPoint firstMapClick(WorldPoint start, Stop stop) {
        WorldPoint aim = stop.approach(start, start, stop.estimate);
        return ValeTotems.farthestClick(start, aim, p ->
            Math.hypot(p.getX() - start.getX(), p.getY() - start.getY()) <= 15);
    }

    @Test
    public void approachesFollowRequestedBearingsAndCacheSiteOrder() {
        Stop[] sites = {Stop.ONE, Stop.TWO, Stop.THREE, Stop.FOUR, Stop.FIVE, Stop.SIX, Stop.SEVEN, Stop.EIGHT};
        int[] east = {3, 3, -1, -1, 0, -1, 1, 1};
        int[] north = {-1, -2, -1, -1, -1, 1, 1, -2};
        int[] ids = {7, 6, 5, 4, 3, 2, 1, 8};
        for (int i = 0; i < sites.length; i++) {
            assertEquals(ids[i], sites[i].gameSite);
            assertEquals(east[i], sites[i].dx);
            assertEquals(north[i], sites[i].dy);
        }
        assertEquals(ObjectID.ENT_TOTEMS_SITE_7_BASE,
            ObjectID.ENT_TOTEMS_SITE_1_BASE + (Stop.ONE.gameSite - 1) * 6);
    }

    @Test
    public void longClicksUseTheRimAndAvoidBlockedTiles() {
        WorldPoint start = ValeTotems.AUBURN_BANK;
        WorldPoint east = start.dx(32);
        assertEquals(start.dx(15), ValeTotems.farthestClick(start, east, p -> p.distanceTo(start) <= 15));
        assertEquals(start.dx(15).dy(1), ValeTotems.farthestClick(start, east,
            p -> p.distanceTo(start) <= 15 && !p.equals(start.dx(15))));
        assertEquals(start.dx(-9).dy(-9), ValeTotems.farthestClick(start, start.dx(-32).dy(-32),
            p -> p.distanceTo(start) <= 9));
        assertEquals(start.dx(5), ValeTotems.farthestClick(start, start.dx(5), p -> true));
        assertNull(ValeTotems.farthestClick(start, east, p -> false));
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
    public void clickTargetsUseTheirOwnRadiusAndReactionDelay() {
        for (ValeTotems.Target target : ValeTotems.Target.values()) {
            var steps = target.click(new Point(100, 200)).getInstructions();
            assertEquals(2, steps.size());
            assertEquals(InstructionType.SLEEP, steps.get(0).getType());
            int min = target == ValeTotems.Target.MINIMAP || target == ValeTotems.Target.WALL_APPROACH ? 150 : 120;
            assertEquals(Integer.valueOf(min), steps.get(0).getParameters().getWaitMinMillis());
            assertEquals(Integer.valueOf(min + 200), steps.get(0).getParameters().getWaitMaxMillis());
            assertEquals(InstructionType.CLICK, steps.get(1).getType());
            int radius = target == ValeTotems.Target.WALL_APPROACH ? 2 :
                target == ValeTotems.Target.OBJECT ? 5 : target == ValeTotems.Target.MINIMAP ? 8 : 6;
            assertEquals(Integer.valueOf(radius), steps.get(1).getParameters().getRadius());
        }
    }

    @Test
    public void bankBatchesMissingLogsBeforeOneShiftClick() {
        var logs = new net.runelite.api.Point(120, 80);
        var bows = new net.runelite.api.Point(160, 80);
        for (int missing = 0; missing <= 4; missing++) {
            var steps = ValeTotems.restockCommand(logs, missing, bows).getInstructions();
            assertEquals(InstructionType.SLEEP, steps.get(0).getType());
            assertEquals(Integer.valueOf(120), steps.get(0).getParameters().getWaitMinMillis());
            assertEquals(Integer.valueOf(320), steps.get(0).getParameters().getWaitMaxMillis());
            var clicks = steps.subList(1, steps.size());
            assertEquals(2 * missing + 1, clicks.size());
            for (int i = 0; i < missing; i++) {
                var log = clicks.get(2 * i).getParameters();
                var delay = clicks.get(2 * i + 1);
                assertEquals(InstructionType.SLEEP, delay.getType());
                assertEquals(Integer.valueOf(6), log.getRadius());
                assertEquals(Integer.valueOf(120), delay.getParameters().getWaitMinMillis());
                assertEquals(Integer.valueOf(180), delay.getParameters().getWaitMaxMillis());
                assertEquals(Integer.valueOf(120), log.getX());
                assertFalse(Integer.valueOf(1).equals(log.getIsShift()));
            }
            var bow = clicks.get(2 * missing).getParameters();
            assertEquals(Integer.valueOf(6), bow.getRadius());
            assertEquals(Integer.valueOf(160), bow.getX());
            assertEquals(Integer.valueOf(1), bow.getIsShift());
        }
        assertEquals(8, ValeTotems.restockCommand(logs, 4, null).getInstructions().size());
    }

    @Test
    public void routeTimeoutStartsAfterBreakAndResetsOnMovement() {
        assertFalse(ValeTotems.routeTimedOut(350, 100, 200));
        assertTrue(ValeTotems.routeTimedOut(351, 100, 200));
        assertFalse(ValeTotems.routeTimedOut(351, 250, 200));
        assertTrue(ValeTotems.routeTimedOut(401, 250, 200));
    }

    @Test
    public void firstStationaryTickIsReservedForSettling() {
        int ready = ValeTotems.settleUntil(50, true, 0);
        ready = ValeTotems.settleUntil(51, true, ready);
        assertEquals(53, ValeTotems.settleUntil(52, false, ready));
        assertEquals(56, ValeTotems.settleUntil(52, true, 56));
    }
}
