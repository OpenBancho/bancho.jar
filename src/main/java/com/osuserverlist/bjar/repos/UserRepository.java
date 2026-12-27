package com.osuserverlist.bjar.repos;

import java.util.List;

import com.osuserverlist.bjar.models.database.UserEntity;
import com.osuserverlist.bjar.modules.account.RegistrationService;

import io.ebean.DB;

public final class UserRepository {

    public static UserEntity findById(int id) {
        return DB.find(UserEntity.class, id);
    }

    /** Capitals do not matter, and "_" may stand for a space, as everywhere in osu!. */
    public static UserEntity findByName(String name) {
        return DB.find(UserEntity.class)
                .where()
                .eq("safeName", RegistrationService.safeNameOf(name))
                .findOne();
    }

    public static UserEntity findByEmail(String email) {
        return DB.find(UserEntity.class)
                .where()
                .eq("email", email)
                .findOne();
    }

    /** By the safe name, which has to be unique: "a b" and "a_b" are the same player. */
    public static UserEntity findByNameOrEmail(String name, String email) {
        List<UserEntity> matches = DB.find(UserEntity.class)
                .where()
                .or()
                    .eq("safeName", RegistrationService.safeNameOf(name))
                    .eq("email", email)
                .endOr()
                .setMaxRows(1)
                .findList();
        return matches.isEmpty() ? null : matches.get(0);
    }

    public static List<UserEntity> findAll() {
        return DB.find(UserEntity.class).findList();
    }

    public static UserEntity create(String name,
                                    String safeName,
                                    String email,
                                    String passwordHash) {

        UserEntity user = new UserEntity();

        user.setName(name);
        user.setSafeName(safeName);
        user.setEmail(email);
        user.setPasswordHash(passwordHash);
        user.setCreationTime((int) (System.currentTimeMillis() / 1000));

        DB.save(user);

        return user;
    }

    public static void save(UserEntity user) {
        DB.save(user);
    }

    public static void delete(UserEntity user) {
        DB.delete(user);
    }

    public static boolean exists(int id) {
        return DB.find(UserEntity.class)
                .where()
                .idEq(id)
                .exists();
    }

    public static long count() {
        return DB.find(UserEntity.class)
                .findCount();
    }

    /**
     * How many accounts the public side is allowed to count.
     *
     * <p>A restriction takes the account out of the total too, so the number on
     * the front page and the players who can actually be found agree.
     */
    public static long countPublic() {
        return DB.find(UserEntity.class)
                .where()
                .raw("priv & 3 = 3")
                .findCount();
    }
}
