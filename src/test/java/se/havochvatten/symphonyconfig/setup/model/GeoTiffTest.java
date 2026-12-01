package se.havochvatten.symphonyconfig.setup.model;

import org.apache.commons.cli.ParseException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import se.havochvatten.symphonyconfig.TestBase;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GeoTiffTest {

    private static final String BASELINE_RESOURCES = "src/test/resources/baseline/";

    private static GeoTiff fixture(String name) throws ParseException {
        return GeoTiff.read(BASELINE_RESOURCES + name);
    }

    @Test
    void countsTheBandsOfABaselineRaster() throws ParseException {
        assertEquals(4, GeoTiff.read(TestBase.TEST_TIFF_E_PATH).bandCount());
    }

    @Test
    void countsTheBandsOfATiledCompressedRaster() throws ParseException {
        assertEquals(13, fixture("geotiff-13-bands-tiled-deflate.tif").bandCount());
    }

    @Test
    void countsTheBandsOfABigTiff() throws ParseException {
        assertEquals(5, fixture("geotiff-5-bands-bigtiff.tif").bandCount());
    }

    @Test
    void countsTheBandsOfTheRasterRatherThanItsInternalMask() throws ParseException {
        assertEquals(3, fixture("geotiff-3-bands-internal-mask.tif").bandCount());
    }

    @Test
    void readsTheTagsWithoutReadingThePixelData() throws ParseException {
        // Baseline rasters can be gigabytes, so pixel data must not be loaded to count bands
        assertEquals(4, fixture("geotiff-4-bands-pixel-data-missing.tif").bandCount());
    }

    @Test
    void countsOneBandWhenSamplesPerPixelIsAbsent() throws ParseException {
        // TIFF 6.0: SamplesPerPixel defaults to 1
        assertEquals(1, fixture("no-samples-per-pixel.tiff").bandCount());
    }

    @Test
    void namesTheFileWhenItIsNotATiff() {
        ParseException e = assertThrows(ParseException.class, () -> fixture("not-a-tiff.png"));
        assertTrue(e.getMessage().contains("not-a-tiff.png"), e.getMessage());
    }

    @Test
    void namesTheFileWhenItIsEmpty(@TempDir Path dir) throws IOException {
        String empty = Files.createFile(dir.resolve("empty.tif")).toString();

        ParseException e = assertThrows(ParseException.class, () -> GeoTiff.read(empty));
        assertTrue(e.getMessage().contains("empty.tif"), e.getMessage());
    }

    @Test
    void acceptsARasterWithACrsAndGeoreferencing() {
        assertDoesNotThrow(() -> GeoTiff.read(TestBase.TEST_TIFF_E_PATH).validateGeoreferencing());
    }

    @Test
    void acceptsGeoreferencingByModelTransformation() {
        assertDoesNotThrow(() -> fixture("geotiff-rotated-model-transformation.tif").validateGeoreferencing());
    }

    @Test
    void rejectsARasterWithoutACrs() throws ParseException {
        // Symphony would read it as WGS84 and calculate on the wrong area
        GeoTiff raster = fixture("geotiff-georeferencing-without-crs.tif");

        ParseException e = assertThrows(ParseException.class, raster::validateGeoreferencing);
        assertTrue(e.getMessage().contains("geotiff-georeferencing-without-crs.tif"), e.getMessage());
        assertTrue(e.getMessage().contains("coordinate reference system"), e.getMessage());
    }

    @Test
    void rejectsARasterWithoutGeoreferencing() throws ParseException {
        // Symphony cannot read it at all
        GeoTiff raster = fixture("geotiff-crs-without-georeferencing.tif");

        ParseException e = assertThrows(ParseException.class, raster::validateGeoreferencing);
        assertTrue(e.getMessage().contains("geotiff-crs-without-georeferencing.tif"), e.getMessage());
        assertTrue(e.getMessage().contains("georeferencing"), e.getMessage());
    }

    @Test
    void rejectsGeoreferencingInFilesNextToTheRaster() throws ParseException {
        GeoTiff raster = fixture("tiff-with-world-file.tif");

        ParseException e = assertThrows(ParseException.class, raster::validateGeoreferencing);
        assertTrue(e.getMessage().contains("gdal_translate"), e.getMessage());
    }

    private static final String REFERENCE = "geotiff-grid-reference.tif";

    private static ParseException gridMismatch(String other) throws ParseException {
        GeoTiff reference = fixture(REFERENCE);
        GeoTiff raster = fixture(other);
        ParseException e = assertThrows(ParseException.class, () -> reference.validateSameGrid(raster));
        assertTrue(e.getMessage().contains(REFERENCE), e.getMessage());
        assertTrue(e.getMessage().contains(other), e.getMessage());
        assertTrue(e.getMessage().contains("gdalwarp"), e.getMessage());
        return e;
    }

    @Test
    void acceptsTwoRastersOnTheSameGrid() throws ParseException {
        GeoTiff reference = fixture(REFERENCE);

        assertDoesNotThrow(() -> reference.validateSameGrid(fixture(REFERENCE)));
        // Same grid, other band count, tiling and compression
        assertDoesNotThrow(() -> reference.validateSameGrid(fixture("geotiff-13-bands-tiled-deflate.tif")));
    }

    @Test
    void pixelIsPointDescribesTheSameGrid() throws ParseException {
        GeoTiff reference = fixture(REFERENCE);

        assertDoesNotThrow(() -> reference.validateSameGrid(fixture("geotiff-grid-pixel-is-point.tif")));
    }

    @Test
    void rejectsAShiftedOrigin() throws ParseException {
        ParseException e = gridMismatch("geotiff-grid-shifted-origin.tif");
        assertTrue(e.getMessage().contains("origin: "), e.getMessage());
    }

    @Test
    void rejectsAnotherPixelSize() throws ParseException {
        ParseException e = gridMismatch("geotiff-grid-pixel-size-200.tif");
        assertTrue(e.getMessage().contains("pixel size: "), e.getMessage());
    }

    @Test
    void rejectsAnotherSize() throws ParseException {
        ParseException e = gridMismatch("geotiff-grid-size-5.tif");
        assertTrue(e.getMessage().contains("size: 4 x 4 vs 5 x 5"), e.getMessage());
    }

    @Test
    void rejectsAnotherCrs() throws ParseException {
        ParseException e = gridMismatch("geotiff-grid-epsg-3006.tif");
        assertTrue(e.getMessage().contains("CRS: "), e.getMessage());
        assertTrue(e.getMessage().contains("EPSG:3035"), e.getMessage());
        assertTrue(e.getMessage().contains("EPSG:3006"), e.getMessage());
    }

    @Test
    void namesAGeographicCrs() throws ParseException {
        ParseException e = gridMismatch("geotiff-grid-epsg-4326.tif");
        assertTrue(e.getMessage().contains("EPSG:4326"), e.getMessage());
    }

    @Test
    void listsEveryDifference() throws ParseException {
        ParseException e = gridMismatch("geotiff-grid-size-5-pixel-size-200.tif");
        assertTrue(e.getMessage().contains("size: 4 x 4"), e.getMessage());
        assertTrue(e.getMessage().contains("pixel size: "), e.getMessage());
    }

    @Test
    void reportsARotationDifference() throws ParseException {
        ParseException e = gridMismatch("geotiff-rotated-model-transformation.tif");
        assertTrue(e.getMessage().contains("rotation: "), e.getMessage());
    }

    @Test
    void validatesGeoreferencingBeforeComparing() throws ParseException {
        GeoTiff reference = fixture(REFERENCE);
        GeoTiff withoutCrs = fixture("geotiff-georeferencing-without-crs.tif");

        ParseException e = assertThrows(ParseException.class, () -> reference.validateSameGrid(withoutCrs));
        assertTrue(e.getMessage().contains("coordinate reference system"), e.getMessage());
    }

    @Test
    void gdalwarpHintReproducesTheReferenceGrid() throws ParseException {
        // -tr and -te define the grid exactly; -tap would snap the extent to multiples of the pixel
        // size and move a grid whose origin is not such a multiple
        ParseException e = gridMismatch("geotiff-grid-shifted-origin.tif");
        assertTrue(e.getMessage().contains(
            "gdalwarp -t_srs EPSG:3035 -tr 250.0 250.0 -te 4500000.0 3799000.0 4501000.0 3800000.0 "), e.getMessage());
    }

    @Test
    void acceptsTheSameGeographicCrsWrittenForArcGis() throws ParseException {
        // GDAL's ESRI_PE flavour writes ModelType user-defined with GeographicType 4326
        GeoTiff kenya = fixture("geotiff-grid-epsg-4326.tif");

        assertDoesNotThrow(() -> kenya.validateSameGrid(fixture("geotiff-grid-epsg-4326-esri.tif")));
    }

    @Test
    void acceptsGeoAsciiParamsPaddedWithNul() throws ParseException {
        // Accepted before the grid check existed: the citation text is not part of the CRS
        GeoTiff kenya = fixture("geotiff-grid-epsg-4326.tif");

        assertDoesNotThrow(() -> kenya.validateSameGrid(fixture("geotiff-grid-epsg-4326-ascii-nul.tif")));
    }

    @Test
    void ignoresCitationsItCannotRead() {
        // GTCitationGeoKey pointing into a GeoAsciiParams tag that is missing: not part of the CRS
        assertDoesNotThrow(() -> GeoTiff.parseGeoKeys(new int[]{1, 1, 0, 1, 1026, 34737, 50, 0}, null, null));
    }

    @Test
    void rejectsAGeoKeyOffsetPastGeoDoubleParams() {
        ParseException e = assertThrows(ParseException.class,
            () -> GeoTiff.parseGeoKeys(new int[]{1, 1, 0, 1, 3088, 34736, 1, 5}, new double[]{1.0}, null));
        assertTrue(e.getMessage().contains("GeoDoubleParams"), e.getMessage());
    }

    @Test
    void rejectsAGeoKeyOffsetPastGeoAsciiParams() {
        ParseException e = assertThrows(ParseException.class,
            () -> GeoTiff.parseGeoKeys(new int[]{1, 1, 0, 1, 3000, 34737, 8, 4}, null, "abc|".getBytes()));
        assertTrue(e.getMessage().contains("GeoAsciiParams"), e.getMessage());
    }

    @Test
    void rejectsATruncatedModelTiepoint() {
        ParseException e = assertThrows(ParseException.class,
            () -> GeoTiff.geoTransform(null, new double[]{0, 0}, new double[]{1, 1, 0}));
        assertTrue(e.getMessage().contains("ModelTiepoint"), e.getMessage());
    }

    @Test
    void rejectsATruncatedModelTransformation() {
        ParseException e = assertThrows(ParseException.class,
            () -> GeoTiff.geoTransform(new double[]{1, 2}, null, null));
        assertTrue(e.getMessage().contains("ModelTransformation"), e.getMessage());
    }

    @Test
    void namesTheGeoKeysWhereTwoUserDefinedCrsDiffer() throws ParseException {
        // Without EPSG codes, "user-defined CRS vs user-defined CRS" alone would not say what differs
        GeoTiff lon10 = fixture("geotiff-grid-laea-without-code.tif");
        GeoTiff lon11 = fixture("geotiff-grid-laea-without-code-lon-0-11.tif");

        ParseException e = assertThrows(ParseException.class, () -> lon10.validateSameGrid(lon11));
        assertTrue(e.getMessage().contains("GeoKey 3088 (10.0 vs 11.0)"), e.getMessage());
    }

    @Test
    void suggestsAssigningTheCodeWhenOnlyOneRasterNamesIt() throws ParseException {
        GeoTiff withCode = fixture(REFERENCE);
        GeoTiff withoutCode = fixture("geotiff-grid-laea-without-code.tif");

        for (ParseException e : List.of(
                assertThrows(ParseException.class, () -> withCode.validateSameGrid(withoutCode)),
                assertThrows(ParseException.class, () -> withoutCode.validateSameGrid(withCode)))) {
            assertTrue(e.getMessage().contains("gdal_translate -a_srs EPSG:3035 "), e.getMessage());
        }
    }

    @Test
    void givesNoExtentForARotatedGrid() throws ParseException {
        // -te cannot describe a rotated grid
        GeoTiff rotated = fixture("geotiff-rotated-model-transformation.tif");
        GeoTiff reference = fixture(REFERENCE);

        ParseException e = assertThrows(ParseException.class, () -> rotated.validateSameGrid(reference));
        assertFalse(e.getMessage().contains("-te "), e.getMessage());
        assertTrue(e.getMessage().contains("rotated"), e.getMessage());
    }
}
