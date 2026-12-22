package net.runelite.client.owo.logics;

import java.awt.Rectangle;
import java.util.Collections;
import net.runelite.api.*;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.GameTick;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.ObjectID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.api.gameval.NpcID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.owo.instruction.OwoServer;
import net.runelite.client.plugins.owo.OwoPlugin;
import net.runelite.client.plugins.barrows.BarrowsBrothers;
import org.junit.Test;
import static org.mockito.Mockito.*;

public class BarrowsCryptTest {
    @Test
    public void disableRetaliateOnceAndWaitForConfirmation() {
        OwoPlugin plugin = mock(OwoPlugin.class);
        Client client = mock(Client.class);
        OwoServer server = mock(OwoServer.class);
        when(plugin.getServer()).thenReturn(server);
        when(plugin.getClient()).thenReturn(client);
        Barrows logic = new Barrows(plugin);
        when(client.getTickCount()).thenReturn(10);
        org.junit.Assert.assertFalse(logic.ensureRetaliateOff());
        org.junit.Assert.assertFalse(logic.ensureRetaliateOff());
        verify(server).updateCommand(argThat(command -> command.getInstructions().stream()
            .anyMatch(i -> Collections.singletonList("{F5}").equals(i.getParameters().getKeys()))));

        Widget toggle = mock(Widget.class);
        when(toggle.getBounds()).thenReturn(new Rectangle(100, 200, 40, 20));
        when(client.getWidget(InterfaceID.CombatInterface.RETALIATE)).thenReturn(toggle);
        when(client.getTickCount()).thenReturn(11);
        org.junit.Assert.assertFalse(logic.ensureRetaliateOff());
        when(client.getTickCount()).thenReturn(12);
        org.junit.Assert.assertFalse(logic.ensureRetaliateOff());
        verify(plugin).setDebugTargetPoint(new Point(120, 210));
        when(client.getVarpValue(VarPlayerID.OPTION_NODEF)).thenReturn(1);
        org.junit.Assert.assertTrue(logic.ensureRetaliateOff());
        when(client.getTickCount()).thenReturn(20);
        org.junit.Assert.assertTrue(logic.ensureRetaliateOff());
        verify(plugin).setDebugText("Disable auto-retaliate");
    }

    @Test
    public void eachMoundUsesNineDistinctDigTilesStartingAtCenter() {
        for (BarrowsBrothers brother : BarrowsBrothers.values()) {
            WorldPoint center = brother.getLocation();
            java.util.Set<WorldPoint> tiles = new java.util.HashSet<>();
            org.junit.Assert.assertEquals(center, Barrows.moundTile(center, 0));
            for (int i = 0; i < 9; i++) {
                WorldPoint tile = Barrows.moundTile(center, i);
                org.junit.Assert.assertTrue(center.distanceTo(tile) <= 1);
                org.junit.Assert.assertTrue(tiles.add(tile));
            }
        }
    }

    @Test
    public void inventoryHotkeyWaitsForGuiAndDoesNotCloseItAgain() {
        OwoPlugin plugin = mock(OwoPlugin.class);
        Client client = mock(Client.class);
        OwoServer server = mock(OwoServer.class);
        Player player = mock(Player.class);
        when(plugin.getServer()).thenReturn(server);
        when(plugin.getClient()).thenReturn(client);
        when(client.getLocalPlayer()).thenReturn(player);
        when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
        when(player.getAnimation()).thenReturn(-1);
        when(player.getWorldLocation()).thenReturn(BarrowsBrothers.DHAROK.getLocation());
        when(client.getTickCount()).thenReturn(10);
        Barrows logic = new Barrows(plugin);
        logic.onGameTick(new GameTick());
        when(client.getTickCount()).thenReturn(11);
        logic.onGameTick(new GameTick());
        when(client.getWidget(InterfaceID.Inventory.ITEMS)).thenReturn(mock(Widget.class));
        when(client.getTickCount()).thenReturn(14);
        logic.onGameTick(new GameTick());
        verify(server).updateCommand(argThat(command -> command.getInstructions().stream()
            .anyMatch(i -> Collections.singletonList("{F1}").equals(i.getParameters().getKeys()))));
        verify(plugin).setDebugText(contains("Bring a spade"));
    }

    @Test
    public void reserveLastBrotherWithoutDrinkingWhileTraversingMaze() {
        enterCrypt(BarrowsBrothers.DHAROK, Prayer.PROTECT_FROM_MELEE, ObjectID.BARROWS_STONE_CHEST_CLOSED, 0);
    }

    @Test
    public void tabKeysRespectBindingsAndUsePlayerFallbacks() {
        org.junit.Assert.assertEquals("{F1}", Barrows.tabKey(0, false));
        org.junit.Assert.assertEquals("{F2}", Barrows.tabKey(0, true));
        org.junit.Assert.assertEquals("{F7}", Barrows.tabKey(7, true));
        org.junit.Assert.assertEquals("{Esc}", Barrows.tabKey(13, false));
    }

