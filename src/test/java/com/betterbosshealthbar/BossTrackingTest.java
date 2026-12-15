package com.betterbosshealthbar;

import net.runelite.api.HitsplatID;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public class BossTrackingTest
{
	@Test
	public void knownBossesMatchesLegacyNonHudBossesAndExcludesSpecialOrNativeHudBosses()
	{
		assertTrue(KnownBosses.contains("Zulrah"));
		assertTrue(KnownBosses.contains("Giant Mole"));
		assertTrue(KnownBosses.contains("Corporeal Beast"));
		assertTrue(KnownBosses.contains("General Graardor"));
		assertTrue(KnownBosses.contains("Dagannoth Rex"));
		assertTrue(KnownBosses.contains("Dharok the Wretched"));
		assertTrue(KnownBosses.contains("Great Olm (Left claw)"));
		assertTrue(KnownBosses.contains("Great Olm (Right claw)"));
		assertTrue(KnownBosses.contains("Tekton (enraged)"));
		assertTrue(KnownBosses.contains("<col=ff0000>K'ril Tsutsaroth</col>"));
		assertTrue(KnownBosses.contains("  tztok-jad "));
		assertTrue(KnownBosses.contains("JalTok-Jad"));

		// Special custom HUDs (ToB, Zalcano) and native HpbarHud bosses are excluded
		assertFalse(KnownBosses.contains("Verzik Vitur"));
		assertFalse(KnownBosses.contains("The Maiden of Sugadinti"));
		assertFalse(KnownBosses.contains("Zalcano"));
		assertFalse(KnownBosses.contains("Yama"));
		assertFalse(KnownBosses.contains("Vorkath"));

		// Non-bosses and generic names are excluded
		assertFalse(KnownBosses.contains(null));
		assertFalse(KnownBosses.contains(""));
		assertFalse(KnownBosses.contains("   "));
		assertFalse(KnownBosses.contains("Goblin"));
		assertFalse(KnownBosses.contains("Guardian"));
		assertFalse(KnownBosses.contains("Sergeant Strongstack"));
		assertFalse(KnownBosses.contains("Snakeling"));
	}

	@Test
	public void targetPriorityAlwaysPrefersBossesOverRegularTargets()
	{
		assertEquals(BossTracker.PRIORITY_BOSS, BossTracker.targetPriority(true, false));
		assertEquals(BossTracker.PRIORITY_BOSS, BossTracker.targetPriority(true, true));
		assertEquals(BossTracker.PRIORITY_NONE, BossTracker.targetPriority(false, false));
		assertEquals(BossTracker.PRIORITY_TARGET, BossTracker.targetPriority(false, true));

		// Living boss is never replaced by a regular target/minion
		assertFalse(BossTracker.shouldSwitchTarget(BossTracker.PRIORITY_TARGET, BossTracker.PRIORITY_BOSS, true));
		// Once the boss is dead, a regular target can take over
		assertTrue(BossTracker.shouldSwitchTarget(BossTracker.PRIORITY_TARGET, BossTracker.PRIORITY_BOSS, false));
		// A boss always replaces a regular target, and bosses can switch between each other
		assertTrue(BossTracker.shouldSwitchTarget(BossTracker.PRIORITY_BOSS, BossTracker.PRIORITY_TARGET, true));
		assertTrue(BossTracker.shouldSwitchTarget(BossTracker.PRIORITY_BOSS, BossTracker.PRIORITY_BOSS, true));
		// Regular targets can switch between each other
		assertTrue(BossTracker.shouldSwitchTarget(BossTracker.PRIORITY_TARGET, BossTracker.PRIORITY_TARGET, true));
		// Non-trackable targets never switch
		assertFalse(BossTracker.shouldSwitchTarget(BossTracker.PRIORITY_NONE, BossTracker.PRIORITY_TARGET, false));
	}

	@Test
	public void bossMemoryRemembersExpiresAndInvalidatesReusedIndex()
	{
		BossMemory memory = new BossMemory();
		memory.remember(42, "giant mole", 100, 120, 200, true);

		assertNull(memory.find(43, "giant mole", 101));
		BossMemory.Entry found = memory.find(42, "giant mole", 101);
		assertNotNull(found);
		assertEquals(120, found.lastHp);
		assertEquals(200, found.maxHp);
		assertTrue(found.maxHpKnown);

		// Different NPC reusing the same index invalidates the stored entry
		assertNull(memory.find(42, "goblin", 102));
		assertNull(memory.find(42, "giant mole", 103));
		assertEquals(0, memory.size());

		// Expiry after FORGET_TICKS
		memory.remember(7, "corporeal beast", 500, 1500, 2000, true);
		assertNotNull(memory.find(7, "corporeal beast", 500 + BossMemory.FORGET_TICKS));
		assertNull(memory.find(7, "corporeal beast", 501 + BossMemory.FORGET_TICKS));
		assertEquals(0, memory.size());
	}

	@Test
	public void bossMemoryEvictsOldestAndChecksDistanceAndHoldWindow()
	{
		BossMemory memory = new BossMemory();
		for (int i = 0; i <= BossMemory.MAX_ENTRIES; i++)
		{
			memory.remember(i, "giant mole", 100 + i, 100, 200, true);
		}
		assertEquals(BossMemory.MAX_ENTRIES, memory.size());
		assertFalse(memory.contains(0));
		assertTrue(memory.contains(1));
		assertTrue(memory.contains(BossMemory.MAX_ENTRIES));

		BossMemory.Entry taken = memory.take(1, "giant mole", 200);
		assertNotNull(taken);
		assertNull(memory.find(1, "giant mole", 201));

		assertFalse(BossMemory.isOutOfSight(false, 14));
		assertTrue(BossMemory.isOutOfSight(false, 15));
		assertFalse(BossMemory.isOutOfSight(true, 20));
		assertEquals(15, BossMemory.tileDistance(100, 100, 85, 105));

		assertTrue(BossMemory.isHeld(100, 100 + BossMemory.HOLD_TICKS));
		assertFalse(BossMemory.isHeld(100, 101 + BossMemory.HOLD_TICKS));
	}

	@Test
	public void estimatesOverheadHealthWithMidpointFormula()
	{
		assertEquals(0, BossTracker.estimateHealth(0, 30, 500));
		assertEquals(500, BossTracker.estimateHealth(30, 30, 500));
		assertEquals(9, BossTracker.estimateHealth(1, 30, 500));
		// Scale 1 only reports alive (1..max), so midpoint of [1, 200] is 101
		assertEquals(101, BossTracker.estimateHealth(1, 1, 200));

		int mid = BossTracker.estimateHealth(15, 30, 200);
		assertTrue("Expected midpoint near half HP, got " + mid, mid >= 95 && mid <= 105);
	}

	@Test
	public void distinguishesCombatHitsFromPassiveDamage()
	{
		assertTrue(BossTracker.isCombatHit(HitsplatID.DAMAGE_ME));
		assertTrue(BossTracker.isCombatHit(HitsplatID.BLOCK_ME));
		assertTrue(BossTracker.isCombatHit(HitsplatID.DAMAGE_OTHER));
		assertTrue(BossTracker.isCombatHit(HitsplatID.DAMAGE_MAX_ME));

		assertFalse(BossTracker.isCombatHit(HitsplatID.POISON));
		assertFalse(BossTracker.isCombatHit(HitsplatID.VENOM));
		assertFalse(BossTracker.isCombatHit(HitsplatID.HEAL));
	}

	@Test
	public void tobBossBarRequiresRaidMembershipBossProgressAndWidget()
	{
		// Inside raid (2) or spectating (3) with boss health progress (1) and widget present
		assertTrue(TobBossBar.isLiveState(TobBossBar.PARTY_INSIDE, TobBossBar.PROGRESS_BOSS_HEALTH, true));
		assertTrue(TobBossBar.isLiveState(3, TobBossBar.PROGRESS_BOSS_HEALTH, true));

		// Leftover varbits outside the raid (party status 0 or 1) are ignored
		assertFalse(TobBossBar.isLiveState(0, TobBossBar.PROGRESS_BOSS_HEALTH, true));
		assertFalse(TobBossBar.isLiveState(1, TobBossBar.PROGRESS_BOSS_HEALTH, true));

		// Room progress bars (not boss health) or missing widget are ignored
		assertFalse(TobBossBar.isLiveState(TobBossBar.PARTY_INSIDE, TobBossBar.PROGRESS_NONE, true));
		assertFalse(TobBossBar.isLiveState(TobBossBar.PARTY_INSIDE, 2, true));
		assertFalse(TobBossBar.isLiveState(TobBossBar.PARTY_INSIDE, TobBossBar.PROGRESS_BOSS_HEALTH, false));

		// Clamps ToB progress values into [0, max]
		assertEquals(0, TobBossBar.clampHealth(-5, 1000));
		assertEquals(753, TobBossBar.clampHealth(753, 1000));
		assertEquals(1000, TobBossBar.clampHealth(1200, 1000));
	}
}
