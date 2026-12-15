package com.betterbosshealthbar;

import java.awt.Color;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public class HealthBarStateTest
{
	private static final long FRAME = 20_000_000L;

	@Test
	public void newBossSnapsWithoutAnimating()
	{
		HealthBarState state = new HealthBarState();
		state.update("Boss", 50, 100, 0, FRAME, 2);
		state.animate(FRAME, 0, 10, 10, 2);

		assertEquals(0.5, state.getFill(), 1e-9);
		assertEquals(0.5, state.getBuffer(), 1e-9);
		assertEquals(0f, state.flashAlpha(FRAME, 200), 0f);
	}

	@Test
	public void bufferHoldsForDelayThenDrains()
	{
		HealthBarState state = new HealthBarState();
		long now = FRAME;
		state.update("Boss", 100, 100, 0, now, 2);
		state.animate(now, 0, 10, 10, 2);

		state.update("Boss", 60, 100, 0, now, 2);
		assertTrue(state.flashAlpha(now, 200) > 0.99f);

		// Frames within the delay: fill moves, buffer stays
		for (int i = 0; i < 100; i++)
		{
			now += FRAME;
			state.animate(now, 1, 10, 10, 2);
		}
		assertEquals(0.6, state.getFill(), 1e-3);
		assertEquals(1.0, state.getBuffer(), 1e-9);

		// Delay has passed: buffer drains to the fill
		for (int i = 0; i < 100; i++)
		{
			now += FRAME;
			state.animate(now, 2, 10, 10, 2);
		}
		assertEquals(0.6, state.getBuffer(), 1e-3);
	}

	@Test
	public void zeroSpeedSnapsAndZeroDelayDisablesBuffer()
	{
		HealthBarState state = new HealthBarState();
		state.update("Boss", 100, 100, 0, FRAME, 0);
		state.update("Boss", 30, 100, 0, FRAME, 0);
		state.animate(FRAME * 2, 0, 0, 10, 0);

		assertEquals(0.3, state.getFill(), 1e-9);
		assertEquals(0.3, state.getBuffer(), 1e-9);
		assertEquals(0f, state.flashAlpha(FRAME, 0), 0f);
	}

	@Test
	public void extraBarSnapsInitiallyAndAnimatesChargeAndDrain()
	{
		HealthBarState state = new HealthBarState();
		long now = FRAME;
		state.update("Ocellus", 1000, 1000, 0, now, 2);
		state.updateExtraBar(25, 100, 0, 2);
		state.animate(now, 0, 10, 10, 2);

		assertTrue(state.isExtraActive());
		assertEquals(0.25, state.getExtraFill(), 1e-9);
		assertEquals(0.25, state.getExtraBuffer(), 1e-9);

		// Charging upward: fill approaches target and buffer follows immediately
		state.updateExtraBar(75, 100, 1, 2);
		for (int i = 0; i < 100; i++)
		{
			now += FRAME;
			state.animate(now, 1, 10, 10, 2);
		}
		assertEquals(0.75, state.getExtraFill(), 1e-3);
		assertEquals(state.getExtraFill(), state.getExtraBuffer(), 1e-9);

		// Draining downward: buffer holds during delay, then drains
		state.updateExtraBar(20, 100, 2, 2);
		for (int i = 0; i < 100; i++)
		{
			now += FRAME;
			state.animate(now, 3, 10, 10, 2);
		}
		assertEquals(0.2, state.getExtraFill(), 1e-3);
		assertEquals(0.75, state.getExtraBuffer(), 1e-3);

		for (int i = 0; i < 100; i++)
		{
			now += FRAME;
			state.animate(now, 4, 10, 10, 2);
		}
		assertEquals(0.2, state.getExtraBuffer(), 1e-3);
	}

	@Test
	public void extraBarClearsOnBossSwitchAndSurvivesFadeOutUntilReset()
	{
		HealthBarState state = new HealthBarState();
		state.update("Ocellus", 500, 1000, 0, FRAME, 2);
		state.updateExtraBar(50, 100, 0, 2);
		assertTrue(state.isExtraActive());

		// Deactivating for fade-out preserves the extra bar so both bars fade out together
		state.deactivate();
		assertTrue(state.isExtraActive());

		// Switching to a new boss clears the previous boss's extra bar
		state.update("Yama", 1500, 1500, 1, FRAME * 2, 2);
		assertFalse(state.isExtraActive());

		// Invalid max clears the extra bar
		state.updateExtraBar(50, 100, 2, 2);
		assertTrue(state.isExtraActive());
		state.updateExtraBar(0, 0, 3, 2);
		assertFalse(state.isExtraActive());
	}

	@Test
	public void mainBarColorsSurviveFadeOutAndClearOnBossSwitchOrReset()
	{
		Color fill = new Color(0x00B4A0);
		Color buffer = new Color(0x00786A);
		Color background = new Color(0x0A2422);

		HealthBarState state = new HealthBarState();
		state.update("Phantom Muspah", 850, 850, 0, FRAME, 2);
		state.setBarColors(fill, buffer, background);
		assertEquals(fill, state.getFillColor());
		assertEquals(buffer, state.getBufferColor());
		assertEquals(background, state.getBackgroundColor());

		// Deactivating for fade-out preserves the last phase/shield color
		state.deactivate();
		assertEquals(fill, state.getFillColor());
		assertEquals(buffer, state.getBufferColor());
		assertEquals(background, state.getBackgroundColor());

		// Switching to a new boss clears previous phase/shield colors
		state.update("Yama", 1500, 1500, 1, FRAME * 2, 2);
		assertNull(state.getFillColor());
		assertNull(state.getBufferColor());
		assertNull(state.getBackgroundColor());

		// Reset clears phase/shield colors
		state.setBarColors(fill, buffer, background);
		state.reset();
		assertNull(state.getFillColor());
		assertNull(state.getBufferColor());
		assertNull(state.getBackgroundColor());
	}

	@Test
	public void switchingBetweenSameNamedTargetsSnapsWithoutHitFlash()
	{
		HealthBarState state = new HealthBarState();
		long now = FRAME;
		state.update("Goblin", 5, 5, true, 101, 0, now, 2);
		state.animate(now, 0, 10, 10, 2);

		// Switching to a different NPC instance with the same name at lower HP snaps cleanly
		now += FRAME;
		state.update("Goblin", 2, 5, true, 202, 1, now, 2);
		assertEquals(0.4, state.getFill(), 1e-9);
		assertEquals(0.4, state.getBuffer(), 1e-9);
		assertEquals(0f, state.flashAlpha(now, 200), 0f);

		// Same NPC taking damage still triggers hit flash and damage buffer
		now += FRAME;
		state.update("Goblin", 1, 5, true, 202, 2, now, 2);
		assertTrue(state.flashAlpha(now, 200) > 0.99f);
		assertEquals(0.4, state.getBuffer(), 1e-9);

		// Invalid max <= 0 is ignored without corrupting state
		state.update("Goblin", 0, 0, true, 202, 3, now + FRAME, 2);
		assertEquals(5, state.getMaxHp());
		assertEquals(0.2, state.getTarget(), 1e-9);
	}
}
