package com.osuserverlist.bjar.modules.multiplayer;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.osuserverlist.bjar.models.osu.Mods;

/**
 * The place of a beatmap in a map pool, like NM1, HD2, HDDT1, FM3 or TB1.
 *
 * @param group    the letters, which say the mods; NM, FM (everybody chooses) and TB (the tiebreaker, also free) are not mods
 * @param number   from 1
 * @param mods     what the match is set to
 * @param freemod  whether players choose their own mods on top
 */
public record Pick(String group, int number, int mods, boolean freemod) {

    private static final Pattern FORM = Pattern.compile("([A-Z]{2,8})(\\d{1,2})");
    private static final List<String> ORDER = List.of("NM", "HD", "HR", "DT", "NC", "HDHR", "HDDT", "EZ", "FL", "FM");

    /** Pools are shown this way: the usual groups first, unusual ones after them, and the tiebreaker last. */
    public static final Comparator<Pick> SORTING = Comparator.comparingInt(Pick::place).thenComparing(Pick::group).thenComparingInt(Pick::number);

    /** @return null when this is no pick */
    public static Pick parse(String text) {
        Matcher form = FORM.matcher(text == null ? "" : text.strip().toUpperCase(Locale.ROOT));
        if (!form.matches() || Integer.parseInt(form.group(2)) == 0) {
            return null;
        }
        String group = form.group(1);
        int number = Integer.parseInt(form.group(2));
        if (group.equals("NM")) {
            return new Pick(group, number, 0, false);
        }
        if (group.equals("FM") || group.equals("TB")) {
            return new Pick(group, number, 0, true);
        }
        if (group.length() % 2 != 0) {
            return null;
        }
        int mods = 0;
        for (int i = 0; i < group.length(); i += 2) {
            try {
                mods |= Mods.fromAbbreviation(group.substring(i, i + 2)).getValue();
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
        return mods == 0 ? null : new Pick(group, number, mods, false);
    }

    /** A pick of a pool from another server software, which only kept the mods. */
    public static Pick of(int mods, int number) {
        String group = String.join("", Mods.convertMods(mods));
        Pick pick = parse((group.isEmpty() ? "NM" : group) + number);
        return pick != null ? pick : new Pick(group.isEmpty() ? "NM" : group, number, mods, false);
    }

    private int place() {
        return group.equals("TB") ? Integer.MAX_VALUE : ORDER.contains(group) ? ORDER.indexOf(group) : ORDER.size();
    }

    @Override
    public String toString() {
        return group + number;
    }
}
