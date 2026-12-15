package com.betterbosshealthbar;

import javax.inject.Inject;
import javax.inject.Singleton;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Actor;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayManager;

/**
 * Temporarily hides RuneLite's Opponent Information overlay while this plugin's boss health bar
 * is displayed, and restores it afterward without mutating the user's Opponent Information config.
 */
@Slf4j
@Singleton
class OpponentInfoOverride {
    private static final String PLUGIN_NAME = "Opponent Information";
    private static final String OVERLAY_NAME = "OpponentInfoOverlay";

    private final OverlayManager overlayManager;

    private boolean hiding;
    private Overlay heldOverlay;
    private Actor heldFor;

    @Inject
    OpponentInfoOverride(OverlayManager overlayManager) {
        this.overlayManager = overlayManager;
    }

    /**
     * Called each frame with whether the override is enabled, whether our bar is currently shown,
     * and the local player's current interacting target. Keeps the Opponent Information box hidden
     * for the bar's target after the fight ends (since Opponent Information lingers on defeated
     * targets) until the player targets someone else.
     */
    void update(boolean enabled, boolean barShown, Actor target) {
        heldFor = nextHeldFor(barShown, target, heldFor);
        setHidden(enabled && (barShown || heldFor != null));
    }

    void release() {
        heldFor = null;
        setHidden(false);
    }

    /**
     * If the user enables or disables Opponent Information while we are holding its overlay, drop
     * our cached reference so we never re-add an overlay for a disabled plugin and will re-hide a
     * freshly enabled one on the next frame if needed.
     */
    void onPluginChanged(Plugin plugin) {
        if (plugin != null && PLUGIN_NAME.equals(plugin.getName())) {
            heldOverlay = null;
            hiding = false;
        }
    }

    static <T> T nextHeldFor(boolean barShown, T target, T heldFor) {
        if (barShown) {
            return target != null ? target : heldFor;
        }
        return (target == null || target == heldFor) ? heldFor : null;
    }

    static boolean isOpponentInfoOverlay(String overlayName, String pluginName) {
        return OVERLAY_NAME.equals(overlayName) && PLUGIN_NAME.equals(pluginName);
    }

    private void setHidden(boolean hide) {
        if (hide == hiding) {
            return;
        }
        hiding = hide;

        if (hide) {
            overlayManager.removeIf(this::captureOverlay);
            if (heldOverlay != null) {
                log.debug("Opponent Information overlay hidden");
            }
        } else if (heldOverlay != null) {
            overlayManager.add(heldOverlay);
            heldOverlay = null;
            log.debug("Opponent Information overlay restored");
        }
    }

    private boolean captureOverlay(Overlay overlay) {
        Plugin plugin = overlay.getPlugin();
        if (heldOverlay != null || !isOpponentInfoOverlay(overlay.getName(), plugin != null ? plugin.getName() : null)) {
            return false;
        }
        heldOverlay = overlay;
        return true;
    }
}
