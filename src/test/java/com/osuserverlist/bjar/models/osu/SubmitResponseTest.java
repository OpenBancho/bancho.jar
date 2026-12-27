package com.osuserverlist.bjar.models.osu;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class SubmitResponseTest {

    @Test
    void fieldsAnOlderVersionLeavesOutDoNotStopAScore() {
        assertEquals(0, SubmitResponse.number(null));
        assertEquals(0, SubmitResponse.number(""));
        assertEquals(12000, SubmitResponse.number("12000"));
        assertArrayEquals(new byte[0], SubmitResponse.bytes(null));
        assertArrayEquals(new byte[0], SubmitResponse.bytes("%%"));
        assertArrayEquals(new byte[] {1, 2}, SubmitResponse.bytes("AQI="));
    }
}
