package se.havochvatten.symphonyconfig.setup.model;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RasterGridTest {

    private static final RasterCrs LAEA = new RasterCrs(3035, Map.of(3072, 3035));
    private static final RasterCrs WGS84 = new RasterCrs(4326, Map.of(1024, 2, 2048, 4326));

    private static RasterGrid grid(RasterCrs crs, int width, int height, double... geoTransform) {
        return new RasterGrid(crs, width, height, geoTransform);
    }

    private static RasterGrid laea(double originX) {
        return grid(LAEA, 4, 4, originX, 250, 0, 3800000, 0, -250);
    }

    private static RasterGrid wgs84(double originX) {
        return grid(WGS84, 4, 4, originX, 0.00224, 0, -1.0, 0, -0.00224);
    }

    @Test
    void sameGridHasNoDifferences() {
        assertEquals(List.of(), laea(4500000).differencesFrom(laea(4500000)));
    }

    @Test
    void roundingNoiseIsNotADifference() {
        assertEquals(List.of(), laea(4500000.0000001).differencesFrom(laea(4500000.0)));
    }

    @Test
    void toleranceScalesWithAGeographicPixelSize() {
        // Kenya: 0.00224 degree pixels. Rounding passes, half a cell does not.
        assertEquals(List.of(), wgs84(36.0 + 1e-10).differencesFrom(wgs84(36.0)));

        List<String> differences = wgs84(36.0 + 0.00112).differencesFrom(wgs84(36.0));
        assertEquals(1, differences.size(), differences.toString());
        assertTrue(differences.get(0).startsWith("origin: "), differences.toString());
    }

    @Test
    void crsWithDifferentCitationsIsTheSame() {
        // Two tools describing the same user-defined CRS label it differently (GTCitationGeoKey 1026)
        Map<Integer, Object> gdal = Map.of(1024, 1, 3072, 32767, 3088, new double[]{52.0}, 1026, "made by GDAL");
        Map<Integer, Object> arcgis = Map.of(1024, 1, 3072, 32767, 3088, new double[]{52.0}, 1026, "made by ArcGIS");
        Map<Integer, Object> otherCentre = Map.of(1024, 1, 3072, 32767, 3088, new double[]{10.0}, 1026, "made by GDAL");

        assertTrue(new RasterCrs(null, gdal).sameAs(new RasterCrs(null, arcgis)));
        assertFalse(new RasterCrs(null, gdal).sameAs(new RasterCrs(null, otherCentre)));
    }

    @Test
    void sameEpsgCodeIsTheSameCrs() {
        RasterCrs bare = new RasterCrs(3035, Map.of(1024, 1, 3072, 3035));
        RasterCrs withUnits = new RasterCrs(3035, Map.of(1024, 1, 3072, 3035, 3076, 9001));

        assertTrue(bare.sameAs(withUnits));
    }

    @Test
    void modelTypeAloneDoesNotMakeAnotherCrs() {
        // GDAL's default and ESRI_PE flavours differ in ModelType (1024) for the same user-defined CRS
        Map<Integer, Object> gdal = Map.of(1024, 1, 3072, 32767, 3088, new double[]{52.0});
        Map<Integer, Object> esri = Map.of(1024, 32767, 3072, 32767, 3088, new double[]{52.0});

        assertTrue(new RasterCrs(null, gdal).sameAs(new RasterCrs(null, esri)));
    }
}
