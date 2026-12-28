package com.osuserverlist.bjar.handlers.api.me;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Iterator;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

/** Reads an uploaded PNG and writes it out again as a fresh one, so that nothing of the original file survives. */
final class PngPicture {

    private static final int MAX_SIDE = 6000;
    private static final long MAX_PIXELS = 24_000_000L;

    static {
        ImageIO.setUseCache(false);
    }

    private PngPicture() {
    }

    /**
     * @return the largest part from the middle with this shape, scaled down to the width it is stored in; null when the
     *         file is not a PNG of an acceptable size
     */
    static BufferedImage read(byte[] bytes, int minWidth, int minHeight, int aspectWidth, int aspectHeight, int maxOutputWidth) {
        // Renamed files and polyglot prefixes are refused before a decoder runs.
        if (bytes.length < 8
                || (bytes[0] & 0xff) != 0x89 || bytes[1] != 0x50 || bytes[2] != 0x4e
                || bytes[3] != 0x47 || bytes[4] != 0x0d || bytes[5] != 0x0a
                || bytes[6] != 0x1a || bytes[7] != 0x0a) {
            return null;
        }

        try {
            BufferedImage source = decode(bytes, minWidth, minHeight);
            return source == null ? null : crop(source, aspectWidth, aspectHeight, maxOutputWidth);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static BufferedImage decode(byte[] bytes, int minWidth, int minHeight) throws IOException {
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            if (input == null) {
                return null;
            }

            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                return null;
            }

            ImageReader reader = readers.next();

            try {
                if (!"png".equalsIgnoreCase(reader.getFormatName())) {
                    return null;
                }

                reader.setInput(input, true, true);

                // Known before the picture is unpacked, which could take gigabytes.
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);

                if (width < minWidth || height < minHeight || width > MAX_SIDE || height > MAX_SIDE
                        || (long) width * height > MAX_PIXELS) {
                    return null;
                }

                return reader.read(0);
            } finally {
                reader.dispose();
            }
        }
    }

    private static BufferedImage crop(BufferedImage source, int aspectWidth, int aspectHeight, int maxOutputWidth) {
        int width = source.getWidth();
        int height = source.getHeight();

        int cropWidth = Math.min(width, height * aspectWidth / aspectHeight);
        int cropHeight = Math.max(1, cropWidth * aspectHeight / aspectWidth);
        int x = (width - cropWidth) / 2;
        int y = (height - cropHeight) / 2;

        double factor = cropWidth > maxOutputWidth ? (double) maxOutputWidth / cropWidth : 1.0;
        int outWidth = Math.max(1, (int) Math.round(cropWidth * factor));
        int outHeight = Math.max(1, (int) Math.round(cropHeight * factor));

        BufferedImage output = new BufferedImage(outWidth, outHeight, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = output.createGraphics();

        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING,
                    RenderingHints.VALUE_RENDER_QUALITY);

            graphics.drawImage(source, 0, 0, outWidth, outHeight,
                    x, y, x + cropWidth, y + cropHeight, null);
        } finally {
            graphics.dispose();
        }

        return output;
    }

    /** Replaces the file in one step, so that nobody is ever served half of it. */
    static void store(BufferedImage picture, Path folder, String filename) throws IOException {
        Path target = folder.resolve(filename).normalize();
        if (!folder.equals(target.getParent())) {
            throw new IOException("not a plain file name");
        }

        Files.createDirectories(folder);
        Path temporary = Files.createTempFile(folder, ".upload-", ".png");

        try {
            if (!ImageIO.write(picture, "png", temporary.toFile())) {
                throw new IOException("PNG writer unavailable");
            }

            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
