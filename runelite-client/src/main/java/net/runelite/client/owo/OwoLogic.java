package net.runelite.client.owo;

import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.*;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.*;
import net.runelite.api.gameval.InventoryID;
import net.runelite.client.owo.instruction.InstructionFactory;
import net.runelite.client.owo.instruction.OwoServer;
import net.runelite.client.owo.logics.DummyState;
import net.runelite.client.owo.modules.InteractionManager;
import net.runelite.client.owo.modules.PlayerModule;
import net.runelite.client.owo.utils.BankUtils;
import net.runelite.client.owo.utils.OwoUtils;
import net.runelite.client.owo.instruction.Command;
import net.runelite.client.plugins.owo.OwoPlugin;
import org.apache.commons.lang3.tuple.Pair;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

import static net.runelite.api.TileItem.OWNERSHIP_SELF;

@Slf4j
public abstract class OwoLogic<S extends Enum<S>> {
    private static final long DISCORD_MESSAGE_RATE_LIMIT_MS = 60_000L;

    protected S state;
    private long retryAfterTime = 0;
    private long pauseUntilTime = 0;
    private final Map<String, Long> lastDiscordMessageTimes = new HashMap<>();

    public enum TaskIntensity {
        LOW, MEDIUM, HIGH
    }

    private static final int STUCK_TIMEOUT = 300;

    protected final OwoServer server;
    protected final Client client;
    protected final OwoPlugin plugin;

    // TODO Migrate to WorldTrackingModule
    protected Set<Integer> desiredLoot = new HashSet<>();
    protected List<Pair<TileItem, Tile>> loot = new ArrayList<>();

    protected final InteractionManager interactionManager;

    protected final PlayerModule playerModule;


    public OwoLogic(OwoPlugin plugin, S initialState) {
        this(plugin, initialState, List.of(), List.of(), List.of(), List.of(), List.of());
    }

    public OwoLogic(OwoPlugin plugin, S initialState, Collection<Integer> npcsToTrack, Collection<Integer> gameObjectsToTrack) {
        this(plugin, initialState, npcsToTrack, gameObjectsToTrack, List.of(), List.of(), List.of());
    }

    public OwoLogic(OwoPlugin plugin, S initialState,
                    Collection<Integer> npcsToTrack,
                    Collection<Integer> gameObjectsToTrack,
                    Collection<Integer> decorationsToTrack,
                    Collection<Integer> groundObjectsToTrack,
                    Collection<Integer> wallObjectsToTrack) {
        this.server = plugin.getServer();
        this.client = plugin.getClient();
        this.plugin = plugin;
        this.state = initialState;
        this.playerModule = new PlayerModule(plugin);
        this.interactionManager = new InteractionManager(plugin, npcsToTrack, gameObjectsToTrack, decorationsToTrack, groundObjectsToTrack, wallObjectsToTrack);
    }

    public void startUp() { }

    public void shutDown() { }

    protected boolean canAct() {
        long now = System.currentTimeMillis();
        return now >= retryAfterTime && now >= pauseUntilTime;
    }

    // Retry delay, cleared when the state changes.
    protected void debounce(long delayMs) {
        retryAfterTime = System.currentTimeMillis() + delayMs;
    }

    // Mandatory pause, preserved across state changes.
    protected void idle(long waitMs) {
        pauseUntilTime = Math.max(pauseUntilTime, System.currentTimeMillis() + waitMs);
    }

    private int lastStateChangeTick = Integer.MAX_VALUE;

    protected void setState(S newState) {
        if (state != newState) {
            state = newState;
            lastStateChangeTick = client.getTickCount();
            retryAfterTime = 0;
            plugin.setCurrentState(newState.name());
        }
    }

    private WorldPoint lastLocation;
    @Getter
    private boolean isMoving;
    private int ticksSinceAction = 0;

    protected boolean isPerformingAction() {
        return ticksSinceAction < 7;
    }

    protected boolean isPerformingAction(int ticks) {
        return ticksSinceAction < ticks;
    }

    protected void idle(String msgDetail) {
        // Wait for action to complete
        Command command = InstructionFactory.createDefaultIdle();
        server.updateCommand(command);
        plugin.setDebugText("Performing action - " + msgDetail);
        plugin.setDebugTargetPoint(null);
    }

