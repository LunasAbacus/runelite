package net.runelite.client.owo.logics;

import java.util.Collections;
import java.util.Map;
import net.runelite.api.Point;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.Item;
import net.runelite.api.Prayer;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.NpcID;
import net.runelite.client.owo.logics.BarrowsCombat.Protection;
import static net.runelite.client.plugins.barrows.BarrowsBrothers.*;
import static net.runelite.api.CollisionDataFlag.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class BarrowsTest {
    @Test
    public void useFarthestVisibleApproachBeyondMinimapRange() {
        WorldPoint here = DHAROK.getLocation().dx(-24);
        assertTrue(Barrows.tryApproach(here, DHAROK.getLocation(), tile -> {
            if (tile.distanceTo(here) > 17) {
                return false;
            }
            assertEquals(here.dx(17), tile);
            return true;
        }));
    }

    @Test
    public void stepAroundHiddenDiagonalTiles() {
        WorldPoint here = AHRIM.getLocation();
        WorldPoint visible = here.dx(-6).dy(5);
        assertTrue(Barrows.tryApproach(here, here.dx(-12).dy(12), visible::equals));
    }

    @Test
    public void noGroundClickWhenOnlyCurrentTileIsVisible() {
        WorldPoint here = TORAG.getLocation();
        assertFalse(Barrows.tryApproach(here, here.dy(-5), here::equals));
        assertFalse(Barrows.tryApproach(here, here.dx(1), tile -> true));
    }

    @Test
    public void reserveFinalBrotherBeforeChoosingTunnelMonsters() {
        assertEquals(668, BarrowsPotential.projected(0, b -> false));
        assertEquals(874, BarrowsPotential.projected(774, b -> b != KARIL));
        assertEquals(874, BarrowsPotential.projected(757, b -> b != DHAROK));
        assertEquals(874, BarrowsPotential.projected(874, b -> true));
    }

    @Test
    public void preferTwoSkeletonsAndBloodwormInEitherOrder() {
        assertEquals(0, BarrowsPotential.priority(668, 77));
        assertEquals(0, BarrowsPotential.priority(745, 77));
        assertEquals(0, BarrowsPotential.priority(822, 52));
        assertEquals(0, BarrowsPotential.priority(668, 52));
        assertEquals(0, BarrowsPotential.priority(720, 77));
        assertEquals(0, BarrowsPotential.priority(797, 77));
    }

    @Test
    public void adaptAfterIncidentalKillsWithoutPassingTheTarget() {
        assertEquals(2, BarrowsPotential.priority(747, 79));
        assertEquals(2, BarrowsPotential.priority(826, 43));
        assertEquals(-1, BarrowsPotential.priority(824, 56));
        assertEquals(-1, BarrowsPotential.priority(825, 56));
        assertEquals(-1, BarrowsPotential.priority(874, 43));
        assertEquals(850, BarrowsPotential.bestFinish(850));
        assertEquals(874, BarrowsPotential.bestFinish(668));
    }

    @Test
    public void startOnSurfaceWithNoKnownTunnel() {
        assertEquals(DHAROK, Barrows.nextMound(AHRIM.getLocation(), null, b -> false));
        assertEquals(DHAROK, Barrows.nextMound(AHRIM.getLocation(), null, b -> true));
        assertEquals(AHRIM, Barrows.nextMound(AHRIM.getLocation(), null, b -> b == DHAROK));
        assertEquals(AHRIM, Barrows.nextMound(AHRIM.getLocation(), DHAROK, b -> false));
    }

    @Test
    public void finishRemainingMoundsBeforeReturningToTunnel() {
        assertEquals(KARIL, Barrows.nextMound(AHRIM.getLocation(), AHRIM, b -> b != AHRIM && b != KARIL));
        assertEquals(AHRIM, Barrows.nextMound(KARIL.getLocation(), AHRIM, b -> b != AHRIM));
    }

    @Test
    public void protectAgainstEachBrother() {
        assertEquals(Prayer.PROTECT_FROM_MAGIC, protection(NpcID.BARROWS_AHRIM));
        assertEquals(Prayer.PROTECT_FROM_MISSILES, protection(NpcID.BARROWS_KARIL));
        assertEquals(Prayer.PROTECT_FROM_MELEE, protection(NpcID.BARROWS_DHAROK));
        assertEquals(Prayer.PROTECT_FROM_MELEE, protection(NpcID.BARROWS_VERAC));
        assertEquals(Prayer.PROTECT_FROM_MELEE, protection(NpcID.BARROWS_GUTHAN));
        assertEquals(Prayer.PROTECT_FROM_MELEE, protection(NpcID.BARROWS_TORAG));
        assertNull(BarrowsCombat.brother(NpcID.BARROWS_BLOODWORM));
    }

    private Prayer protection(int id) {
        return Protection.forBrother(BarrowsCombat.brother(id)).prayer;
    }

    @Test
    public void survivalThresholds() {
        assertTrue(BarrowsCombat.eat(48, 80));
        assertFalse(BarrowsCombat.eat(49, 80));
        assertFalse(BarrowsCombat.eat(0, 80));
        assertTrue(BarrowsCombat.drink(0));
        assertTrue(BarrowsCombat.drink(15));
        assertFalse(BarrowsCombat.drink(16));
    }

    @Test
    public void chooseCookedFoodAndSmallestRemainingDose() {
        Item[] items = {null, new Item(ItemID.RAW_SHARK, 1), new Item(ItemID._4DOSEPRAYERRESTORE, 1),
            new Item(ItemID._1DOSEPRAYERRESTORE, 1), new Item(ItemID.SHARK, 1)};
        assertEquals(ItemID.SHARK, BarrowsCombat.find(items, BarrowsCombat.FOOD));
        assertEquals(ItemID._1DOSEPRAYERRESTORE, BarrowsCombat.find(items, BarrowsCombat.POTIONS));
        items[4] = null;
        assertEquals(-1, BarrowsCombat.find(items, BarrowsCombat.FOOD));
    }

    private final Point west = new Point(0, 0);
    private final Point east = new Point(4, 0);
    private final Point door = new Point(2, 0);
    private final int[][] flags = {{0}, {BLOCK_MOVEMENT_EAST}, {BLOCK_MOVEMENT_WEST}, {0}, {0}};
    private final BarrowsRoute route = new BarrowsRoute(flags);

    private static Map<Point, Boolean> target(Point tile) {
        return Collections.singletonMap(tile, true);
    }

    @Test
    public void deferTunnelUntilReady() {
        assertTrue(Barrows.matchesChoice("No way!", false));
        assertFalse(Barrows.matchesChoice("Yeah, I'm fearless!", false));
        assertTrue(Barrows.matchesChoice("Yeah, I'm fearless!", true));
        assertTrue(Barrows.matchesChoice("Yes.", true));
        assertFalse(Barrows.matchesChoice("No way!", true));
        assertFalse(Barrows.matchesChoice("Enter the tunnel?", true));
    }

    @Test
    public void lockedWallBlocksChest() {
        assertNull(route.next(west, target(east)));
    }

    @Test
    public void doorWorksBothWays() {
        route.addDoor(door, 1);
        assertEquals(door, route.next(west, target(east)));
        assertEquals(door, route.next(east, target(west)));
    }

    @Test
    public void chooseFirstDoorInTravelDirection() {
        flags[3][0] |= BLOCK_MOVEMENT_EAST;
        flags[4][0] |= BLOCK_MOVEMENT_WEST;
        Point second = new Point(3, 0);
        route.addDoor(door, 1);
        route.addDoor(second, 4);
        assertEquals(door, route.next(west, target(east)));
        assertEquals(second, route.next(east, target(west)));
    }

    @Test
    public void interactWithBlockedChestFromAdjacentTile() {
        flags[4][0] = BLOCK_MOVEMENT_OBJECT;
        assertEquals(east, route.next(door, target(east)));
    }
}
