package net.runelite.client.owo.logics;

import net.runelite.api.*;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.WorldChanged;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.ObjectID;
import net.runelite.client.owo.OwoLogic;
import net.runelite.client.owo.instruction.InstructionFactory;
import net.runelite.client.owo.utils.BankUtils;
import net.runelite.client.owo.utils.InventoryUtils;
import net.runelite.client.owo.utils.OwoUtils;
import net.runelite.client.plugins.owo.OwoPlugin;

import java.awt.Rectangle;
import java.awt.Shape;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

public class FossilIslandHardwoods extends OwoLogic<FossilIslandHardwoods.State> {
    enum State {
        CHOP_TREE, DROP_TEAK, PICK_UP_NEST, CROSS_SHORTCUT, OPEN_BANK, DEPOSIT_ITEMS, CLOSE_BANK, PAUSED
    }

    private static final WorldPoint NORTH = new WorldPoint(3712, 3828, 0);
    private static final WorldPoint SOUTH = new WorldPoint(3714, 3816, 0);
    private static final WorldPoint PATCHES = new WorldPoint(3707, 3838, 0);
    private static final WorldPoint CAMP = new WorldPoint(3730, 3808, 0);
    private static final Set<Integer> NESTS = Set.of(
            ItemID.BIRD_NEST_EGG_RED, ItemID.BIRD_NEST_EGG_GREEN, ItemID.BIRD_NEST_EGG_BLUE,
            ItemID.BIRD_NEST_RING, ItemID.BIRD_NEST_EMPTY, ItemID.BIRD_NEST_SEEDS,
            ItemID.BIRD_NEST_CHEAPSEEDS, ItemID.BIRD_NEST_DECENTSEEDS,
            ItemID.BIRD_NEST_SEEDS_JAN2019, ItemID.BIRD_NEST_DECENTSEEDS_JAN2019,
            ItemID.WC_CLUE_NEST_BEGINNER, ItemID.WC_CLUE_NEST_EASY, ItemID.WC_CLUE_NEST_MEDIUM,
            ItemID.WC_CLUE_NEST_HARD, ItemID.WC_CLUE_NEST_ELITE);
    private TileItem lastNest;
    private boolean dropSent;
    private int pickupAttempts;
    private boolean banking;
    private WorldPoint activeTree;
    private WorldPoint hovered;
    private Point hoveredSlot;
    private static final int SLOT_RADIUS = 4;
    private int predictAfter;

    private void resetPrediction() {
        hovered = null;
        hoveredSlot = null;
        predictAfter = client.getTickCount() + ThreadLocalRandom.current().nextInt(1, 3);
    }

    public FossilIslandHardwoods(OwoPlugin plugin) {
        super(plugin, State.PAUSED);
        desiredLoot.addAll(NESTS);
        plugin.setDebugText("Loaded Fossil Island Hardwoods");
    }

    @Override
    public void onWorldChanged(WorldChanged event) {
        super.onWorldChanged(event);
        banking = false;
        loot.clear();
        lastNest = null;
        activeTree = null;
        resetPrediction();
    }

    static List<Integer> depositIds(Item[] items) {
        List<Integer> ids = new ArrayList<>();
        for (Item item : items) {
            if (item != null && (item.getId() == ItemID.TEAK_LOGS || NESTS.contains(item.getId()))
                    && !ids.contains(item.getId())) {
                ids.add(item.getId());
            }
        }
        return ids;
    }

    static int logSlotToDrop(Item[] items, boolean dropSent) {
        if (!dropSent && InventoryUtils.inventorySpotsUsed(items) == 28) {
            for (int slot = 0; slot < 28; slot++) {
                if (items[slot].getId() == ItemID.TEAK_LOGS) {
                    return slot;
                }
            }
        }
        return -1;
    }