    @Test
    public void skipIncidentalSkeletonAndLootAtGoalWithoutPrayer() {
        enterCrypt(BarrowsBrothers.DHAROK, Prayer.PROTECT_FROM_MELEE, ObjectID.BARROWS_STONE_CHEST, 0);
    }

    @Test
    public void dharokWithPrayerTabOpen() {
        enterCrypt(BarrowsBrothers.DHAROK, Prayer.PROTECT_FROM_MELEE, ObjectID.BARROW_DHAROK_SARCOPHAGUS, 3);
    }

    @Test
    public void ahrimWithPrayerTabOpen() {
        enterCrypt(BarrowsBrothers.AHRIM, Prayer.PROTECT_FROM_MAGIC, ObjectID.BARROW_AHRIM_SARCOPHAGUS, 3);
    }

    private void enterCrypt(BarrowsBrothers brother, Prayer prayer, int coffin, int plane) {
        OwoPlugin plugin = mock(OwoPlugin.class);
        Client client = mock(Client.class);
        when(plugin.getServer()).thenReturn(mock(OwoServer.class));
        when(plugin.getClient()).thenReturn(client);
        Player player = mock(Player.class);
        when(client.getLocalPlayer()).thenReturn(player);
        when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
        when(client.getBoostedSkillLevel(Skill.PRAYER)).thenReturn(70);
        when(client.getRealSkillLevel(Skill.PRAYER)).thenReturn(70);
        when(client.getCanvasWidth()).thenReturn(800);
        when(client.getCanvasHeight()).thenReturn(600);
        when(player.getAnimation()).thenReturn(-1);
        when(player.getWorldLocation()).thenReturn(brother.getLocation());
        when(client.getWidget(InterfaceID.Inventory.ITEMS)).thenReturn(mock(Widget.class));
        if (brother == BarrowsBrothers.AHRIM) {
            when(client.getVarbitValue(BarrowsBrothers.DHAROK.getKilledVarbit())).thenReturn(1);
        }
        Barrows logic = new Barrows(plugin);
        logic.onGameTick(new GameTick());

        WorldView view = mock(WorldView.class);
        when(client.getTopLevelWorldView()).thenReturn(view);
        when(view.getPlane()).thenReturn(plane);
        IndexedObjectSet<NPC> npcs = mock(IndexedObjectSet.class);
        doReturn(npcs).when(view).npcs();
        when(npcs.iterator()).thenAnswer(invocation -> Collections.emptyIterator());
        when(player.getWorldLocation()).thenReturn(new WorldPoint(3550, 9700, plane));
        when(player.getLocalLocation()).thenReturn(LocalPoint.fromScene(1, 1));
        when(client.getWidget(InterfaceID.Inventory.ITEMS)).thenReturn(null);
        when(client.getWidget(InterfaceID.Prayerbook.UNIVERSE)).thenReturn(mock(Widget.class));
        when(client.isPrayerActive(prayer)).thenReturn(true);
        CollisionData[] maps = new CollisionData[4];
        maps[plane] = mock(CollisionData.class);
        when(maps[plane].getFlags()).thenReturn(new int[5][5]);
        when(view.getCollisionMaps()).thenReturn(maps);
        Scene scene = mock(Scene.class);
        when(view.getScene()).thenReturn(scene);
        Tile[][][] tiles = new Tile[4][5][5];
        Tile tile = tiles[plane][3][1] = mock(Tile.class);
        when(scene.getTiles()).thenReturn(tiles);
        when(tile.getSceneLocation()).thenReturn(new Point(3, 1));
        GameObject obj = mock(GameObject.class);
        when(obj.getId()).thenReturn(coffin);
        when(obj.getClickbox()).thenReturn(new Rectangle(100, 100, 20, 20));
        when(tile.getGameObjects()).thenReturn(new GameObject[]{obj});
        if (plane == 0) {
            for (BarrowsBrothers b : BarrowsBrothers.values()) {
                when(client.getVarbitValue(b.getKilledVarbit())).thenReturn(1);
            }
            when(client.getVarbitValue(VarbitID.BARROWS_KILLED_MONSTER)).thenReturn(862);
            if (coffin == ObjectID.BARROWS_STONE_CHEST_CLOSED) {
                when(client.getVarbitValue(BarrowsBrothers.DHAROK.getKilledVarbit())).thenReturn(0);
                when(client.getVarbitValue(VarbitID.BARROWS_KILLED_MONSTER)).thenReturn(747);
            }
            when(client.getBoostedSkillLevel(Skill.PRAYER)).thenReturn(0);
            when(client.isPrayerActive(prayer)).thenReturn(false);
            NPC skeleton = mock(NPC.class);
            when(skeleton.getId()).thenReturn(NpcID.BARROWS_SKELETON_ARMED);
            when(player.getInteracting()).thenReturn(skeleton);
            when(player.getAnimation()).thenReturn(420);
        }
        logic.onGameTick(new GameTick());
        logic.onGameTick(new GameTick());
        verify(plugin).setCurrentState(plane == 0 ? "TUNNEL" : "SEARCH");
        verify(plugin).setDebugTargetPoint(new Point(110, 110));
        verify(plugin, never()).setDebugText(startsWith("Open inventory"));
    }
}
