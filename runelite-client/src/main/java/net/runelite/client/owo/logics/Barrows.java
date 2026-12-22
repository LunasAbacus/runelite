package net.runelite.client.owo.logics;

import java.awt.Polygon;
import java.awt.Rectangle;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.*;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.GameTick;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.gameval.VarPlayerID;
import static net.runelite.api.gameval.ObjectID.*;
import net.runelite.api.widgets.Widget;
import net.runelite.client.owo.OwoLogic;
import net.runelite.client.owo.instruction.InstructionFactory;
import net.runelite.client.owo.logics.BarrowsCombat.Protection;
import net.runelite.client.owo.utils.InventoryUtils;
import net.runelite.client.owo.utils.OwoUtils;
import net.runelite.client.plugins.barrows.BarrowsBrothers;
import net.runelite.client.plugins.owo.OwoPlugin;

@Slf4j
public class Barrows extends OwoLogic<Barrows.State> {
    private static final int[] GROUND_OBSTRUCTIONS = {
        InterfaceID.ToplevelOsrsStretch.MAP_MINIMAP, InterfaceID.ToplevelPreEoc.MAP_MINIMAP,
        InterfaceID.ToplevelOsrsStretch.CHAT_CONTAINER, InterfaceID.ToplevelPreEoc.CHAT_CONTAINER,
        InterfaceID.ToplevelOsrsStretch.SIDE_MENU, InterfaceID.ToplevelPreEoc.SIDE_CONTAINER
    };
    enum State { SURFACE, CRYPT, SEARCH, FIGHT, EXIT, TUNNEL, COMPLETE }

    private BarrowsBrothers tunnel;
    private BarrowsBrothers current;
    private Protection managed;
    private int nextFood;
    private int nextPotion;
    private int nextPrayer;
    private String warning;
    private String lastTrace;
    private int tabRetry;
    private int retaliateRetry;
    private int moundAttempt;
    private WorldPoint lastApproach;
    private final BarrowsHunt hunt = new BarrowsHunt();

    public Barrows(OwoPlugin plugin) {
        super(plugin, State.SURFACE);
        plugin.setCurrentState(State.SURFACE.name());
        idle("Ready for Barrows");
    }

    private boolean killed(BarrowsBrothers brother) {
        return client.getVarbitValue(brother.getKilledVarbit()) > 0;
    }

    private boolean ready() {
        return readyExcept(tunnel);
    }

    private boolean readyExcept(BarrowsBrothers except) {
        for (BarrowsBrothers brother : BarrowsBrothers.values()) {
            if (brother != except && !killed(brother)) {
                return false;
            }
        }
        return true;
    }

    @Override
    public void onGameTick(GameTick event) {
        tick(event);
        Player player = client.getLocalPlayer();
        if (player != null) {
            String trace = state + " " + current + " " + plugin.getDebugText();
            if (!trace.equals(lastTrace)) {
                log.debug("Barrows: {} at {}, animation={}, prayer={}, managed={}, active={}", trace,
                    player.getWorldLocation(), player.getAnimation(), client.getBoostedSkillLevel(Skill.PRAYER),
                    managed, managed != null && client.isPrayerActive(managed.prayer));
                lastTrace = trace;
            }
        }
    }

