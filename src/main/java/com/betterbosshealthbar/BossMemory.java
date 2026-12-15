package com.betterbosshealthbar;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Remembers non-HUD bosses that went out of render distance by NPC index and name so their last
 * known health resumes cleanly when they come back into sight (e.g. Giant Mole digging away).
 */
class BossMemory {
    static final int MAX_ENTRIES = 8;
    // 10 minutes and 60 seconds in game ticks.
    static final int FORGET_TICKS = 1000;
    static final int HOLD_TICKS = 100;
    // The client stops showing an NPC once its south-west tile is ~15 tiles away.
    static final int OUT_OF_SIGHT_DISTANCE = 15;

    static final class Entry {
        final int index;
        final String name;
        final int tick;
        final int lastHp;
        final int maxHp;
        final boolean maxHpKnown;

        Entry(int index, String name, int tick, int lastHp, int maxHp, boolean maxHpKnown) {
            this.index = index;
            this.name = name;
            this.tick = tick;
            this.lastHp = lastHp;
            this.maxHp = maxHp;
            this.maxHpKnown = maxHpKnown;
        }
    }

    private final List<Entry> entries = new ArrayList<>(MAX_ENTRIES);

    Entry remember(int index, String name, int tick, int lastHp, int maxHp, boolean maxHpKnown) {
        forget(index);
        if (entries.size() >= MAX_ENTRIES) {
            entries.remove(0);
        }
        Entry entry = new Entry(index, name, tick, lastHp, maxHp, maxHpKnown);
        entries.add(entry);
        return entry;
    }

    /**
     * Finds a remembered boss by index and name, purging expired entries and forgetting an entry
     * whose index has since been reused by a different NPC.
     */
    Entry find(int index, String name, int tick) {
        for (int i = entries.size() - 1; i >= 0; i--) {
            Entry entry = entries.get(i);
            if (isExpired(entry.tick, tick)) {
                entries.remove(i);
            } else if (entry.index == index) {
                if (Objects.equals(entry.name, name)) {
                    return entry;
                }
                entries.remove(i);
            }
        }
        return null;
    }

    Entry take(int index, String name, int tick) {
        Entry entry = find(index, name, tick);
        if (entry != null) {
            entries.remove(entry);
        }
        return entry;
    }

    boolean contains(int index) {
        for (Entry entry : entries) {
            if (entry.index == index) {
                return true;
            }
        }
        return false;
    }

    void forget(int index) {
        for (int i = entries.size() - 1; i >= 0; i--) {
            if (entries.get(i).index == index) {
                entries.remove(i);
            }
        }
    }

    void clear() {
        entries.clear();
    }

    int size() {
        return entries.size();
    }

    static boolean isOutOfSight(boolean playerDied, int distance) {
        return !playerDied && distance >= OUT_OF_SIGHT_DISTANCE;
    }

    static int tileDistance(int npcX, int npcY, int playerX, int playerY) {
        return Math.max(Math.abs(playerX - npcX), Math.abs(playerY - npcY));
    }

    static boolean isExpired(int rememberedTick, int tick) {
        return tick - rememberedTick > FORGET_TICKS;
    }

    static boolean isHeld(int rememberedTick, int tick) {
        return tick - rememberedTick <= HOLD_TICKS;
    }
}
