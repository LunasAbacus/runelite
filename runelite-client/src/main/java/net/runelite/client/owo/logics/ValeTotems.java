package net.runelite.client.owo.logics;

import java.awt.Rectangle;
import java.awt.Shape;
import java.awt.geom.Area;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;
import net.runelite.api.*;
import net.runelite.api.Point;
import net.runelite.api.coords.LocalPoint;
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

    enum Target {
        OBJECT(5, 120), INTERFACE(6, 120), MINIMAP(8, 150), WALL_APPROACH(2, 150);

        private final int radius;
        private final int minDelay;

        Target(int radius, int minDelay) {
            this.radius = radius;
            this.minDelay = minDelay;
        }

        Command click(Point point) {
            return clicks(List.of(InstructionFactory.createClickInstruction(point)));
        }

        Command clicks(List<Instruction> clicks) {
            for (Instruction click : clicks) {
                click.getParameters().setRadius(radius);
            }
            Command command = InstructionFactory.createSpacedClicks(clicks, 120, 180);
            if (!clicks.isEmpty()) {
                command.getInstructions().add(0, InstructionFactory.createIdleByMillisInstruction(minDelay, minDelay + 200));
            }
            return command;
        }
    }

    static final WorldPoint AUBURN_BANK = new WorldPoint(1416,3353,0);
    private static final WorldPoint NEMUS_BANK = new WorldPoint(1386,3310,0);
    private static final WorldPoint BANK_WALL = new WorldPoint(1387,3302,0);
    // Leave room for minimap click variation so pathfinding stays south of the wall.
    static final WorldPoint SOUTH_APPROACH = BANK_WALL.dy(-4);
    private static final WorldPoint BALANCE = new WorldPoint(1453,3336,0);
    private static final WorldPoint LANDING = new WorldPoint(1453,3329,0);

    // Only the objectives are mandatory. Bearings are used for the first long click
    // when the totem is off the minimap. The coordinates are fallback estimates
    // for sites outside the loaded scene, never checkpoints to walk through.
    enum Stop {
        // Angle south to clear the buildings outside Auburnvale bank and on the way to #8.
        AUBURN, ONE(7, 3, -1, 1453,3342), LOG,
        TWO(6, 3, -2, 1477,3331), THREE(5, -1,-1, 1439,3305), FOUR(4, -1,-1, 1413,3287),
        NEMUS, FIVE(3, 0,-1, 1386,3274),
        SIX(2, -1,1, 1346,3318), SEVEN(1, 1,1, 1368,3354), EIGHT(8, 1,-2, 1397,3329);

        final int gameSite;
        final int dx;
        final int dy;
        final WorldPoint estimate;

        Stop() {
            this(0, 0, 0, 0, 0);
        }

        Stop(int gameSite, int dx, int dy, int x, int y) {
            this.gameSite = gameSite;
            this.dx = dx;
            this.dy = dy;
            this.estimate = gameSite == 0 ? null : new WorldPoint(x, y, 0);
        }

        private static final Stop[] ORDER = values();

        Stop next() {
            return ORDER[(ordinal() + 1) % ORDER.length];
        }

        WorldPoint approach(WorldPoint here, WorldPoint start, WorldPoint target) {
            return here.distanceTo(start) < 4 ? here.dx(dx * 32).dy(dy * 32) : target;
        }
    }

    private static final String[] ANIMALS = {"buffalo", "jaguar", "eagle", "snake", "scorpion"};
    private Stop stop = Stop.AUBURN;
    private WorldPoint approachStart;
    private boolean initialized;
    private boolean restocked;
    private int readyTick;
    private int idleUntil;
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

    static boolean routeTimedOut(int tick, int progressTick, int idleUntil) {
        return tick - Math.max(progressTick, idleUntil) > 150;
    }

    // Commands include a reaction delay. Only repeated actions need the extra retry cooldown.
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
    private int bankOpenDeadline;
    private int shortcutRetryTick;
    private int progressTick;
    private WorldPoint lastProgress;

    public ValeTotems(OwoPlugin plugin) {
        super(plugin, State.START);
        server.updateCommand(InstructionFactory.createDefaultIdle());
        plugin.setDebugText("Vale Totems: start at Auburnvale bank with a knife; 4 maple logs + 16 maple longbows (u)");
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
        return Target.INTERFACE.clicks(clicks);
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
        int tick = client.getTickCount();
        if (tick < idleUntil) {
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
        if (routeTimedOut(tick, progressTick, idleUntil)) {
            pause("no route progress for 90 seconds; check camera, supplies, and shortcut requirements");
            return;
        }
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
            click(Target.INTERFACE, center(levelUp.getBounds()), "Continue level-up dialogue");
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
        // The route includes the 45 Agility log balance.
        if (client.getBoostedSkillLevel(Skill.AGILITY) < 45) {
            pause("this shortcut route requires 45 Agility");
            return;
        }
        boolean bankOpen = BankUtils.isBankInterfaceOpen(client);
        boolean bankStop = stop == Stop.AUBURN || stop == Stop.NEMUS;
        if (bankOpen) {
            bankOpenDeadline = 0;
            if (!bankStop) {
                pause("unexpected bank interface while on route");
            } else {
                bank(inv);
            }
            return;
        }
        if (tick < bankOpenDeadline) {
            return;
        }
        if (bankStop) {
            setState(State.BANK);
            if (stop == Stop.NEMUS && needsWallCrossing(here, restocked)) {
                crossBankWall(here, !restocked);
            } else if (!restocked) {
                openBank(here);
            } else {
                advance();
            }
        } else if (stop == Stop.LOG) {
            crossLog(here);
        } else {
            totem(here, inv);
        }
    }

    private void advance() {
        stop = stop.next();
        restocked = false;
        withdrawingBows = false;
        approachStart = null;
        shortcutRetryTick = 0;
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
                send(Target.INTERFACE.clicks(List.of(InstructionFactory.createShiftClickInstruction(p.getX(), p.getY()))),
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
        server.updateCommand(InstructionFactory.createTypeCommandWithPreWait("{Escape}", 120));
        readyTick = client.getTickCount() + 1;
    }

    static boolean needsWallCrossing(WorldPoint here, boolean leavingBank) {
        boolean inside = here.getY() > BANK_WALL.getY();
        return leavingBank == inside;
    }

    private void crossBankWall(WorldPoint here, boolean entering) {
        WorldPoint approach = entering ? SOUTH_APPROACH : BANK_WALL.dy(2);
        TileObject wall = bankWall();
        if (visible(wall)) {
            if (clickObject(wall, "Climb-over")) {
                readyTick = client.getTickCount() + 4;
            }
        } else if (here.distanceTo(approach) > (entering ? 1 : 3)) {
            walk(here, approach, entering ? Target.WALL_APPROACH : Target.MINIMAP);
        } else {
            plugin.setDebugText("Adjust camera: Nemus Retreat bank wall");
        }
    }

    static NPC southernBanker(Iterable<? extends NPC> npcs, WorldPoint bank) {
        NPC banker = null;
        for (NPC npc : npcs) {
            if (npc.getWorldLocation().distanceTo(bank) > 15
                || !("Bank buffalo".equalsIgnoreCase(npc.getName()) || "Banker".equalsIgnoreCase(npc.getName()))) {
                continue;
            }
            if (banker == null || npc.getWorldLocation().getY() < banker.getWorldLocation().getY()) {
                banker = npc;
            }
        }
        return banker;
    }

    private void openBank(WorldPoint here) {
        WorldPoint bank = stop == Stop.AUBURN ? AUBURN_BANK : NEMUS_BANK;
        NPC banker = southernBanker(client.getTopLevelWorldView().npcs(), bank);
        if (banker != null) {
            Point p = scenePoint(banker.getConvexHull());
            if (p != null) {
                requestBank(p, "Open " + banker.getName());
                return;
            }
            if (stop == Stop.AUBURN) {
                walk(here, banker.getWorldLocation());
                return;
            }
        }
        TileObject booth = objects().stream().filter(o -> o.getWorldLocation().distanceTo(bank) <= 12)
            .filter(o -> hasAction(o, "Bank"))
            .min(Comparator.comparingInt(o -> o.getWorldLocation().getY())).orElse(null);
        Point boothPoint = booth == null ? null : objectPoint(booth);
        if (boothPoint != null) {
            requestBank(boothPoint, "Bank at step " + stop);
            return;
        }
        walk(here, bank);
    }

    private void requestBank(Point point, String action) {
        // The banker can leave the viewport before movement or the bank widget registers.
        if (send(Target.INTERFACE.click(point), action, point, 5)) {
            bankOpenDeadline = client.getTickCount() + 5;
        }
    }

    private void totem(WorldPoint here, ItemContainer inv) {
        int site = stop.gameSite - 1;
        int v = VarbitID.ENT_TOTEMS_SITE_1_BASE + site * 18;
        int object = ObjectID.ENT_TOTEMS_SITE_1_BASE + site * 6;
        TileObject base = find(object);
        if (approachStart == null) {
            approachStart = here;
        }
        if (!visible(base)) {
            setState(State.WALK);
            WorldPoint target = base == null ? stop.estimate : base.getWorldLocation();
            Point icon = minimap(target);
            if (icon != null && here.distanceTo(target) > 2) {
                click(Target.MINIMAP, icon, "Approach totem " + stop);
            } else {
                walk(here, icon == null ? stop.approach(here, approachStart, target) : target);
            }
            return;
        }
        int decorations = client.getVarbitValue(v + 6);
        if (client.getVarbitValue(v) != 0 && decorations >= 4) {
            advance();
            int ticks = shouldRandomIdle(TaskIntensity.MEDIUM);
            if (ticks > 0) {
                idleUntil = client.getTickCount() + ticks;
                idle("Between totems for " + ticks + " ticks");
            }
            return;
        }
        TileObject offerings = find(object + 4);
        if (offerings != null && hasAction(offerings, "Claim")) {
            setState(State.COLLECT);
            if (visible(offerings)) {
                clickObject(offerings, "Claim");
            } else {
                walk(here, offerings.getWorldLocation());
            }
            return;
        }
        if (client.getVarbitValue(v) == 0) {
            if (inv.count(ItemID.MAPLE_LOGS) == 0) {
                pause("out of maple logs at site " + stop);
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
                plugin.setDebugText("Waiting for three valid spirits at site " + stop);
                return;
            }
            Widget title = client.getWidget(InterfaceID.Skillmulti.TITLE);
            Widget choice = client.getWidget(InterfaceID.Skillmulti.A + animal - 1);
            if (title != null && !title.isHidden()
                && clean(title.getText()).equals("what animal would you like to carve?")
                && choice != null && !choice.isHidden() && !choice.getBounds().isEmpty()) {
                send(InstructionFactory.createTypeCommandWithPreWait(Integer.toString(animal), 120),
                    "Carve " + ANIMALS[animal - 1], null, 3);
            } else {
                clickObject(base, "Carve");
            }
            return;
        }
        if (inv.count(ItemID.UNSTRUNG_MAPLE_LONGBOW) < 4 - decorations) {
            pause("not enough maple longbows (u) to finish site " + stop);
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
                click(Target.INTERFACE, center(match.getBounds()), "Choose " + text);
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
        return center != null && center.distanceTo(point) <= 68 - Target.MINIMAP.radius ? point : null;
    }

    private void crossLog(WorldPoint here) {
        if (here.distanceTo(LANDING) <= 2) {
            advance();
            return;
        }
        if (client.getTickCount() < shortcutRetryTick) {
            return;
        }
        TileObject log = objects().stream().filter(o -> o.getId() == ObjectID.AV_BALANCE_2)
            .filter(o -> o.getWorldLocation().distanceTo(BALANCE) <= 3).findFirst().orElse(null);
        if (!visible(log)) {
            walk(here, BALANCE);
            return;
        }
        ObjectComposition def = definition(log);
        if (def != null) {
            for (String action : def.getActions()) {
                if (action != null && !action.equalsIgnoreCase("Examine")) {
                    if (clickObject(log, action)) {
                        setState(State.SHORTCUT);
                        shortcutRetryTick = client.getTickCount() + 15;
                    }
                    return;
                }
            }
        }
    }

    private TileObject bankWall() {
        return objects().stream().filter(o -> o.getId() == ObjectID.AV_LOWWALL_CLIMB_1)
            .filter(o -> o.getWorldLocation().distanceTo(BANK_WALL) <= 1).findFirst().orElse(null);
    }

    // Project world tiles so camera rotation and minimap zoom are respected.
    // Work inward from the rim until a clear tile fits the whole click radius.
    static WorldPoint farthestClick(WorldPoint here, WorldPoint aim, Predicate<WorldPoint> allowed) {
        int dx = aim.getX() - here.getX();
        int dy = aim.getY() - here.getY();
        int distance = Math.max(Math.abs(dx), Math.abs(dy));
        for (int step = Math.min(distance, 32); step >= 2; step--) {
            int x = (int) Math.round((double) dx * step / distance);
            int y = (int) Math.round((double) dy * step / distance);
            WorldPoint center = here.dx(x).dy(y);
            if (allowed.test(center)) {
                return center;
            }
            // Try both sides of the bearing before shortening the stride.
            int sideX = -Integer.signum(dy);
            int sideY = Integer.signum(dx);
            for (int side : new int[]{1, -1}) {
                WorldPoint nearby = center.dx(side * sideX).dy(side * sideY);
                if (allowed.test(nearby)) {
                    return nearby;
                }
            }
        }
        return null;
    }

    private void walk(WorldPoint here, WorldPoint aim) {
        walk(here, aim, Target.MINIMAP);
    }

    static WorldPoint wallApproachClick(WorldPoint here, Predicate<WorldPoint> allowed) {
        return farthestClick(here, SOUTH_APPROACH,
            candidate -> candidate.getY() <= SOUTH_APPROACH.getY() && allowed.test(candidate));
    }

    private void walk(WorldPoint here, WorldPoint aim, Target target) {
        WorldView view = client.getTopLevelWorldView();
        CollisionData[] maps = view.getCollisionMaps();
        if (maps == null || maps[here.getPlane()] == null || here.getPlane() != aim.getPlane()) {
            return;
        }
        int[][] flags = maps[here.getPlane()].getFlags();
        Predicate<WorldPoint> allowed = candidate -> {
            LocalPoint lp = LocalPoint.fromWorld(view, candidate);
            return lp != null && (flags[lp.getSceneX()][lp.getSceneY()] & CollisionDataFlag.BLOCK_MOVEMENT_FULL) == 0
                && minimap(candidate) != null;
        };
        WorldPoint destination = target == Target.WALL_APPROACH
            ? wallApproachClick(here, allowed) : farthestClick(here, aim, allowed);
        if (destination == null) {
            plugin.setDebugText("No clear approach to " + stop + " - check camera or minimap zoom");
            return;
        }
        click(target, minimap(destination), "Walk toward " + stop);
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
            plugin.setDebugText("Waiting for " + action + " at route step " + stop);
            return false;
        }
        Point p = objectPoint(object);
        return p != null && send(Target.OBJECT.click(p), action + " at step " + stop,
            p, action.equals("Decorate") ? 10 : 4);
    }

    private static String clean(String text) {
        return text == null ? "" : text.replaceAll("<[^>]*>", "").trim().toLowerCase(Locale.ROOT);
    }

    private static Point center(Rectangle bounds) {
        return new Point((int) bounds.getCenterX(), (int) bounds.getCenterY());
    }

    private void click(Target target, Point p, String description) {
        if (p != null && OwoUtils.isPointOnScreen(p, client)) {
            send(target.click(p), description, p, 3);
        }
    }
}
