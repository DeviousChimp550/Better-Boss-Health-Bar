package com.betterbosshealthbar;

import java.awt.Color;
import lombok.Getter;

/**
 * Tracks the true boss health and the animated values drawn by the overlay.
 * All values are fractions of max health, 0-1. Accessed only from the client thread.
 */
class HealthBarState {
    static final int NO_TARGET_ID = -1;
    private static final double SNAP_EPSILON = 0.0005;
    // Largest frame step, so a stall does not make the bar jump
    private static final double MAX_FRAME_SECONDS = 0.1;
    private static final double FADE_SECONDS = 1;

    @Getter
    private boolean active;
    @Getter
    private String name = "";
    @Getter
    private int currentHp;
    @Getter
    private int maxHp;
    @Getter
    private boolean maxHpKnown = true;
    private int targetId = NO_TARGET_ID;

    @Getter
    private Color fillColor;
    @Getter
    private Color bufferColor;
    @Getter
    private Color backgroundColor;

    /**
     * True health fraction reported by the game.
     */
    @Getter
    private double target;
    /**
     * Animated health fraction.
     */
    @Getter
    private double fill;
    /**
     * Animated damage buffer fraction, always >= fill.
     */
    @Getter
    private double buffer;

    @Getter
    private double visibility;

    @Getter
    private boolean extraActive;
    @Getter
    private int extraCurrent;
    @Getter
    private int extraMax;
    @Getter
    private double extraTarget;
    @Getter
    private double extraFill;
    @Getter
    private double extraBuffer;
    @Getter
    private Color extraFillColor;
    @Getter
    private Color extraBufferColor;
    @Getter
    private Color extraBackgroundColor;

    private int bufferReleaseTick;
    private int extraBufferReleaseTick;
    private long flashStartNanos;
    private long lastFrameNanos;

    void reset() {
        active = false;
        name = "";
        currentHp = 0;
        maxHp = 0;
        maxHpKnown = true;
        targetId = NO_TARGET_ID;
        flashStartNanos = 0;
        lastFrameNanos = 0;
        visibility = 0;
        clearBarColors();
        clearExtraBar();
    }

    /**
     * Feed the latest health values from the game. Called every client tick.
     */
    void update(String name, int current, int max, int tick, long nowNanos, int bufferDelayTicks) {
        update(name, current, max, true, NO_TARGET_ID, tick, nowNanos, bufferDelayTicks);
    }

    void update(String name, int current, int max, boolean maxHpKnown, int tick, long nowNanos, int bufferDelayTicks) {
        update(name, current, max, maxHpKnown, NO_TARGET_ID, tick, nowNanos, bufferDelayTicks);
    }

    void update(String name, int current, int max, boolean maxHpKnown, int targetId,
                int tick, long nowNanos, int bufferDelayTicks) {
        if (max <= 0) {
            return;
        }

        double fraction = clamp(current / (double) max);

        if (!active || !this.name.equals(name) || this.targetId != targetId) {
            // New target: start from its current health without animating
            active = true;
            this.name = name;
            this.targetId = targetId;
            target = fill = buffer = fraction;
            flashStartNanos = 0;
            bufferReleaseTick = tick;
            clearBarColors();
            clearExtraBar();
        } else if (current != currentHp || max != maxHp) {
            if (fraction < target) {
                flashStartNanos = nowNanos;
                bufferReleaseTick = tick + bufferDelayTicks;
            }
            target = fraction;
        }

        currentHp = current;
        maxHp = max;
        this.maxHpKnown = maxHpKnown;
    }

    /**
     * Feed the latest values for the game's secondary bar (e.g., TFA boss charge bars).
     */
    void updateExtraBar(int current, int max, int tick, int bufferDelayTicks) {
        if (max <= 0) {
            clearExtraBar();
            return;
        }

        double fraction = clamp(current / (double) max);
        if (!extraActive) {
            extraActive = true;
            extraTarget = extraFill = extraBuffer = fraction;
            extraBufferReleaseTick = tick;
        } else if (current != extraCurrent || max != extraMax) {
            if (fraction < extraTarget) {
                extraBufferReleaseTick = tick + bufferDelayTicks;
            }
            extraTarget = fraction;
        }

        extraCurrent = current;
        extraMax = max;
    }

    void setBarColors(Color fillColor, Color bufferColor, Color backgroundColor) {
        this.fillColor = fillColor;
        this.bufferColor = bufferColor;
        this.backgroundColor = backgroundColor;
    }

    void clearBarColors() {
        fillColor = null;
        bufferColor = null;
        backgroundColor = null;
    }

    void setExtraBarColors(Color fillColor, Color bufferColor, Color backgroundColor) {
        this.extraFillColor = fillColor;
        this.extraBufferColor = bufferColor;
        this.extraBackgroundColor = backgroundColor;
    }

    void clearExtraBar() {
        extraActive = false;
        extraCurrent = 0;
        extraMax = 0;
        extraTarget = 0;
        extraFill = 0;
        extraBuffer = 0;
        extraBufferReleaseTick = 0;
        extraFillColor = null;
        extraBufferColor = null;
        extraBackgroundColor = null;
    }

    /**
     * Step the animation. Called once per rendered frame.
     */
    void animate(long nowNanos, int tick, int fillSpeed, int bufferSpeed, int bufferDelayTicks) {
        double dt = lastFrameNanos == 0 ? 0 : Math.min((nowNanos - lastFrameNanos) / 1e9, MAX_FRAME_SECONDS);
        lastFrameNanos = nowNanos;

        fill = approach(fill, target, fillSpeed, dt);

        if (bufferDelayTicks <= 0 || buffer < fill) {
            buffer = fill;
        } else if (tick >= bufferReleaseTick) {
            buffer = approach(buffer, fill, bufferSpeed, dt);
        }

        if (extraActive) {
            extraFill = approach(extraFill, extraTarget, fillSpeed, dt);
            if (bufferDelayTicks <= 0 || extraBuffer < extraFill) {
                extraBuffer = extraFill;
            } else if (tick >= extraBufferReleaseTick) {
                extraBuffer = approach(extraBuffer, extraFill, bufferSpeed, dt);
            }
        }

        // Handles health bar fading in and out on encounter start / end.
        double step = dt / FADE_SECONDS;
        visibility = active ? Math.min(1, visibility + step) : Math.max(0, visibility - step);
    }

    /**
     * @return flash strength from 1 (just hit) fading to 0
     */
    float flashAlpha(long nowNanos, int durationMs) {
        if (durationMs <= 0 || flashStartNanos == 0) {
            return 0f;
        }

        double t = (nowNanos - flashStartNanos) / 1e6 / durationMs;
        if (t >= 1) {
            flashStartNanos = 0;
            return 0f;
        }
        double remaining = 1 - t;
        return (float) (remaining * remaining);
    }

    /**
     * Exponential ease toward the target. Speed 0 snaps instantly.
     */
    private static double approach(double value, double target, int speed, double dt) {
        if (speed <= 0 || Math.abs(target - value) < SNAP_EPSILON) {
            return target;
        }
        return value + (target - value) * (1 - Math.exp(-speed * dt));
    }

    private static double clamp(double value) {
        return Math.max(0, Math.min(1, value));
    }

    // Helper function that keeps a buffer persistent for preview purposes.
    void previewBuffer() {
        buffer = 0.6;
    }

    void deactivate()
    {
        active = false;
    }

    boolean isVisible()
    {
        return visibility > 0;
    }
}
