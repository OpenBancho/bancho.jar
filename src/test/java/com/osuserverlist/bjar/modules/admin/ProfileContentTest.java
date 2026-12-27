package com.osuserverlist.bjar.modules.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.osuserverlist.bjar.models.database.UserEntity;

class ProfileContentTest {

    @Test
    void onlyTheChosenPartsOfThisPlayerGoAway(@TempDir Path assets) throws Exception {
        for (String file : new String[] { "avatars/7.png", "avatars/8.png", "banners/7.png" }) {
            Files.createDirectories(assets.resolve(file).getParent());
            Files.writeString(assets.resolve(file), "picture");
        }

        UserEntity user = new UserEntity();
        user.setId(7);
        user.setCustomBanner("/api/v1/banner/7.png");
        user.setUserpageContent("text");

        // The background was never uploaded, which is no reason to fail.
        ProfileContent.clear(user, EnumSet.of(ProfileContent.AVATAR, ProfileContent.BACKGROUND, ProfileContent.ABOUT),
                assets);

        assertFalse(Files.exists(assets.resolve("avatars/7.png")));
        assertTrue(Files.exists(assets.resolve("avatars/8.png")));
        assertTrue(Files.exists(assets.resolve("banners/7.png")));
        assertNull(user.getUserpageContent());
        assertEquals("/api/v1/banner/7.png", user.getCustomBanner());
    }
}
