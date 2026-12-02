package se.havochvatten.symphonyconfig.CLI;

import org.apache.commons.dbutils.handlers.ScalarHandler;
import org.junit.jupiter.api.Test;
import se.havochvatten.symphonyconfig.setup.SymphonySetup;
import se.havochvatten.symphonyconfig.setup.model.Baseline;
import se.havochvatten.symphonyconfig.setup.model.BaselineVersion;

import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Tests for importing baselines and national areas using configuration files.
 */
public class FileBasedImportTest extends CliTestBase {
    private static final String JSON_CONFIG_PATH = "src/test/resources/import/baseline-import-full.json";
    private static final String YAML_CONFIG_PATH = "src/test/resources/import/baseline-import-full.yaml";

    private static final String MINIMAL_CONFIG_PATH = "src/test/resources/import/baseline-minimal.yaml";
    private static final String NATIONAL_AREAS_CONFIG_PATH = "src/test/resources/import/national-areas-import.yaml";
    private static final String MAXVALUE_CONFIG_PATH = "src/test/resources/import/baseline-import-maxvalue.yaml";
    private static final String FAULTY_METADATA_CONFIG_PATH = "src/test/resources/import/baseline-import-faulty-metadata.yaml";
    private static final String FAULTY_CALCAREA_CONFIG_PATH = "src/test/resources/import/baseline-import-faulty-calcarea.yaml";
    private static final String OTHER_CRS_CALCAREA_CONFIG_PATH = "src/test/resources/import/baseline-import-calcarea-other-crs.yaml";

    // Lies on another grid than the config file's rasters: other origin and size
    private static final String OTHER_GRID_TIFF = absoluteResourcePath("/baseline/geotiff-grid-reference.tif");

    public FileBasedImportTest() {
        super(false);
    }

    @Test
    void importNewBaselineWithCalibratedCalculationArea() throws Exception {
        String[] args = testCaseArgs("-f", MAXVALUE_CONFIG_PATH);

        queueInteraction(() -> {
            SymphonySetup setup = new SymphonySetup(args);
            assertFalse(setup.hasFailed(), displaceErr.toString());
        }, "y", "y", "y", "y", "y");  // 5 confirmations: baseline, 2 metadata, matrix, calc areas

        Integer bvId = getDbInterface().baselineVersionIdByName(TEST_BASELINE_NAME);
        assertNotNull(bvId, "Baseline version should be created");
        this.bvId = bvId;  // lets TestBase.tearDown remove the baseline and its areas

        assertEquals(3098.8, getDbInterface().getCalculationAreaMaxValue(bvId, "test-calc-area-calibrated"));
        assertNull(getDbInterface().getCalculationAreaMaxValue(bvId, "test-calc-area-uncalibrated"));
        assertTrue(getDbInterface().isCalculationAreaDefault(bvId, "test-calc-area-calibrated"));
        assertEquals(0, getDbInterface().countCalculationAreaPolygonsWithoutGeometry(bvId));
    }

    @Test
    void importFullBaselineFromJSON() {
        // cli arguments
        // -f   [configuration file path]
        // -bvpE [override ecosystem GeoTIFF path]   // optional override
        // -bvpP [override pressure GeoTIFF path]    // optional override
        String[] args = testCaseArgs("-f", JSON_CONFIG_PATH,
                "-bvpE", TEST_TIFF_E_PATH,  // Override paths from config
                "-bvpP", TEST_TIFF_P_PATH);

        queueInteraction(() -> {
            new SymphonySetup(args);

            try {
                // Assert that the baseline was created
                Integer bvId = getDbInterface().baselineVersionIdByName(TEST_BASELINE_NAME);
                assertNotNull(bvId, "Baseline version should be created");
                this.bvId = bvId;

                // Assert the baseline has the expected bilingual metadata and matrix
                Baseline bl = getDbInterface().getBaseline(bvId);
                assertBilingualMatrixBaseline(bl);

            } catch (SQLException ex) {
                fail("Database error: " + ex.getMessage());
            }
        }, "y", "y", "y", "y", "y");  // 5 confirmations: baseline, 2 metadata, matrix, calc areas
    }

    @Test
    void importFullBaselineFromJSONWithRelativePaths() {
        // Test without overriding paths - let config use relative paths
        String[] args = testCaseArgs("-f", JSON_CONFIG_PATH);

        queueInteraction(() -> {
            new SymphonySetup(args);

            try {
                Integer bvId = getDbInterface().baselineVersionIdByName(TEST_BASELINE_NAME);
                assertNotNull(bvId, "Baseline version should be created with relative paths");
                this.bvId = bvId;

                Baseline bl = getDbInterface().getBaseline(bvId);
                assertBilingualMatrixBaseline(bl);

            } catch (SQLException ex) {
                fail("Database error: " + ex.getMessage());
            }
        }, "y", "y", "y", "y", "y");
    }

