package com.osuserverlist.bjar.repos;

import java.time.LocalDateTime;
import java.util.List;

import com.osuserverlist.bjar.models.database.IngameLoginEntity;
import com.osuserverlist.bjar.models.database.UserEntity;

import io.ebean.DB;

public final class IngameLoginRepository {

    public static void log(UserEntity user,
                           String ip,
                           String osuVer,
                           String osuStream) {

        IngameLoginEntity login = new IngameLoginEntity();

        login.setUser(user);
        login.setIp(ip);
        login.setOsuVer(osuVer);
        login.setOsuStream(osuStream);
        login.setDateTime(LocalDateTime.now());

        DB.save(login);
    }

    public static List<IngameLoginEntity> recent(int userId, int limit) {
        return DB.find(IngameLoginEntity.class)
                .where()
                .eq("user.id", userId)
                .orderBy("id desc")
                .setMaxRows(limit)
                .findList();
    }

    public static List<IngameLoginEntity> findByUser(UserEntity user) {
        return DB.find(IngameLoginEntity.class)
                .where()
                .eq("user", user)
                .orderBy("dateTime desc")
                .findList();
    }

    /** Whether the player has been online from this address before. */
    public static boolean isKnownAddress(String safeName, String ip) {
        return DB.find(IngameLoginEntity.class)
                .where()
                .eq("user.safeName", safeName)
                .eq("ip", ip)
                .exists();
    }
}
