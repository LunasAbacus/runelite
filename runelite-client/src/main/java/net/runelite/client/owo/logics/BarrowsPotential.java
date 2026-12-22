package net.runelite.client.owo.logics;

import java.util.function.Predicate;
import net.runelite.api.gameval.NpcID;
import net.runelite.client.plugins.barrows.BarrowsBrothers;

// https://oldschool.runescape.wiki/w/Barrows/Strategies#Gathering_rewards_potential
final class BarrowsPotential {
    static final int TARGET = 874;
    private static final int[] LEVELS = {77, 52, 43, 56, 76, 79};

    static int projected(int actual, Predicate<BarrowsBrothers> killed) {
        for (BarrowsBrothers brother : BarrowsBrothers.values()) {
            if (!killed.test(brother)) {
                // Each brother awards his combat level plus the overlay's two bonus points.
                actual += (brother == BarrowsBrothers.AHRIM || brother == BarrowsBrothers.KARIL) ? 100 : 117;
            }
        }
        return actual;
    }

    static boolean monster(int id) {
        return id >= NpcID.BARROWS_BLOODWORM && id <= NpcID.BARROWS_SKELETON_ARMED2;
    }

    // Prefer two skeletons and a bloodworm. Replan after incidental kills.
    static int priority(int points, int level) {
        int next = points + level;
        if (level <= 0 || points >= TARGET || next > TARGET) {
            return -1;
        }
        if ((level == 77 || level == 52) && standardFinish(TARGET - next)) {
            return 0;
        }
        if (bestFinish(next) >= TARGET) {
            return 1;
        }
        return bestFinish(next) == bestFinish(points) ? 2 : -1;
    }

    private static boolean standardFinish(int left) {
        return left == 0 || left == 52 || left == 77 || left == 129 || left == 154;
    }

    static int bestFinish(int points) {
        int best = points;
        for (int level : LEVELS) {
            if (points + level <= TARGET) {
                best = Math.max(best, bestFinish(points + level));
            }
        }
        return best;
    }
}
