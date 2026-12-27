package com.osuserverlist.bjar.modules.account;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

import io.ebean.DB;
import io.ebean.SqlRow;

/**
 * Single-use 2FA recovery codes stored as SHA-256 hashes in {@code user_2fa_backup_codes}.
 */
public final class BackupCodeService {

    public static final int CODE_COUNT = 8;
    public static final int CODE_LENGTH = 8;
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"; // unambiguous chars
    private static final SecureRandom RANDOM = new SecureRandom();

    private BackupCodeService() {
    }

    /** Strips whitespace/dashes and uppercases for comparison. */
    public static String normalize(String code) {
        if (code == null) {
            return "";
        }
        return code.replace("-", "").replace(" ", "").trim().toUpperCase(Locale.ROOT);
    }

    public static String hash(String code) {
        String normalized = normalize(code);
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(normalized.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public static List<String> generateRawCodes() {
        List<String> codes = new ArrayList<>(CODE_COUNT);
        for (int i = 0; i < CODE_COUNT; i++) {
            StringBuilder sb = new StringBuilder(CODE_LENGTH);
            for (int j = 0; j < CODE_LENGTH; j++) {
                sb.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
            }
            codes.add(sb.toString());
        }
        return codes;
    }

    /** Replaces all backup codes for the user and returns the new plaintext codes once. */
    public static List<String> regenerate(int userId) {
        clear(userId);
        List<String> codes = generateRawCodes();
        for (String code : codes) {
            DB.sqlUpdate("INSERT INTO `user_2fa_backup_codes` (`user_id`, `code_hash`, `used_at`) VALUES (:uid, :hash, 0)")
                    .setParameter("uid", userId)
                    .setParameter("hash", hash(code))
                    .execute();
        }
        return codes;
    }

    public static void clear(int userId) {
        DB.sqlUpdate("DELETE FROM `user_2fa_backup_codes` WHERE `user_id` = :uid")
                .setParameter("uid", userId)
                .execute();
    }

    public static int remaining(int userId) {
        SqlRow row = DB.sqlQuery("SELECT COUNT(*) AS total FROM `user_2fa_backup_codes` WHERE `user_id` = :uid AND `used_at` = 0")
                .setParameter("uid", userId)
                .findOne();
        if (row == null) {
            return 0;
        }
        Integer count = row.getInteger("total");
        return count == null ? 0 : count;
    }

    /** Verifies an unused backup code and marks it used atomically. */
    public static boolean consume(int userId, String code) {
        String normalized = normalize(code);
        if (normalized.length() != CODE_LENGTH) {
            return false;
        }
        String codeHash = hash(normalized);
        int now = (int) (System.currentTimeMillis() / 1000L);
        int updated = DB.sqlUpdate(
                "UPDATE `user_2fa_backup_codes` SET `used_at` = :now WHERE `user_id` = :uid AND `code_hash` = :hash AND `used_at` = 0")
                .setParameter("now", now)
                .setParameter("uid", userId)
                .setParameter("hash", codeHash)
                .execute();
        return updated > 0;
    }
}