    private boolean collectNest(WorldPoint here, Item[] items, boolean full) {
        if (isMoving() || here.distanceTo(PATCHES) > 10) {
            return false;
        }
        // The base class tracks our own drops. Skip stale or repeatedly blocked clicks.
        loot.removeIf(drop -> !isReasonablyReachable(here, drop.getRight().getWorldLocation(), 6)
                || drop.getRight().getItemLayer() == null
                || !drop.getRight().getGroundItems().contains(drop.getLeft()));
        while (!loot.isEmpty()) {
            TileItem nest = loot.get(0).getLeft();
            if (nest != lastNest) {
                lastNest = nest;
                pickupAttempts = 0;
                dropSent = false;
            }
            if (full) {
                // Only spend one log per nest, even if the pickup hits the dropped log.
                int slot = logSlotToDrop(items, dropSent);
                if (slot < 0 || pickupAttempts >= 3
                        || OwoUtils.getTileItemClickPoint(loot.get(0).getRight(), client).isEmpty()) {
                    return false;
                }
                Point point = InventoryUtils.findInventorySlotPoint(client, slot).orElse(null);
                if (point == null) {
                    plugin.setDebugText("Cannot drop teak log: inventory slot not visible");
                    return false;
                }
                setState(State.DROP_TEAK);
                plugin.setDebugText("Dropping one teak log for a nest");
                plugin.setDebugTargetPoint(point);
                server.updateCommand(InstructionFactory.createShiftClickCommand(point.getX(), point.getY()));
                dropSent = true;
                resetPrediction();
                idle(1800);
                return true;
            }
            Tile tile = loot.get(0).getRight();
            Point point = OwoUtils.getTileItemClickPoint(tile, client).orElse(null);
            if (pickupAttempts < 3 && point != null) {
                int radius = OwoUtils.safeRadius(Perspective.getCanvasTilePoly(client, tile.getLocalLocation()), point);
                server.updateCommand(InstructionFactory.createClickCommand(point, radius));
                plugin.setDebugTargetPoint(point);
                plugin.setDebugText("Picking up nest");
                resetPrediction();
                pickupAttempts++;
                setState(State.PICK_UP_NEST);
                idle(1800);
                return true;
            }
            loot.remove(0);
        }
        return false;
    }

    static State decide(WorldPoint here, boolean full, boolean hasDeposits, boolean bankOpen, boolean banking) {
        boolean north = here.distanceTo(NORTH) <= 19 && here.getY() >= 3823;
        boolean south = here.getY() <= 3822 && (here.distanceTo(SOUTH) <= 12 || here.distanceTo(CAMP) <= 16);
        if ((!north && !south) || (full && !hasDeposits)) {
            return State.PAUSED;
        }
        if (bankOpen) {
            return hasDeposits ? State.DEPOSIT_ITEMS : State.CLOSE_BANK;
        }
        if (full || (banking && hasDeposits)) {
            return north ? State.CROSS_SHORTCUT : State.OPEN_BANK;
        }
        return south ? State.CROSS_SHORTCUT : State.CHOP_TREE;
    }

    @Override
    public void onGameTick(GameTick event) {
        super.onGameTick(event);
        if (client.getGameState() != GameState.LOGGED_IN || client.getLocalPlayer() == null) {
            return;
        }

        WorldPoint here = client.getLocalPlayer().getWorldLocation();
        ItemContainer inventory = client.getItemContainer(InventoryID.INV);
        if (inventory == null) {
            return;
        }
        Item[] items = inventory.getItems();
        int occupied = InventoryUtils.inventorySpotsUsed(items);
        boolean full = occupied == 28;
        List<Integer> deposits = depositIds(items);
        boolean open = BankUtils.isBankInterfaceOpen(client);
        boolean hasDeposits = !deposits.isEmpty();
        banking = hasDeposits && (banking || full || open);
        // A nest can drop mid-swing. Pick it up before waiting for chopping to stop.
        if (canAct() && !open && collectNest(here, items, full)) {
            return;
        }
        if (!canAct() || isPerformingAction(3)) {
            if (!isMoving() && client.getTickCount() >= predictAfter) {
                if (open && state == State.OPEN_BANK && hasDeposits) {
                    InventoryUtils.findInventoryItemPoint(client, items, deposits.get(0)).ifPresent(point -> {
                        if (!point.equals(hoveredSlot) && server.tryHover(InstructionFactory.createHoverCommand(point, SLOT_RADIUS))) {
                            hoveredSlot = point;
                            plugin.setDebugTargetPoint(point);
                            plugin.setDebugText("Pre-hovering first deposit");
                        }
                    });
                } else if (!open && state != State.PAUSED) {
                    predict(here, occupied, hasDeposits);
                }
            }
            return;
        }
        setState(decide(here, full, hasDeposits, open, banking));
        switch (state) {
            case PAUSED:
                plugin.setDebugText(full && !hasDeposits ? "Inventory full without teak logs or nests" : "Outside hardwood route");
                return;
            case DEPOSIT_ITEMS:
                List<Point> slots = new ArrayList<>();
                for (int id : deposits) {
                    InventoryUtils.findInventoryItemPoint(client, items, id).ifPresent(slots::add);
                }
                server.updateCommand(InstructionFactory.createBankTransactionCommand(slots, SLOT_RADIUS));
                resetPrediction();
                break;
            case CLOSE_BANK:
                server.updateCommand(InstructionFactory.createTypeCommand("{Esc}"));
                break;
            case CROSS_SHORTCUT:
                if (client.getBoostedSkillLevel(Skill.AGILITY) < 70) {
                    plugin.setDebugText("Shortcut requires 70 Agility");
                    return;
                }
                approach(here, banking ? NORTH : SOUTH, 3);
                break;
            case OPEN_BANK:
                approach(here, CAMP, 16);
                break;
            case CHOP_TREE:
                approach(here, PATCHES, 9);
                break;
        }
        idle(1800);
    }

