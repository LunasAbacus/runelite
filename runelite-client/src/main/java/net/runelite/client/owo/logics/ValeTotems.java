package net.runelite.client.owo.logics;

import java.awt.Rectangle;
import java.awt.Shape;
import java.awt.geom.Area;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;
import net.runelite.api.*;
import net.runelite.api.Point;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldArea;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.ObjectID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.owo.OwoLogic;
import net.runelite.client.owo.instruction.Command;
import net.runelite.client.owo.instruction.Instruction;
import net.runelite.client.owo.instruction.InstructionFactory;
import net.runelite.client.owo.utils.BankUtils;
import net.runelite.client.owo.utils.InventoryUtils;
import net.runelite.client.owo.utils.OwoUtils;
import net.runelite.client.plugins.owo.OwoPlugin;

/** Clockwise, pre-made maple decorations, with a four-site restock. */
public class ValeTotems extends OwoLogic<ValeTotems.State> {
    enum State { START, BANK, WALK, SHORTCUT, BUILD, CARVE, DECORATE, COLLECT, PAUSED }

    // The wiki pack numbers navigation clicks, not totems. Its START is site 1,
    // east of the actual Auburnvale bank.
    // Source: https://oldschool.runescape.wiki/w/Vale_Totems/Strategies#Tile_Packs
    static final WorldPoint[] MARKERS = {
        tile(5684,45,14), tile(5684,45,8), tile(5683,58,56), tile(5940,5,3),
        tile(5683,60,50), tile(5683,47,49), tile(5683,31,41), tile(5683,14,43),
        tile(5683,5,23), tile(5427,57,27), tile(5427,42,10), tile(5427,43,37),
        tile(5427,30,45), tile(5427,2,54), tile(5428,18,9), tile(5428,24,26),
        tile(5428,25,47), tile(5428,39,35), tile(5428,41,18), tile(5428,53,1),
        tile(5684,7,11), tile(5684,27,18)
    };
    // After leaving the bank over the wall, head straight south to site 5.
    static final int HALF_BANK = 7;
    static final int[] ROUTE = {0,1,2,3,5,6,8,11,10,11,12,13,15,16,18,19,21};
    static final int[] SITES = {0,-1,-1,1,-1,2,3,-1,4,-1,-1,5,-1,6,-1,7,-1};
    // Cache site numbering runs the opposite way around the valley to this route.
    static final int[] GAME_SITES = {6,5,4,3,2,1,0,7};
    static final WorldPoint AUBURN_BANK = new WorldPoint(1416,3353,0);
    private static final WorldPoint NEMUS_BANK = new WorldPoint(1386,3310,0);
    private static final WorldPoint BANK_WALL = new WorldPoint(1387,3302,0);
    private static final String[] ANIMALS = {"buffalo", "jaguar", "eagle", "snake", "scorpion"};
    private int cursor;
    private boolean initialized;
    private boolean restocked;
    private int readyTick;
    private int retryTick;
    private String lastAction;
    private boolean withdrawingBows;
    private LocalPoint lastLocal;

    static boolean moving(boolean tileChanged, LocalPoint previous, LocalPoint current, int pose, int idle) {
        return tileChanged || (previous != null && !previous.equals(current))
            || (pose >= 0 && idle >= 0 && pose != idle);
    }

    static int settleUntil(int tick, boolean moving, int previous) {
        return moving ? Math.max(previous, tick + 2) : previous;
    }

    // Only delay retries of the same action. A changed widget or site can proceed immediately.
    private boolean send(Command command, String action, Point point, int retryTicks) {
        int tick = client.getTickCount();
        if (action.equals(lastAction) && tick < retryTick) {
            return false;
        }
        lastAction = action;
        retryTick = tick + retryTicks;
        plugin.setDebugText(action);
        plugin.setDebugTargetPoint(point);
        server.updateCommand(command);
        return true;
    }
    private WorldPoint shortcutFrom;
    private int shortcutTick;
    private int progressTick;
    private WorldPoint lastProgress;

    public ValeTotems(OwoPlugin plugin) {
        super(plugin, State.START);
        server.updateCommand(InstructionFactory.createDefaultIdle());
        plugin.setDebugText("Vale Totems: start at Auburnvale bank with a knife; 4 maple logs + 16 maple longbows (u)");
    }

