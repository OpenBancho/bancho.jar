package com.osuserverlist.bjar.modules.calculations;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * The ways to calculate pp. One of them is active on the whole server; staff choose it on the page Performance.
 *
 * <p>The dates are the ones of the osu! news posts about pp changes: a system calculates like osu! did between them.
 * The files of this package with "Pp" in their name are the same in bancho.jar and lazer.jar. Change both.</p>
 */
public enum PpSystem {
    ROSU_2026("rosu_2026", "ROSU_PP", "rosu-pp", "2026.7.3", "2026-07-03", "", true, List.of(0, 1, 2, 3)),
    OSU_NATIVE("osu_native", "OSU_NATIVE", "osu-native", "2025.1029.0", "2025-10-29", "2026-07-03", true, List.of(0, 1, 2, 3)),
    ROSU_2025("rosu_2025", "ROSU_PP_2025", "rosu-pp", "3.1.0", "2025-03-06", "2025-10-29", true, List.of(0, 1, 2, 3)),
    OPPAI("oppai", "OPPAI_NG", "oppai-ng", "4.1.0", "2021-01-14", "2021-07-27", false, List.of(0)),
    WEB_SERVICE("web_service", "WEB_SERVICE", "Web service", "", "", "", false, List.of(0, 1, 2, 3));

    public static final PpSystem DEFAULT = ROSU_2026;

    /** What the database, the API and the events between the servers call it. */
    public final String id;
    /** What {@code PP_CALCULATOR} in .env calls it. {@code ROSU_PP} is always the newest rosu-pp. */
    public final String envName;
    public final String title;
    public final String version;
    public final String matchesFrom;
    /** Empty when osu! still calculates like this. */
    public final String matchesUntil;
    /** Whether the results are the ones of osu! in that time, not only close to them. */
    public final boolean equal;
    /** The game modes it knows, 0 to 3. The others are calculated with the default system. */
    public final List<Integer> modes;

    PpSystem(String id, String envName, String title, String version, String matchesFrom, String matchesUntil, boolean equal,
            List<Integer> modes) {
        this.id = id;
        this.envName = envName;
        this.title = title;
        this.version = version;
        this.matchesFrom = matchesFrom;
        this.matchesUntil = matchesUntil;
        this.equal = equal;
        this.modes = modes;
    }

    /** Every system, the one that is like osu! today first. */
    public static List<PpSystem> newestFirst() {
        return Arrays.stream(values()).sorted(Comparator.comparing((PpSystem system) -> system.matchesFrom).reversed()).toList();
    }

    /** The name with the version: there is more than one rosu-pp. */
    public String label() {
        return version.isEmpty() ? title : title + " " + version;
    }

    /** @return the system with this id, or null */
    public static PpSystem byId(String id) {
        for (PpSystem system : values()) {
            if (system.id.equals(id)) {
                return system;
            }
        }
        return null;
    }

    /** Whether it can run on this computer. */
    public boolean available() {
        return switch (this) {
            case ROSU_2026 -> RosuPp.available();
            case ROSU_2025 -> Rosu2025Pp.available();
            default -> true;
        };
    }

    /** The system that calculates a play of {@code mode} while this one is active. */
    public PpSystem forMode(int mode) {
        PpSystem wanted = modes.contains(mode) ? this : DEFAULT;
        return wanted.available() ? wanted : OSU_NATIVE;
    }

    /**
     * @throws Exception when the beatmap or the play cannot be calculated
     */
    public double calculate(PpPlay play, byte[] map) throws Exception {
        double pp = switch (forMode(play.mode())) {
            case ROSU_2026 -> RosuPp.calculate(play, map);
            case ROSU_2025 -> Rosu2025Pp.calculate(play, map);
            case OPPAI -> OppaiPp.calculate(play, map);
            default -> NativePp.calculate(play, map);
        };
        return Double.isFinite(pp) ? Math.max(0, pp) : 0;
    }
}
