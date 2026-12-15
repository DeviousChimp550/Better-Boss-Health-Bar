package com.betterbosshealthbar;

import com.google.inject.Provides;

import java.awt.*;
import java.io.IOException;
import java.io.InputStream;
import java.util.*;
import javax.inject.Inject;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.*;
import net.runelite.api.events.*;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.events.PluginChanged;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.util.Text;

@Slf4j
@PluginDescriptor(
        name = "Better Boss Health Bar",
        description = "Replaces the default boss health bar with a dynamic and customizable one.",
        tags = {"boss", "health", "healthbar", "hitpoints", "hp", "bar", "hud", "overlay", "pvm", "better", "ui", "combat", "theme"}
)
public class BetterBossHealthBarPlugin extends Plugin {
    static final int GAME_DEFAULT_FILL_RGB = 0x00C800;
    static final int GAME_DEFAULT_TRAIL_RGB = 0x009000;
    static final int GAME_DEFAULT_TRACK_RGB = 0xC80000;

    @Inject
    private Client client;

    @Inject
    private ClientThread clientThread;

    @Inject
    private OverlayManager overlayManager;

    @Inject
    private BetterBossHealthBarOverlay overlay;

    @Inject
    private BetterBossHealthBarConfig config;

    @Inject
    private OpponentInfoOverride opponentInfoOverride;

    @Inject
    private BossTracker bossTracker;

    @Inject
    private TobBossBar tobBossBar;

    @Getter(AccessLevel.PACKAGE)
    private final HealthBarState state = new HealthBarState();

    /**
     * Game tick counter used to time the damage buffer delay.
     */
    @Getter(AccessLevel.PACKAGE)
    private int tickCount;

    private boolean collapsed;

    private Map<String, float[]> breakpoints = Collections.emptyMap();
    private String breakpointsName;
    private float[] breakpointsForName = Breakpoints.NONE;

    @Getter
    private Font rs3Font;
    @Getter
    private Font rs3SmallFont;

    private int lastBossVarbit = -1;

    private final WidgetColorCache mainBarColorCache = new WidgetColorCache();
    private final WidgetColorCache extraBarColorCache = new WidgetColorCache();

    // Store the dimensions of the original boss bar to restore it later.
    private int originalWidth = -1;
    private int originalHeight = -1;

    @Override
    protected void startUp() {
        // Load RS3-style font
        try (InputStream is = getClass().getResourceAsStream("/fonts/Cinzel-Bold.ttf")) {
            rs3Font = Font.createFont(Font.TRUETYPE_FONT, is).deriveFont(16f);
            GraphicsEnvironment.getLocalGraphicsEnvironment().registerFont(rs3Font);
        } catch (IOException | FontFormatException e) {
            log.error("Failed to load RS3 font", e);
        }

        try (InputStream is = getClass().getResourceAsStream("/fonts/NotoSans-Regular.ttf")) {
            rs3SmallFont = Font.createFont(Font.TRUETYPE_FONT, is).deriveFont(16f);
            GraphicsEnvironment.getLocalGraphicsEnvironment().registerFont(rs3SmallFont);
        } catch (IOException | FontFormatException e) {
            log.error("Failed to load RS3 font", e);
        }

        loadBreakpoints();
        overlayManager.add(overlay);
    }

    @Override
    protected void shutDown() {
        overlayManager.remove(overlay);
        clientThread.invoke(() -> {
            state.reset();
            bossTracker.reset();
            tobBossBar.reset();
            mainBarColorCache.reset();
            extraBarColorCache.reset();
            opponentInfoOverride.release();
            restoreGameBar();
        });

        // Free up the font references
        rs3Font = null;
        rs3SmallFont = null;
    }

    @Subscribe
    public void onConfigChanged(ConfigChanged event) {
        if (!BetterBossHealthBarConfig.GROUP.equals(event.getGroup())) {
            return;
        }
        if (BetterBossHealthBarConfig.BREAKPOINTS_KEY.equals(event.getKey())) {
            loadBreakpoints();
        } else if (BetterBossHealthBarConfig.PREVIEW_KEY.equals(event.getKey()) && !config.preview()) {
            clientThread.invoke(state::reset);
        }
    }