    static WorldPoint tile(int region, int x, int y) {
        return WorldPoint.fromRegion(region, x, y, 0);
    }

    static int nextAnimal(int[] spirits, int[] carved) {
        // Never guess if a spirit changes or the server hasn't supplied all three.
        if (spirits.length != 3 || Arrays.stream(spirits).anyMatch(a -> a < 1 || a > 5)
            || Arrays.stream(spirits).distinct().count() != 3) {
            return -1;
        }
        for (int spirit : spirits) {
            // LOW/MID/TOP store carved animals as 10..14; spirits are 1..5.
            if (Arrays.stream(carved).noneMatch(a -> a == spirit + 9)) {
                return spirit;
            }
        }
        return -1;
    }

    static Command restockCommand(Point logs, int missing, Point bows) {
        List<Instruction> clicks = new ArrayList<>();
        for (int i = 0; i < missing; i++) {
            clicks.add(InstructionFactory.createClickInstruction(logs));
        }
        if (bows != null) {
            clicks.add(InstructionFactory.createShiftClickInstruction(bows.getX(), bows.getY()));
        }
        return InstructionFactory.createSpacedClicks(clicks, 120, 180);
    }

    private void pause(String reason) {
        setState(State.PAUSED);
        plugin.setDebugText("Vale Totems: " + reason + " (reselect logic to restart)");
        server.updateCommand(InstructionFactory.createDefaultIdle());
    }

    @Override
    public void onGameStateChanged(GameStateChanged event) {
        if (initialized && (event.getGameState() == GameState.LOGIN_SCREEN || event.getGameState() == GameState.HOPPING)) {
            pause("session changed; return to Auburnvale bank before restarting");
        }
    }

    @Override
    public void onGameTick(GameTick event) {
        super.onGameTick(event);
        if (state == State.PAUSED || client.getGameState() != GameState.LOGGED_IN || client.getLocalPlayer() == null) {
            return;
        }
        WorldPoint here = client.getLocalPlayer().getWorldLocation();
        if (!initialized) {
            if (here.distanceTo(AUBURN_BANK) > 15) {
                pause("start at Auburnvale bank");
                return;
            }
            initialized = true;
            lastProgress = here;
            progressTick = client.getTickCount();
        }
        if (!here.equals(lastProgress)) {
            lastProgress = here;
            progressTick = client.getTickCount();
        }
        if (client.getTickCount() - progressTick > 150) {
            pause("no route progress for 90 seconds; check camera, supplies, and shortcut requirements");
            return;
        }
        int tick = client.getTickCount();
        Player player = client.getLocalPlayer();
        LocalPoint local = player.getLocalLocation();
        boolean inMotion = moving(isMoving(), lastLocal, local, player.getPoseAnimation(), player.getIdlePoseAnimation());
        lastLocal = local;
        readyTick = settleUntil(tick, inMotion, readyTick);
        if (tick < readyTick) {
            return;
        }
        Widget levelUp = client.getWidget(InterfaceID.LevelupDisplay.CONTINUE);
        if (levelUp != null && !levelUp.isHidden() && !levelUp.getBounds().isEmpty()) {
            click(center(levelUp.getBounds()), "Continue level-up dialogue");
            return;
        }
        if (client.isMenuOpen() || client.getLocalPlayer().getAnimation() != -1) {
            return;
        }
        ItemContainer inv = client.getItemContainer(InventoryID.INV);
        if (inv == null) {
            return;
        }

        ItemContainer worn = client.getItemContainer(InventoryID.WORN);
        if (inv.count(ItemID.KNIFE) + inv.count(ItemID.FLETCHING_KNIFE) == 0
            && (worn == null || worn.count(ItemID.FLETCHING_KNIFE) == 0)) {
            pause("carry a knife or equip a fletching knife");
            return;
        }
        if (client.getBoostedSkillLevel(Skill.FLETCHING) < 55) {
            pause("maple longbow decorations require 55 Fletching");
            return;
        }
        // The full marker route includes the 45 Agility log balance.
        if (client.getBoostedSkillLevel(Skill.AGILITY) < 45) {
            pause("this shortcut route requires 45 Agility");
            return;
        }
        boolean bankOpen = BankUtils.isBankInterfaceOpen(client);
        if (shortcutFrom == null && !bankOpen) {
            skipVisibleApproach();
        }
        boolean bankStop = cursor == 0 || cursor == HALF_BANK;
        if (bankOpen) {
            if (!bankStop) {
                pause("unexpected bank interface while on route");
            } else {
                bank(inv);
            }
            return;
        }
        if (bankStop && !restocked) {
            setState(State.BANK);
            if (cursor == HALF_BANK && here.getY() <= 3302) {
                crossBankWall(here, true);
            } else {
                openBank(here);
            }
            return;
        }
        if (cursor == HALF_BANK) {
            if (here.getY() >= 3303) {
                crossBankWall(here, false);
            } else {
                advance();
            }
            return;
        }
        int site = SITES[cursor];
        if (site >= 0) {
            totem(site, here, inv);
        } else {
            navigate(here);
        }
    }

