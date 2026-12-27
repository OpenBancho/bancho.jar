package com.osuserverlist.bjar.modules.calculations;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * A play, as the pp systems need it.
 *
 * @param mode       0 to 3
 * @param mods       the bits of osu!(stable)
 * @param lazerMods  what osu!(lazer) sent, or null for a play in osu!(stable)
 * @param lazer      whether it is a play in osu!(lazer), where slider ends count for the accuracy
 * @param accuracy   0 to 1
 * @param maxCombo   below zero for a full combo
 * @param n300       below zero when only the accuracy is known
 * @param totalScore the score of osu!(stable), or 0
 */
public record PpPlay(int mode, int mods, List<PpMod> lazerMods, boolean lazer, double accuracy, int maxCombo,
        int n300, int n100, int n50, int nmiss, int ngeki, int nkatu, long totalScore) {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String[] ACRONYMS = { "NF", "EZ", "TD", "HD", "HR", "SD", "DT", "RX", "HT", "NC", "FL", "AT", "SO", "AP", "PF",
            "4K", "5K", "6K", "7K", "8K", "FI", "RD", "CN", "TP", "9K", "CO", "1K", "3K", "2K", "SV2", "MR" };

    /** Relax, Autopilot and ScoreV2: osu!(stable) plays with them have rankings of their own and get the pp of the play without them. */
    private static final int LEFT_OUT = 1 << 7 | 1 << 13 | 1 << 29;

    /** A mod with the settings the player changed. */
    public record PpMod(String acronym, Map<String, Object> settings) {

        /** @return the setting as a number, or null */
        public Double number(String name) {
            return settings.get(name) instanceof Number value ? value.doubleValue() : null;
        }
    }

    /** "What would this accuracy give?" for a play nobody made. */
    public static PpPlay withAccuracy(int mode, int mods, double accuracy) {
        return new PpPlay(mode, mods, null, false, accuracy, -1, -1, 0, 0, 0, 0, 0, 0);
    }

    public boolean hasCounts() {
        return n300 >= 0;
    }

    /** The bits without the mods that change nothing here. */
    public int bits() {
        return lazer ? mods : mods & ~LEFT_OUT;
    }

    /** Every mod, with its settings when the play is from osu!(lazer). */
    public List<PpMod> modList() {
        if (lazerMods != null) {
            return lazerMods;
        }
        int bits = bits();
        List<PpMod> list = new ArrayList<>();
        for (int i = 0; i < ACRONYMS.length; i++) {
            // Nightcore comes with the bit of Double Time, Perfect with the one of Sudden Death.
            boolean implied = i == 6 && (bits & 1 << 9) != 0 || i == 5 && (bits & 1 << 14) != 0;
            if ((bits & 1 << i) != 0 && !implied) {
                list.add(new PpMod(ACRONYMS[i], Map.of()));
            }
        }
        return list;
    }

    /** @return the mod, or null when the play has none of these */
    public PpMod mod(String... acronyms) {
        for (PpMod mod : modList()) {
            for (String acronym : acronyms) {
                if (mod.acronym().equals(acronym)) {
                    return mod;
                }
            }
        }
        return null;
    }

    /** Reads the column {@code lazer_mods}. */
    public static List<PpMod> parseMods(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return mods(JSON.readValue(json, new TypeReference<List<Object>>() { }));
        } catch (Exception e) {
            return null;
        }
    }

    /** Takes the mods as osu!(lazer) sends them: names, or objects with an acronym and settings. */
    public static List<PpMod> mods(List<?> sent) {
        if (sent == null) {
            return null;
        }
        List<PpMod> list = new ArrayList<>();
        for (Object item : sent) {
            Object acronym = item instanceof Map<?, ?> mod ? mod.get("acronym") : item;
            if (acronym == null || acronym.toString().isBlank()) {
                continue;
            }
            Map<String, Object> settings = new LinkedHashMap<>();
            if (item instanceof Map<?, ?> mod && mod.get("settings") instanceof Map<?, ?> changed) {
                changed.forEach((name, value) -> settings.put(String.valueOf(name), value));
            }
            list.add(new PpMod(acronym.toString().strip().toUpperCase(Locale.ROOT), settings));
        }
        return list;
    }

    /**
     * How many slider ends an osu!(lazer) play hit. The database does not keep that number, but the accuracy holds it:
     * hits count 300, 100 and 50, a slider end 150 and a slider tick 30.
     *
     * @param ticks how many slider ticks and repeats the beatmap has; a missed one breaks the combo, so nearly all are hit
     */
    int sliderEnds(int objects, int sliders, int ticks) {
        double reached = 300.0 * n300 + 100.0 * n100 + 50.0 * n50 + 30.0 * ticks;
        double possible = 300.0 * objects + 150.0 * sliders + 30.0 * ticks;
        return (int) Math.clamp(Math.round((accuracy * possible - reached) / 150.0), 0, sliders);
    }
}