    @Subscribe
    public void onPluginChanged(PluginChanged event) {
        clientThread.invoke(() -> opponentInfoOverride.onPluginChanged(event.getPlugin()));
    }

    @Subscribe
    public void onGameTick(GameTick event) {
        tickCount++;
        tobBossBar.onGameTick();
        bossTracker.onGameTick(tickCount);
    }

    @Subscribe
    public void onInteractingChanged(InteractingChanged event) {
        bossTracker.onInteractingChanged(event, tickCount, config.showOnAllTargets());
    }

    @Subscribe
    public void onHitsplatApplied(HitsplatApplied event) {
        bossTracker.onHitsplatApplied(event.getActor(), event.getHitsplat(), tickCount, config.showOnAllTargets());
    }

    @Subscribe
    public void onClientTick(ClientTick event) {
        if (config.preview()) {
            state.update("Yama", 750, 1500, 0, 0, 0);
            state.previewBuffer();
            state.clearBarColors();
            state.clearExtraBar();
            return;
        }

        Widget hp = getGameBar();
        if (hp != null) {
            // The game is showing its own bar, use it.
            bossTracker.onGameBarActive(client.getVarpValue(VarPlayerID.HPBAR_HUD_NPC));
            String name = readBossName();
            int current = client.getVarbitValue(VarbitID.HPBAR_HUD_HP);
            int max = client.getVarbitValue(VarbitID.HPBAR_HUD_BASEHP);
            state.update(name, current, max, true, tickCount, System.nanoTime(), config.bufferDelay());
            updateMainBarColors();
            updateExtraBar();
            return;
        }

        bossTracker.onGameBarInactive();
        if (tobBossBar.isLive()) {
            bossTracker.onTobBarActive();
            TobBossBar.Reading tobReading = tobBossBar.read();
            if (tobReading != null) {
                // ToB progress values are scaled (e.g. tenths of a percent), so display as percentage.
                state.update(tobReading.name, tobReading.current, tobReading.max, false,
                        tickCount, System.nanoTime(), config.bufferDelay());
                state.clearBarColors();
                state.clearExtraBar();
            }
            return;
        }
        tobBossBar.clearBoss();

        BossTracker.Reading reading = bossTracker.read(tickCount, config.showOnAllTargets());
        if (reading == null) {
            state.deactivate();
            return;
        }

        state.update(reading.name, reading.currentHp, reading.maxHp, reading.maxHpKnown, reading.targetId,
                tickCount, System.nanoTime(), config.bufferDelay());
        state.clearBarColors();
        state.clearExtraBar();
    }

    @Subscribe
    public void onScriptPreFired(ScriptPreFired event) {
        // Give the game's update script the bar exactly as the game left it, so the
        // script decides which pieces should be visible
        if (event.getScriptId() == ScriptID.HP_HUD_UPDATE) {
            restoreGameBar();
        }
    }

    @Subscribe
    public void onScriptPostFired(ScriptPostFired event) {
        if (event.getScriptId() == ScriptID.HP_HUD_UPDATE) {
            updateGameBar();
        }
    }

    @Subscribe
    public void onBeforeRender(BeforeRender event) {
        // The game's scripts may unhide pieces at any time, so update them again every frame
        updateGameBar();
        tobBossBar.update();

        Player player = client.getLocalPlayer();
        boolean barShown = !config.preview() && (state.isActive() || state.isVisible());
        opponentInfoOverride.update(config.hideOpponentInfo(), barShown, player != null ? player.getInteracting() : null);
    }

    /**
     * @return the game's health bar while it is showing a bar this plugin replaces, otherwise null
     */
    private Widget getGameBar() {
        Widget hp = client.getWidget(InterfaceID.HpbarHud.HP);

        // We no longer explicitly hide widgets, but I will leave this check here... out of fear of breaking something...
        if (hp == null || hp.isHidden() || client.getVarbitValue(VarbitID.HPBAR_HUD_BASEHP) <= 0) {
            return null;
        }

        int bossVarbit = client.getVarbitValue(VarbitID.HPBAR_HUD_BOSS);
        if (bossVarbit != lastBossVarbit) {
            lastBossVarbit = bossVarbit;
            log.debug("HP hud boss varbit {} (npc {})", bossVarbit, client.getVarpValue(VarPlayerID.HPBAR_HUD_NPC));
        }
        return bossVarbit == 1 ? hp : null;
    }