    @Test
    void importFullBaselineFromYAML() {
        // cli arguments
        // -f   [configuration file path]
        // -bvpE [override ecosystem GeoTIFF path]   // optional override
        // -bvpP [override pressure GeoTIFF path]    // optional override
        String[] args = testCaseArgs("-f", YAML_CONFIG_PATH,
                "-bvpE", TEST_TIFF_E_PATH,  // Override paths from config
                "-bvpP", TEST_TIFF_P_PATH);

        queueInteraction(() -> {
            new SymphonySetup(args);

            try {
                // Assert that the baseline was created
                Integer bvId = getDbInterface().baselineVersionIdByName(TEST_BASELINE_NAME);
                assertNotNull(bvId, "Baseline version should be created");
                this.bvId = bvId;

                // Assert the baseline has the expected bilingual metadata and matrix
                Baseline bl = getDbInterface().getBaseline(bvId);
                assertBilingualMatrixBaseline(bl);

            } catch (SQLException ex) {
                fail("Database error: " + ex.getMessage());
            }
        }, "y", "y", "y", "y", "y");  // 5 confirmations: baseline, 2 metadata, matrix, calc areas
    }

    @Test
    void importFullBaselineFromYAMLWithRelativePaths() {
        // Test without overriding paths - let config use relative paths
        String[] args = testCaseArgs("-f", YAML_CONFIG_PATH);

        queueInteraction(() -> {
            new SymphonySetup(args);

            try {
                Integer bvId = getDbInterface().baselineVersionIdByName(TEST_BASELINE_NAME);
                assertNotNull(bvId, "Baseline version should be created with relative paths");
                this.bvId = bvId;

                Baseline bl = getDbInterface().getBaseline(bvId);
                assertBilingualMatrixBaseline(bl);

            } catch (SQLException ex) {
                fail("Database error: " + ex.getMessage());
            }
        }, "y", "y", "y", "y", "y");
    }

    @Test
    void importMinimalBaselineFromYAML() {
        // Test creating a minimal baseline with only required fields
        String[] args = testCaseArgs("-f", MINIMAL_CONFIG_PATH,
                "-bvpE", TEST_TIFF_E_PATH,
                "-bvpP", TEST_TIFF_P_PATH);

        queueInteraction(() -> {
            new SymphonySetup(args);

            try {
                Integer bvId = getDbInterface().baselineVersionIdByName("minimal-baseline");
                assertNotNull(bvId, "Minimal baseline version should be created");
                this.bvId = bvId;

                BaselineVersion installedBaseline = getDbInterface().getBaselineVersion(bvId);
                assertNotNull(installedBaseline);
                assertEquals("minimal-baseline", installedBaseline.getName());
                assertEquals("A minimal baseline version for testing", installedBaseline.getDescription());
                assertEquals("2026-07-01", installedBaseline.getValidFrom().toString());

            } catch (SQLException ex) {
                fail("Database error: " + ex.getMessage());
            }
        }, "y");  // baseline only
    }

    @Test
    void importNationalAreasFromYAML() {
        // Test national areas import
        String[] args = testCaseArgs("-f", NATIONAL_AREAS_CONFIG_PATH);

        queueInteraction(() -> {
            new SymphonySetup(args);

            assertNationalAreasImportSuccess();
            getDbInterface().cleanNationalAreas();

        }, "y");
    }

    @Test
    void commandLineGeoTiffOverridesTheConfigValue() throws SQLException {
        // Deliberately pass the PRESSURE tiff as the ECOSYSTEM override so the two differ:
        // baseline-minimal.yaml's own ecoPath resolves to TEST_TIFF_E_PATH, so overriding with
        // that same file would pass whether the CLI or the config file actually won.
        String[] args = testCaseArgs("-f", MINIMAL_CONFIG_PATH,
            "-bvpE", TEST_TIFF_P_PATH);

        try {
            queueInteraction(() -> new SymphonySetup(args), "y");

            String stored = getDbInterface().query(String.format(
                "SELECT bver_ecofilepath FROM %s.baselineversion WHERE bver_name = ?", dbSchema),
                new ScalarHandler<String>(), "minimal-baseline");

            assertEquals(TEST_TIFF_P_PATH, stored,
                "-bvpE must take precedence over the config file's ecoPath");
        } finally {
            Integer id = getDbInterface().getBaselineVersionByName("minimal-baseline");
            if (id != null) {
                getDbInterface().cleanBaselineVersion(id);
            }
        }
    }