    private int ticksSinceLastIdle = 0;
    private int nextIdleAfterTicks = -1;
    private TaskIntensity nextIdleIntensity;

    /**
     * Calculates when and for how long to idle based on a given task intensity. Tracks time since last idle.
     * @param taskIntensity How intense the task is. For example Gemstone Crab -> Smelting -> Cleaning herbs
     * @return Suggested number of ticks to idle based on the intensity
     */
    protected int shouldRandomIdle(final TaskIntensity taskIntensity) {
        final int baseFrequencyTicks;
        final int baseDurationTicks;

        switch (taskIntensity) {
            case HIGH:
                baseFrequencyTicks = 600;
                baseDurationTicks = 45;
                break;
            case MEDIUM:
                baseFrequencyTicks = 1500;
                baseDurationTicks = 100;
                break;
            case LOW:
            default:
                baseFrequencyTicks = 3000;
                baseDurationTicks = 200;
                break;
        }

        if (nextIdleAfterTicks < 0 || nextIdleIntensity != taskIntensity) {
            nextIdleAfterTicks = varyByTwentyPercent(baseFrequencyTicks);
            nextIdleIntensity = taskIntensity;
        }

        if (ticksSinceLastIdle < nextIdleAfterTicks) {
            return 0;
        }

        ticksSinceLastIdle = 0;
        nextIdleAfterTicks = -1;
        return varyByTwentyPercent(baseDurationTicks);
    }

    private int varyByTwentyPercent(int baseTicks) {
        int minTicks = Math.max(1, (int) Math.floor(baseTicks * 0.8));
        int maxTicks = Math.max(minTicks, (int) Math.ceil(baseTicks * 1.2));
        return ThreadLocalRandom.current().nextInt(minTicks, maxTicks + 1);
    }

    protected void idle() {
        idle("");
    }

    public void postDiscordMessage(final String message) {
        long now = System.currentTimeMillis();
        Long lastSentAt = lastDiscordMessageTimes.get(message);
        if (lastSentAt != null && now - lastSentAt < DISCORD_MESSAGE_RATE_LIMIT_MS) {
            log.debug("Skipping Discord message due to rate limit: {}", message);
            return;
        }

        lastDiscordMessageTimes.put(message, now);
        server.postDiscordMessage(message);
    }

    public void onGameTick(GameTick e) {
        Player local = client.getLocalPlayer();
        if (local == null) {
            return;
        }

        // Alert if stuck for more than 3 minutes and idle
        if (state != DummyState.NO_OP && lastStateChangeTick + STUCK_TIMEOUT < client.getTickCount() && ticksSinceLastIdle > STUCK_TIMEOUT) {
            lastStateChangeTick = Integer.MAX_VALUE;
            log.debug("No state change in {} ticks. Requesting manual help.", STUCK_TIMEOUT);
            postDiscordMessage("Father, I am stuck! Please provide assistance.");
        }

        boolean performingAction = local.getAnimation() != -1 || local.getInteracting() != null;

        WorldPoint current = local.getWorldLocation();
        isMoving = lastLocation != null && !current.equals(lastLocation);
        lastLocation = current;

        if (performingAction || isMoving) {
            ticksSinceAction = 0;
        } else {
            ticksSinceAction++;
        }

        ticksSinceLastIdle++;
    }

    public void onWorldChanged(WorldChanged worldChanged) {
        interactionManager.clearTrackedObjects();
    }

    public void onGameStateChanged(GameStateChanged event) { }

    public void onItemSpawned(ItemSpawned itemSpawned)
    {
        TileItem item = itemSpawned.getItem();
        Tile tile = itemSpawned.getTile();
        int ownership = item.getOwnership();

        // Keep track of items owned by player
        if (ownership == OWNERSHIP_SELF && (desiredLoot.contains(item.getId()) || desiredLoot.isEmpty())) {
            loot.add(Pair.of(item, tile));
        }
    }

    public void onItemDespawned(ItemDespawned itemDespawned) {
        TileItem item = itemDespawned.getItem();
        Tile tile = itemDespawned.getTile();
        loot.remove(Pair.of(item, tile));
    }

    public void onDecorativeObjectSpawned(DecorativeObjectSpawned event) {
        DecorativeObject object = event.getDecorativeObject();
        interactionManager.trackDecorativeObject(object);
    }

