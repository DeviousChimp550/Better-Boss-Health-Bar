package com.betterbosshealthbar;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public class OpponentInfoOverrideTest
{
	@Test
	public void matchesOnlyOpponentInformationOverlay()
	{
		assertTrue(OpponentInfoOverride.isOpponentInfoOverlay("OpponentInfoOverlay", "Opponent Information"));
		assertFalse(OpponentInfoOverride.isOpponentInfoOverlay("OpponentInfoOverlay", "Some Other Plugin"));
		assertFalse(OpponentInfoOverride.isOpponentInfoOverlay("PlayerComparisonOverlay", "Opponent Information"));
		assertFalse(OpponentInfoOverride.isOpponentInfoOverlay("OpponentInfoOverlay", null));
	}

	@Test
	public void keepsOverlayHiddenForDefeatedTargetUntilPlayerSwitchesTarget()
	{
		String boss = "boss";
		String goblin = "goblin";

		assertSame(boss, OpponentInfoOverride.nextHeldFor(true, boss, null));
		assertSame(boss, OpponentInfoOverride.nextHeldFor(true, null, boss));
		assertSame(boss, OpponentInfoOverride.nextHeldFor(false, null, boss));
		assertSame(boss, OpponentInfoOverride.nextHeldFor(false, boss, boss));
		assertNull(OpponentInfoOverride.nextHeldFor(false, goblin, boss));
		assertNull(OpponentInfoOverride.nextHeldFor(false, null, null));
	}
}
