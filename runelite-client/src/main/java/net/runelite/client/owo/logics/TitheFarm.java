package net.runelite.client.owo.logics;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import net.runelite.api.GameObject;
import net.runelite.api.Item;
import net.runelite.api.MenuAction;
import net.runelite.api.Perspective;
import net.runelite.api.Player;
import net.runelite.api.Point;
import net.runelite.api.Tile;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.MenuOptionClicked;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.ObjectID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.owo.OwoLogic;
import net.runelite.client.owo.instruction.Command;
import net.runelite.client.owo.instruction.Instruction;
import net.runelite.client.owo.instruction.InstructionFactory;
import net.runelite.client.owo.utils.InventoryUtils;
import net.runelite.client.owo.utils.OwoUtils;
import net.runelite.client.plugins.owo.OwoPlugin;
import net.runelite.client.plugins.tithefarm.TitheFarmPlantState;
import net.runelite.client.plugins.tithefarm.TitheFarmPlantType;

import static net.runelite.api.gameval.ItemID.*;

public class TitheFarm extends OwoLogic<TitheFarm.State> {
    enum State { START, PLANT, WATER, WAIT, HARVEST, CLEAR, REFILL, DEPOSIT, BREAK, RESTOCK }

    enum Phase { PLANT, WATER, HARVEST, REST }

    // Zero-based indices in the 5-column field, read west to east, north to south.
    static final int[] ROUTE = {
            3, 4, 8, 9, 13, 14, 18, 19,
            24, 29, 34, 39, 38, 33, 28, 23,
            17, 12, 7, 2
    };
    private static final int FULL_WATER = ROUTE.length * 3;
    private static final int CLICK_RADIUS = 2;
    private final Cycle cycle = new Cycle();
    private final PendingClick pending = new PendingClick();
    private int walkUntil;
    private int levelUpRetryTick;
    private final List<Point> patchTiles = new ArrayList<>();
    private final List<Point> serviceTiles = new ArrayList<>();
    private int baseX, baseY, plane;

    static class PendingClick {
        private int retryTick;
        private int earliestNextTick;
        private Point location;
        private boolean received;
        private boolean walked;
        private int objectId;
        private int water;
        int fruit;
        private State action;

        void sent(int tick, State action, Point location, int objectId, int water) {
            this.action = action;
            this.location = location;
            this.objectId = objectId;
            this.water = water;
            received = false;
            walked = false;
            retryTick = tick + 4;
            earliestNextTick = tick + 1;
        }

        void clicked(int tick, MenuAction menu, int id, int x, int y) {
            if (action == null || received) {
                return;
            }
            boolean useItem = false;
            switch (menu) {
                case WALK:
                    // Even if the patch changes, let the walk finish before redirecting.
                    walked = true;
                    earliestNextTick = tick + 5;
                    retryTick = earliestNextTick;
                    received = true;
                    return;
                case ITEM_USE_ON_GAME_OBJECT:
                case WIDGET_TARGET_ON_GAME_OBJECT:
                    useItem = true;
                    break;
                case GAME_OBJECT_FIRST_OPTION:
                case GAME_OBJECT_SECOND_OPTION:
                case GAME_OBJECT_THIRD_OPTION:
                case GAME_OBJECT_FOURTH_OPTION:
                case GAME_OBJECT_FIFTH_OPTION:
                    break;
                default:
                    // Selecting a seed or can is only the first half of the command.
                    return;
            }
            received = true;
            boolean matched = id == objectId && location.getX() == x && location.getY() == y
                    && useItem == (action == State.PLANT || action == State.REFILL);
            retryTick = tick + (matched ? 7 : 3);
            if (!matched) {
                earliestNextTick = retryTick;
            }
        }

        void busy(int tick) {
            // Allow time for the scene to update after walking or animating.
            int settledTick = tick + 3;
            retryTick = Math.max(retryTick, settledTick);
            if (walked) {
                earliestNextTick = Math.max(earliestNextTick, settledTick);
            }
        }

        boolean waiting(int tick, Farm farm) {
            if (action == null) {
                return false;
            }
            boolean unchanged = action == State.DEPOSIT ? farm.fruit == fruit
                    : action == State.REFILL ? farm.water == water
                    : farm.clickedPatchUnchanged;
            if (tick < earliestNextTick || (unchanged && tick < retryTick)) {
                return true;
            }
            action = null;
            return false;
        }
    }

    static class Cycle {
        Phase phase = Phase.REST;
        int remaining = ThreadLocalRandom.current().nextInt(5, 11);
        int breakSeconds;
        boolean active;

