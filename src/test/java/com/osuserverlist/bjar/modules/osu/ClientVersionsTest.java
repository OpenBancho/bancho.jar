package com.osuserverlist.bjar.modules.osu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

import com.osuserverlist.bjar.models.ConfigModels.ServerConfiguration;

class ClientVersionsTest {

    private final LocalDate newest = LocalDate.of(2026, 12, 17);

    @Test
    void everyVersionGetsInByDefault() {
        assertEquals(0, new ServerConfiguration.Stable().getMaxClientAgeDays());
        assertNull(ClientVersions.refusal("b20130101", newest, 0));
        assertNull(ClientVersions.refusal("something", newest, 0));
    }

    @Test
    void oldAndUnknownClientsStayOut() {
        assertNull(ClientVersions.refusal("b20261217", newest, 90));
        assertNull(ClientVersions.refusal("b20261220.2cuttingedge", newest, 90));
        assertNull(ClientVersions.refusal("b20260918", newest, 90));
        assertNotNull(ClientVersions.refusal("b20260917", newest, 90));
        assertNotNull(ClientVersions.refusal("b20190101tourney", newest, 90));
        assertNotNull(ClientVersions.refusal("something", newest, 90));
        assertNotNull(ClientVersions.refusal("b20269999", newest, 90));
        assertNull(ClientVersions.refusal("b20190101", null, 90), "osu! did not answer yet");
    }

    @Test
    void theNewestVersionIsFound() throws Exception {
        assertEquals(newest, ClientVersions.newestIn("[{\"filename\":\"bass.dll\",\"timestamp\":\"2020-01-01 00:00:00\"},"
                + "{\"filename\":\"osu!.exe\",\"timestamp\":\"2026-12-17 10:07:53\"}]"));
        assertNull(ClientVersions.newestIn("[]"));
    }
}
