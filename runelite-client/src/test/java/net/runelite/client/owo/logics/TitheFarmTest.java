package net.runelite.client.owo.logics;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.runelite.api.Client;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.owo.instruction.Command;
import net.runelite.client.owo.instruction.Instruction;
import net.runelite.client.owo.instruction.InstructionType;
import net.runelite.client.owo.instruction.OwoServer;
import net.runelite.client.plugins.owo.OwoPlugin;
import org.mockito.ArgumentCaptor;
import net.runelite.api.GameObject;
import net.runelite.api.gameval.ObjectID;
import net.runelite.api.Item;
import net.runelite.api.MenuAction;
import net.runelite.api.Point;
import net.runelite.client.owo.logics.TitheFarm.Farm;
import org.junit.Test;

import static net.runelite.api.gameval.ItemID.*;
import static net.runelite.client.owo.logics.TitheFarm.State.*;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class TitheFarmTest {
    @Test
    public void farmClicksPreserveUrgentTimingAndUseSmallRadii() {
        Point slot = new Point(50, 50);
        Point patch = new Point(100, 100);
        for (TitheFarm.State action : List.of(PLANT, WATER, HARVEST, CLEAR, DEPOSIT, REFILL)) {
            boolean paired = action == PLANT || action == REFILL;
            Command command = paired ? TitheFarm.farmClicks(action, slot, patch)
                    : TitheFarm.farmClicks(action, patch);
            List<Instruction> steps = command.getInstructions();
            int first = action == PLANT || action == WATER ? 0 : 1;
            if (first == 1) {
                assertReactionDelay(steps.get(0));
            }
            assertEquals(first + (paired ? 4 : 1), steps.size());
            for (int i = first; i < steps.size(); i += 2) {
                assertEquals(InstructionType.CLICK, steps.get(i).getType());
                assertEquals(Integer.valueOf(2), steps.get(i).getParameters().getRadius());
                if (paired) {
                    assertEquals(InstructionType.SLEEP, steps.get(i + 1).getType());
                    assertEquals(Integer.valueOf(100), steps.get(i + 1).getParameters().getWaitMinMillis());
                    assertEquals(Integer.valueOf(180), steps.get(i + 1).getParameters().getWaitMaxMillis());
                }
            }
        }
    }

    private static void assertReactionDelay(Instruction step) {
        assertEquals(InstructionType.SLEEP, step.getType());
        assertEquals(Integer.valueOf(120), step.getParameters().getWaitMinMillis());
        assertEquals(Integer.valueOf(320), step.getParameters().getWaitMaxMillis());
    }

    @Test
    public void spaceOnlyWhileLevelUpContinueIsVisible() {
        OwoPlugin plugin = mock(OwoPlugin.class);
        Client client = mock(Client.class);
        OwoServer server = mock(OwoServer.class);
        when(plugin.getClient()).thenReturn(client);
        when(plugin.getServer()).thenReturn(server);
        TitheFarm logic = new TitheFarm(plugin);
        clearInvocations(server);
        assertFalse(logic.handleLevelUp(10));
        Widget prompt = mock(Widget.class);
        when(client.getWidget(InterfaceID.LevelupDisplay.CONTINUE)).thenReturn(prompt);
        assertTrue(logic.handleLevelUp(11));
        assertTrue(logic.handleLevelUp(12));
        assertTrue(logic.handleLevelUp(13));
        ArgumentCaptor<Command> command = ArgumentCaptor.forClass(Command.class);
        verify(server).updateCommand(command.capture());
        assertReactionDelay(command.getValue().getInstructions().get(0));
        assertEquals(List.of(" "), command.getValue().getInstructions().get(1).getParameters().getKeys());
        assertTrue(logic.handleLevelUp(14));
        when(prompt.isHidden()).thenReturn(true);
        assertFalse(logic.handleLevelUp(17));
        verify(server, times(2)).updateCommand(command.capture());
    }

    @Test
    public void extraPatchDoesNotShiftRoute() {
        List<Point> grid = new ArrayList<>();
        for (int y : new int[]{70, 67, 64, 61, 55, 52, 49, 46}) {
            for (int x = 30; x <= 50; x += 5) {
                grid.add(new Point(x, y));
            }
        }
        for (Point extra : List.of(new Point(31, 70), new Point(50, 80),
                new Point(20, 80), grid.get(3))) {
            List<Point> candidates = new ArrayList<>(grid);
            candidates.add(0, extra);
            assertEquals(grid, TitheFarm.fieldTiles(candidates));
        }
        grid.remove(3);
        grid.add(new Point(20, 80));
        assertTrue(TitheFarm.fieldTiles(grid).isEmpty());
    }

    private final Farm farm = new Farm();
    private final Point patch = new Point(40, 50);

    @Test
    public void walkWaitsFiveTicksAndLetsMovementSettle() {
        TitheFarm.PendingClick click = new TitheFarm.PendingClick();
        click.sent(10, WATER, patch, 1, 24);
        click.clicked(11, MenuAction.WALK, 0, 41, 51);
        assertTrue(click.waiting(15, farm));
        click.busy(16);
        assertTrue(click.waiting(18, farm));
        assertFalse(click.waiting(19, farm));
    }

    @Test
    public void itemSelectionDoesNotConfirmPlanting() {
        TitheFarm.PendingClick click = new TitheFarm.PendingClick();
        farm.clickedPatchUnchanged = true;
        click.sent(10, PLANT, patch, 1, 24);
        click.clicked(10, MenuAction.WIDGET_TARGET, 0, 0, 0);
        click.clicked(11, MenuAction.WIDGET_TARGET_ON_GAME_OBJECT, 1, 40, 50);
        assertTrue(click.waiting(17, farm));
        assertFalse(click.waiting(18, farm));
    }

    @Test
    public void wrongTileAndNoFeedbackUseShorterTimeouts() {
        TitheFarm.PendingClick click = new TitheFarm.PendingClick();
        farm.clickedPatchUnchanged = true;
        click.sent(10, WATER, patch, 1, 24);
        click.clicked(10, MenuAction.GAME_OBJECT_FIRST_OPTION, 1, 41, 50);
        assertTrue(click.waiting(12, farm));
        assertFalse(click.waiting(13, farm));
        click.sent(13, WATER, patch, 1, 24);
        assertTrue(click.waiting(16, farm));
        assertFalse(click.waiting(17, farm));
    }

    @Test
    public void waitsForPatchUpdateEvenAfterWalking() {
        TitheFarm.PendingClick click = new TitheFarm.PendingClick();
        click.sent(10, PLANT, null, 1, 24);
        farm.clickedPatchUnchanged = true;
        assertTrue(click.waiting(13, farm));
        click.busy(17);
        assertTrue(click.waiting(18, farm));
        farm.clickedPatchUnchanged = false;
        assertFalse(click.waiting(19, farm));
    }

    @Test
    public void retriesMissedClickAndRecognizesInventoryChanges() {
        TitheFarm.PendingClick click = new TitheFarm.PendingClick();
        farm.fruit = 104;
        click.fruit = 104;
        click.sent(10, DEPOSIT, patch, 1, 0);
        click.clicked(10, MenuAction.GAME_OBJECT_FIRST_OPTION, 1, 40, 50);
        assertTrue(click.waiting(16, farm));
        assertFalse(click.waiting(17, farm));
        click.sent(17, DEPOSIT, null, 1, 0);
        farm.fruit = 4;
        assertFalse(click.waiting(19, farm));
        click.sent(19, REFILL, null, 2, 0);
        assertTrue(click.waiting(22, farm));
        farm.water = 8;
        assertFalse(click.waiting(23, farm));
    }

    private static GameObject patchObject(int id) {
        GameObject object = mock(GameObject.class);
        when(object.getId()).thenReturn(id);
        return object;
    }

    private static Farm field(int id) {
        Farm result = new Farm();
        Arrays.fill(result.route, patchObject(id));
        result.seed = HOSIDIUS_TITHE_SEED_C;
        result.water = 60;
        result.spade = true;
        return result;
    }

    @Test
    public void numberedRouteMatchesDiagram() {
        int[][] diagram = {
                {0, 0, 20, 1, 2}, {0, 0, 19, 3, 4}, {0, 0, 18, 5, 6}, {0, 0, 17, 7, 8},
                {0, 0, 0, 16, 9}, {0, 0, 0, 15, 10}, {0, 0, 0, 14, 11}, {0, 0, 0, 13, 12}
        };
        for (int i = 0; i < 20; i++) {
            int tile = TitheFarm.ROUTE[i];
            assertEquals(i + 1, diagram[tile / 5][tile % 5]);
        }
    }

    @Test
    public void twentyPlantCycle() {
        TitheFarm.Cycle cycle = new TitheFarm.Cycle();
        Farm start = field(ObjectID.HOSIDIUS_TITHE_EMPTY);
        start.select();
        assertEquals(PLANT, cycle.next(start, 10000));
        Farm planting = field(ObjectID.HOSIDIUS_TITHE_EMPTY);
        planting.route[0] = patchObject(ObjectID.HOSIDIUS_TITHE_C_2_DRY);
        planting.route[1] = patchObject(ObjectID.HOSIDIUS_TITHE_C_1_DRY);
        planting.select();
        assertEquals(WATER, cycle.next(planting, 8000));
        assertEquals(planting.route[1], planting.target(WATER));
        planting.fresh = null;
        assertEquals(PLANT, cycle.next(planting, 8000));
        Farm second = field(ObjectID.HOSIDIUS_TITHE_C_2_DRY);
        second.route[0] = patchObject(ObjectID.HOSIDIUS_TITHE_C_3_DRY);
        second.select();
        assertEquals(WATER, cycle.next(second, 7000));
        assertEquals(second.route[1], second.target(WATER));
        Farm third = field(ObjectID.HOSIDIUS_TITHE_C_3_DRY);
        third.select();
        assertEquals(WATER, cycle.next(third, 5000));
        Farm harvest = field(ObjectID.HOSIDIUS_TITHE_C_4);
        harvest.route[0] = patchObject(ObjectID.HOSIDIUS_TITHE_EMPTY);
        harvest.select();
        assertEquals(HARVEST, cycle.next(harvest, 4500));
        assertEquals(harvest.route[1], harvest.target(HARVEST));
        start.fruit = 20;
        assertEquals(WAIT, cycle.next(start, 9999));
        assertEquals(PLANT, cycle.next(start, 10000));
    }

    @Test
    public void requiresSixtyChargesBeforeStarting() {
        TitheFarm.Cycle cycle = new TitheFarm.Cycle();
        farm.spade = true;
        farm.seed = HOSIDIUS_TITHE_SEED_B;
        Item[] cans = new Item[8];
        Arrays.fill(cans, new Item(WATERING_CAN_8, 1));
        cans[7] = new Item(WATERING_CAN_3, 1);
        farm.inventory(cans, 0);
        assertEquals(59, farm.water);
        assertEquals(REFILL, cycle.next(farm, 10000));
        Farm gricoller = new Farm();
        gricoller.inventory(new Item[]{new Item(SPADE, 1), new Item(ZEAH_WATERINGCAN, 1),
                new Item(HOSIDIUS_TITHE_SEED_A, 20)}, 1000);
        assertEquals(PLANT, cycle.next(gricoller, 10000));
    }

    @Test
    public void breaksAndDepositsOnlyBetweenRounds() {
        TitheFarm.Cycle cycle = new TitheFarm.Cycle();
        cycle.remaining = 1;
        Farm end = field(ObjectID.HOSIDIUS_TITHE_A_4);
        end.select();
        end.fruit = 100;
        assertEquals(HARVEST, cycle.next(end, 0));
        farm.fruit = 100;
        assertEquals(BREAK, cycle.next(farm, 0));
        assertTrue(cycle.breakSeconds >= 50 && cycle.breakSeconds <= 70);
        assertTrue(cycle.remaining >= 5 && cycle.remaining <= 10);
        assertEquals(DEPOSIT, cycle.next(farm, 0));
        farm.fruit = 3;
        assertEquals(DEPOSIT, cycle.next(farm, 0));
    }
}
