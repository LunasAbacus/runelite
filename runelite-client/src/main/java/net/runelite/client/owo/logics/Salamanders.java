package net.runelite.client.owo.logics;

import net.runelite.api.events.GameTick;
import net.runelite.api.gameval.ItemID;
import net.runelite.client.owo.OwoLogic;
import net.runelite.client.plugins.owo.OwoPlugin;

import java.util.*;

public class Salamanders extends OwoLogic<Salamanders.State> {
    protected enum State {
        IDLE,
        EMPTY_INVENTORY,
        RESET_TRAP
    }

    private static final List<Integer> RESETTABLE_OBJECTS = List.of(8734, 62523);
    private static final int SALAMANDER_ID = ItemID.ORANGE_SALAMANDER; // 10146

    public Salamanders(final OwoPlugin plugin) {
        super(plugin, State.IDLE, List.of(), RESETTABLE_OBJECTS);
        plugin.setDebugText("Loaded Salamanders");
    }

    @Override
    public void onGameTick(GameTick t) {
        super.onGameTick(t);

        updateState();
    }

    private void updateState() {
        switch (state) {
            case IDLE:
                if (playerModule.doesInventoryContainItem(SALAMANDER_ID)) {
                    setState(State.EMPTY_INVENTORY);
                    break;
                }

                if (interactionManager.isGameObjectNearby(RESETTABLE_OBJECTS)) {
                    setState(State.RESET_TRAP);
                    break;
                }

                break;
            case RESET_TRAP:
                if (canAct()) {
                    interactionManager.clickClosestGameObject(RESETTABLE_OBJECTS, "Net Traps");
                    idle(8500);
                    setState(State.IDLE);
                    break;
                }
                break;
            case EMPTY_INVENTORY:
                if (canAct()) {
                    interactionManager.clickItemInInventory(SALAMANDER_ID, "Salamander");
                    idle(800);
                    setState(State.IDLE);
                    break;
                }
                break;
        }
    }
}