        State next(Farm farm, int energy) {
            if (farm.live == 0) {
                phase = Phase.REST;
                if (active) {
                    active = false;
                    if (--remaining == 0) {
                        remaining = ThreadLocalRandom.current().nextInt(5, 11);
                        breakSeconds = ThreadLocalRandom.current().nextInt(50, 71);
                        return State.BREAK;
                    }
                }
                if (farm.fruit >= 100 || (farm.fruit > 0 && farm.seed < 0)) {
                    return State.DEPOSIT;
                }
                if (farm.seed < 0 || !farm.spade) {
                    return State.RESTOCK;
                }
                if (farm.water < FULL_WATER) {
                    return farm.can >= 0 ? State.REFILL : State.RESTOCK;
                }
                if (energy < 10_000) {
                    return State.WAIT;
                }
                phase = Phase.PLANT;
                return State.PLANT;
            }

            // Resume a loaded field without replacing already harvested plants.
            if (!active) {
                active = true;
                phase = farm.harvest != null || farm.hole ? Phase.HARVEST : Phase.PLANT;
            }
            if (farm.fresh != null) {
                return farm.waterAction();
            }
            if (phase == Phase.PLANT) {
                if (farm.empty != null && farm.seed >= 0 && farm.harvest == null) {
                    return State.PLANT;
                }
                phase = Phase.WATER;
            }
            if (farm.dry != null) {
                return farm.waterAction();
            }
            if (farm.needsWater) {
                return State.WAIT;
            }
            phase = Phase.HARVEST;
            if (farm.harvest != null) {
                return State.HARVEST;
            }
            return farm.dead != null ? State.CLEAR : State.WAIT;
        }
    }

    static class Farm {
        int water;
        int seed = -1;
        int can = -1;
        int fruit;
        int live;
        boolean spade;
        boolean clickedPatchUnchanged;
        boolean hole;
        boolean needsWater;
        GameObject empty, fresh, dry, harvest, dead, barrel, sack;
        final GameObject[] route = new GameObject[ROUTE.length];

        void inventory(Item[] items, int charges) {
            for (Item item : items) {
                int id = item.getId();
                switch (id) {
                    case SPADE:
                        spade = true;
                        break;
                    case HOSIDIUS_TITHE_SEED_A:
                    case HOSIDIUS_TITHE_SEED_B:
                    case HOSIDIUS_TITHE_SEED_C:
                        seed = id;
                        break;
                    case HOSIDIUS_TITHE_FRUIT_A:
                    case HOSIDIUS_TITHE_FRUIT_B:
                    case HOSIDIUS_TITHE_FRUIT_C:
                        fruit += item.getQuantity();
                        break;
                    case ZEAH_WATERINGCAN:
                        water += charges;
                        if (charges < FULL_WATER) {
                            can = id;
                        }
                        break;
                    case WATERING_CAN_0:
                        can = id;
                        break;
                    default:
                        if (id >= WATERING_CAN_1 && id <= WATERING_CAN_8) {
                            water += id - WATERING_CAN_1 + 1;
                            if (id != WATERING_CAN_8) {
                                can = id;
                            }
                        }
                }
            }
        }

        State waterAction() {
            return water > 0 ? State.WATER : can >= 0 ? State.REFILL : State.RESTOCK;
        }

        GameObject target(State action) {
            switch (action) {
                case PLANT: return empty;
                case WATER: return fresh != null ? fresh : dry;
                case HARVEST: return harvest;
                case CLEAR: return dead;
                case REFILL: return barrel;
                case DEPOSIT: return sack;
                default: return null;
            }
        }

        void select() {
            // First dry seed gets immediate water. For later passes, finish stage
            // two before revisiting the start of the circuit for stage three.
            GameObject third = null;
            for (int i = 0; i < ROUTE.length; i++) {
                GameObject patch = route[i];
                int id = patch.getId();
                if (id == ObjectID.HOSIDIUS_TITHE_EMPTY) {
                    if (empty == null) {
                        empty = patch;
                    }
                    continue;
                }
                hole |= empty != null;
                live++;
                int base = TitheFarmPlantType.getPlantType(id).getBaseId();
                switch (TitheFarmPlantState.getState(id)) {
                    case UNWATERED:
                        if (base - id == 9 && fresh == null) {
                            fresh = patch;
                        } else if (base - id == 6 && dry == null) {
                            dry = patch;
                        } else if (base - id == 3 && third == null) {
                            third = patch;
                        }
                        break;
                    case WATERED:
                        needsWater |= base - id > 2;
                        break;
                    case GROWN:
                        if (harvest == null) {
                            harvest = patch;
                        }
                        break;
                    case DEAD:
                        if (dead == null) {
                            dead = patch;
                        }
                        break;
                }
            }
            if (dry == null) {
                dry = third;
            }
        }
    }