    private void advance() {
        cursor = (cursor + 1) % ROUTE.length;
        if (cursor == 0 || cursor == HALF_BANK) {
            restocked = false;
            withdrawingBows = false;
        }
        shortcutFrom = null;
        progressTick = client.getTickCount();
        setState(State.WALK);
    }

    static boolean canFitRestock(int occupiedSlots, int logsNeeded, int bowsNeeded) {
        // The container can omit trailing empty slots, especially with just a knife.
        return occupiedSlots + logsNeeded + bowsNeeded <= InventoryUtils.INVENTORY_SLOT_COUNT;
    }

    private void bank(ItemContainer inv) {
        setState(State.BANK);
        if (client.getVarbitValue(VarbitID.BANK_QUANTITY_TYPE) != 0) {
            pause("Set bank quantity to 1");
            return;
        }
        if (client.getVarbitValue(VarbitID.BANK_WITHDRAWNOTES) != 0) {
            pause("set bank withdrawal mode to Item");
            return;
        }
        int logsNeeded = 4 - inv.count(ItemID.MAPLE_LOGS);
        if (logsNeeded < 0) {
            Point p = InventoryUtils.findInventoryItemPoint(client, inv.getItems(), ItemID.MAPLE_LOGS).orElse(null);
            if (p != null) {
                send(new Command(List.of(InstructionFactory.createShiftClickInstruction(p.getX(), p.getY()))),
                    "Shift-deposit maple logs", p, 4);
            }
            return;
        }

        int bowsNeeded = Math.max(0, 16 - inv.count(ItemID.UNSTRUNG_MAPLE_LONGBOW));
        if (logsNeeded + bowsNeeded > 0) {
            if (withdrawingBows && bowsNeeded > 0) {
                pause("Bow withdrawal incomplete. Set Withdraw-X to 16 and Shift-click to Withdraw-16");
                return;
            }
            if (!canFitRestock(inv.count(), logsNeeded, bowsNeeded)) {
                pause("Leave room for four logs and at least sixteen bows");
                return;
            }
            ItemContainer bank = client.getItemContainer(InventoryID.BANK);
            Point logs = logsNeeded == 0 ? null : BankUtils.findBankItemPoint(client, ItemID.MAPLE_LOGS).orElse(null);
            Point bows = bowsNeeded == 0 ? null : BankUtils.findBankItemPoint(client, ItemID.UNSTRUNG_MAPLE_LONGBOW).orElse(null);
            if (bank == null || (logsNeeded > 0 && logs == null) || (bowsNeeded > 0 && bows == null)
                || bank.count(ItemID.MAPLE_LOGS) < logsNeeded
                || bank.count(ItemID.UNSTRUNG_MAPLE_LONGBOW) < bowsNeeded) {
                pause("Check maple stock and bank tab visibility");
                return;
            }
            if (send(restockCommand(logs, logsNeeded, bows), "Restock maple supplies", logs != null ? logs : bows, 5)) {
                withdrawingBows = bows != null;
                // Allow four inter-click sleeps, command delivery and inventory updates.
                readyTick = client.getTickCount() + 5;
            }
            return;
        }
        restocked = true;
        progressTick = client.getTickCount();
        server.updateCommand(InstructionFactory.createTypeCommand("{Escape}"));
        readyTick = client.getTickCount() + 1;
    }