    private void tick(GameTick event) {
        if (state == State.COMPLETE || visible(InterfaceID.BarrowsReward.UNIVERSE)) {
            setState(State.COMPLETE);
            idle("Barrows reward reached. Leave the tunnels manually.");
            return;
        }
        super.onGameTick(event);
        Player me = client.getLocalPlayer();
        if (me == null || client.getGameState() != GameState.LOGGED_IN || me.isDead()) {
            idle("Waiting for Barrows action");
            return;
        }
        WorldPoint here = me.getWorldLocation();
        if (here.getPlane() == 0 && here.getX() >= 3545 && here.getX() <= 3585
            && here.getY() >= 3265 && here.getY() <= 3315) {
            setState(State.SURFACE);
            if (maintain(null, false)) {
                return;
            }
            if (canAct() && !isMoving() && me.getAnimation() == -1) {
                surface(here);
            } else {
                idle("Approaching mound");
            }
            return;
        }
        if (here.getRegionID() != 14231) {
            idle("Start at the Barrows mounds");
            return;
        }
        if (state == State.SURFACE) {
            setState(State.CRYPT);
        }
        for (NPC npc : client.getTopLevelWorldView().npcs()) {
            BarrowsBrothers attacker = BarrowsCombat.brother(npc.getId());
            if (attacker == null || npc.isDead() || (npc.getInteracting() != me && me.getInteracting() != npc)) {
                continue;
            }
            hunt.cancel();
            setState(State.FIGHT);
            if (maintain(attacker, true)) {
                return;
            }
            if (!canAct() || me.getInteracting() == npc || isMoving()) {
                idle(warning == null ? "Fighting " + npc.getName() : warning);
            } else {
                click(OwoUtils.getNpcClickPoint(npc, client).orElse(null), "Attack " + npc.getName());
            }
            return;
        }
        if (canAct() && dialogue()) {
            return;
        }
        // Region 14231 contains both the plane-3 crypts and the plane-0 maze.
        // Only an actual brother encounter needs protection in the maze.
        boolean maze = here.getPlane() == 0;
        BarrowsBrothers expected = !maze && current != null && !killed(current)
            && current != tunnel ? current : null;
        if (maintain(expected, false)) {
            return;
        }
        if (maze) {
            int tick = client.getTickCount();
            hunt.observe(me, client.getTopLevelWorldView().npcs(), tick);
            int actual = BarrowsBrothers.rewardPotential(client);
            NPC target = hunt.waitingFor(me, tick, BarrowsPotential.projected(actual, this::killed));
            if (target != null && warning == null && !BarrowsCombat.eat(client.getBoostedSkillLevel(Skill.HITPOINTS),
                client.getRealSkillLevel(Skill.HITPOINTS))) {
                idle("Fighting " + target.getName() + " | Potential " + actual);
                return;
            }
            hunt.cancel();
        }
        if (!canAct()) {
            // Keep the last action visible while the helper completes the click.
            return;
        }
        if (isMoving() || (!maze && me.getAnimation() != -1)) {
            idle("Waiting for movement or animation " + me.getAnimation());
            return;
        }
        underground(me.getLocalLocation());
    }

    // Check survival every tick, even during the longer movement and attack delays.
    private boolean maintain(BarrowsBrothers target, boolean fighting) {
        warning = null;
        int tick = client.getTickCount();
        int hp = client.getBoostedSkillLevel(Skill.HITPOINTS);
        int points = client.getBoostedSkillLevel(Skill.PRAYER);
        boolean hungry = BarrowsCombat.eat(hp, client.getRealSkillLevel(Skill.HITPOINTS));
        boolean thirsty = target != null && BarrowsCombat.drink(points);
        if (hungry && tick >= nextFood && consume(BarrowsCombat.FOOD, true)) {
            return true;
        }
        if (thirsty && tick >= nextPotion && consume(BarrowsCombat.POTIONS, false)) {
            return true;
        }
        Protection desired = target == null ? null : Protection.forBrother(target);
        if (managed != null && !client.isPrayerActive(managed.prayer) && tick >= nextPrayer) {
            managed = null;
        }
        if (desired != null && !client.isPrayerActive(desired.prayer)) {
            if (points > 0 && client.getRealSkillLevel(Skill.PRAYER) >= desired.level
                && client.getVarbitValue(VarbitID.PRAYERBOOK) == 0) {
                if (toggle(desired, true)) {
                    return true;
                }
            } else {
                warning = "Cannot activate " + desired.name;
            }
        } else if (desired == null && managed != null && client.isPrayerActive(managed.prayer)) {
            if (toggle(managed, false)) {
                return true;
            }
        }
        boolean travellingMaze = state == State.TUNNEL && target == null;
        if (!fighting && !travellingMaze && (warning != null || hungry || thirsty)) {
            idle(warning == null ? "Waiting for supplies to take effect" : warning);
            return true;
        }
        return false;
    }

