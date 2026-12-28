package com.osuserverlist.bjar.handlers.api.me;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;

class AboutTextTest {

    @Test
    void theWebsiteIsAnAddress() {
        assertEquals("https://example.com/me", UpdateHandler.aboutText("website", " example.com/me "));
        assertEquals("http://example.com", UpdateHandler.aboutText("website", "http://example.com"));
        assertEquals("", UpdateHandler.aboutText("website", ""));
        assertNull(UpdateHandler.aboutText("website", "javascript://example.com/%0aalert(1)"));
        assertNull(UpdateHandler.aboutText("website", "file:///etc/passwd"));
        assertNull(UpdateHandler.aboutText("website", "https://example.com/\"onclick"));
    }

    @Test
    void otherTextsAreOneShortLine() {
        assertEquals("Berlin", UpdateHandler.aboutText("location", "Ber\nlin\u202e"));
        assertEquals("somebody", UpdateHandler.aboutText("twitter", "@somebody"));
        assertEquals("100% <b>", UpdateHandler.aboutText("interests", "100% <b>"));
        assertNull(UpdateHandler.aboutText("discord", "x".repeat(101)));
    }

    @Test
    void picturesAreCutToTheirShape() throws Exception {
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(1000, 1000, BufferedImage.TYPE_INT_RGB), "png", png);
        BufferedImage flag = PngPicture.read(png.toByteArray(), 60, 30, 2, 1, 480);
        assertArrayEquals(new int[] {480, 240}, new int[] {flag.getWidth(), flag.getHeight()});
        assertNull(PngPicture.read(png.toByteArray(), 2000, 30, 2, 1, 480));
        assertNull(PngPicture.read("not a picture".getBytes(), 60, 30, 2, 1, 480));
    }
}