    private void crossBankWall(WorldPoint here, boolean entering) {
        WorldPoint approach = new WorldPoint(1387, entering ? 3301 : 3304, 0);
        TileObject wall = bankWall();
        if (visible(wall)) {
            clickObject(wall, "Climb-over");
        } else if (here.distanceTo(approach) > 3) {
            walk(here, approach, true);
        } else {
            plugin.setDebugText("Adjust camera: Nemus Retreat bank wall");
        }
    }

    private void openBank(WorldPoint here) {
        WorldPoint bank = cursor == 0 ? AUBURN_BANK : NEMUS_BANK;
        for (NPC npc : client.getTopLevelWorldView().npcs()) {
            if (npc.getWorldLocation().distanceTo(bank) <= 15 && npc.getName() != null
                && (npc.getName().equalsIgnoreCase("Bank buffalo") || npc.getName().equalsIgnoreCase("Banker"))) {
                Point p = scenePoint(npc.getConvexHull());
                if (p != null) {
                    click(p, "Open " + npc.getName());
                    return;
                }
            }
        }
        TileObject booth = objects().stream().filter(o -> o.getWorldLocation().distanceTo(bank) <= 12)
            .filter(o -> hasAction(o, "Bank")).findFirst().orElse(null);
        if (booth != null && clickObject(booth, "Bank")) {
            return;
        }
        walk(here, bank);
    }

    private void totem(int site, WorldPoint here, ItemContainer inv) {
        // All eight sites have the same 18-varbit block and six scene objects.
        int v = VarbitID.ENT_TOTEMS_SITE_1_BASE + GAME_SITES[site] * 18;
        int object = ObjectID.ENT_TOTEMS_SITE_1_BASE + GAME_SITES[site] * 6;
        TileObject base = find(object);
        if (!visible(base)) {
            WorldPoint target = MARKERS[ROUTE[cursor]];
            Point icon = minimap(base == null ? target : base.getWorldLocation());
            if (icon != null && here.distanceTo(target) > 3) {
                click(icon, "Approach totem " + (site + 1));
            } else {
                walk(here, target);
            }
            return;
        }
        int decorations = client.getVarbitValue(v + 6);
        if (client.getVarbitValue(v) != 0 && decorations >= 4) {
            advance();
            return;
        }
        TileObject offerings = find(object + 4);
        if (offerings != null && hasAction(offerings, "Claim")) {
            setState(State.COLLECT);
            if (visible(offerings)) {
                clickObject(offerings, "Claim");
            } else {
                walk(here, MARKERS[ROUTE[cursor]]);
            }
            return;
        }
        if (client.getVarbitValue(v) == 0) {
            if (inv.count(ItemID.MAPLE_LOGS) == 0) {
                pause("out of maple logs at site " + (site + 1));
                return;
            }
            setState(State.BUILD);
            if (!chooseWidget(ItemID.MAPLE_LOGS, "maple")) {
                clickObject(base, "Build");
            }
            return;
        }
        int[] carved = {client.getVarbitValue(v + 3), client.getVarbitValue(v + 4), client.getVarbitValue(v + 5)};
        if (client.getVarbitValue(v + 1) == 0) {
            setState(State.CARVE);
            int[] spirits = {client.getVarbitValue(v + 7), client.getVarbitValue(v + 8), client.getVarbitValue(v + 9)};
            int animal = nextAnimal(spirits, carved);
            if (animal < 0) {
                plugin.setDebugText("Waiting for three valid spirits at site " + (site + 1));
                return;
            }
            Widget title = client.getWidget(InterfaceID.Skillmulti.TITLE);
            Widget choice = client.getWidget(InterfaceID.Skillmulti.A + animal - 1);
            if (title != null && !title.isHidden()
                && clean(title.getText()).equals("what animal would you like to carve?")
                && choice != null && !choice.isHidden() && !choice.getBounds().isEmpty()) {
                send(InstructionFactory.createTypeCommand(Integer.toString(animal)), "Carve " + ANIMALS[animal - 1], null, 3);
            } else {
                clickObject(base, "Carve");
            }
            return;
        }
        if (inv.count(ItemID.UNSTRUNG_MAPLE_LONGBOW) < 4 - decorations) {
            pause("not enough maple longbows (u) to finish site " + (site + 1));
            return;
        }
        setState(State.DECORATE);
        // One click starts all remaining decorations. Animation checks prevent interruption.
        clickObject(base, "Decorate");
    }

