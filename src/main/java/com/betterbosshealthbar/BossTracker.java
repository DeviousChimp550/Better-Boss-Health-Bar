package com.betterbosshealthbar;

import javax.inject.Inject;
import javax.inject.Singleton;
import net.runelite.api.Actor;
import net.runelite.api.Client;
import net.runelite.api.Hitsplat;
import net.runelite.api.HitsplatID;
import net.runelite.api.NPC;
import net.runelite.api.NPCComposition;
import net.runelite.api.Player;
import net.runelite.api.Skill;
import net.runelite.api.WorldView;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.InteractingChanged;
import net.runelite.client.game.NPCManager;
import net.runelite.client.util.Text;

/**
 * Tracks the active non-HUD boss the player is fighting using combat interaction, hitsplats,
 * RuneLite's {@link NPCManager} for max HP, and {@link BossMemory} for out-of-sight persistence.
 */
@Singleton
class BossTracker {
    static final int COMBAT_DISTANCE = 15;
    static final int IDLE_TIMEOUT_TICKS = 15;
    static final int PRIORITY_NONE = 0;
    static final int PRIORITY_TARGET = 1;
    static final int PRIORITY_BOSS = 2;

    static final class Reading {
        final String name;
        final int currentHp;
        final int maxHp;
        final boolean maxHpKnown;
        final int targetId;

        Reading(String name, int currentHp, int maxHp, boolean maxHpKnown, int targetId) {
            this.name = name;
            this.currentHp = currentHp;
            this.maxHp = maxHp;
            this.maxHpKnown = maxHpKnown;
            this.targetId = targetId;
        }
    }

    private final Client client;
    private final NPCManager npcManager;
    private final BossMemory memory = new BossMemory();

    private NPC activeBoss;
    private boolean interactingWithBoss;
    private int lastInteractionLostTick = -1000;
    private int lastCombatTick = -1000;
    private int activeLastHp = -1;
    private int activeMaxHp = -1;
    private boolean activeMaxHpKnown;

    private BossMemory.Entry heldEntry;
    private int gameBarNpcId = -1;

    private NPC maxHpNpc;
    private int maxHpForm = -1;
    private Integer cachedMaxHp;

    private boolean sceneReloaded;
    private boolean areaSampled;
    private int lastPlane;
    private int lastX;
    private int lastY;
    private boolean lastInstance;

    @Inject
    BossTracker(Client client, NPCManager npcManager) {
        this.client = client;
        this.npcManager = npcManager;
    }

    void reset() {
        clearActive();
        heldEntry = null;
        gameBarNpcId = -1;
        memory.clear();
        clearMaxHpCache();
        sceneReloaded = false;
        areaSampled = false;
    }

    void onSceneLoading() {
        sceneReloaded = true;
    }

    void onLoggedIn() {
        checkLeftArea();
    }

    /**
     * Records the base NPC ID currently owned by the game's native {@code HpbarHud} so we do not
     * fall back to an overhead bar for that same boss once its native HUD closes.
     */
    void onGameBarActive(int trackedNpcId) {
        gameBarNpcId = trackedNpcId;
        if (activeBoss != null && trackedNpcId > 0 && baseId(activeBoss) == trackedNpcId) {
            clearActive();
            heldEntry = null;
        }
    }

    void onGameBarInactive() {
        gameBarNpcId = -1;
    }

    void onTobBarActive() {
        clearActive();
        heldEntry = null;
    }

    void onInteractingChanged(InteractingChanged event, int tick, boolean showOnAllTargets) {
        Player player = client.getLocalPlayer();
        if (player == null || event.getSource() != player) {
            return;
        }

        Actor target = event.getTarget();
        if (target == null) {
            if (interactingWithBoss) {
                interactingWithBoss = false;
                lastInteractionLostTick = tick;
            }
            return;
        }

        if (target == activeBoss) {
            interactingWithBoss = true;
            lastCombatTick = tick;
            return;
        }

        int newPriority = target instanceof NPC ? trackablePriority((NPC) target, showOnAllTargets) : PRIORITY_NONE;
        int currentPriority = activePriority();
        if (shouldSwitchTarget(newPriority, currentPriority, activeBoss != null && !activeBoss.isDead())) {
            selectBoss((NPC) target, tick, true);
            return;
        }

        // Clicking a lower-priority target keeps the active boss bar up while the boss lives.
        if (activeBoss != null && !activeBoss.isDead()) {
            if (interactingWithBoss) {
                interactingWithBoss = false;
                lastInteractionLostTick = tick;
            }
        }
    }

