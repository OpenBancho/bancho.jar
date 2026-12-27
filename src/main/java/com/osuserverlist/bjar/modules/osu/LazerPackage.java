package com.osuserverlist.bjar.modules.osu;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import io.github.nanamochi.osz2.Package;
import io.github.nanamochi.osz2.PackageFile;
import io.github.nanamochi.osz2.model.KeyType;
import io.github.nanamochi.osz2.model.MetadataType;

/** Turns what the editor of osu!lazer uploads (an .osz, or single files of one) into the package the stable client's submissions are kept as. */
public final class LazerPackage {

    private static final int MAX_FILES = 5_000;
    /** How .NET writes a file name with other characters than ASCII. */
    private static final Pattern ENCODED_NAME = Pattern.compile("=\\?utf-8\\?B\\?(.*?)\\?=", Pattern.CASE_INSENSITIVE);

    private LazerPackage() {
    }

    /** @param maxBytes how large all files may be together once unpacked */
    public static Map<String, byte[]> unzip(byte[] osz, long maxBytes) throws IOException {
        Map<String, byte[]> files = new LinkedHashMap<>();
        long left = maxBytes;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(osz))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (entry.isDirectory()) {
                    continue;
                }
                byte[] content = zip.readNBytes((int) Math.min(Integer.MAX_VALUE - 8, left + 1));
                left -= content.length;
                if (left < 0 || files.size() >= MAX_FILES) {
                    throw new IOException("The package is too large");
                }
                files.put(nameOf(entry.getName()), content);
            }
        } catch (IllegalArgumentException e) {
            throw new IOException("Unreadable file name", e);
        }
        return files;
    }

    /** @throws IOException for a name that would leave the folder of the beatmap on a player's computer */
    public static String nameOf(String sent) throws IOException {
        Matcher encoded = ENCODED_NAME.matcher(sent);
        String name;
        try {
            name = encoded.matches() ? new String(Base64.getDecoder().decode(encoded.group(1)), StandardCharsets.UTF_8) : sent;
        } catch (IllegalArgumentException e) {
            throw new IOException("Unreadable file name", e);
        }
        name = name.replace('\\', '/');
        if (name.isBlank() || name.startsWith("/") || name.contains(":") || ("/" + name + "/").contains("/../")) {
            throw new IOException("File name not allowed: " + name);
        }
        return name;
    }

    /**
     * The files stay as they are. The mapper keeps the same ones, and a difficulty that differs by a byte is another beatmap to the
     * game, so ids are only read here, never written.
     */
    public static Package build(Map<String, byte[]> files, int setId) throws IOException {
        Package pkg = new Package(KeyType.OSZ2);
        pkg.setBeatmapSetID(setId);
        LocalDateTime now = LocalDateTime.now();
        files.forEach((name, content) -> pkg.addFile(name, content, now, now));

        Set<Long> ids = new HashSet<>();
        for (PackageFile file : pkg.getFiles()) {
            if (!file.isBeatmap()) {
                continue;
            }
            OsuFileParser.ParsedBeatmap map = OsuFileParser.parse(files.get(file.getFilename()));
            long id = map.getBeatmapId();
            if (id <= 0 || id > Integer.MAX_VALUE || !ids.add(id)) {
                throw new IOException("Difficulty without an id of its own: " + file.getFilename());
            }
            pkg.getBeatmapIds().put(file.getFilename(), (int) id);
            pkg.addMetadata(MetadataType.Title, map.getTitle());
            pkg.addMetadata(MetadataType.Artist, map.getArtist());
            pkg.addMetadata(MetadataType.Creator, map.getCreator());
        }
        if (ids.isEmpty()) {
            throw new IOException("No difficulty in the package");
        }
        return pkg;
    }

    /** What the client compares its files with, to upload only what changed. */
    public static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