    private boolean consume(int[] candidates, boolean food) {
        ItemContainer inventory = client.getItemContainer(InventoryID.INV);
        int id = inventory == null ? -1 : BarrowsCombat.find(inventory.getItems(), candidates);
        if (id == -1) {
            warning = food ? "Out of supported food" : "Out of prayer potions";
            return false;
        }
        if (!visible(InterfaceID.Inventory.ITEMS)) {
            return openTab(false);
        }
        Point point = InventoryUtils.findInventorySlotPoint(client, inventory.find(id)).orElse(null);
        if (point == null) {
            warning = "Cannot locate supply slot";
            return false;
        }
        interfaceClick(point, food ? "Eat food" : "Drink prayer potion");
        if (food) {
            nextFood = client.getTickCount() + 3;
        } else {
            nextPotion = client.getTickCount() + 3;
        }
        return true;
    }

    private boolean toggle(Protection protection, boolean enable) {
        if (client.getTickCount() < nextPrayer) {
            idle("Waiting for prayer update");
            return true;
        }
        if (!visible(InterfaceID.Prayerbook.UNIVERSE)) {
            return openTab(true);
        }
        Widget icon = protection.widget(client);
        if (icon == null || icon.isHidden() || icon.getBounds().isEmpty()) {
            warning = "Show " + protection.name + " in the prayer book";
            return false;
        }
        widget(icon, (enable ? "Enable " : "Disable ") + protection.name);
        managed = protection;
        nextPrayer = client.getTickCount() + 2;
        return true;
    }

    private boolean openTab(boolean prayer) {
        int root = prayer ? InterfaceID.Prayerbook.UNIVERSE : InterfaceID.Inventory.ITEMS;
        if (visible(root)) {
            return false;
        }
        int tick = client.getTickCount();
        if (tick < tabRetry) {
            return true;
        }
        tabRetry = tick + 3;
        String key = tabKey(client.getVarbitValue(prayer ? VarbitID.STONE_PRAYER_KEY : VarbitID.STONE_INV_KEY), prayer);
        sendTabKey(prayer ? "prayers" : "inventory", key);
        return true;
    }

    private void sendTabKey(String tab, String key) {
        plugin.setDebugText("Open " + tab + " " + key);
        plugin.setDebugTargetPoint(null);
        server.updateCommand(InstructionFactory.createTypeCommand(key));
    }

    static String tabKey(int binding, boolean prayer) {
        if (binding == KeyCode.KC_ESCAPE) {
            return "{Esc}";
        }
        if (binding >= KeyCode.KC_F1 && binding <= KeyCode.KC_F12) {
            return "{F" + binding + "}";
        }
        return prayer ? "{F2}" : "{F1}";
    }

    static BarrowsBrothers nextMound(WorldPoint here, BarrowsBrothers tunnel, Predicate<BarrowsBrothers> killed) {
        if (tunnel == null && !killed.test(BarrowsBrothers.DHAROK)) {
            return BarrowsBrothers.DHAROK;
        }
        BarrowsBrothers remaining = null;
        for (BarrowsBrothers brother : BarrowsBrothers.values()) {
            int distance = here.distanceTo(brother.getLocation());
            if (brother != tunnel && !killed.test(brother)
                && (remaining == null || distance < here.distanceTo(remaining.getLocation()))) {
                remaining = brother;
            }
        }
        if (remaining != null) {
            return remaining;
        }
        // On startup the surface flags can describe a previous run. Dig to check the crypt.
        return tunnel != null ? tunnel : BarrowsBrothers.DHAROK;
    }