    private boolean chooseWidget(int item, String text) {
        for (int group : new int[]{InterfaceID.SKILLMULTI, InterfaceID.CHATMENU}) {
            Widget match = findWidget(client.getWidget(group, 0), item, text);
            if (match != null) {
                click(center(match.getBounds()), "Choose " + text);
                return true;
            }
        }
        return false;
    }

    private Widget findWidget(Widget w, int item, String text) {
        if (w == null || w.isHidden()) {
            return null;
        }
        if ((w.getItemId() == item || clean(w.getText()).equals(text)
            || clean(w.getName()).equals(text)) && !w.getBounds().isEmpty()) {
            return w;
        }
        for (Widget[] children : new Widget[][]{w.getDynamicChildren(), w.getStaticChildren(), w.getNestedChildren()}) {
            if (children != null) {
                for (Widget child : children) {
                    Widget match = findWidget(child, item, text);
                    if (match != null) {
                        return match;
                    }
                }
            }
        }
        return null;
    }

    static int nextObjective(int step) {
        while (step < ROUTE.length && step != HALF_BANK && SITES[step] < 0
            && shortcutForMarker(ROUTE[step], ROUTE[(step + 1) % ROUTE.length]) < 0) {
            step++;
        }
        return step % ROUTE.length;
    }

    private boolean visible(TileObject object) {
        return object != null && objectPoint(object) != null;
    }

    private Point objectPoint(TileObject object) {
        return scenePoint(object.getClickbox());
    }

    private static final int[] SCENE_PANELS = {
        InterfaceID.Inventory.ITEMS, InterfaceID.Chatbox.UNIVERSE,
        InterfaceID.ToplevelOsrsStretch.SIDE_CONTAINER, InterfaceID.ToplevelOsrsStretch.SIDE_MENU,
        InterfaceID.ToplevelOsrsStretch.MAP_CONTAINER, InterfaceID.ToplevelOsrsStretch.ORBS,
        InterfaceID.ToplevelPreEoc.SIDE_BACKGROUND, InterfaceID.ToplevelPreEoc.SIDE_CONTAINER,
        InterfaceID.ToplevelPreEoc.SIDE_STATIC_LAYER, InterfaceID.ToplevelPreEoc.SIDE_MOVABLE_LAYER,
        InterfaceID.ToplevelPreEoc.MAP_CONTAINER, InterfaceID.ToplevelPreEoc.ORBS
    };

    private Point scenePoint(Shape shape) {
        if (shape == null) {
            return null;
        }
        Rectangle viewport = new Rectangle(client.getViewportXOffset(), client.getViewportYOffset(),
            client.getViewportWidth(), client.getViewportHeight());
        List<Rectangle> panels = new ArrayList<>();
        for (int id : SCENE_PANELS) {
            Widget widget = client.getWidget(id);
            if (widget != null && !widget.isHidden()) {
                panels.add(widget.getBounds());
            }
        }
        return exposedPoint(shape, viewport, panels);
    }

    static Point exposedPoint(Shape shape, Rectangle viewport, List<Rectangle> panels) {
        Area exposed = new Area(shape);
        exposed.intersect(new Area(viewport));
        for (Rectangle panel : panels) {
            if (exposed.intersects(panel)) {
                exposed.subtract(new Area(panel));
            }
        }
        Rectangle bounds = exposed.getBounds();
        Point middle = center(bounds);
        if (exposed.contains(middle.getX() - 1, middle.getY() - 1, 3, 3)) {
            return middle;
        }
        // A panel can split the clickbox or leave its center covered.
        Point best = null;
        for (int y = bounds.y + 1; y < bounds.getMaxY(); y += 3) {
            for (int x = bounds.x + 1; x < bounds.getMaxX(); x += 3) {
                if (exposed.contains(x - 1, y - 1, 3, 3)) {
                    Point candidate = new Point(x, y);
                    if (best == null || candidate.distanceTo(middle) < best.distanceTo(middle)) {
                        best = candidate;
                    }
                }
            }
        }
        return best;
    }