    @Test
    void failedMetadataLeavesNoBaselineVersion() throws SQLException {
        assertFailedImportLeavesNoBaselineVersion(FAULTY_METADATA_CONFIG_PATH);
    }

    @Test
    void failedCalculationAreasLeaveNoBaselineVersion() throws SQLException {
        // Metadata and matrix are already written when the calculation areas fail
        assertFailedImportLeavesNoBaselineVersion(FAULTY_CALCAREA_CONFIG_PATH);
    }

    @Test
    void calculationAreasInAnotherCrsLeaveNoBaselineVersion() throws SQLException {
        // The CRS refusal comes after the baseline version and its metadata and matrix are written
        assertFailedImportLeavesNoBaselineVersion(OTHER_CRS_CALCAREA_CONFIG_PATH);

        String err = displaceErr.toString();
        assertTrue(err.contains("EPSG:3035"), err);
        assertTrue(err.contains("The baseline version installed by this run has been removed again."), err);
    }

    @Test
    void aDatabaseErrorIsReportedAsSuchAndRolledBack() throws SQLException {
        getDbInterface().failEvery("INSERT", "meta_bands", "simulated database failure");
        try {
            assertFailedImportLeavesNoBaselineVersion(MAXVALUE_CONFIG_PATH);

            String err = displaceErr.toString();
            assertTrue(err.contains("Database error: ") && err.contains("simulated database failure"), err);
            assertTrue(err.contains("has been removed again"), err);
        } finally {
            getDbInterface().stopFailing("meta_bands");
        }
    }

    @Test
    void aBaselineVersionThatCannotBeRemovedIsReportedWithAWayForward() throws SQLException {
        getDbInterface().failEvery("DELETE", "baselineversion", "simulated removal failure");
        try {
            queueInteraction(() -> assertTrue(new SymphonySetup(testCaseArgs("-f", FAULTY_METADATA_CONFIG_PATH)).hasFailed()),
                "y", "y", "y", "y");

            Integer id = getDbInterface().baselineVersionIdByName(TEST_BASELINE_NAME);
            assertNotNull(id, "The trigger should have kept the baseline version");
            String err = displaceErr.toString();
            assertTrue(err.contains(String.format("(id %d) could not be removed", id)), err);
            assertTrue(err.contains("simulated removal failure"), err);
            assertTrue(err.contains(String.format("update against baseline version id %d", id)), err);
        } finally {
            getDbInterface().stopFailing("baselineversion");
            Integer id = getDbInterface().getBaselineVersionByName(TEST_BASELINE_NAME);
            if (id != null) {
                getDbInterface().cleanBaselineVersion(id);
                getDbInterface().cleanCalculationAreas(id);
            }
        }
    }

    private void assertFailedImportLeavesNoBaselineVersion(String configPath) throws SQLException {
        String[] args = testCaseArgs("-f", configPath);

        try {
            queueInteraction(() -> {
                SymphonySetup setup = new SymphonySetup(args);
                assertTrue(setup.hasFailed(), "The faulty import should fail");
            }, "y", "y", "y", "y");

            assertNull(getDbInterface().baselineVersionIdByName(TEST_BASELINE_NAME),
                "A failed newBaseline run must not leave its baseline version behind");
        } finally {
            Integer id = getDbInterface().getBaselineVersionByName(TEST_BASELINE_NAME);
            if (id != null) {
                getDbInterface().cleanBaselineVersion(id);
                getDbInterface().cleanCalculationAreas(id);
            }
        }
    }

    @Test
    void failOnMissingConfigFile() {
        // Test error handling for non-existent config file
        String[] args = testCaseArgs("-f", "src/test/resources/import/nonexistent.yaml");

        queueInteraction(() -> {
            new SymphonySetup(args);

            // Should produce an error message
            String errorOutput = displaceErr.toString();
            assertTrue(errorOutput.contains("Configuration file not found") ||
                            errorOutput.contains("Error reading configuration file"),
                    "Should report missing config file error");
        });
    }

    @Test
    void newBaselineFromAConfigFileStopsWhenTheStacksAreOnDifferentGrids() {
        String[] args = testCaseArgs("-f", MINIMAL_CONFIG_PATH, "-bvpP", OTHER_GRID_TIFF);

        // No answer queued: the import must stop before asking
        queueInteraction(() -> assertTrue(new SymphonySetup(args).hasFailed()));

        String err = displaceErr.toString();
        assertTrue(err.contains("origin: ") && err.contains("gdalwarp"), err);
        assertFalse(displaceOut.toString().contains("Pending baseline version installation"), displaceOut.toString());
        assertNull(getDbInterface().getBaselineVersionByName("minimal-baseline"));
    }
}
