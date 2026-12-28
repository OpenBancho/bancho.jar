package com.osuserverlist.bjar.modules.clan;

import java.text.Normalizer;
import java.util.function.Supplier;

import com.fasterxml.jackson.databind.JsonNode;
import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.models.database.UserEntity;
import com.osuserverlist.bjar.repos.UserRepository;

import io.ebean.DB;
import io.ebean.DuplicateKeyException;
import io.ebean.SqlRow;
import io.ebean.Transaction;
import io.ebean.annotation.TxIsolation;

/**
 * Everything that changes a clan.
 *
 * <p>Membership lives on the account ({@code users.clan_id} and {@code clan_priv}). Whoever changes the members, the roles
 * or the requests of a clan holds the lock on its row in {@code clans} first and locks accounts second, always in that
 * order. So two officers who click at the same moment run one after the other, and the second one sees what the first did.
 * </p>
 */
public final class ClanService {

    /** Values of {@code users.clan_priv}, as in bancho.py. */
    public static final int MEMBER = 1;
    public static final int OFFICER = 2;
    public static final int OWNER = 3;

    /** Restricted members do not count: a full clan with an empty seat would tell everybody about the restriction. */
    public static final int MAX_MEMBERS = 50;

    private static final int MIN_NAME_LENGTH = 2;
    private static final int MAX_NAME_LENGTH = 16;
    private static final int MAX_TAG_LENGTH = 6;
    private static final int MAX_DESCRIPTION_LENGTH = 512;

    private static final String TAKEN = "Another clan already has this name or tag.";

    /** Letters without a glyph: Hangul fillers, Khmer inherent vowels, the blank braille pattern. */
    private static final String BLANK_LETTERS = "\u115F\u1160\u3164\uFFA0\u17B4\u17B5\u2800";

    /** An action that is not possible, with the status and the sentence for the player. */
    public static final class Refusal extends RuntimeException {
        public final int status;

        public Refusal(int status, String message) {
            super(message, null, false, false);
            this.status = status;
        }
    }

    /** What to change; null leaves a field as it is. The picture is uploaded, here it can only be taken away. */
    public record Changes(String name, String tag, String description, Boolean open, boolean withoutFlag) {

        public static Changes of(JsonNode body) {
            JsonNode open = body.path("open");
            if (body.hasNonNull("open") && !open.isBoolean()) {
                throw new Refusal(400, "open has to be true or false.");
            }
            return new Changes(text(body, "name"), text(body, "tag"), text(body, "description"),
                    open.isBoolean() ? open.asBoolean() : null, body.has("flag") && body.get("flag").isNull());
        }

        // Not ApiAuth.stringField: an empty name is a mistake to report and an empty description is a change.
        private static String text(JsonNode body, String field) {
            return body.hasNonNull(field) ? body.get(field).asText() : null;
        }
    }

    private interface ClanWork {
        void run(int clanId, int role);
    }

    private ClanService() {
    }

    // ------------------------------------------------------------------
    // rules
    // ------------------------------------------------------------------

    /** The id of a clan or player from a request. */
    public static int idField(JsonNode body, String name) {
        int id = ApiAuth.intField(body, name);
        if (id == Integer.MIN_VALUE) {
            throw new Refusal(400, "A numeric " + name + " is required.");
        }
        return id;
    }

    public static String validName(String raw) {
        String name = visibleText(raw, "name");
        if (name.length() < MIN_NAME_LENGTH || name.length() > MAX_NAME_LENGTH) {
            throw new Refusal(400, "A clan name has " + MIN_NAME_LENGTH + " to " + MAX_NAME_LENGTH + " characters.");
        }
        return name;
    }

    public static String validTag(String raw) {
        String tag = visibleText(raw, "tag");
        if (tag.isEmpty() || tag.length() > MAX_TAG_LENGTH) {
            throw new Refusal(400, "A clan tag has 1 to " + MAX_TAG_LENGTH + " characters.");
        }
        return tag;
    }

    public static String validDescription(String raw) {
        String text = raw == null ? "" : raw.replace("\r\n", "\n").replace('\t', ' ').strip();
        if (text.codePoints().anyMatch(c -> Character.isISOControl(c) && c != '\n' || isDirectionOverride(c))) {
            throw new Refusal(400, "The description contains characters that cannot be used.");
        }
        if (text.codePointCount(0, text.length()) > MAX_DESCRIPTION_LENGTH) {
            throw new Refusal(400, "The description may be at most " + MAX_DESCRIPTION_LENGTH + " characters long.");
        }
        return text;
    }