    private Point minimap(WorldPoint target) {
        LocalPoint local = LocalPoint.fromWorld(client.getTopLevelWorldView(), target);
        Point point = local == null ? null : Perspective.localToMinimap(client, local);
        if (point == null) {
            return null;
        }
        // Projection includes the outer rim, where clicks can miss the map.
        Point center = Perspective.localToMinimap(client, client.getLocalPlayer().getLocalLocation());
        return center != null && center.distanceTo(point) <= 68 ? point : null;
    }

    private TileObject shortcutAt(int step, int id) {
        return id < 0 ? null : objects().stream().filter(o -> o.getId() == id)
            .filter(o -> o.getWorldLocation().distanceTo(MARKERS[ROUTE[step]]) <= 3)
            .findFirst().orElse(null);
    }

    private TileObject bankWall() {
        return objects().stream().filter(o -> o.getId() == ObjectID.AV_LOWWALL_CLIMB_1)
            .filter(o -> o.getWorldLocation().distanceTo(BANK_WALL) <= 1).findFirst().orElse(null);
    }

    private void skipVisibleApproach() {
        int goal = nextObjective(cursor);
        if (goal == cursor) {
            return;
        }
        boolean reachable;
        if (goal == 0 || goal == HALF_BANK) {
            WorldPoint target = goal == 0 ? AUBURN_BANK : BANK_WALL;
            reachable = minimap(target) != null || (goal == HALF_BANK && visible(bankWall()));
        } else if (SITES[goal] >= 0) {
            TileObject base = find(ObjectID.ENT_TOTEMS_SITE_1_BASE + GAME_SITES[SITES[goal]] * 6);
            reachable = visible(base) || minimap(base == null ? MARKERS[ROUTE[goal]] : base.getWorldLocation()) != null;
        } else {
            int id = shortcutForMarker(ROUTE[goal], ROUTE[goal + 1]);
            reachable = visible(shortcutAt(goal, id)) || minimap(MARKERS[ROUTE[goal]]) != null;
        }
        if (reachable) {
            while (cursor != goal) {
                advance();
            }
        }
    }

    private void navigate(WorldPoint here) {
        setState(State.WALK);
        WorldPoint target = MARKERS[ROUTE[cursor]];
        if (shortcutFrom != null) {
            if (here.distanceTo(shortcutLanding(ROUTE[cursor])) <= 1) {
                advance();
                return;
            }
            if (client.getTickCount() - shortcutTick < 15) {
                return;
            }
            shortcutFrom = null; // Retry only after the traversal had time to finish.
        }
        int shortcutId = shortcutForMarker(ROUTE[cursor], ROUTE[(cursor + 1) % ROUTE.length]);
        TileObject shortcut = shortcutAt(cursor, shortcutId);
        if (visible(shortcut)) {
            ObjectComposition def = definition(shortcut);
            if (def != null) {
                for (String action : def.getActions()) {
                    if (action != null && !action.equalsIgnoreCase("Examine")) {
                        if (clickObject(shortcut, action)) {
                            setState(State.SHORTCUT);
                            shortcutFrom = here;
                            shortcutTick = client.getTickCount();
                        }
                        return;
                    }
                }
            }
        }
        if (here.distanceTo(target) <= 2) {
            if (shortcutId < 0) {
                advance();
            } else {
                plugin.setDebugText("Shortcut not visible; adjust camera at step " + cursor);
            }
        } else {
            walk(here, target, shortcutId >= 0);
        }
    }

    static int shortcutForMarker(int marker, int next) {
        if (marker == 1) {
            return ObjectID.AV_BALANCE_2;
        }
        if (marker == 11 && next == 12) {
            return ObjectID.AV_LOWWALL_CLIMB_1;
        }
        return -1;
    }

    private static WorldPoint shortcutLanding(int marker) {
        if (marker == 1) {
            return new WorldPoint(1453,3329,0);
        }
        return new WorldPoint(1387,3304,0);
    }

    private void walk(WorldPoint here, WorldPoint target) {
        walk(here, target, false);
    }

