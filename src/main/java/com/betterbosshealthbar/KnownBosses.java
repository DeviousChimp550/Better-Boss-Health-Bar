package com.betterbosshealthbar;

import java.util.Locale;
import java.util.Set;
import net.runelite.client.util.Text;

/**
 * Curated list of legacy OSRS bosses that do not provide a native {@code HpbarHud} or
 * {@code TobHud} boss bar. Bosses with a native {@code HpbarHud} or Theatre of Blood raid bar
 * are handled automatically by the plugin without needing to be listed here. Matched by
 * tag-stripped lowercase name so all forms/NPC IDs match automatically.
 */
final class KnownBosses {
    private static final Set<String> BOSSES = Set.of(
            // God Wars Dungeon
            "general graardor",
            "k'ril tsutsaroth",
            "commander zilyana",
            "kree'arra",

            // Wilderness (classic non-HUD bosses)
            "chaos elemental",
            "chaos fanatic",
            "crazy archaeologist",
            "scorpia",
            "king black dragon",

            // Slayer bosses (classic non-HUD)
            "abyssal sire",
            "kraken",
            "cerberus",
            "thermonuclear smoke devil",

            // World / solo / group bosses (classic non-HUD)
            "zulrah",
            "giant mole",
            "kalphite queen",
            "dagannoth rex", "dagannoth prime", "dagannoth supreme",
            "corporeal beast",
            "sarachnis",
            "skotizo",
            "obor",
            "bryophyta",
            "hespori",
            "deranged archaeologist",
            "the mimic",

            // Barrows
            "ahrim the blighted", "dharok the wretched", "guthan the infested",
            "karil the tainted", "torag the corrupted", "verac the defiled",

            // Fight Caves / Inferno / TzHaar challenges (non-HUD)
            "tztok-jad",
            "jaltok-jad",

            // Chambers of Xeric
            "great olm", "great olm (left claw)", "great olm (right claw)",
            "tekton", "tekton (enraged)",
            "vasa nistirio",
            "vespula",
            "muttadile",
            "vanguard",
            "ice demon"
    );

    private KnownBosses() {
    }

    static boolean contains(String name) {
        String normalized = normalize(name);
        return normalized != null && BOSSES.contains(normalized);
    }

    static String normalize(String name) {
        if (name == null) {
            return null;
        }
        String cleaned = Text.removeTags(name).trim();
        return cleaned.isEmpty() ? null : cleaned.toLowerCase(Locale.ROOT);
    }
}
