package com.osuserverlist.bjar;

import static com.osuserverlist.bjar.modules.clan.ClanService.MEMBER;
import static com.osuserverlist.bjar.modules.clan.ClanService.OFFICER;
import static com.osuserverlist.bjar.modules.clan.ClanService.OWNER;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.osuserverlist.bjar.handlers.api.rankings.CountryLeaderboardAPIHandler;
import com.osuserverlist.bjar.modules.clan.ClanService;
import com.osuserverlist.bjar.modules.clan.ClanService.Changes;
import com.osuserverlist.bjar.repos.ClanRepository;

class ClanRulesTest {

    private static void refused(Executable action) {
        assertEquals(400, assertThrows(ClanService.Refusal.class, action).status);
    }

    @Test
    void namesAreTrimmedAndLimited() {
        assertEquals("Night Owls", ClanService.validName("  Night   Owls "));
        assertEquals("ab", ClanService.validName("ab"));
        assertEquals("1234567890123456", ClanService.validName("1234567890123456"));
        assertEquals("夜の梟 <3", ClanService.validName("夜の梟 <3"));
        // e + combining accent is one character once composed
        assertEquals("\u00E9t\u00E9", ClanService.validName("e\u0301te\u0301"));
        for (String bad : new String[] { null, "", " ", "a", " a ", "12345678901234567" }) {
            refused(() -> ClanService.validName(bad));
        }
        assertEquals("123456", ClanService.validTag("123456"));
        refused(() -> ClanService.validTag("1234567"));
        refused(() -> ClanService.validTag(" "));
    }

    @Test
    void namesHoldNothingInvisible() {
        for (String bad : new String[] {
                "\u0000", "\n", "\t", "\u200B", "\u200D", "\u202E", "\uFEFF", "\u00AD", "\u00A0", "\u3000", "\u3164", "\u2800",
                "\u115F", "\uFE0F", "\u034F", "\uE000", "\uD83D\uDE00", "\uD83D" }) {
            refused(() -> ClanService.validName("ab" + bad + "cd"));
            refused(() -> ClanService.validTag("a" + bad + "b"));
        }
    }

    @Test
    void descriptionsAreLongerAndMayHaveLinesAndEmoji() {
        assertEquals("", ClanService.validDescription(null));
        assertEquals("one\ntwo \uD83D\uDC68\u200D\uD83D\uDC69", ClanService.validDescription(" one\r\ntwo \uD83D\uDC68\u200D\uD83D\uDC69\n"));
        // An emoji is one character for the column too.
        assertEquals(1024, ClanService.validDescription("\uD83D\uDE00".repeat(512)).length());
        refused(() -> ClanService.validDescription("a".repeat(513)));
        refused(() -> ClanService.validDescription("a\u0000b"));
        refused(() -> ClanService.validDescription("a\u202Eb"));
    }

    @Test
    void officersRemoveOnlyMembers() {
        assertTrue(ClanService.mayKick(OWNER, OFFICER));
        assertTrue(ClanService.mayKick(OWNER, MEMBER));
        assertTrue(ClanService.mayKick(OFFICER, MEMBER));
        assertFalse(ClanService.mayKick(OFFICER, OFFICER));
        assertFalse(ClanService.mayKick(OFFICER, OWNER));
        assertFalse(ClanService.mayKick(MEMBER, MEMBER));
    }

    @Test
    void changesTellAbsentFromEmpty() throws Exception {
        ObjectMapper json = new ObjectMapper();
        assertEquals(new Changes(null, null, null, null, false), Changes.of(json.readTree("{\"name\":null}")));
        assertEquals(new Changes("", null, "", false, false),
                Changes.of(json.readTree("{\"name\":\"\",\"description\":\"\",\"open\":false}")));
        refused(() -> Changes.of(json.readTree("{\"open\":\"no\"}")));
        refused(() -> ClanService.idField(json.readTree("{\"user_id\":\"5\"}"), "user_id"));
        assertEquals(5, ClanService.idField(json.readTree("{\"user_id\":5}"), "user_id"));
    }

    @Test
    void onlyKnownSortsReachTheStatement() {
        assertEquals("rscore", ClanRepository.sortColumn("score"));
        assertEquals("members", ClanRepository.sortColumn("MEMBERS"));
        assertEquals("plays", ClanRepository.sortColumn("plays"));
        assertEquals("players", CountryLeaderboardAPIHandler.sortColumn("players"));
        for (String other : new String[] { null, "", "pp", "id; DROP TABLE clans" }) {
            assertEquals("pp", ClanRepository.sortColumn(other));
            assertEquals("pp", CountryLeaderboardAPIHandler.sortColumn(other));
        }
    }

    @Test
    void rolesHaveNames() {
        assertEquals("owner", ClanRepository.roleName(OWNER));
        assertEquals("officer", ClanRepository.roleName(OFFICER));
        assertEquals("member", ClanRepository.roleName(MEMBER));
    }
}
