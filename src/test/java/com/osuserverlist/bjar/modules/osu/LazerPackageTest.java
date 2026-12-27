package com.osuserverlist.bjar.modules.osu;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;

import io.github.nanamochi.osz2.Package;

class LazerPackageTest {

    private static final int SET = 1_000_000_005;

    private static byte[] map(long id) {
        return ("osu file format v14\r\n\r\n[General]\r\nAudioFilename: audio.mp3\r\nMode: 0\r\n\r\n[Metadata]\r\nTitle:Song\r\nArtist:Band\r\n"
                + "Creator:peppy\r\nVersion:Hard " + id + "\r\nBeatmapID:" + id + "\r\nBeatmapSetID:" + SET + "\r\n\r\n[Difficulty]\r\nHPDrainRate:5\r\n"
                + "CircleSize:4\r\nOverallDifficulty:5\r\nApproachRate:5\r\nSliderMultiplier:1.4\r\nSliderTickRate:1\r\n\r\n[TimingPoints]\r\n"
                + "0,500,4,2,0,100,1,0\r\n\r\n[HitObjects]\r\n256,192,1000,1,0,0:0:0:0:\r\n").getBytes(StandardCharsets.UTF_8);
    }

    private static Map<String, byte[]> files() {
        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("Band - Song (peppy) [Hard].osu", map(1_000_000_010L));
        files.put("audio.mp3", new byte[] {1, 2, 3, 4, 5});
        files.put("sb/star.png", new byte[] {9, 8, 7});
        return files;
    }

    private static byte[] zip(Map<String, byte[]> files) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (var file : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(file.getKey()));
                zip.write(file.getValue());
            }
        }
        return out.toByteArray();
    }

    @Test
    void whatPlayersDownloadIsWhatTheMapperUploaded() throws Exception {
        Package pkg = LazerPackage.build(LazerPackage.unzip(zip(files()), 10_000), SET);
        byte[] osz = Package.fromBytes(pkg.export()).createOszPackage(true);
        Map<String, byte[]> stored = LazerPackage.unzip(osz, 10_000);
        assertEquals(files().keySet(), stored.keySet());
        for (var file : files().entrySet()) assertArrayEquals(file.getValue(), stored.get(file.getKey()), file.getKey());
        assertEquals(1_000_000_010, pkg.getBeatmapIds().get("Band - Song (peppy) [Hard].osu"));
    }

    @Test
    void everyDifficultyNeedsItsOwnId() {
        Map<String, byte[]> files = files();
        files.put("again.osu", map(1_000_000_010L));
        assertThrows(IOException.class, () -> LazerPackage.build(files, SET));
        files.put("again.osu", map(0));
        assertThrows(IOException.class, () -> LazerPackage.build(files, SET));
    }

    @Test
    void aPackageCannotWriteOutsideItsFolderOrGrowWithoutLimit() {
        assertThrows(IOException.class, () -> LazerPackage.unzip(zip(Map.of("../evil.osu", new byte[1])), 10_000));
        assertThrows(IOException.class, () -> LazerPackage.unzip(zip(Map.of("a\\..\\..\\evil.osu", new byte[1])), 10_000));
        assertThrows(IOException.class, () -> LazerPackage.unzip(zip(Map.of("C:/evil.osu", new byte[1])), 10_000));
        assertThrows(IOException.class, () -> LazerPackage.unzip(zip(Map.of("big.mp3", new byte[20_000])), 10_000));
    }

    @Test
    void readsFileNamesTheWayTheClientSendsThem() throws Exception {
        assertEquals("sb/star.png", LazerPackage.nameOf("sb\\star.png"));
        assertEquals("曲.osu", LazerPackage.nameOf("=?utf-8?B?5puyLm9zdQ==?="));
    }
}