    void onHitsplatApplied(Actor actor, Hitsplat hitsplat, int tick, boolean showOnAllTargets) {
        if (!isCombatHit(hitsplat.getHitsplatType())) {
            return;
        }

        if (actor == activeBoss) {
            lastCombatTick = tick;
            return;
        }

        Player player = client.getLocalPlayer();
        if (actor == player && activeBoss != null && isWithinCombatDistance(activeBoss, player)) {
            lastCombatTick = tick;
            return;
        }

        if (hitsplat.isMine() && actor instanceof NPC) {
            int newPriority = trackablePriority((NPC) actor, showOnAllTargets);
            if (shouldSwitchTarget(newPriority, activePriority(), activeBoss != null && !activeBoss.isDead())) {
                selectBoss((NPC) actor, tick, false);
            }
        }
    }

    void onNpcSpawned(NPC npc, int tick) {
        String normalized = KnownBosses.normalize(npc.getName());
        if (normalized == null) {
            return;
        }

        BossMemory.Entry entry = memory.find(npc.getIndex(), normalized, tick);
        if (entry == null || entry != heldEntry || activeBoss != null || !BossMemory.isHeld(entry.tick, tick)) {
            return;
        }
        if (isOwnedByGameBar(npc)) {
            return;
        }

        selectBoss(npc, tick, false);
    }

    void onNpcDespawned(NPC npc, int tick) {
        if (npc != activeBoss) {
            if (memory.contains(npc.getIndex()) && npc.isDead()) {
                memory.forget(npc.getIndex());
            }
            return;
        }

        boolean died = npc.isDead()
                || activeLastHp == 0
                || (npc.getHealthScale() > 0 && npc.getHealthRatio() == 0);
        int distance = distanceToPlayer(npc);
        boolean playerDied = isLocalPlayerDead();
        String normalized = KnownBosses.normalize(npc.getName());

        if (!died && activeMaxHp > 0 && activeLastHp > 0 && normalized != null
                && KnownBosses.contains(npc.getName())
                && BossMemory.isOutOfSight(playerDied, distance)) {
            heldEntry = memory.remember(npc.getIndex(), normalized, tick, activeLastHp, activeMaxHp, activeMaxHpKnown);
        } else {
            memory.forget(npc.getIndex());
            heldEntry = null;
        }

        clearActive();
    }

    void onGameTick(int tick) {
        checkLeftArea();

        if (activeBoss == null) {
            return;
        }

        Player player = client.getLocalPlayer();
        if (player == null) {
            clearActive();
            return;
        }

        if (player.getInteracting() == activeBoss) {
            interactingWithBoss = true;
            lastCombatTick = tick;
            return;
        }

        if (interactingWithBoss) {
            interactingWithBoss = false;
            lastInteractionLostTick = tick;
        }

        int lastActivity = Math.max(lastInteractionLostTick, lastCombatTick);
        if (tick - lastActivity > IDLE_TIMEOUT_TICKS) {
            clearActive();
        }
    }

    /**
     * Reads the current tracked target's name and health when the game's native boss bar is not shown.
     */
    Reading read(int tick, boolean showOnAllTargets) {
        if (activeBoss != null && !showOnAllTargets && !KnownBosses.contains(activeBoss.getName())) {
            clearActive();
        }

        if (activeBoss == null) {
            Player player = client.getLocalPlayer();
            Actor target = player != null ? player.getInteracting() : null;
            if (target instanceof NPC && trackablePriority((NPC) target, showOnAllTargets) > PRIORITY_NONE) {
                selectBoss((NPC) target, tick, true);
            } else {
                return null;
            }
        }

        String rawName = activeBoss.getName();
        if (rawName == null) {
            clearActive();
            return null;
        }

        String displayName = Text.removeTags(rawName).trim();
        if (displayName.isEmpty()) {
            clearActive();
            return null;
        }

        Integer knownMax = lookupMaxHealth(activeBoss);
        int ratio = activeBoss.getHealthRatio();
        int scale = activeBoss.getHealthScale();
        int current;
        int max;
        boolean maxKnown;

        if (knownMax != null && knownMax > 0) {
            max = knownMax;
            maxKnown = true;
            if (activeBoss.isDead()) {
                current = 0;
            } else if (scale > 0 && ratio >= 0) {
                current = estimateHealth(ratio, scale, max);
            } else if (activeLastHp >= 0) {
                current = Math.min(activeLastHp, max);
            } else {
                current = max;
            }
        } else if (activeBoss.isDead()) {
            max = activeMaxHp > 0 ? activeMaxHp : 1;
            maxKnown = activeMaxHpKnown;
            current = 0;
        } else if (scale > 0 && ratio >= 0) {
            max = scale;
            maxKnown = false;
            current = ratio;
        } else if (activeLastHp >= 0 && activeMaxHp > 0) {
            current = activeLastHp;
            max = activeMaxHp;
            maxKnown = activeMaxHpKnown;
        } else {
            max = 1;
            maxKnown = false;
            current = 1;
        }

        activeLastHp = current;
        activeMaxHp = max;
        activeMaxHpKnown = maxKnown;

        return new Reading(displayName, current, max, maxKnown, activeBoss.getIndex());
    }