    private static boolean barrel(int id) {
        return id == ObjectID.WATER_BARREL1 || id == ObjectID.WATER_BARREL2
                || id == ObjectID.FARM_WATER_BARREL1 || id == ObjectID.FARM_WATER_BARREL2;
    }

    private static boolean sack(int id) {
        return id == ObjectID.TITHE_SACK_OF_FRUIT || id == ObjectID.TITHE_SACK_OF_FRUIT_EMPTY;
    }

    private static GameObject at(Tile tile, boolean patch) {
        if (tile != null) {
            for (GameObject object : tile.getGameObjects()) {
                if (object == null || !object.getSceneMinLocation().equals(tile.getSceneLocation())) {
                    continue;
                }
                int id = object.getId();
                if (patch ? TitheFarmPlantType.getPlantType(id) != null : barrel(id) || sack(id)) {
                    return object;
                }
            }
        }
        return null;
    }

    // A stray patch can share a row or a column with the field. Require both.
    static List<Point> fieldTiles(List<Point> candidates) {
        Set<Point> unique = new HashSet<>(candidates);
        Map<Integer, Integer> columns = new HashMap<>();
        Map<Integer, Integer> rows = new HashMap<>();
        for (Point point : unique) {
            columns.merge(point.getX(), 1, Integer::sum);
            rows.merge(point.getY(), 1, Integer::sum);
        }
        unique.removeIf(point -> columns.get(point.getX()) < 8 || rows.get(point.getY()) < 5);
        if (unique.size() != 40) {
            return List.of();
        }
        List<Point> field = new ArrayList<>(unique);
        field.sort(Comparator.comparingInt(Point::getY).reversed().thenComparingInt(Point::getX));
        return field;
    }

    private int candidateCount;

    // Index the scene once on entry. Only the 20 route tiles and service objects
    // need to be read again as plants change and the sack fills.
    private boolean readField(Farm farm, WorldPoint here) {
        net.runelite.api.WorldView view = client.getTopLevelWorldView();
        Tile[][] tiles = view.getScene().getTiles()[here.getPlane()];
        if (baseX != view.getBaseX() || baseY != view.getBaseY() || plane != here.getPlane()
                || patchTiles.isEmpty()) {
            baseX = view.getBaseX();
            baseY = view.getBaseY();
            plane = here.getPlane();
            patchTiles.clear();
            serviceTiles.clear();
            for (Tile[] column : tiles) {
                for (Tile tile : column) {
                    if (at(tile, true) != null) {
                        patchTiles.add(tile.getSceneLocation());
                    } else if (at(tile, false) != null) {
                        serviceTiles.add(tile.getSceneLocation());
                    }
                }
            }
            candidateCount = patchTiles.size();
            List<Point> field = fieldTiles(patchTiles);
            patchTiles.clear();
            if (field.isEmpty()) {
                return false;
            }
            patchTiles.addAll(field);
        }
        for (Point point : serviceTiles) {
            GameObject object = at(tiles[point.getX()][point.getY()], false);
            if (object == null) {
                continue;
            }
            if (sack(object.getId())) {
                farm.sack = object;
            } else if (farm.barrel == null || here.distanceTo(object.getWorldLocation())
                    < here.distanceTo(farm.barrel.getWorldLocation())) {
                farm.barrel = object;
            }
        }
        for (int i = 0; i < ROUTE.length; i++) {
            Point point = patchTiles.get(ROUTE[i]);
            GameObject patch = at(tiles[point.getX()][point.getY()], true);
            if (patch == null) {
                patchTiles.clear();
                return false;
            }
            farm.route[i] = patch;
            if (point.equals(pending.location) && patch.getId() == pending.objectId) {
                farm.clickedPatchUnchanged = true;
            }
        }
        farm.select();
        return true;
    }

    static Command farmClicks(State action, Point... points) {
        List<Instruction> instructions = new ArrayList<>();
        // Keep the planting and watering circuit on its existing schedule.
        if (action != State.PLANT && action != State.WATER) {
            instructions.add(InstructionFactory.createIdleByMillisInstruction(120, 320));
        }
        for (Point point : points) {
            Instruction click = InstructionFactory.createClickInstruction(point);
            click.getParameters().setRadius(CLICK_RADIUS);
            instructions.add(click);
            if (points.length > 1) {
                instructions.add(InstructionFactory.createIdleByMillisInstruction(100, 180));
            }
        }
        return new Command(instructions);
    }