    public void onDecorativeObjectDespawned(DecorativeObjectDespawned event) {
        DecorativeObject object = event.getDecorativeObject();
        interactionManager.untrackDecorativeObject(object);
    }

    public void onWallObjectSpawned(WallObjectSpawned event) {
        WallObject object = event.getWallObject();
        interactionManager.trackWallObject(object);
    }

    public void onWallObjectDespawned(WallObjectDespawned event) {
        WallObject object = event.getWallObject();
        interactionManager.untrackWallObject(object);
    }

    public void onGroundObjectSpawned(GroundObjectSpawned event) {
        GroundObject object = event.getGroundObject();
        interactionManager.trackGroundObject(object);
    }

    public void onGroundObjectDespawned(GroundObjectDespawned event) {
        GroundObject object = event.getGroundObject();
        interactionManager.untrackGroundObject(object);
    }

    public void onStatChanged(StatChanged event) {
    }

    // TODO Migrate this out to InteractionManager
    public boolean pickupLoot(int distance) {
        if (loot.isEmpty()) return false;

        TileItem item = loot.get(0).getLeft();
        Tile tile = loot.get(0).getRight();
        log.debug("Picking up loot item {}", item.getId());

        WorldPoint playerWp = client.getLocalPlayer().getWorldLocation();
        WorldPoint tileWp   = tile.getWorldLocation();

        // Check that loot is reachable
        if (!isReasonablyReachable(playerWp, tileWp, distance)) {
            return false;
        }

        Optional<Point> point = OwoUtils.getTileItemClickPoint(tile, client);
        if (point.isPresent()) {
            Command command = InstructionFactory.createClickCommand(point.get().getX(), point.get().getY());
            server.updateCommand(command);

            plugin.setDebugText("Picking up loot: " + item.getId());
            plugin.setDebugTargetPoint(point.get());
            return true;
        } else {
            return false;
        }
        // How to handle if item buried in stack? Ignore for now and pickup entire stack
    }

    public static boolean isReasonablyReachable(
            WorldPoint player,
            WorldPoint target,
            int maxDistance
    ) {
        if (player == null || target == null) {
            return false;
        }

        // Must be on same plane
        if (player.getPlane() != target.getPlane()) {
            return false;
        }

        // Tile distance (Chebyshev works well for movement)
        int dx = Math.abs(player.getX() - target.getX());
        int dy = Math.abs(player.getY() - target.getY());

        int distance = Math.max(dx, dy); // Chebyshev distance

        return distance <= maxDistance;
    }

    protected boolean refreshInventory() {
        ItemContainer inventory = client.getItemContainer(InventoryID.INV);
        if (inventory == null) {
            return false;
        }

        updateInventory(inventory);
        return true;
    }

    private void updateInventory(ItemContainer inventory) {
        Item[] items = inventory.getItems();
        interactionManager.setInventoryItems(items);
        playerModule.setInventoryItems(items);
    }

    public void onItemContainerChanged(ItemContainerChanged event) {
        if (event.getContainerId() != InventoryID.INV) {
            return;
        }

        updateInventory(event.getItemContainer());
    }

    public void onGameObjectSpawned(GameObjectSpawned event) {
        GameObject object = event.getGameObject();
        interactionManager.trackGameObject(object);
    }

    public void onGameObjectDespawned(GameObjectDespawned event) {
        GameObject object = event.getGameObject();
        interactionManager.untrackGameObject(object);
    }

    public void onNpcSpawned(NpcSpawned npcSpawned) {
        NPC npc = npcSpawned.getNpc();
        interactionManager.trackNPC(npc);
    }

    public void onNpcDespawned(NpcDespawned npcDespawned) {
        NPC npc = npcDespawned.getNpc();
        interactionManager.untrackNPC(npc);
    }

    public void onVarbitChanged(VarbitChanged varbitChanged) {}

    public void onAnimationChanged(AnimationChanged event) {}

    public void onMenuOptionClicked(MenuOptionClicked event) {}

    public void onChatMessage(ChatMessage chatMessage) {
        if (chatMessage.getMessage().contains("You've been stunned")) {
            playerModule.reportStunned();
        }
    }
}