    // Return true only after the game confirms that auto-retaliate is off.
    boolean ensureRetaliateOff() {
        if (client.getVarpValue(VarPlayerID.OPTION_NODEF) == 1) {
            return true;
        }
        int tick = client.getTickCount();
        if (tick < retaliateRetry) {
            return false;
        }
        Widget toggle = client.getWidget(InterfaceID.CombatInterface.RETALIATE);
        if (toggle != null && !toggle.isHidden() && !toggle.getBounds().isEmpty()) {
            widget(toggle, "Disable auto-retaliate");
            retaliateRetry = tick + 4;
            return false;
        }
        if (tick < tabRetry) {
            return false;
        }
        tabRetry = tick + 3;
        sendTabKey("combat", "{F5}");
        return false;
    }

    private void surface(WorldPoint here) {
        current = nextMound(here, tunnel, this::killed);
        // The sixth mound may be the tunnel even if we haven't discovered it yet.
        if ((current == tunnel || readyExcept(current)) && !ensureRetaliateOff()) {
            return;
        }
        if (here.distanceTo(current.getLocation()) > 1) {
            approachMound(here, current);
            return;
        }
        if (!visible(InterfaceID.Inventory.ITEMS)) {
            openTab(false);
            return;
        }
        ItemContainer inventory = client.getItemContainer(InventoryID.INV);
        if (inventory == null || !inventory.contains(ItemID.SPADE)) {
            idle("Bring a spade");
            return;
        }
        Point spade = InventoryUtils.findInventorySlotPoint(client, inventory.find(ItemID.SPADE)).orElse(null);
        if (spade == null) {
            idle("Cannot locate spade slot");
            return;
        }
        interfaceClick(spade, "Dig at " + current.getName() + " mound");
        idle(1800);
    }

    private void approachMound(WorldPoint here, BarrowsBrothers brother) {
        WorldPoint center = brother.getLocation();
        String label = "Walk to " + brother.getName() + " mound";
        if (!here.equals(lastApproach)) {
            lastApproach = here;
            moundAttempt = 0;
        }
        // The dig area stays small even when the approach spans the entire viewport.
        for (int i = 0; i < 9; i++) {
            int index = (moundAttempt + i) % 9;
            if (clickGround(moundTile(center, index), label)) {
                moundAttempt = (index + 1) % 9;
                return;
            }
        }
        approach(here, center, label);
    }

    private boolean clickGround(WorldPoint destination, String label) {
        WorldView view = client.getTopLevelWorldView();
        LocalPoint local = LocalPoint.fromWorld(view, destination);
        if (local == null) {
            return false;
        }
        CollisionData[] maps = view.getCollisionMaps();
        int plane = view.getPlane();
        if (maps == null || maps[plane] == null
            || (maps[plane].getFlags()[local.getSceneX()][local.getSceneY()] & CollisionDataFlag.BLOCK_MOVEMENT_FULL) != 0) {
            return false;
        }
        Polygon tile = Perspective.getCanvasTilePoly(client, local);
        if (tile == null) {
            return false;
        }
        Rectangle bounds = tile.getBounds();
        Rectangle viewport = new Rectangle(client.getViewportXOffset(), client.getViewportYOffset(),
            client.getViewportWidth(), client.getViewportHeight());
        if (!viewport.contains(bounds) || obscured(bounds)) {
            return false;
        }
        Point point = new Point((int) bounds.getCenterX(), (int) bounds.getCenterY());
        if (!tile.contains(point.getX(), point.getY())) {
            return false;
        }
        plugin.setDebugText(label + " (ground " + destination.getX() + ", " + destination.getY() + ")");
        plugin.setDebugTargetPoint(point);
        server.updateCommand(InstructionFactory.createClickCommand(point, OwoUtils.safeRadius(tile, point)));
        idle(1250);
        return true;
    }

    static WorldPoint moundTile(WorldPoint center, int index) {
        int slot = (index + 4) % 9;
        return center.dx(slot % 3 - 1).dy(slot / 3 - 1);
    }

    private boolean obscured(Rectangle bounds) {
        for (int id : GROUND_OBSTRUCTIONS) {
            Widget widget = client.getWidget(id);
            if (widget != null && !widget.isHidden() && widget.getBounds().intersects(bounds)) {
                return true;
            }
        }
        return false;
    }

