package net.runelite.client.owo.logics;

import net.runelite.api.events.GameTick;
import net.runelite.api.gameval.ItemID;
import net.runelite.client.owo.OwoLogic;
import net.runelite.client.owo.utils.ItemAmount;
import net.runelite.client.plugins.owo.OwoPlugin;

import java.util.*;

public class Salamanders extends OwoLogic<Salamanders.State> {
    protected enum State {
        IDLE,
        EMPTY_INVENTORY,
        RESET_TRAP
    }

    private static final List<Integer> RESETTABLE_OBJECTS = List.of(8734, 8986, 62523, 62525);
    private static final int SALAMANDER_ID = ItemID.RED_SALAMANDER;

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
                if (playerModule.doesInventoryContainAllItems(List.of(ItemAmount.ofCount(SALAMANDER_ID, 8)))) {
                    setState(State.EMPTY_INVENTORY);
                } else if (interactionManager.isGameObjectNearby(RESETTABLE_OBJECTS)) {
                    setState(State.RESET_TRAP);
                }
                break;
            case RESET_TRAP:
                if (canAct() && !isPerformingAction(4)) {
                    interactionManager.clickClosestGameObject(RESETTABLE_OBJECTS, "Net Traps");
                    idle(1500);
                    setState(State.IDLE);
                }
                break;
            case EMPTY_INVENTORY:
                if (canAct() && !isPerformingAction(4)) {
                    interactionManager.clickAllItemsInInventory(SALAMANDER_ID, "Salamander");
                    idle(800);
                    setState(State.IDLE);
                }
                break;
        }
    }
}
