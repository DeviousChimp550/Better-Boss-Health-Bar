package com.betterbosshealthbar;

import javax.inject.Inject;
import javax.inject.Singleton;
import net.runelite.api.Client;
import net.runelite.api.NPC;
import net.runelite.api.Player;
import net.runelite.api.WorldView;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.util.Text;

/**
 * Replaces the Theatre of Blood raid boss progress bar ({@code InterfaceID.TobHud.PROGRESS_CONTAINER})
 * when it is displaying boss health, reading its exact progress values and resolving the room's boss
 * name from the strongest nearby attackable NPC.
 */
@Singleton
class TobBossBar {
    static final int PROGRESS_NONE = 0;
    static final int PROGRESS_BOSS_HEALTH = 1;
    // 1 = outside, 2 = inside raid, 3 = spectating dead
    static final int PARTY_INSIDE = 2;
    private static final int SEARCH_DISTANCE = 32;

    static final class Reading {
        final String name;
        final int current;
        final int max;

        Reading(String name, int current, int max) {
            this.name = name;
            this.current = current;
            this.max = max;
        }
    }

    private final Client client;

    private boolean hidden;
    private NPC boss;
    private String lastBossName = "";
    private boolean searchNeeded = true;

    @Inject
    TobBossBar(Client client) {
        this.client = client;
    }

    static boolean isLiveState(int partyStatus, int progressType, boolean widgetPresent) {
        return partyStatus >= PARTY_INSIDE && progressType == PROGRESS_BOSS_HEALTH && widgetPresent;
    }

    static int clampHealth(int value, int max) {
        return Math.max(0, Math.min(max, value));
    }

    boolean isLive() {
        return isLiveState(
                client.getVarbitValue(VarbitID.TOB_CLIENT_PARTYSTATUS),
                client.getVarbitValue(VarbitID.TOB_CLIENT_WAVEPROGRESS_TYPE),
                client.getWidget(InterfaceID.TobHud.PROGRESS_CONTAINER) != null);
    }

    /**
     * Hides the vanilla ToB boss bar while it is actively displaying boss health, and restores it
     * once the room/raid ends. Called every frame in {@code BeforeRender} because client scripts
     * may unhide the widget on update.
     */
    void update() {
        Widget bar = client.getWidget(InterfaceID.TobHud.PROGRESS_CONTAINER);
        if (bar == null) {
            hidden = false;
            return;
        }

        if (isLive()) {
            if (!bar.isSelfHidden()) {
                bar.setHidden(true);
            }
            hidden = true;
        } else {
            restore();
            clearBoss();
        }
    }

    void restore() {
        if (!hidden) {
            return;
        }
        Widget bar = client.getWidget(InterfaceID.TobHud.PROGRESS_CONTAINER);
        if (bar != null && client.getVarbitValue(VarbitID.TOB_CLIENT_WAVEPROGRESS_TYPE) != PROGRESS_NONE) {
            bar.setHidden(false);
        }
        hidden = false;
    }

    void clearBoss() {
        boss = null;
        lastBossName = "";
        searchNeeded = true;
    }

    void reset() {
        restore();
        clearBoss();
    }

    void onNpcSpawned(NPC npc) {
        if (mayBeBoss(npc)) {
            searchNeeded = true;
        }
    }

    void onNpcChanged(NPC npc) {
        if (npc == boss || mayBeBoss(npc)) {
            searchNeeded = true;
        }
    }

    void onNpcDespawned(NPC npc) {
        if (npc == boss) {
            boss = null;
            searchNeeded = true;
        }
    }

    void onGameTick() {
        if (boss == null) {
            searchNeeded = true;
        }
    }

    Reading read() {
        if (!isLive()) {
            clearBoss();
            return null;
        }

        int max = client.getVarbitValue(VarbitID.TOB_CLIENT_WAVEPROGRESS_MAX);
        if (max <= 0) {
            return null;
        }

        NPC roomBoss = findBoss();
        if (roomBoss != null && roomBoss.getName() != null) {
            String cleaned = Text.removeTags(roomBoss.getName()).trim();
            if (!cleaned.isEmpty() && !"null".equalsIgnoreCase(cleaned)) {
                lastBossName = cleaned;
            }
        }

        int current = clampHealth(client.getVarbitValue(VarbitID.TOB_CLIENT_WAVEPROGRESS_VAL), max);
        return new Reading(lastBossName, current, max);
    }

    private NPC findBoss() {
        if (!searchNeeded) {
            return boss;
        }

        searchNeeded = false;
        boss = null;
        Player player = client.getLocalPlayer();
        WorldView worldView = client.getTopLevelWorldView();
        if (player == null || worldView == null) {
            return null;
        }

        for (NPC npc : worldView.npcs()) {
            if (npc.isDead()
                    || !BossTracker.isAttackable(npc)
                    || npc.getWorldLocation().distanceTo(player.getWorldLocation()) > SEARCH_DISTANCE) {
                continue;
            }

            if (boss == null
                    || npc.getCombatLevel() > boss.getCombatLevel()
                    || (npc.getCombatLevel() == boss.getCombatLevel() && npcSize(npc) > npcSize(boss))) {
                boss = npc;
            }
        }
        return boss;
    }

    private boolean mayBeBoss(NPC npc) {
        return boss == null || npc.getCombatLevel() >= boss.getCombatLevel();
    }

    private static int npcSize(NPC npc) {
        var comp = npc.getTransformedComposition();
        return comp != null ? comp.getSize() : 0;
    }
}