    private void approach(int now, WorldPoint here, WorldPoint destination) {
        int distance = here.distanceTo(destination);
        if (distance <= 2) {
            idle("Bring " + state + " into view");
            return;
        }
        double scale = Math.min(10, distance - 2) / (double) distance;
        WorldPoint waypoint = here.dx((int) Math.round((destination.getX() - here.getX()) * scale))
                .dy((int) Math.round((destination.getY() - here.getY()) * scale));
        LocalPoint local = LocalPoint.fromWorld(client.getTopLevelWorldView(), waypoint);
        Point map = local == null ? null : Perspective.localToMinimap(client, local);
        if (map == null) {
            idle("Bring minimap into view");
            return;
        }
        server.updateCommand(farmClicks(state, map));
        plugin.setDebugText("Tithe Farm approaching " + state);
        walkUntil = now + 5;
    }

    public TitheFarm(OwoPlugin plugin) {
        super(plugin, State.START, List.of(), List.of());
        server.updateCommand(InstructionFactory.createDefaultIdle());
        plugin.setDebugText("Loaded Tithe Farm");
    }

    @Override
    public void onMenuOptionClicked(MenuOptionClicked event) {
        if (!event.isConsumed()) {
            pending.clicked(client.getTickCount(), event.getMenuAction(), event.getId(),
                    event.getParam0(), event.getParam1());
        }
    }

    boolean handleLevelUp(int now) {
        Widget prompt = client.getWidget(InterfaceID.LevelupDisplay.CONTINUE);
        if (prompt == null || prompt.isHidden()) {
            levelUpRetryTick = 0;
            return false;
        }
        if (now >= levelUpRetryTick) {
            server.updateCommand(cycle.phase == Phase.PLANT || cycle.phase == Phase.WATER
                    ? InstructionFactory.createTypeCommand(" ")
                    : InstructionFactory.createTypeCommandWithPreWait(" ", 120));
            plugin.setDebugText("Dismissing level-up message");
            levelUpRetryTick = now + 3;
        }
        return true;
    }

    @Override
    public void onGameTick(GameTick tick) {
        super.onGameTick(tick);
        Player player = client.getLocalPlayer();
        int now = client.getTickCount();
        if (player == null || handleLevelUp(now)) {
            return;
        }
        if (isPerformingAction(1)) {
            pending.busy(now);
            if (walkUntil != 0) {
                walkUntil = Math.max(walkUntil, now + 2);
            }
            if (pending.action == null || pending.walked || pending.action == State.REFILL) {
                return;
            }
        }
        if (now < walkUntil) {
            return;
        }
        walkUntil = 0;
        if (!canAct() || !refreshInventory()) {
            return;
        }

        Farm farm = new Farm();
        Item[] items = client.getItemContainer(InventoryID.INV).getItems();
        farm.inventory(items, client.getVarbitValue(VarbitID.ZEAH_WATERINGCAN_CHARGES));
        WorldPoint here = player.getWorldLocation();
        if (!readField(farm, here)) {
            idle("Waiting for Tithe Farm grid (" + candidateCount + " candidates)");
            return;
        }
        if (pending.waiting(now, farm)) {
            return;
        }
        int energy = client.getEnergy();
        setState(cycle.next(farm, energy));
        if (state == State.BREAK) {
            idle("Tithe Farm break for " + cycle.breakSeconds + " seconds");
            idle(cycle.breakSeconds * 1000L);
            return;
        }
        if (state == State.WAIT) {
            idle(cycle.phase == Phase.REST ? "Recharging run energy " + energy / 100 + "%" : "Waiting for growth");
            return;
        }
        if (!farm.spade && (state == State.PLANT || state == State.CLEAR)) {
            idle("Bring a spade to Tithe Farm");
            return;
        }
        GameObject target = farm.target(state);
        if (target == null) {
            idle("Check seeds, spade and 60 watering charges (" + state + ")");
            return;
        }
        Point point = OwoUtils.getGameObjectClickPoint(target, client).orElse(null);
        if (point == null || ((state == State.REFILL || state == State.DEPOSIT)
                && here.distanceTo(target.getWorldLocation()) > 6)) {
            approach(now, here, target.getWorldLocation());
            return;
        }
        if (state == State.PLANT || state == State.REFILL) {
            int item = state == State.PLANT ? farm.seed : farm.can;
            Point slot = InventoryUtils.findInventoryItemPoint(client, items, item).orElse(null);
            if (slot == null) {
                idle("Open inventory");
                return;
            }
            server.updateCommand(farmClicks(state, slot, point));
        } else {
            server.updateCommand(farmClicks(state, point));
            pending.fruit = farm.fruit;
        }
        int index = java.util.Arrays.asList(farm.route).indexOf(target);
        plugin.setDebugText(cycle.phase + " | " + state + (index < 0 ? "" : " " + (index + 1) + "/20")
                + " | Water " + farm.water);
        pending.sent(now, state, target.getSceneMinLocation(), target.getId(), farm.water);
    }
}