    private void predict(WorldPoint here, int occupied, boolean hasDeposits) {
        if (state == State.DROP_TEAK && !loot.isEmpty() && occupied < 28) {
            Tile tile = loot.get(0).getRight();
            Point point = OwoUtils.getTileItemClickPoint(tile, client).orElse(null);
            if (point != null) {
                hover(tile.getWorldLocation(), point, Perspective.getCanvasTilePoly(client, tile.getLocalLocation()));
            }
            return;
        }
        State next = decide(here, occupied == 28, hasDeposits, false, banking);
        TileObject target;
        if (next == State.CHOP_TREE && occupied == 27 && state == State.CHOP_TREE) {
            next = State.CROSS_SHORTCUT;
        }
        switch (next) {
            case CROSS_SHORTCUT:
                target = nearest(here, here.getY() >= 3823 ? NORTH : SOUTH, 3, next, null);
                break;
            case OPEN_BANK:
                target = nearest(here, CAMP, 16, next, null);
                break;
            case CHOP_TREE:
                target = nearest(here, PATCHES, 9, next, state == State.CHOP_TREE ? activeTree : null);
                break;
            default:
                return;
        }
        if (target != null) {
            Shape shape = target.getClickbox();
            Point point = centerOf(shape);
            if (point != null) {
                hover(target.getWorldLocation(), point, shape);
            }
        }
    }

    private void hover(WorldPoint location, Point point, Shape shape) {
        if (!location.equals(hovered) && server.tryHover(InstructionFactory.createHoverCommand(point, OwoUtils.safeRadius(shape, point)))) {
            hovered = location;
            plugin.setDebugTargetPoint(point);
            plugin.setDebugText("Pre-hovering " + location);
        }
    }

    private Point centerOf(Shape shape) {
        if (shape == null) {
            return null;
        }
        Rectangle bounds = shape.getBounds();
        Point middle = new Point((int) bounds.getCenterX(), (int) bounds.getCenterY());
        return shape.contains(middle.getX(), middle.getY()) && OwoUtils.isPointOnScreen(middle, client) ? middle : null;
    }

    private boolean matches(TileObject object, State state) {
        if (object == null) {
            return false;
        }
        int id = object.getId();
        if (state == State.CROSS_SHORTCUT) {
            return id == ObjectID.FOSSIL_SHORTCUT_BASECAMP_A || id == ObjectID.FOSSIL_SHORTCUT_BASECAMP_B;
        }
        if (state == State.OPEN_BANK) {
            if (id != ObjectID.FOSSIL_BANK_CHEST && id != ObjectID.FOSSIL_BANK_CHEST_BUILT) {
                return false;
            }
        } else if (id != ObjectID.FARMING_HARDWOOD_TREE_PATCH_1 && id != ObjectID.FARMING_HARDWOOD_TREE_PATCH_2
                && id != ObjectID.FARMING_HARDWOOD_TREE_PATCH_3 && id != ObjectID.TEAK_TREE_FULLYGROWN) {
            return false;
        }
        ObjectComposition def = client.getObjectDefinition(id);
        if (def.getImpostorIds() != null) {
            def = def.getImpostor();
        }
        return def != null && def.getId() == (state == State.OPEN_BANK
                ? ObjectID.FOSSIL_BANK_CHEST_BUILT : ObjectID.TEAK_TREE_FULLYGROWN);
    }