    /** Names and tags are identity: everything in them has to be visible, or two clans could look the same. */
    private static String visibleText(String raw, String what) {
        String text = Normalizer.normalize(raw == null ? "" : raw, Normalizer.Form.NFC).strip().replaceAll(" {2,}", " ");
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            boolean allowed = switch (Character.getType(c)) {
                // SURROGATE also covers emoji, which the utf8mb3 columns cannot hold.
                case Character.CONTROL, Character.FORMAT, Character.SURROGATE, Character.PRIVATE_USE, Character.UNASSIGNED,
                        Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR, Character.ENCLOSING_MARK -> false;
                case Character.SPACE_SEPARATOR -> c == ' ';
                default -> BLANK_LETTERS.indexOf(c) < 0 && !isIgnorableMark(c);
            };
            if (!allowed) {
                throw new Refusal(400, "The clan " + what + " contains characters that cannot be used.");
            }
        }
        return text;
    }

    /** Combining grapheme joiner, Mongolian and general variation selectors. */
    private static boolean isIgnorableMark(char c) {
        return c == '\u034F' || c >= '\u180B' && c <= '\u180F' || c >= '\uFE00' && c <= '\uFE0F';
    }

    private static boolean isDirectionOverride(int c) {
        return c >= 0x202A && c <= 0x202E || c >= 0x2066 && c <= 0x2069;
    }

    /** The owner removes anybody else, officers only plain members. */
    public static boolean mayKick(int actorRole, int targetRole) {
        return actorRole >= OFFICER && actorRole > targetRole;
    }

    // ------------------------------------------------------------------
    // players
    // ------------------------------------------------------------------

    /** @return the id of the new clan */
    public static int create(int userId, String rawName, String rawTag, String rawDescription) {
        String name = validName(rawName);
        String tag = validTag(rawTag);
        String description = validDescription(rawDescription);

        return transaction(() -> {
            if (lockUserClan(userId) != 0) {
                throw new Refusal(400, "You are already in a clan. Leave it before you make a new one.");
            }

            try {
                DB.sqlUpdate("INSERT INTO `clans` (`name`, `tag`, `owner`, `created_at`, `description`)"
                        + " VALUES (:name, :tag, :owner, UTC_TIMESTAMP(), :description)")
                        .setParameter("name", name)
                        .setParameter("tag", tag)
                        .setParameter("owner", userId)
                        .setParameter("description", description)
                        .execute();
            } catch (DuplicateKeyException e) {
                throw new Refusal(400, TAKEN);
            }

            // The owner is unique in the table.
            int clanId = DB.sqlQuery("SELECT `id` FROM `clans` WHERE `owner` = :owner")
                    .setParameter("owner", userId)
                    .findOne()
                    .getInteger("id");
            setMembership(userId, clanId, OWNER);
            deleteRequestsOf(userId);
            return clanId;
        });
    }

    public static int update(int userId, Changes changes) {
        return asMember(userId, OWNER, (clanId, role) -> apply(clanId, changes));
    }

    public static int request(int userId, int clanId) {
        return transaction(() -> {
            SqlRow clan = lockClan(clanId);
            int members = clan == null ? 0 : publicMembers(clanId);
            if (members == 0) {
                throw noSuchClan();
            }
            if (lockUserClan(userId) != 0) {
                throw new Refusal(400, "You are already in a clan. Leave it before you join another one.");
            }
            if (hasRequest(clanId, userId)) {
                throw new Refusal(400, "You already asked to join this clan.");
            }
            if (!clan.getBoolean("open")) {
                throw new Refusal(400, "This clan does not take new members at the moment.");
            }
            if (members >= MAX_MEMBERS) {
                throw full();
            }

            DB.sqlUpdate("INSERT INTO `clan_requests` (`clan_id`, `user_id`, `created_at`) VALUES (:clan, :user, UNIX_TIMESTAMP())")
                    .setParameter("clan", clanId)
                    .setParameter("user", userId)
                    .execute();
            return clanId;
        });
    }

    public static int cancel(int userId, int clanId) {
        if (deleteRequest(clanId, userId) == 0) {
            throw new Refusal(404, "You have no open request to this clan.");
        }
        return clanId;
    }

    public static int accept(int userId, int applicantId) {
        return asMember(userId, OFFICER, (clanId, role) -> {
            if (!hasRequest(clanId, applicantId)) {
                throw noSuchRequest();
            }
            if (publicMembers(clanId) >= MAX_MEMBERS) {
                throw full();
            }

            // The conditions are part of the update, so a player two clans accept at once ends up in one of them.
            int joined = DB.sqlUpdate("UPDATE `users` SET `clan_id` = :clan, `clan_priv` = " + MEMBER
                    + " WHERE `id` = :user AND `clan_id` = 0 AND `priv` & 3 = 3")
                    .setParameter("clan", clanId)
                    .setParameter("user", applicantId)
                    .execute();
            if (joined == 0) {
                throw noSuchRequest();
            }
            deleteRequestsOf(applicantId);
        });
    }

    public static int decline(int userId, int applicantId) {
        return asMember(userId, OFFICER, (clanId, role) -> {
            if (deleteRequest(clanId, applicantId) == 0) {
                throw noSuchRequest();
            }
        });
    }

    public static int kick(int userId, int memberId) {
        return asMember(userId, OFFICER, (clanId, role) -> {
            if (memberId == userId) {
                throw new Refusal(400, "You cannot remove yourself. Leave the clan instead.");
            }
            if (!mayKick(role, requireRole(clanId, memberId))) {
                throw new Refusal(403, "Officers can only remove members. Ask the owner of the clan.");
            }
            setMembership(memberId, 0, 0);
        });
    }

    public static int promote(int userId, int memberId) {
        return changeRole(userId, memberId, MEMBER, OFFICER, "This player is already an officer.");
    }

    public static int demote(int userId, int memberId) {
        return changeRole(userId, memberId, OFFICER, MEMBER, "This player is not an officer.");
    }

    private static int changeRole(int userId, int memberId, int from, int to, String otherwise) {
        return asMember(userId, OWNER, (clanId, role) -> {
            if (memberId == userId) {
                throw new Refusal(400, "You are the owner. Transfer the clan to somebody else first.");
            }
            if (requireRole(clanId, memberId) != from) {
                throw new Refusal(400, otherwise);
            }
            setMembership(memberId, clanId, to);
        });
    }

    public static int transfer(int userId, int memberId) {
        return asMember(userId, OWNER, (clanId, role) -> {
            if (memberId == userId) {
                throw new Refusal(400, "You already own this clan.");
            }
            requireRole(clanId, memberId);
            setMembership(userId, clanId, OFFICER);
            makeOwner(clanId, memberId);
        });
    }

    public static int leave(int userId) {
        return asMember(userId, MEMBER, (clanId, role) -> {
            if (role == OWNER) {
                throw new Refusal(400, "You own this clan. Transfer it to another member or disband it.");
            }
            setMembership(userId, 0, 0);
        });
    }

    public static int disband(int userId) {
        return asMember(userId, OWNER, (clanId, role) -> delete(clanId));
    }

    // ------------------------------------------------------------------
    // staff and accounts
    // ------------------------------------------------------------------

    /** @return the clan as it was before: name, tag and owner */
    public static SqlRow staffUpdate(int clanId, Changes changes) {
        return transaction(() -> {
            SqlRow before = requireClan(clanId);
            apply(clanId, changes);
            return before;
        });
    }

    /**
     * Hands the clan to one of its members, also when the owner is restricted and cannot do it.
     *
     * @return the clan as it was before: name, tag and owner
     */
    public static SqlRow staffTransfer(int clanId, int memberId) {
        return transaction(() -> {
            SqlRow before = requireClan(clanId);
            int owner = before.getInteger("owner");
            if (owner == memberId) {
                throw new Refusal(400, "This player already owns the clan.");
            }
            if (roleOf(clanId, memberId) == 0) {
                throw new Refusal(404, "This player is not in the clan.");
            }
            if (clanOf(owner) == clanId) {
                setMembership(owner, clanId, OFFICER);
            }
            makeOwner(clanId, memberId);
            return before;
        });
    }

    /** @return the clan as it was before: name, tag and owner */
    public static SqlRow staffDisband(int clanId) {
        return transaction(() -> {
            SqlRow before = requireClan(clanId);
            delete(clanId);
            return before;
        });
    }

    /** Deletes the account row. A clan it owned goes to the next in line, or away when nobody is left in it. */
    public static void deleteAccount(UserEntity user) {
        int userId = user.getId();
        boolean deleted;
        do {
            deleted = transaction(() -> tryDeleteAccount(user, userId));
        } while (!deleted);
    }

    private static boolean tryDeleteAccount(UserEntity user, int userId) {
        int clanId = clanOf(userId);
        SqlRow clan = clanId == 0 ? null : lockClan(clanId);
        if (lockUserClan(userId) != clanId) {
            // Joined, left or made a clan in the meantime: start again with the lock on the right one.
            return false;
        }
        setMembership(userId, 0, 0);

        if (clan != null && clan.getInteger("owner") == userId) {
            SqlRow next = DB.sqlQuery("SELECT `id` FROM `users` WHERE `clan_id` = :clan"
                    + " ORDER BY `priv` & 3 = 3 DESC, `clan_priv` DESC, `id` LIMIT 1")
                    .setParameter("clan", clanId)
                    .findOne();
            if (next == null) {
                delete(clanId);
            } else {
                makeOwner(clanId, next.getInteger("id"));
            }
        }

        deleteRequestsOf(userId);
        UserRepository.delete(user);
        return true;
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    /** Read committed: after waiting for a lock, a read has to see what the holder of the lock wrote. */
    private static <T> T transaction(Supplier<T> work) {
        try (Transaction transaction = DB.beginTransaction(TxIsolation.READ_COMMITED)) {
            T result = work.get();
            transaction.commit();
            return result;
        }
    }

    /** Runs the work with the caller's clan locked, when the caller has at least this role in it. */
    private static int asMember(int userId, int neededRole, ClanWork work) {
        return transaction(() -> {
            int clanId = clanOf(userId);
            // Read again under the lock: the caller may have been removed while waiting for it.
            int role = clanId == 0 || lockClan(clanId) == null ? 0 : roleOf(clanId, userId);

            if (role == 0) {
                throw new Refusal(400, "You are not in a clan.");
            }
            if (role < neededRole) {
                throw new Refusal(403, neededRole == OWNER
                        ? "Only the owner of the clan can do this."
                        : "Only the owner and the officers of the clan can do this.");
            }

            work.run(clanId, role);
            return clanId;
        });
    }

    private static void apply(int clanId, Changes changes) {
        if (changes.name() == null && changes.tag() == null && changes.description() == null && changes.open() == null
                && !changes.withoutFlag()) {
            throw new Refusal(400, "There is nothing to change.");
        }

        try {
            DB.sqlUpdate("UPDATE `clans` SET `name` = COALESCE(:name, `name`), `tag` = COALESCE(:tag, `tag`),"
                    + " `description` = COALESCE(:description, `description`), `open` = COALESCE(:open, `open`)"
                    + " WHERE `id` = :clan")
                    .setParameter("name", changes.name() == null ? null : validName(changes.name()))
                    .setParameter("tag", changes.tag() == null ? null : validTag(changes.tag()))
                    .setParameter("description",
                            changes.description() == null ? null : validDescription(changes.description()))
                    .setParameter("open", changes.open())
                    .setParameter("clan", clanId)
                    .execute();
        } catch (DuplicateKeyException e) {
            throw new Refusal(400, TAKEN);
        }
        if (changes.withoutFlag()) {
            replaceFlag(clanId, null);
        }
    }

    /** The clan of its owner. Everybody else is refused. */
    public static int ownedBy(int userId) {
        return asMember(userId, OWNER, (clanId, role) -> { });
    }

    /** @param flag the address of a picture that is stored already */
    public static void setFlag(int userId, String flag) {
        asMember(userId, OWNER, (clanId, role) -> replaceFlag(clanId, flag));
    }

    private static void replaceFlag(int clanId, String flag) {
        String old = DB.sqlQuery("SELECT `flag` FROM `clans` WHERE `id` = :clan").setParameter("clan", clanId).findOne().getString("flag");
        DB.sqlUpdate("UPDATE `clans` SET `flag` = :flag WHERE `id` = :clan").setParameter("flag", flag).setParameter("clan", clanId).execute();
        ClanFlags.delete(old);
    }

    private static void delete(int clanId) {
        replaceFlag(clanId, null);
        for (String sql : new String[] {
                "UPDATE `users` SET `clan_id` = 0, `clan_priv` = 0 WHERE `clan_id` = :clan",
                "DELETE FROM `clan_requests` WHERE `clan_id` = :clan",
                "DELETE FROM `clans` WHERE `id` = :clan" }) {
            DB.sqlUpdate(sql).setParameter("clan", clanId).execute();
        }
    }

    private static void makeOwner(int clanId, int userId) {
        setMembership(userId, clanId, OWNER);
        DB.sqlUpdate("UPDATE `clans` SET `owner` = :user WHERE `id` = :clan")
                .setParameter("user", userId)
                .setParameter("clan", clanId)
                .execute();
    }

    private static void setMembership(int userId, int clanId, int role) {
        DB.sqlUpdate("UPDATE `users` SET `clan_id` = :clan, `clan_priv` = :role WHERE `id` = :user")
                .setParameter("clan", clanId)
                .setParameter("role", role)
                .setParameter("user", userId)
                .execute();
    }

    private static SqlRow lockClan(int clanId) {
        return DB.sqlQuery("SELECT `name`, `tag`, `owner`, `open` FROM `clans` WHERE `id` = :clan FOR UPDATE")
                .setParameter("clan", clanId)
                .findOne();
    }

    private static SqlRow requireClan(int clanId) {
        SqlRow clan = lockClan(clanId);
        if (clan == null) {
            throw noSuchClan();
        }
        return clan;
    }

    private static int clanOf(int userId) {
        return clanOf(userId, "");
    }

    private static int lockUserClan(int userId) {
        return clanOf(userId, " FOR UPDATE");
    }

    private static int clanOf(int userId, String lock) {
        SqlRow user = DB.sqlQuery("SELECT `clan_id` FROM `users` WHERE `id` = :user" + lock)
                .setParameter("user", userId)
                .findOne();
        return user == null ? 0 : user.getInteger("clan_id");
    }

    /** The role of somebody in this clan. 0 for everybody else, and for a restricted member: nobody may learn of those. */
    private static int roleOf(int clanId, int userId) {
        // + 0: the driver reads a tinyint(1) as a boolean otherwise.
        SqlRow user = DB.sqlQuery("SELECT `clan_priv` + 0 AS role FROM `users`"
                + " WHERE `id` = :user AND `clan_id` = :clan AND `priv` & 3 = 3")
                .setParameter("user", userId)
                .setParameter("clan", clanId)
                .findOne();
        return user == null ? 0 : Math.max(MEMBER, user.getInteger("role"));
    }

    private static int requireRole(int clanId, int memberId) {
        int role = roleOf(clanId, memberId);
        if (role == 0) {
            throw new Refusal(404, "This player is not in your clan.");
        }
        return role;
    }

    private static int publicMembers(int clanId) {
        return DB.sqlQuery("SELECT COUNT(*) AS total FROM `users` WHERE `clan_id` = :clan AND `priv` & 3 = 3")
                .setParameter("clan", clanId)
                .findOne()
                .getInteger("total");
    }

    private static boolean hasRequest(int clanId, int userId) {
        return DB.sqlQuery("SELECT 1 AS found FROM `clan_requests` WHERE `clan_id` = :clan AND `user_id` = :user")
                .setParameter("clan", clanId)
                .setParameter("user", userId)
                .findOne() != null;
    }

    private static int deleteRequest(int clanId, int userId) {
        return DB.sqlUpdate("DELETE FROM `clan_requests` WHERE `clan_id` = :clan AND `user_id` = :user")
                .setParameter("clan", clanId)
                .setParameter("user", userId)
                .execute();
    }

    private static void deleteRequestsOf(int userId) {
        DB.sqlUpdate("DELETE FROM `clan_requests` WHERE `user_id` = :user").setParameter("user", userId).execute();
    }

    private static Refusal noSuchClan() {
        return new Refusal(404, "There is no such clan.");
    }

    private static Refusal noSuchRequest() {
        return new Refusal(404, "There is no open request of this player.");
    }

    private static Refusal full() {
        return new Refusal(400, "This clan is full. A clan has at most " + MAX_MEMBERS + " members.");
    }
}
