package net.runelite.client.owo.logics;

import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Player;
import net.runelite.api.events.AnimationChanged;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.GameTick;
import net.runelite.api.gameval.ObjectID;
import net.runelite.client.owo.OwoLogic;
import net.runelite.client.owo.instruction.InstructionFactory;
import net.runelite.client.owo.utils.*;
import net.runelite.client.plugins.mining.MiningAnimation;
import net.runelite.client.plugins.owo.OwoPlugin;

import java.util.List;

@Slf4j
public class CalcifiedRocks extends OwoLogic<CalcifiedRocks.State> {
    protected enum State {
        START,
        FIND_ROCK,
        MINING,
        INVENTORY_FULL
    }

    private static final List<Integer> rockIds = List.of(
            ObjectID.VARLAMORE_MINING_ROCK,   // 51485
            ObjectID.VARLAMORE_MINING_ROCK02, // 51487
            ObjectID.VARLAMORE_MINING_ROCK03, // 51489
            ObjectID.VARLAMORE_MINING_ROCK04  // 51491
    );

    private boolean isMining;

    public CalcifiedRocks(OwoPlugin plugin) {
        super(plugin, State.START, List.of(), rockIds);

        server.updateCommand(InstructionFactory.createDefaultIdle());
        plugin.setDebugText("Loaded Calcified Rocks");
    }

    private int idleDuration = 0;
    @Override
    public void onGameTick(GameTick t) {
        super.onGameTick(t);

        if (idleDuration > 0) {
            idleDuration--;
            return;
        }

        int randomIdle = shouldRandomIdle(TaskIntensity.MEDIUM);
        if (randomIdle > 0) {
            log.debug("Taking a idle break for {} ticks", randomIdle);
            idleDuration = randomIdle;
            return;
        }

        updateState();
    }

    @Override
    public void onAnimationChanged(AnimationChanged event) {
        Player local = client.getLocalPlayer();
        int animId = local.getAnimation();
        isMining |= MiningAnimation.MINING_ANIMATIONS.contains(animId);
    }

    @Override
    public void onChatMessage(ChatMessage event) {
        super.onChatMessage(event);
        if (event.getMessage().contains("There isn't currently anything to mine here.")) {
            idle(60_000);
        }
    }

    private void updateState() {
        switch (state) {
            case START:
                if (interactionManager.isGameObjectNearby(rockIds) && !playerModule.isInventoryFull()) {
                    isMining = false;
                    setState(State.FIND_ROCK);
                    break;
                }
                if (playerModule.isInventoryFull()) {
                    plugin.setDebugText("Inventory full, empty first.");
                    break;
                }
                break;
            case FIND_ROCK:
                if (isMining) {
                    setState(State.MINING);
                    break;
                }
                if (canAct() && !isMoving()) {
                    interactionManager.clickClosestGameObject(rockIds, "Calcified Rocks");
                    debounce(2400);
                }
                break;
            case MINING:
                if (playerModule.isInventoryFull()) {
                    isMining = false;
                    setState(State.INVENTORY_FULL);
                    break;
                }
                if (!isPerformingAction(2)) {
                    isMining = false;
                    setState(State.FIND_ROCK);
                    break;
                }
                break;
            case INVENTORY_FULL:
                postDiscordMessage("Inventory full at calcified rocks");
                setState(State.START);
                break;
        }
    }
}