    // Helper function for collapsing the health widget
    private void collapse(Widget hp) {
        if (collapsed && hp.getOriginalWidth() == 0 && hp.getOriginalHeight() == 0) {
            return;
        }

        if (!collapsed) {
            originalWidth = hp.getOriginalWidth();
            originalHeight = hp.getOriginalHeight();
        }

        hp.setOriginalWidth(0);
        hp.setOriginalHeight(0);
        hp.revalidate();

        collapsed = true;
    }


    /**
     * Hides the game's health bar while it is showing a bar this plugin replaces, and hands
     * it back untouched otherwise.
     *
     * @return the game's health bar if it is being replaced, otherwise null
     */
    private Widget updateGameBar() {
        Widget hp = getGameBar();
        if (hp == null) {
            restoreGameBar();
            return null;
        }

        collapse(hp);
        return hp;
    }

    /**
     * @return breakpoint fractions (ascending, 0-1) configured for the given boss
     */
    float[] getBreakpoints(String name) {
        if (!name.equals(breakpointsName)) {
            breakpointsName = name;
            breakpointsForName = breakpoints.getOrDefault(Breakpoints.normalizeName(name), Breakpoints.NONE);
        }
        return breakpointsForName;
    }

    private void loadBreakpoints() {
        breakpoints = Breakpoints.parse(config.breakpoints());
        breakpointsName = null;
    }

    private void updateMainBarColors() {
        Color[] colors = mainBarColorCache.read(
                client.getWidget(InterfaceID.HpbarHud.HEALTH_BAR_REMAINING),
                client.getWidget(InterfaceID.HpbarHud.HEALTH_BAR_SLIDING),
                client.getWidget(InterfaceID.HpbarHud.HEALTH_BAR_BACK));
        if (colors != null) {
            state.setBarColors(colors[0], colors[1], colors[2]);
        } else {
            state.clearBarColors();
        }
    }

    private void updateExtraBar() {
        if (client.getVarpValue(VarPlayerID.HPBAR_HUD_SHOW_EXTRA_BAR) == 0) {
            state.clearExtraBar();
            return;
        }

        int extraMax = client.getVarbitValue(VarbitID.HPBAR_HUD_EXTRA_BASE);
        if (extraMax <= 0) {
            state.clearExtraBar();
            return;
        }

        int extraCurrent = client.getVarbitValue(VarbitID.HPBAR_HUD_EXTRA_CURRENT);
        state.updateExtraBar(extraCurrent, extraMax, tickCount, config.bufferDelay());

        Color[] colors = extraBarColorCache.read(
                client.getWidget(InterfaceID.HpbarHud.HEALTH_BAR_REMAINING_EXTRA),
                client.getWidget(InterfaceID.HpbarHud.HEALTH_BAR_SLIDING_EXTRA),
                client.getWidget(InterfaceID.HpbarHud.HEALTH_BAR_BACK_EXTRA));
        if (colors != null) {
            state.setExtraBarColors(colors[0], colors[1], colors[2]);
        } else {
            state.setExtraBarColors(null, null, null);
        }
    }

    /**
     * Resolves a game health bar's widget RGB values into {fill, buffer, background} colors,
     * returning null when unpainted or matching the game's default boss bar palette so the
     * user's configured colors are used instead.
     */
    static Color[] resolveGameBarColors(int fillRgb, int trailRgb, int trackRgb) {
        int fill = fillRgb & 0xFFFFFF;
        int trail = trailRgb & 0xFFFFFF;
        int track = trackRgb & 0xFFFFFF;

        if (fill == 0) {
            return null;
        }
        if (fill == GAME_DEFAULT_FILL_RGB && trail == GAME_DEFAULT_TRAIL_RGB && track == GAME_DEFAULT_TRACK_RGB) {
            return null;
        }
        return new Color[]{
                new Color(fill),
                trail != 0 ? new Color(trail) : null,
                new Color(track)
        };
    }

    private static final class WidgetColorCache {
        private int lastFillRgb = -1;
        private int lastTrailRgb = -1;
        private int lastTrackRgb = -1;
        private Color[] cached;