    private boolean visible(int id) {
        Widget w = client.getWidget(id);
        return w != null && !w.isHidden();
    }

    private boolean dialogue() {
        if (visible(InterfaceID.BarrowsPuzzle._1)) {
            int answer = client.getWidget(InterfaceID.BarrowsPuzzle._1).getModelId() - 3;
            for (int id : new int[]{InterfaceID.BarrowsPuzzle.PIC_A, InterfaceID.BarrowsPuzzle.PIC_B,
                InterfaceID.BarrowsPuzzle.PIC_C}) {
                if (visible(id) && client.getWidget(id).getModelId() == answer && answer > 0) {
                    widget(client.getWidget(id), "Solve puzzle");
                    return true;
                }
            }
            idle("Waiting for puzzle models");
            return true;
        }
        if (current == null || state == State.TUNNEL) {
            return false;
        }
        if (visible(InterfaceID.Messagebox.TEXT)
            && client.getWidget(InterfaceID.Messagebox.TEXT).getText().toLowerCase(Locale.ROOT).contains("tunnel")) {
            tunnel = current;
            if (ready()) {
                if (!ensureRetaliateOff()) {
                    return true;
                }
                widget(client.getWidget(InterfaceID.Messagebox.CONTINUE), "Continue to tunnel");
                return true;
            }
            return false;
        }
        if (visible(InterfaceID.Chatmenu.OPTIONS)) {
            Widget[] options = client.getWidget(InterfaceID.Chatmenu.OPTIONS).getDynamicChildren();
            for (Widget option : options) {
                if (option.getText().toLowerCase(Locale.ROOT).contains("tunnel")) {
                    tunnel = current;
                }
            }
            if (tunnel == current) {
                boolean enter = ready();
                if (enter && !ensureRetaliateOff()) {
                    return true;
                }
                for (Widget option : options) {
                    if (matchesChoice(option.getText(), enter)) {
                        widget(option, enter ? "Enter tunnel" : "Return after other brothers");
                        return true;
                    }
                }
                idle("Choose tunnel option manually");
                return true;
            }
        }
        return false;
    }

    static boolean matchesChoice(String text, boolean enter) {
        String choice = text.trim().toLowerCase(Locale.ROOT);
        return enter ? choice.startsWith("yes") || choice.startsWith("yeah") : choice.startsWith("no");
    }

