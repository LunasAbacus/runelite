package net.runelite.client.owo.logics;

import net.runelite.api.coords.WorldPoint;
import net.runelite.api.Item;
import net.runelite.client.owo.utils.OwoUtils;
import net.runelite.api.Point;
import net.runelite.client.owo.instruction.Instruction;
import net.runelite.client.owo.instruction.InstructionFactory;
import net.runelite.client.owo.instruction.InstructionType;
import net.runelite.api.gameval.ItemID;
import org.junit.Test;
import java.util.List;

import static net.runelite.client.owo.logics.FossilIslandHardwoods.State.*;
import static net.runelite.client.owo.logics.FossilIslandHardwoods.decide;
import static net.runelite.client.owo.logics.FossilIslandHardwoods.logSlotToDrop;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class FossilIslandHardwoodsTest {
    @Test
    public void intermediateWaypointsFavorForwardProgressInBothDirections() {
        java.util.Random random = new java.util.Random(42);
        for (int direction : new int[]{-1, 1}) {
            WorldPoint far = new WorldPoint(3730, 3808 + 20 * direction, 0);
            int forward = 0;
            java.util.Set<WorldPoint> points = new java.util.HashSet<>();
            for (int i = 0; i < 500; i++) {
                WorldPoint point = FossilIslandHardwoods.waypoint(BANK, far, random);
                int step = (point.getY() - BANK.getY()) * direction;
                assertTrue(step >= 8 && step <= 12);
                assertTrue(Math.abs(point.getX() - BANK.getX()) <= 1);
                forward += step;
                points.add(point);
            }
            assertTrue(forward > 500 * 10);
            assertEquals(15, points.size());
        }
        assertEquals(SOUTH, FossilIslandHardwoods.waypoint(new WorldPoint(3724, 3811, 0), SOUTH, random));
        assertTrue(FossilIslandHardwoods.waypoint(BANK, SOUTH, random).distanceTo(SOUTH) < BANK.distanceTo(SOUTH));
    }

    @Test
    public void hoverNeverClicksAndBoundedClickReusesRadius() {
        Point point = new Point(100, 150);
        List<Instruction> hover = InstructionFactory.createHoverCommand(point, 3).getInstructions();
        assertEquals(1, hover.size());
        assertEquals(InstructionType.HOVER, hover.get(0).getType());
        org.junit.Assert.assertNull(hover.get(0).getParameters().getClickButton());
        assertEquals(Integer.valueOf(3), hover.get(0).getParameters().getRadius());
        Instruction click = InstructionFactory.createClickCommand(point, 3).getInstructions().get(0);
        assertEquals(InstructionType.CLICK, click.getType());
        assertEquals(Integer.valueOf(3), click.getParameters().getRadius());
        assertEquals(InstructionType.HOVER, InstructionFactory.createHoverCommand(point).getInstructions().get(0).getType());
    }

    @Test
    public void offsetSquareFitsInsideClickbox() {
        Point point = new Point(10, 10);
        assertEquals(6, OwoUtils.safeRadius(new java.awt.Rectangle(0, 0, 20, 20), point));
        assertEquals(2, OwoUtils.safeRadius(new java.awt.Rectangle(8, 8, 5, 5), point));
        assertEquals(0, OwoUtils.safeRadius(new java.awt.Rectangle(10, 10, 1, 1), point));
    }

    @Test
    public void dropsOnlyOneTeakForAFullInventory() {
        Item[] items = new Item[28];
        java.util.Arrays.fill(items, new Item(ItemID.BIRD_NEST_RING, 1));
        items[0] = new Item(1351, 1);
        assertEquals(-1, logSlotToDrop(items, false));
        items[27] = new Item(ItemID.TEAK_LOGS, 1);
        assertEquals(27, logSlotToDrop(items, false));
        assertEquals(-1, logSlotToDrop(items, true));
        items[1] = null;
        assertEquals(-1, logSlotToDrop(items, false));
    }

    @Test
    public void depositsLogsAndNestsOncePerTypeAndKeepsTools() {
        Item[] items = {
                new Item(ItemID.TEAK_LOGS, 1), new Item(ItemID.BIRD_NEST_RING, 1),
                new Item(ItemID.BIRD_NEST_RING, 1), new Item(ItemID.WC_CLUE_NEST_EASY, 1),
                new Item(ItemID.BIRD_NEST_SEEDS_JAN2019, 1), new Item(1351, 1), null
        };
        assertEquals(List.of(ItemID.TEAK_LOGS, ItemID.BIRD_NEST_RING, ItemID.WC_CLUE_NEST_EASY,
                ItemID.BIRD_NEST_SEEDS_JAN2019), FossilIslandHardwoods.depositIds(items));
    }

    private static final WorldPoint TREES = new WorldPoint(3707, 3838, 0);
    private static final WorldPoint NORTH = new WorldPoint(3712, 3828, 0);
    private static final WorldPoint SOUTH = new WorldPoint(3714, 3816, 0);
    private static final WorldPoint BANK = new WorldPoint(3730, 3808, 0);

    @Test
    public void roundTrip() {
        assertEquals(CHOP_TREE, decide(TREES, false, true, false, false));
        assertEquals(CROSS_SHORTCUT, decide(TREES, true, true, false, false));
        assertEquals(CROSS_SHORTCUT, decide(NORTH, true, true, false, true));
        assertEquals(OPEN_BANK, decide(SOUTH, true, true, false, true));
        assertEquals(DEPOSIT_ITEMS, decide(BANK, true, true, true, true));
        assertEquals(CLOSE_BANK, decide(BANK, false, false, true, false));
        assertEquals(CROSS_SHORTCUT, decide(BANK, false, false, false, false));
        assertEquals(CROSS_SHORTCUT, decide(SOUTH, false, false, false, false));
        assertEquals(CHOP_TREE, decide(NORTH, false, false, false, false));
    }

    @Test
    public void partialDepositReopensBank() {
        assertEquals(OPEN_BANK, decide(BANK, false, true, false, true));
        assertEquals(DEPOSIT_ITEMS, decide(BANK, false, true, true, true));
    }

    @Test
    public void pausesWhenUnableToProceed() {
        assertEquals(PAUSED, decide(TREES, true, false, false, false));
        assertEquals(PAUSED, decide(new WorldPoint(3200, 3200, 0), false, false, false, false));
        assertEquals(PAUSED, decide(new WorldPoint(3712, 3828, 1), true, true, false, false));
    }
}
