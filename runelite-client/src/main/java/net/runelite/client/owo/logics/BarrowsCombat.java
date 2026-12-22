package net.runelite.client.owo.logics;

import net.runelite.api.Client;
import net.runelite.api.EnumComposition;
import net.runelite.api.EnumID;
import net.runelite.api.Item;
import net.runelite.api.ItemComposition;
import net.runelite.api.ParamID;
import net.runelite.api.Prayer;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.NpcID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.plugins.barrows.BarrowsBrothers;

final class BarrowsCombat {
    static final int[] FOOD = {
        ItemID.MANTARAY, ItemID.DARK_CRAB, ItemID.ANGLERFISH, ItemID.SHARK,
        ItemID.SEATURTLE, ItemID.TBWT_COOKED_KARAMBWAN, ItemID.MONKFISH,
        ItemID.SWORDFISH, ItemID.BASS, ItemID.LOBSTER, ItemID.TUNA, ItemID.SALMON
    };
    static final int[] POTIONS = {
        ItemID._1DOSEPRAYERRESTORE, ItemID._2DOSEPRAYERRESTORE,
        ItemID._3DOSEPRAYERRESTORE, ItemID._4DOSEPRAYERRESTORE
    };

    static int find(Item[] items, int[] candidates) {
        for (int id : candidates) {
            for (Item item : items) {
                if (item != null && item.getId() == id) {
                    return id;
                }
            }
        }
        return -1;
    }

    static boolean eat(int hp, int max) {
        return hp > 0 && hp * 100 <= max * 60;
    }

    static boolean drink(int points) {
        return points >= 0 && points <= 15;
    }

    static BarrowsBrothers brother(int npcId) {
        switch (npcId) {
            case NpcID.BARROWS_AHRIM: return BarrowsBrothers.AHRIM;
            case NpcID.BARROWS_KARIL: return BarrowsBrothers.KARIL;
            case NpcID.BARROWS_DHAROK: return BarrowsBrothers.DHAROK;
            case NpcID.BARROWS_GUTHAN: return BarrowsBrothers.GUTHAN;
            case NpcID.BARROWS_TORAG: return BarrowsBrothers.TORAG;
            case NpcID.BARROWS_VERAC: return BarrowsBrothers.VERAC;
            default: return null;
        }
    }

    enum Protection {
        MAGIC(Prayer.PROTECT_FROM_MAGIC, "Protect from Magic", 37),
        MISSILES(Prayer.PROTECT_FROM_MISSILES, "Protect from Missiles", 40),
        MELEE(Prayer.PROTECT_FROM_MELEE, "Protect from Melee", 43);

        final Prayer prayer;
        final String name;
        final int level;

        Protection(Prayer prayer, String name, int level) {
            this.prayer = prayer;
            this.name = name;
            this.level = level;
        }

        static Protection forBrother(BarrowsBrothers brother) {
            switch (brother) {
                case AHRIM: return MAGIC;
                case KARIL: return MISSILES;
                default: return MELEE;
            }
        }

        // Use the same component metadata as RuneLite's PrayerReorder.
        Widget widget(Client client) {
            EnumComposition book = client.getEnum(EnumID.PRAYERS_NORMAL);
            for (int key : book.getKeys()) {
                ItemComposition entry = client.getItemDefinition(book.getIntValue(key));
                if (entry.getIntValue(ParamID.OC_PRAYER_LEVEL) == level) {
                    return client.getWidget(entry.getIntValue(ParamID.OC_PRAYER_COMPONENT));
                }
            }
            return null;
        }
    }
}
