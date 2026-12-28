package com.osuserverlist.bjar.modules.admin;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;

import com.osuserverlist.bjar.models.database.UserEntity;

/** The parts of a profile a player fills in, and that staff may have to take down. */
public enum ProfileContent {

    AVATAR("avatars", ".png"),
    BANNER("banners", ".png"),
    BACKGROUND("backgrounds", ".jpg"),
    BADGE("badges", ".png"),
    ABOUT(null, null);

    private final String folder;
    private final String extension;

    ProfileContent(String folder, String extension) {
        this.folder = folder;
        this.extension = extension;
    }

    /** Deletes every picture this account has uploaded. */
    public static void deleteFiles(int userId, Path assets) throws IOException {
        for (ProfileContent part : values()) {
            part.deleteFile(userId, assets);
        }
    }

    private void deleteFile(int userId, Path assets) throws IOException {
        if (folder != null) {
            Files.deleteIfExists(assets.resolve(folder).resolve(userId + extension));
        }
    }

    /**
     * Empties these parts of the account, which is not saved here, and deletes the uploaded files: their addresses
     * stay reachable for as long as the files exist.
     */
    static void clear(UserEntity user, Collection<ProfileContent> parts, Path assets) throws IOException {
        for (ProfileContent part : parts) {
            switch (part) {
                case AVATAR -> { }
                case BANNER -> user.setCustomBanner(null);
                case BACKGROUND -> user.setCustomBackground(null);
                case BADGE -> {
                    user.setCustomBadgeName(null);
                    user.setCustomBadgeIcon(null);
                }
                case ABOUT -> {
                    user.setUserpageContent(null);
                    user.setLocation("");
                    user.setInterests("");
                    user.setOccupation("");
                    user.setTwitter("");
                    user.setDiscord("");
                    user.setWebsite("");
                }
            }

            part.deleteFile(user.getId(), assets);
        }
    }
}
