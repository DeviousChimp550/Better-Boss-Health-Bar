package com.betterbosshealthbar;

import java.awt.Color;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public class BossNameAndExtraBarTest
{
	@Test
	public void rejectsMissingAndLiteralNullNames()
	{
		assertFalse(BetterBossHealthBarPlugin.hasValidName(null));
		assertFalse(BetterBossHealthBarPlugin.hasValidName(""));
		assertFalse(BetterBossHealthBarPlugin.hasValidName("   "));
		assertFalse(BetterBossHealthBarPlugin.hasValidName("null"));
		assertFalse(BetterBossHealthBarPlugin.hasValidName("NULL"));
		assertFalse(BetterBossHealthBarPlugin.hasValidName("<col=ffffff>null</col>"));
		assertTrue(BetterBossHealthBarPlugin.hasValidName("Bork and the Smorks"));
	}

	@Test
	public void resolvesBossNameAcrossHpParamNpcNameAndWidgetFallback()
	{
		// Prefers NPC_HP_NAME when present
		assertEquals("Bork and the Smorks",
			BetterBossHealthBarPlugin.resolveBossName("Bork and the Smorks", "null", "Other"));

		// Falls back to widget text when NPC definition name is literal "null"
		assertEquals("Bork and the Smorks",
			BetterBossHealthBarPlugin.resolveBossName("", "null", "Bork and the Smorks"));

		// Uses NPC name when valid and strips OSRS color tags
		assertEquals("Ocellus",
			BetterBossHealthBarPlugin.resolveBossName(null, "<col=ff0000>Ocellus</col>", "Widget"));

		// Never returns literal "null" even if all sources are "null"
		assertEquals("", BetterBossHealthBarPlugin.resolveBossName("null", "null", "null"));
	}

	@Test
	public void resolvesGameBarColorsFromWidgets()
	{
		// Unpainted (0) or default boss bar colors return null so theme colors are used
		assertNull(BetterBossHealthBarPlugin.resolveGameBarColors(0, 0, 0));
		assertNull(BetterBossHealthBarPlugin.resolveGameBarColors(
			BetterBossHealthBarPlugin.GAME_DEFAULT_FILL_RGB,
			BetterBossHealthBarPlugin.GAME_DEFAULT_TRAIL_RGB,
			BetterBossHealthBarPlugin.GAME_DEFAULT_TRACK_RGB));

		// Shield/phase or extra bar colors (e.g. cyan/blue) are preserved
		Color[] colors = BetterBossHealthBarPlugin.resolveGameBarColors(0x33AACC, 0x116688, 0x102030);
		assertNotNull(colors);
		assertEquals(new Color(0x33AACC), colors[0]);
		assertEquals(new Color(0x116688), colors[1]);
		assertEquals(new Color(0x102030), colors[2]);

		// Missing trail color falls back to null while preserving fill and track
		Color[] noTrail = BetterBossHealthBarPlugin.resolveGameBarColors(0xFFAA00, 0, 0x221100);
		assertNotNull(noTrail);
		assertEquals(new Color(0xFFAA00), noTrail[0]);
		assertNull(noTrail[1]);
		assertEquals(new Color(0x221100), noTrail[2]);
	}

	@Test
	public void extraBarHeightScalesProportionallyWithMinimumFloor()
	{
		assertEquals(3, BetterBossHealthBarOverlay.extraBarHeight(2));
		assertEquals(3, BetterBossHealthBarOverlay.extraBarHeight(8));
		assertEquals(5, BetterBossHealthBarOverlay.extraBarHeight(14));
		assertEquals(12, BetterBossHealthBarOverlay.extraBarHeight(36));
	}
}