    private void selectBoss(NPC npc, int tick, boolean interacting) {
        if (npc == activeBoss) {
            interactingWithBoss = interacting;
            lastCombatTick = tick;
            return;
        }

        String normalized = KnownBosses.normalize(npc.getName());
        BossMemory.Entry returned = normalized != null ? memory.take(npc.getIndex(), normalized, tick) : null;

        activeBoss = npc;
        interactingWithBoss = interacting;
        lastCombatTick = tick;
        lastInteractionLostTick = tick;
        heldEntry = null;
        clearMaxHpCache();

        if (returned != null) {
            activeLastHp = returned.lastHp;
            activeMaxHp = returned.maxHp;
            activeMaxHpKnown = returned.maxHpKnown;
        } else {
            activeLastHp = -1;
            activeMaxHp = -1;
            activeMaxHpKnown = false;
        }
    }

    private void clearActive() {
        activeBoss = null;
        interactingWithBoss = false;
        activeLastHp = -1;
        activeMaxHp = -1;
        activeMaxHpKnown = false;
        clearMaxHpCache();
    }

    private void clearMaxHpCache() {
        maxHpNpc = null;
        maxHpForm = -1;
        cachedMaxHp = null;
    }

    private Integer lookupMaxHealth(NPC npc) {
        int form = currentId(npc);
        if (npc == maxHpNpc && form == maxHpForm) {
            return cachedMaxHp;
        }

        Integer health = npcManager.getHealth(form);
        if (health == null && form != npc.getId()) {
            health = npcManager.getHealth(npc.getId());
        }
        if (health != null) {
            maxHpNpc = npc;
            maxHpForm = form;
            cachedMaxHp = health;
        }
        return health;
    }

    private int activePriority() {
        if (activeBoss == null) {
            return PRIORITY_NONE;
        }
        return KnownBosses.contains(activeBoss.getName()) ? PRIORITY_BOSS : PRIORITY_TARGET;
    }

    private int trackablePriority(NPC npc, boolean showOnAllTargets) {
        if (npc.isDead() || isOwnedByGameBar(npc) || !isAttackable(npc)) {
            return PRIORITY_NONE;
        }
        return targetPriority(KnownBosses.contains(npc.getName()), showOnAllTargets);
    }

    static int targetPriority(boolean isKnownBoss, boolean showOnAllTargets) {
        if (isKnownBoss) {
            return PRIORITY_BOSS;
        }
        return showOnAllTargets ? PRIORITY_TARGET : PRIORITY_NONE;
    }

    static boolean shouldSwitchTarget(int newPriority, int currentPriority, boolean currentAlive) {
        if (newPriority <= PRIORITY_NONE) {
            return false;
        }
        return !currentAlive || newPriority >= currentPriority;
    }

    private boolean isOwnedByGameBar(NPC npc) {
        return gameBarNpcId > 0 && baseId(npc) == gameBarNpcId;
    }

    private boolean isWithinCombatDistance(NPC npc, Player player) {
        return npc.getWorldArea().distanceTo(player.getWorldLocation()) <= COMBAT_DISTANCE;
    }