        Color[] read(Widget fill, Widget trail, Widget track) {
            if (fill == null || trail == null || track == null) {
                return null;
            }
            int fillRgb = fill.getTextColor() & 0xFFFFFF;
            int trailRgb = trail.getTextColor() & 0xFFFFFF;
            int trackRgb = track.getTextColor() & 0xFFFFFF;
            if (fillRgb != lastFillRgb || trailRgb != lastTrailRgb || trackRgb != lastTrackRgb) {
                lastFillRgb = fillRgb;
                lastTrailRgb = trailRgb;
                lastTrackRgb = trackRgb;
                cached = resolveGameBarColors(fillRgb, trailRgb, trackRgb);
            }
            return cached;
        }

        void reset() {
            lastFillRgb = -1;
            lastTrailRgb = -1;
            lastTrackRgb = -1;
            cached = null;
        }
    }

    private String readBossName() {
        String hpName = null;
        String npcName = null;

        int npcId = client.getVarpValue(VarPlayerID.HPBAR_HUD_NPC);
        if (npcId > 0) {
            NPCComposition base = client.getNpcDefinition(npcId);
            if (base != null) {
                NPCComposition transformed = base.getConfigs() != null ? base.transform() : null;
                NPCComposition active = transformed != null ? transformed : base;

                hpName = active.getStringValue(ParamID.NPC_HP_NAME);
                if (!hasValidName(hpName) && active != base) {
                    hpName = base.getStringValue(ParamID.NPC_HP_NAME);
                }

                npcName = active.getName();
                if (!hasValidName(npcName) && active != base) {
                    npcName = base.getName();
                }
            }
        }

        Widget nameWidget = client.getWidget(InterfaceID.HpbarHud.CREATURE_NAME);
        String widgetText = nameWidget != null ? nameWidget.getText() : null;

        return resolveBossName(hpName, npcName, widgetText);
    }

    static String resolveBossName(String hpName, String npcName, String widgetText) {
        if (hasValidName(hpName)) {
            return Text.removeTags(hpName).trim();
        }
        if (hasValidName(npcName)) {
            return Text.removeTags(npcName).trim();
        }
        if (hasValidName(widgetText)) {
            return Text.removeTags(widgetText).trim();
        }
        return "";
    }

    /**
     * The game client represents missing NPC names as the literal string "null".
     */
    static boolean hasValidName(String name) {
        if (name == null) {
            return false;
        }
        String cleaned = Text.removeTags(name).trim();
        return !cleaned.isEmpty() && !"null".equalsIgnoreCase(cleaned);
    }

    private void restoreGameBar() {
        // Simplified handling of health bar, removing the complicated hidden children managment system.
        if (!collapsed) {
            return;
        }

        Widget hp = client.getWidget(InterfaceID.HpbarHud.HP);
        if (hp != null) {
            hp.setOriginalWidth(originalWidth);
            hp.setOriginalHeight(originalHeight);
            hp.revalidate();
        }

        collapsed = false;
    }

    @Subscribe
    public void onNpcSpawned(NpcSpawned event) {
        tobBossBar.onNpcSpawned(event.getNpc());
        bossTracker.onNpcSpawned(event.getNpc(), tickCount);
    }

    @Subscribe
    public void onNpcChanged(NpcChanged event) {
        tobBossBar.onNpcChanged(event.getNpc());
    }

    @Subscribe
    public void onNpcDespawned(NpcDespawned event) {
        tobBossBar.onNpcDespawned(event.getNpc());
        bossTracker.onNpcDespawned(event.getNpc(), tickCount);
    }

    @Subscribe
    public void onGameStateChanged(GameStateChanged event) {
        GameState gameState = event.getGameState();
        if (gameState == GameState.LOADING) {
            bossTracker.onSceneLoading();
        } else if (gameState == GameState.LOGGED_IN) {
            bossTracker.onLoggedIn();
        } else if (gameState == GameState.HOPPING || gameState == GameState.LOGIN_SCREEN) {
            tobBossBar.reset();
            bossTracker.reset();
            mainBarColorCache.reset();
            extraBarColorCache.reset();
            state.reset();
            opponentInfoOverride.release();
        }
    }

    @Provides
    BetterBossHealthBarConfig provideConfig(ConfigManager configManager) {
        return configManager.getConfig(BetterBossHealthBarConfig.class);
    }
}
