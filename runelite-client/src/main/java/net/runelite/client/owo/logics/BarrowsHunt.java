package net.runelite.client.owo.logics;

import net.runelite.api.NPC;
import net.runelite.api.Player;

// Optional tunnel fights must never prevent forward progress to the chest.
final class BarrowsHunt {
    private static final int START_TICKS = 4;
    private static final int FIGHT_TICKS = 30;
    private static final int DISENGAGE_TICKS = 8;
    private int attemptedScore = -1;
    private int started;
    private int avoidNewTargetsUntil;
    private NPC target;
    private NPC attacker;
    private boolean contested;

    void observe(Player me, Iterable<? extends NPC> npcs, int tick) {
        attacker = null;
        contested = false;
        for (NPC npc : npcs) {
            if (npc.isDead() || npc.getInteracting() != me) {
                continue;
            }
            if (attacker != null || !BarrowsPotential.monster(npc.getId())) {
                contested = true;
            }
            attacker = npc;
        }
        if (attacker != null || me.getInteracting() != null) {
            avoidNewTargetsUntil = tick + DISENGAGE_TICKS;
        }
    }

    boolean eligible(Player me, NPC npc, int tick, int projected) {
        if (contested || attemptedScore == projected || me.getInteracting() != null
            || npc.isDead() || !BarrowsPotential.monster(npc.getId())) {
            return false;
        }
        if (attacker != null) {
            if (npc != attacker) {
                return false;
            }
        } else if (tick < avoidNewTargetsUntil || npc.getInteracting() != null || me.getAnimation() != -1) {
            return false;
        }
        return BarrowsPotential.priority(projected, npc.getCombatLevel()) >= 0;
    }

    void begin(NPC npc, int tick, int projected) {
        target = npc;
        started = tick;
        // A rejected click must not trigger another attack at the same score,
        // even when the final brother dies and his reserved points become real.
        attemptedScore = projected;
    }

    void cancel() {
        target = null;
    }

    NPC waitingFor(Player me, int tick, int projected) {
        if (target == null) {
            return null;
        }
        int elapsed = tick - started;
        if (projected != attemptedScore || contested || target.isDead()
            || (attacker != null && attacker != target)
            || (me.getInteracting() != null && me.getInteracting() != target)
            || (target.getInteracting() != null && target.getInteracting() != me)
            || elapsed >= FIGHT_TICKS
            || (elapsed >= START_TICKS && (me.getInteracting() != target || attacker != target))) {
            cancel();
        }
        return target;
    }
}