    static WorldPoint waypoint(WorldPoint here, WorldPoint target, boolean precise, Random random,
                               Predicate<WorldPoint> allowed) {
        int distance = here.distanceTo(target);
        if (distance <= 2 || (precise && distance <= 12)) {
            return target;
        }
        int step = distance <= 12 ? distance : 9 + random.nextInt(4);
        WorldPoint anchor = new WorldPoint(here.getX() + (target.getX() - here.getX()) * step / distance,
            here.getY() + (target.getY() - here.getY()) * step / distance, here.getPlane());
        WorldPoint best = null;
        int choices = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                WorldPoint candidate = anchor.dx(dx).dy(dy);
                if (candidate.distanceTo(target) < distance && here.distanceTo(candidate) <= 12
                    && allowed.test(candidate)) {
                    choices++;
                    if (random.nextInt(choices) == 0) {
                        best = candidate;
                    }
                }
            }
        }
        return best;
    }

    private void walk(WorldPoint here, WorldPoint target, boolean precise) {
        int distance = here.distanceTo(target);
        if (distance < 2) {
            plugin.setDebugText("Target not visible; adjust camera at route step " + cursor);
            return;
        }
        WorldView view = client.getTopLevelWorldView();
        CollisionData[] maps = view.getCollisionMaps();
        if (maps == null || maps[here.getPlane()] == null || here.getPlane() != target.getPlane()) {
            return;
        }
        int[][] flags = maps[here.getPlane()].getFlags();
        WorldPoint waypoint = waypoint(here, target, precise, ThreadLocalRandom.current(), candidate -> {
            LocalPoint lp = LocalPoint.fromWorld(view, candidate);
            if (lp == null || (flags[lp.getSceneX()][lp.getSceneY()] & CollisionDataFlag.BLOCK_MOVEMENT_FULL) != 0
                || Perspective.localToMinimap(client, lp) == null) {
                return false;
            }
            return distance > 12 || candidate.equals(target) || new WorldArea(target, 1, 1)
                .canTravelInDirection(view, candidate.getX() - target.getX(), candidate.getY() - target.getY());
        });
        if (waypoint == null) {
            plugin.setDebugText("No clear waypoint at step " + cursor + " — check minimap zoom");
            return;
        }
        LocalPoint local = LocalPoint.fromWorld(view, waypoint);
        Point p = local == null ? null : Perspective.localToMinimap(client, local);
        click(p, "Walk route step " + cursor);
    }

    private List<TileObject> objects() {
        List<TileObject> result = new ArrayList<>();
        for (Tile[] column : client.getTopLevelWorldView().getScene().getTiles()[0]) {
            for (Tile t : column) {
                if (t != null) {
                    for (GameObject o : t.getGameObjects()) {
                        if (o != null) { result.add(o); }
                    }
                    if (t.getWallObject() != null) { result.add(t.getWallObject()); }
                    if (t.getGroundObject() != null) { result.add(t.getGroundObject()); }
                    if (t.getDecorativeObject() != null) { result.add(t.getDecorativeObject()); }
                }
            }
        }
        return result;
    }

    private TileObject find(int id) {
        return objects().stream().filter(o -> o.getId() == id).findFirst().orElse(null);
    }

    private ObjectComposition definition(TileObject object) {
        ObjectComposition def = client.getObjectDefinition(object.getId());
        return def.getImpostorIds() == null ? def : def.getImpostor();
    }

    private boolean hasAction(TileObject object, String action) {
        ObjectComposition def = definition(object);
        return def != null && Arrays.stream(def.getActions()).anyMatch(a -> matchesAction(a, action));
    }

    private static boolean matchesAction(String actual, String wanted) {
        return actual != null && (actual.equalsIgnoreCase(wanted)
            || actual.toLowerCase(Locale.ROOT).startsWith(wanted.toLowerCase(Locale.ROOT) + "-"));
    }

    private boolean clickObject(TileObject object, String action) {
        if (!hasAction(object, action)) {
            plugin.setDebugText("Waiting for " + action + " at route step " + cursor);
            return false;
        }
        Point p = objectPoint(object);
        return p != null && send(InstructionFactory.createClickCommand(p, 0), action + " at step " + cursor,
            p, action.equals("Decorate") ? 10 : 4);
    }

    private static String clean(String text) {
        return text == null ? "" : text.replaceAll("<[^>]*>", "").trim().toLowerCase(Locale.ROOT);
    }

    private static Point center(Rectangle bounds) {
        return new Point((int) bounds.getCenterX(), (int) bounds.getCenterY());
    }

    private void click(Point p, String description) {
        if (p != null && OwoUtils.isPointOnScreen(p, client)) {
            send(InstructionFactory.createClickCommand(p, 0), description, p, 3);
        }
    }
}
