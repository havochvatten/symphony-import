package se.havochvatten.symphonyconfig.setup.model;

import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * The coordinate reference system of a GeoTIFF, as its GeoKeys.
 *
 * @param epsg the EPSG code the raster names, or null for a user-defined CRS
 * @param keys GeoKey id to value: an Integer, a double[] or a String
 */
public record RasterCrs(@Nullable Integer epsg, Map<Integer, Object> keys) {

    /** Free-text citations, which tools word differently for the same CRS. */
    static final Set<Integer> CITATION_KEYS = Set.of(
        1026, // GTCitationGeoKey
        2049, // GeogCitationGeoKey
        3073  // PCSCitationGeoKey
    );

    /**
     * Keys that do not define the CRS: the citations; ModelType, which ArcGIS-flavoured files leave
     * user-defined for the same CRS; and RasterType, which only says how the origin is given and is
     * accounted for in the grid.
     */
    private static final Set<Integer> IGNORED_KEYS = Set.of(
        1024, // GTModelTypeGeoKey
        1025, // GTRasterTypeGeoKey
        1026, 2049, 3073
    );

    public RasterCrs {
        Map<Integer, Object> defining = new HashMap<>(keys);
        defining.keySet().removeAll(IGNORED_KEYS);
        keys = Map.copyOf(defining);
    }

    /** Same EPSG code when both rasters name one, otherwise the same defining GeoKeys and values. */
    public boolean sameAs(RasterCrs other) {
        if (epsg != null && other.epsg != null) {
            return epsg.equals(other.epsg);
        }
        if (!keys.keySet().equals(other.keys.keySet())) {
            return false;
        }
        return keys.entrySet().stream()
            .allMatch(key -> Objects.deepEquals(key.getValue(), other.keys.get(key.getKey())));
    }

    /**
     * @return "EPSG:3035 vs EPSG:3006" and the like; between two user-defined CRSs, also the GeoKeys that
     * differ, since their names alone would not tell them apart
     */
    public String describeDifferenceFrom(RasterCrs other) {
        String names = this + " vs " + other;
        if (epsg != null || other.epsg != null) {
            return names;
        }
        Set<Integer> ids = new TreeSet<>(keys.keySet());
        ids.addAll(other.keys.keySet());
        List<String> differing = ids.stream()
            .filter(id -> !Objects.deepEquals(keys.get(id), other.keys.get(id)))
            .map(id -> String.format("GeoKey %d (%s vs %s)", id, format(keys.get(id)), format(other.keys.get(id))))
            .toList();
        return names + ", differing in " + String.join(", ", differing);
    }

    private static String format(@Nullable Object value) {
        if (value == null) {
            return "absent";
        }
        if (value instanceof double[] doubles) {
            return doubles.length == 1 ? String.valueOf(doubles[0]) : Arrays.toString(doubles);
        }
        return String.valueOf(value);
    }

    @Override
    public String toString() {
        return epsg != null ? "EPSG:" + epsg : "user-defined CRS";
    }
}