    // Read the current scene so enabling the logic mid-trip also sees existing objects.
    private TileObject nearest(WorldPoint here, WorldPoint center, int radius, State state, WorldPoint exclude) {
        WorldView view = client.getTopLevelWorldView();
        Tile[][] tiles = view.getScene().getTiles()[0];
        int cx = center.getX() - view.getBaseX();
        int cy = center.getY() - view.getBaseY();
        TileObject best = null;
        int distance = Integer.MAX_VALUE;
        for (int x = Math.max(0, cx - radius); x <= cx + radius && x < tiles.length; x++) {
            for (int y = Math.max(0, cy - radius); y <= cy + radius && y < tiles[x].length; y++) {
                Tile tile = tiles[x][y];
                if (tile == null) {
                    continue;
                }
                if (state == State.CROSS_SHORTCUT) {
                    if (matches(tile.getWallObject(), state)) {
                        return tile.getWallObject();
                    }
                    if (matches(tile.getDecorativeObject(), state)) {
                        return tile.getDecorativeObject();
                    }
                    if (matches(tile.getGroundObject(), state)) {
                        return tile.getGroundObject();
                    }
                }
                for (GameObject object : tile.getGameObjects()) {
                    if (matches(object, state) && !object.getWorldLocation().equals(exclude) && here.distanceTo(object.getWorldLocation()) < distance) {
                        best = object;
                        distance = here.distanceTo(object.getWorldLocation());
                    }
                }
            }
        }
        return best;
    }

    static WorldPoint waypoint(WorldPoint here, WorldPoint destination, java.util.Random random) {
        int distance = here.distanceTo(destination);
        if (distance <= 10) {
            return destination;
        }
        // Favor the far end of a narrow rectangle oriented along the route.
        int step = 8 + Math.max(random.nextInt(5), random.nextInt(5));
        if (step >= distance) {
            return destination;
        }
        int side = random.nextInt(3) - 1;
        double dx = (destination.getX() - here.getX()) / (double) distance;
        double dy = (destination.getY() - here.getY()) / (double) distance;
        return new WorldPoint(here.getX() + (int) Math.round(dx * step - dy * side),
                here.getY() + (int) Math.round(dy * step + dx * side), here.getPlane());
    }

    private Point minimapPoint(WorldPoint waypoint) {
        LocalPoint local = LocalPoint.fromWorld(client.getTopLevelWorldView(), waypoint);
        return local == null ? null : Perspective.localToMinimap(client, local);
    }

    private void approach(WorldPoint here, WorldPoint center, int radius) {
        TileObject target = nearest(here, center, radius, state, null);
        WorldPoint destination = target == null ? center : target.getWorldLocation();
        Shape shape = target == null ? null : target.getClickbox();
        Point point = centerOf(shape);
        int radiusPx = point == null ? 2 : OwoUtils.safeRadius(shape, point);
        activeTree = state == State.CHOP_TREE && point != null ? destination : null;
        if (point == null) {
            int distance = here.distanceTo(destination);
            if (distance <= 2 || (target == null && state != State.CHOP_TREE)) {
                plugin.setDebugText(target == null ? "Waiting for target: " + state : "Adjust camera: " + state);
                return;
            }
            point = minimapPoint(waypoint(here, destination, ThreadLocalRandom.current()));
            if (point == null && distance > 10) {
                // A longer step can fall outside the visible minimap at higher zoom.
                point = minimapPoint(new WorldPoint(
                        here.getX() + (destination.getX() - here.getX()) * 10 / distance,
                        here.getY() + (destination.getY() - here.getY()) * 10 / distance, here.getPlane()));
            }
            if (point == null) {
                plugin.setDebugText("Waypoint outside minimap");
                return;
            }
        }
        plugin.setDebugText(state.name());
        plugin.setDebugTargetPoint(point);
        resetPrediction();
        server.updateCommand(InstructionFactory.createClickCommand(point, radiusPx));
    }
}