    private int distanceToPlayer(NPC npc) {
        Player player = client.getLocalPlayer();
        if (player == null) {
            return -1;
        }
        WorldPoint npcTile = npc.getWorldLocation();
        WorldPoint playerTile = player.getWorldLocation();
        if (npcTile.getPlane() != playerTile.getPlane()) {
            return Integer.MAX_VALUE;
        }
        return BossMemory.tileDistance(npcTile.getX(), npcTile.getY(), playerTile.getX(), playerTile.getY());
    }

    private boolean isLocalPlayerDead() {
        Player player = client.getLocalPlayer();
        return player != null && (player.isDead() || client.getBoostedSkillLevel(Skill.HITPOINTS) <= 0);
    }

    private void checkLeftArea() {
        Player player = client.getLocalPlayer();
        WorldView worldView = client.getTopLevelWorldView();
        if (player == null || worldView == null) {
            return;
        }

        WorldPoint loc = player.getWorldLocation();
        boolean instance = worldView.isInstance();
        boolean left = sceneReloaded && areaSampled && (lastPlane != loc.getPlane()
                || lastInstance != instance
                || BossMemory.tileDistance(lastX, lastY, loc.getX(), loc.getY()) >= BossMemory.OUT_OF_SIGHT_DISTANCE);

        lastPlane = loc.getPlane();
        lastX = loc.getX();
        lastY = loc.getY();
        lastInstance = instance;
        areaSampled = true;
        sceneReloaded = false;

        if (left && activeBoss == null) {
            heldEntry = null;
        }
    }

    static int currentId(NPC npc) {
        NPCComposition comp = npc.getTransformedComposition();
        return comp != null ? comp.getId() : npc.getId();
    }

    static int baseId(NPC npc) {
        NPCComposition comp = npc.getComposition();
        return comp != null ? comp.getId() : -1;
    }

    static boolean isAttackable(NPC npc) {
        NPCComposition comp = npc.getTransformedComposition();
        if (comp == null) {
            return false;
        }
        String[] actions = comp.getActions();
        if (actions == null) {
            return false;
        }
        for (String action : actions) {
            if ("Attack".equals(action)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Estimates hitpoints from the client's overhead health bar ratio/scale using RuneLite's
     * midpoint formula (the game sends {@code ratio = 1 + floor((scale - 1) * hp / maxHp)} for
     * {@code hp > 0}).
     */
    static int estimateHealth(int ratio, int healthScale, int maxHealth) {
        if (ratio <= 0) {
            return 0;
        }

        int minHealth = 1;
        int maxHealthForRatio;
        if (healthScale > 1) {
            if (ratio > 1) {
                minHealth = (maxHealth * (ratio - 1) + healthScale - 2) / (healthScale - 1);
            }
            maxHealthForRatio = (maxHealth * ratio - 1) / (healthScale - 1);
            if (maxHealthForRatio > maxHealth) {
                maxHealthForRatio = maxHealth;
            }
        } else {
            maxHealthForRatio = maxHealth;
        }

        return (minHealth + maxHealthForRatio + 1) / 2;
    }

    static boolean isCombatHit(int hitsplatType) {
        switch (hitsplatType) {
            case HitsplatID.BLOCK_ME:
            case HitsplatID.BLOCK_OTHER:
            case HitsplatID.DAMAGE_ME:
            case HitsplatID.DAMAGE_OTHER:
            case HitsplatID.DAMAGE_ME_CYAN:
            case HitsplatID.DAMAGE_OTHER_CYAN:
            case HitsplatID.DAMAGE_ME_ORANGE:
            case HitsplatID.DAMAGE_OTHER_ORANGE:
            case HitsplatID.DAMAGE_ME_YELLOW:
            case HitsplatID.DAMAGE_OTHER_YELLOW:
            case HitsplatID.DAMAGE_ME_WHITE:
            case HitsplatID.DAMAGE_OTHER_WHITE:
            case HitsplatID.DAMAGE_MAX_ME:
            case HitsplatID.DAMAGE_MAX_ME_CYAN:
            case HitsplatID.DAMAGE_MAX_ME_ORANGE:
            case HitsplatID.DAMAGE_MAX_ME_YELLOW:
            case HitsplatID.DAMAGE_MAX_ME_WHITE:
            case HitsplatID.DAMAGE_ME_POISE:
            case HitsplatID.DAMAGE_OTHER_POISE:
            case HitsplatID.DAMAGE_MAX_ME_POISE:
                return true;
            default:
                return false;
        }
    }
}
