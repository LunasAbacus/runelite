package net.runelite.client.owo.logics;

import java.util.Arrays;
import net.runelite.api.NPC;
import net.runelite.api.Player;
import net.runelite.api.gameval.NpcID;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class BarrowsHuntTest {
    private final BarrowsHunt hunt = new BarrowsHunt();
    private final Player me = mock(Player.class);
    private final NPC rat = mock(NPC.class);
    private final NPC skeleton = mock(NPC.class);

    @Before
    public void setup() {
        when(me.getAnimation()).thenReturn(-1);
        when(rat.getId()).thenReturn(NpcID.BARROWS_RAT);
        when(rat.getCombatLevel()).thenReturn(43);
        when(skeleton.getId()).thenReturn(NpcID.BARROWS_SKELETON_ARMED);
        when(skeleton.getCombatLevel()).thenReturn(77);
    }

    private void observe(int tick) {
        hunt.observe(me, Arrays.asList(skeleton, rat), tick);
    }

    @Test
    public void unsuitableAttackerBlocksOtherTargetsEvenWhenScannedLast() {
        when(rat.getInteracting()).thenReturn(me);
        observe(1);
        assertFalse(hunt.eligible(me, skeleton, 1, 797));
        assertFalse(hunt.eligible(me, rat, 1, 797));
        when(rat.getInteracting()).thenReturn(null);
        observe(2);
        assertFalse(hunt.eligible(me, skeleton, 2, 797));
        observe(10);
        assertTrue(hunt.eligible(me, skeleton, 10, 797));
    }

    @Test
    public void onlyFightSuitableAttackerAndStopAtTarget() {
        when(skeleton.getInteracting()).thenReturn(me);
        observe(1);
        assertTrue(hunt.eligible(me, skeleton, 1, 797));
        assertFalse(hunt.eligible(me, skeleton, 1, 798));
        hunt.begin(skeleton, 1, 797);
        when(me.getInteracting()).thenReturn(skeleton);
        observe(7);
        assertSame(skeleton, hunt.waitingFor(me, 7, 797));
        assertNull(hunt.waitingFor(me, 8, 874));
        assertFalse(hunt.eligible(me, rat, 8, 874));
    }

    @Test
    public void rejectedAttackIsNotRetriedAtSameProjectedScore() {
        hunt.begin(skeleton, 1, 797);
        when(me.getInteracting()).thenReturn(skeleton);
        observe(5);
        assertNull(hunt.waitingFor(me, 5, 797));
        when(me.getInteracting()).thenReturn(null);
        observe(100);
        assertFalse(hunt.eligible(me, skeleton, 100, 797));
    }

    @Test
    public void abandonPendingClickWhenDifferentMonsterAttacks() {
        hunt.begin(skeleton, 1, 797);
        when(rat.getInteracting()).thenReturn(me);
        observe(2);
        assertNull(hunt.waitingFor(me, 2, 797));
        assertFalse(hunt.eligible(me, skeleton, 2, 797));
    }

    @Test
    public void noIndefiniteWaitForStalledCombat() {
        hunt.begin(skeleton, 1, 797);
        when(skeleton.getInteracting()).thenReturn(me);
        when(me.getInteracting()).thenReturn(skeleton);
        observe(32);
        assertNull(hunt.waitingFor(me, 32, 797));
    }
}
