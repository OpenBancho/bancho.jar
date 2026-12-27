package com.osuserverlist.bjar.modules.main;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.osuserverlist.bjar.modules.main.GeoLocation.Country;

class GeoDatabaseTest {

    @Test
    void bothKindsOfFilesAreUnderstood() {
        var city = GeoDatabase.location(Map.of("country", Map.of("iso_code", "DE"), "location", Map.of("latitude", 52.5, "longitude", 13.4)));
        assertEquals("DE", Country.getById(city.getCountryId()).name());
        assertEquals(52.5f, city.getLatitude());
        assertEquals(13.4f, city.getLongitude());

        var country = GeoDatabase.location(Map.of("country_code", "DE"));
        assertEquals("DE", Country.getById(country.getCountryId()).name());
        assertEquals(51f, country.getLatitude());
        assertEquals(10f, country.getLongitude());

        assertEquals(GeoLocation.UNKNOWN, GeoDatabase.location(Map.of("country_code", "??")));
        assertEquals(GeoLocation.UNKNOWN, GeoDatabase.location(Map.of()));
    }

    @Test
    void everyCountryHasAPlaceOnTheMap() {
        Set<String> noPlace = Set.of("XX", "OC", "EU", "A1", "A2", "O1");
        for (Country country : Country.values()) {
            float[] center = CountryCenters.of(country.name());
            if (noPlace.contains(country.name())) {
                assertNull(center, country.name());
                continue;
            }
            assertNotNull(center, country.name());
            assertTrue(Math.abs(center[0]) <= 90 && Math.abs(center[1]) <= 180, country.name());
        }
    }

    @Test
    void packedFilesAreUnpacked() throws Exception {
        byte[] content = { 1, 2, 3 };
        ByteArrayOutputStream packed = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(packed)) {
            gzip.write(content);
        }
        assertArrayEquals(content, GeoDatabase.unpacked(new ByteArrayInputStream(packed.toByteArray())).readAllBytes());
        assertArrayEquals(content, GeoDatabase.unpacked(new ByteArrayInputStream(content)).readAllBytes());
    }

    @Test
    void withoutAUsableFileThereIsNoCountryAndNoError(@TempDir Path directory) throws Exception {
        GeoDatabase database = new GeoDatabase(directory, null);
        assertFalse(database.open());
        Files.writeString(directory.resolve("geolocation.mmdb"), "not a location file");
        assertFalse(database.open());
        assertNull(database.getCountryCode("8.8.8.8"));
        assertEquals(GeoLocation.UNKNOWN, new GeoLocation.CachingGeoProvider(database).getCountryCode("8.8.8.8"));
    }
}
