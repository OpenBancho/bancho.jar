package com.osuserverlist.bjar.handlers.web;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class WebsiteRedirectHandlerTest {

    @Test
    void everyAddressOfOsuLeadsToItsPage() {
        assertEquals("/u/3", WebsiteRedirectHandler.page("/users/3/mania"));
        assertEquals("/u/some%20one", WebsiteRedirectHandler.page("/u/some%20one"));
        assertEquals("/b/75", WebsiteRedirectHandler.page("/beatmaps/75"));
        assertEquals("/beatmaps", WebsiteRedirectHandler.page("/beatmapsets"));
        assertEquals("/beatmapsets/1", WebsiteRedirectHandler.page("/beatmapsets/1"));
        assertEquals("/scores/9", WebsiteRedirectHandler.page("/scores/osu/9"));
        assertEquals("/changelog", WebsiteRedirectHandler.page("/home/changelog"));
        assertEquals("/", WebsiteRedirectHandler.page("/"));
        assertEquals("/", WebsiteRedirectHandler.page("/p/bancho"));
    }
}