    private void underground(LocalPoint player) {
        WorldView view = client.getTopLevelWorldView();
        int plane = view.getPlane();
        CollisionData[] maps = view.getCollisionMaps();
        if (maps == null || maps[plane] == null) {
            idle("Loading crypt");
            return;
        }
        BarrowsRoute route = new BarrowsRoute(maps[plane].getFlags());
        Map<Point, TileObject> doors = new HashMap<>();
        Map<Point, TileObject> crypt = new HashMap<>();
        Map<Point, TileObject> chest = new HashMap<>();
        boolean leave = current != null && (killed(current) || (current == tunnel && !ready()));
        for (Tile[] row : view.getScene().getTiles()[plane]) {
            for (Tile tile : row) {
                if (tile == null) {
                    continue;
                }
                WallObject wall = tile.getWallObject();
                if (wall != null && unlocked(wall.getId())) {
                    doors.put(tile.getSceneLocation(), wall);
                    route.addDoor(tile.getSceneLocation(), wall.getOrientationA());
                }
                for (GameObject obj : tile.getGameObjects()) {
                    if (obj == null) {
                        continue;
                    }
                    int id = obj.getId();
                    if (id == BARROWS_STONE_CHEST || id == BARROWS_STONE_CHEST_CLOSED || id == BARROWS_STONE_CHEST_OPEN) {
                        chest.put(tile.getSceneLocation(), obj);
                    } else if (leave ? id >= BARROWS_STAIRS_AHRIM && id <= BARROWS_STAIRS_VERAC : sarcophagus(id)) {
                        crypt.put(tile.getSceneLocation(), obj);
                    }
                }
            }
        }
        Point start = new Point(player.getSceneX(), player.getSceneY());
        // A crypt has no maze doors. Only use objects in the player's own room.
        Point step = new BarrowsRoute(maps[plane].getFlags()).next(start, crypt);
        if (step != null) {
            setState(leave ? State.EXIT : State.SEARCH);
            TileObject object = crypt.get(step);
            interact(object, (leave ? "Climb stairs " : "Search sarcophagus ") + object.getId());
            return;
        }
        // Crypt rooms and the maze share region 14231. A missing sarcophagus
        // during loading is not sufficient evidence that we're in the maze.
        step = route.next(start, chest);
        if (step == null) {
            idle("No reachable " + (leave ? "stairs" : "sarcophagus") + " or chest on plane " + plane
                + " (crypt tiles=" + crypt.size() + ")");
            return;
        }
        setState(State.TUNNEL);
        if (tunnel == null) {
            // Recover on a restart in the maze when only the tunnel brother remains.
            BarrowsBrothers remaining = null;
            for (BarrowsBrothers brother : BarrowsBrothers.values()) {
                if (!killed(brother)) {
                    if (remaining != null) {
                        idle("Finish the remaining crypts before looting");
                        return;
                    }
                    remaining = brother;
                }
            }
            tunnel = current = remaining;
        }
        int actual = BarrowsBrothers.rewardPotential(client);
        int projected = BarrowsPotential.projected(actual, this::killed);
        if (projected < 668) {
            idle("Waiting for Barrows kill and potential updates");
            return;
        }
        // Never leave the chest room or open another door for an optional kill.
        if (projected < BarrowsPotential.TARGET && warning == null
            && !BarrowsCombat.eat(client.getBoostedSkillLevel(Skill.HITPOINTS), client.getRealSkillLevel(Skill.HITPOINTS))
            && huntNearby(new BarrowsRoute(maps[plane].getFlags()), start, actual, projected)) {
            return;
        }
        if (doors.containsKey(step)) {
            interact(doors.get(step), "Open door");
        } else if (!ready()) {
            idle("Finish the remaining crypts before looting");
        } else {
            interact(chest.get(step), "Search chest | Potential " + actual);
        }
    }

    private boolean huntNearby(BarrowsRoute room, Point start, int actual, int projected) {
        Player me = client.getLocalPlayer();
        int tick = client.getTickCount();
        Map<Integer, Map<Point, NPC>> groups = new TreeMap<>();
        for (NPC npc : client.getTopLevelWorldView().npcs()) {
            if (!hunt.eligible(me, npc, tick, projected)
                || me.getWorldLocation().distanceTo(npc.getWorldLocation()) > 5) {
                continue;
            }
            int priority = BarrowsPotential.priority(projected, npc.getCombatLevel());
            LocalPoint local = npc.getLocalLocation();
            Point tile = new Point(local.getSceneX(), local.getSceneY());
            groups.computeIfAbsent(priority, k -> new HashMap<>()).put(tile, npc);
        }
        for (Map<Point, NPC> targets : groups.values()) {
            Point step = room.next(start, targets);
            if (step == null) {
                continue;
            }
            NPC npc = targets.get(step);
            Point point = OwoUtils.getNpcClickPoint(npc, client).orElse(null);
            if (point == null) {
                continue;
            }
            hunt.begin(npc, tick, projected);
            click(point, "Attack " + npc.getName() + " | " + actual + " points, projected after kill "
                + (projected + npc.getCombatLevel()));
            return true;
        }
        return false;
    }

    private boolean unlocked(int id) {
        if (id < BARROWS_DOOR_INACTIVE_R || id > BARROWS_DOOR_P_L) {
            return false;
        }
        ObjectComposition def = client.getObjectDefinition(id);
        if (def.getImpostorIds() != null) {
            def = def.getImpostor();
        }
        return def != null && (def.getId() == BARROWS_DOOR_UNLOCKED_L || def.getId() == BARROWS_DOOR_UNLOCKED_R);
    }

