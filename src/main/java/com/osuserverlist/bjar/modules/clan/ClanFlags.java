package com.osuserverlist.bjar.modules.clan;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Where the pictures of clans are. The name of a file changes with every upload, because games keep pictures by their address. */
public final class ClanFlags {

    private static final Logger logger = LoggerFactory.getLogger(ClanFlags.class);

    public static final Path FOLDER = Path.of("data", "assets", "clans").toAbsolutePath().normalize();

    /** What stands in the column, followed by the name of the file. */
    public static final String PUBLIC_PREFIX = "/api/v1/clan_flag/";

    public static final String FILE_NAME = "[0-9]{1,10}-[0-9]{1,13}\\.png";

    private ClanFlags() {
    }

    /** Deletes the file behind a value of the column, if there is one. */
    static void delete(String flag) {
        if (flag == null || !flag.startsWith(PUBLIC_PREFIX) || !flag.substring(PUBLIC_PREFIX.length()).matches(FILE_NAME)) {
            return;
        }
        try {
            Files.deleteIfExists(FOLDER.resolve(flag.substring(PUBLIC_PREFIX.length())));
        } catch (IOException e) {
            logger.warn("The old clan picture {} could not be deleted", flag, e);
        }
    }
}
