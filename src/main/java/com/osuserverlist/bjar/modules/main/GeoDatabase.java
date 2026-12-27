package com.osuserverlist.bjar.modules.main;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPInputStream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.maxmind.db.Reader;
import com.osuserverlist.bjar.modules.main.GeoLocation.Country;
import com.osuserverlist.bjar.modules.main.GeoLocation.GeoProvider;
import com.osuserverlist.bjar.modules.main.GeoLocation.GeoResponse;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * Finds the country of an address in a file on this server, so that no address of a player goes to another service.
 *
 * <p>Nobody has to supply the file. It comes from the project ip-location-db, which gives it into the public domain (CC0) and publishes a
 * new one every day under addresses that stay the same. Two hosts that have nothing to do with each other serve it. It is fetched again
 * every month; when that fails, the old one goes on working.</p>
 *
 * <p>Who has a better file can put it at {@code data/GeoLite2-City.mmdb} or name an address in {@code GEO_DB_URL}. Any country or city
 * file in MaxMind's format works, also packed with gzip.</p>
 */
final class GeoDatabase implements GeoProvider {

    private static final Logger logger = LoggerFactory.getLogger(GeoDatabase.class);

    private static final List<String> SOURCES = List.of(
            "https://cdn.jsdelivr.net/npm/@ip-location-db/geo-whois-asn-country-mmdb/geo-whois-asn-country.mmdb",
            "https://unpkg.com/@ip-location-db/geo-whois-asn-country-mmdb/geo-whois-asn-country.mmdb");

    private static final Duration MAX_AGE = Duration.ofDays(30);

    private final Path own;
    private final Path fetched;
    private final String ownSource;

    /** Replaced as a whole. The old one is left to the garbage collector, because somebody may be reading it. */
    private volatile Reader reader;

    GeoDatabase(Path directory, String ownSource) {
        this.own = directory.resolve("GeoLite2-City.mmdb");
        this.fetched = directory.resolve("geolocation.mmdb");
        this.ownSource = ownSource == null ? "" : ownSource.strip();
    }

    /** Uses the file that is there and looks for a new one in the background, so that the server never waits for a download. */
    GeoDatabase start() {
        open();
        Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("geolocation").daemon().factory())
                .scheduleWithFixedDelay(this::refresh, 0, 6, TimeUnit.HOURS);
        return this;
    }

    boolean open() {
        for (Path file : List.of(own, fetched)) {
            if (Files.exists(file)) {
                try {
                    reader = read(file);
                    return true;
                } catch (IOException e) {
                    logger.warn("The location file <{}> cannot be used: {}", file, e.getMessage());
                }
            }
        }
        return false;
    }

    private void refresh() {
        try {
            if (Files.exists(own) && reader != null || Files.exists(fetched) && reader != null
                    && Files.getLastModifiedTime(fetched).toInstant().isAfter(Instant.now().minus(MAX_AGE))) {
                return;
            }
        } catch (IOException e) {
            logger.debug("The age of the location file is unknown", e);
        }
        if (!ownSource.isEmpty() && fetch(ownSource)) {
            return;
        }
        for (String source : SOURCES) {
            if (fetch(source)) {
                return;
            }
        }
        if (reader == null) {
            logger.warn("No location file could be downloaded, new players have no country until the next try in 6 hours");
        }
    }

    private boolean fetch(String source) {
        OkHttpClient http = new OkHttpClient.Builder().callTimeout(Duration.ofMinutes(10)).build();
        Path part = fetched.resolveSibling("geolocation.part");

        try (Response response = http.newCall(new Request.Builder().url(source).build()).execute()) {
            if (!response.isSuccessful()) {
                throw new IOException("HTTP " + response.code());
            }
            Files.createDirectories(part.toAbsolutePath().getParent());
            try (InputStream file = unpacked(response.body().byteStream())) {
                Files.copy(file, part, StandardCopyOption.REPLACE_EXISTING);
            }
            // Broken or not a location file at all: the one in use stays.
            read(part).close();
            Files.move(part, fetched, StandardCopyOption.REPLACE_EXISTING);
            reader = read(fetched);
            logger.info("Locations of players come from <{}>", source);
            return true;
        } catch (IOException | IllegalArgumentException e) {
            logger.warn("The location file could not be downloaded from <{}>: {}", source, e.getMessage());
            return false;
        } finally {
            try {
                Files.deleteIfExists(part);
            } catch (IOException e) {
                logger.debug("The rest of a download could not be deleted", e);
            }
            http.connectionPool().evictAll();
            http.dispatcher().executorService().shutdown();
        }
    }

    static InputStream unpacked(InputStream file) throws IOException {
        BufferedInputStream start = new BufferedInputStream(file);
        start.mark(2);
        boolean packed = start.read() == 0x1f && start.read() == 0x8b;
        start.reset();
        return packed ? new GZIPInputStream(start) : start;
    }

    private static Reader read(Path file) throws IOException {
        // Mapped, so a large file does not fill the memory of the server.
        return new Reader(file.toFile(), Reader.FileMode.MEMORY_MAPPED);
    }

    @Override
    public GeoResponse getCountryCode(String ip) {
        Reader file = reader;
        if (file == null) {
            // Null is not remembered, so the next login asks again.
            return null;
        }
        try {
            InetAddress address = InetAddress.getByName(ip);
            if (address.isLoopbackAddress() || address.isSiteLocalAddress() || address.isAnyLocalAddress()) {
                return GeoLocation.UNKNOWN;
            }
            Map<?, ?> found = file.get(address, Map.class);
            return found == null ? GeoLocation.UNKNOWN : location(found);
        } catch (Exception e) {
            logger.warn("The location of an address could not be read: {}", e.toString());
            return GeoLocation.UNKNOWN;
        }
    }

    /** City files say {@code country.iso_code} and {@code location}, the free country file only {@code country_code}. */
    static GeoResponse location(Map<?, ?> found) {
        Object code = found.get("country") instanceof Map<?, ?> country ? country.get("iso_code") : found.get("country_code");
        int id = code == null ? -1 : Country.getIndexByCode(code.toString());
        if (id < 0) {
            return GeoLocation.UNKNOWN;
        }
        if (found.get("location") instanceof Map<?, ?> place && place.get("latitude") instanceof Number latitude
                && place.get("longitude") instanceof Number longitude) {
            return new GeoResponse(id, latitude.floatValue(), longitude.floatValue());
        }
        float[] center = CountryCenters.of(code.toString().toUpperCase(java.util.Locale.ROOT));
        return center == null ? new GeoResponse(id, 0, 0) : new GeoResponse(id, center[0], center[1]);
    }
}