    private static boolean sarcophagus(int id) {
        return id == BARROW_AHRIM_SARCOPHAGUS || id == BARROW_DHAROK_SARCOPHAGUS
            || id == BARROW_GUTHAN_SARCOPHAGUS || id == BARROW_KARIL_SARCOPHAGUS
            || id == BARROW_TORAG_SARCOPHAGUS || id == BARROW_VERAC_SARCOPHAGUS;
    }

    private void interact(TileObject obj, String label) {
        Point point = OwoUtils.getTileObjectClickBox(obj, client).orElse(null);
        if (point == null && client.getLocalPlayer().getWorldLocation().distanceTo(obj.getWorldLocation()) > 4) {
            walk(obj.getWorldLocation(), label);
        } else {
            click(point, label);
        }
    }

    private void walk(WorldPoint target, String label) {
        approach(client.getLocalPlayer().getWorldLocation(), target, label);
    }

    // Sweep back from the destination toward the player. At each distance, try
    // the direct line first, then nearby tiles on either side of it.
    static boolean tryApproach(WorldPoint here, WorldPoint target, Predicate<WorldPoint> tryTile) {
        int dx = target.getX() - here.getX();
        int dy = target.getY() - here.getY();
        int distance = Math.max(Math.abs(dx), Math.abs(dy));
        if (here.getPlane() != target.getPlane()) {
            return false;
        }
        boolean alongX = Math.abs(dx) >= Math.abs(dy);
        for (int step = distance - 1; step > 0; step--) {
            int x = here.getX() + (int) Math.round((double) dx * step / distance);
            int y = here.getY() + (int) Math.round((double) dy * step / distance);
            int width = Math.min(step, distance - step);
            for (int i = 0; i <= 2 * width; i++) {
                int side = i % 2 == 0 ? i / 2 : -(i + 1) / 2;
                WorldPoint tile = new WorldPoint(x + (alongX ? 0 : side), y + (alongX ? side : 0), here.getPlane());
                if (tile.distanceTo(target) < distance && tile.distanceTo(here) <= step && tryTile.test(tile)) {
                    return true;
                }
            }
        }
        return false;
    }

    private void approach(WorldPoint here, WorldPoint target, String label) {
        if (here.getPlane() != target.getPlane()) {
            idle("Waiting for the destination plane");
            return;
        }
        if (tryApproach(here, target, tile -> clickGround(tile, label))) {
            return;
        }
        // A minimap click is only a coarse heading. Leave the last few tiles
        // to the viewport even if the camera or interface currently hides them.
        int distance = here.distanceTo(target);
        if (distance <= 6) {
            idle("Adjust camera for " + label);
            return;
        }
        for (int i = Math.min(12, distance - 4); i >= 3; i--) {
            WorldPoint waypoint = new WorldPoint(here.getX() + (target.getX() - here.getX()) * i / distance,
                here.getY() + (target.getY() - here.getY()) * i / distance, here.getPlane());
            LocalPoint local = LocalPoint.fromWorld(client.getTopLevelWorldView(), waypoint);
            Point p = local == null ? null : Perspective.localToMinimap(client, local);
            if (p != null) {
                click(p, label + " (minimap heading)");
                return;
            }
        }
        idle("Show minimap or adjust camera");
    }

    private void widget(Widget widget, String label) {
        Rectangle bounds = widget.getBounds();
        interfaceClick(new Point((int) bounds.getCenterX(), (int) bounds.getCenterY()), label);
    }

    private void interfaceClick(Point point, String label) {
        plugin.setDebugText(label);
        plugin.setDebugTargetPoint(point);
        server.updateCommand(InstructionFactory.createClickCommand(point, 2));
        idle(650);
    }

    private void click(Point point, String label) {
        if (point == null) {
            idle("Adjust camera for " + label);
            return;
        }
        plugin.setDebugText(label);
        plugin.setDebugTargetPoint(point);
        server.updateCommand(InstructionFactory.createClickCommand(point));
        idle(1250);
    }
}
