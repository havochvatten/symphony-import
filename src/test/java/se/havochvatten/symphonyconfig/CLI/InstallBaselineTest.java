package se.havochvatten.symphonyconfig.CLI;

import org.junit.jupiter.api.Test;
import se.havochvatten.symphonyconfig.setup.SymphonySetup;
import se.havochvatten.symphonyconfig.setup.model.Baseline;
import se.havochvatten.symphonyconfig.setup.model.BaselineVersion;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.*;

class InstallBaselineTest extends CliTestBase {
    private static final String TEST_BASELINE_NAME = "test-import-tiff";
    private static final String TEST_BASELINE_TITLE = "Baseline version title";
    private static final String TEST_BASELINE_DESC = "Baseline version description";
    private static final String TEST_VALID_FROM_DATE = "2030-01-01";

    // Lies on another grid than TEST_TIFF_E_PATH: other origin and size
    private static final String OTHER_GRID_TIFF = absoluteResourcePath("/baseline/geotiff-grid-reference.tif");

    public InstallBaselineTest() {
        super(false);
    }

    @Test
    void invokeInstallOnlyNewBaselineVersionWithValidFrom() {

        // cli arguments
        // -n    [install new baseline version]
        // -bvN  [baseline version name]                // mandatory, unique
        // -bvT  [baseline version title]               // non-mandatory
        // -bvD  [baseline version description]         // non-mandatory
        // -bvV  [baseline version valid to]            // non-mandatory ISO 8601 date
        // -bvpE [baseline version Ecosystems GeoTIFF]  // mandatory valid local path
        // -bvpE [baseline version Pressures GeoTIFF]   // mandatory valid local path
        String[] args = testCaseArgs("-n",
            "-bvN", TEST_BASELINE_NAME,
            "-bvT", TEST_BASELINE_TITLE,
            "-bvD", TEST_BASELINE_DESC,
            "-bvV", TEST_VALID_FROM_DATE,
            "-bvpE", TEST_TIFF_E_PATH,
            "-bvpP", TEST_TIFF_P_PATH);

        queueInteraction(() -> {
            new SymphonySetup(args);

            try {
                assertTestBaselineVersion();

            } catch (SQLException ex) {
                fail(ex.getMessage());
            }
        }, "y");
    }

    @Test
    void failedMetadataLeavesNoBaselineVersion() throws SQLException {
        String[] args = testCaseArgs("-n",
            "-bvN", TEST_BASELINE_NAME,
            "-bvV", TEST_VALID_FROM_DATE,
            "-bvpE", TEST_TIFF_E_PATH,
            "-bvpP", TEST_TIFF_P_PATH,
            "-md", csvMetaFileEmptyTheme,
            "-mdL", "en");

        try {
            queueInteraction(() -> {
                SymphonySetup setup = new SymphonySetup(args);
                assertTrue(setup.hasFailed(), "The faulty metadata should fail the run");
            }, "y", "y");

            assertNull(getDbInterface().baselineVersionIdByName(TEST_BASELINE_NAME),
                "A failed new baseline installation must not leave its baseline version behind");
        } finally {
            Integer id = getDbInterface().getBaselineVersionByName(TEST_BASELINE_NAME);
            if (id != null) {
                getDbInterface().cleanBaselineVersion(id);
            }
        }
    }

    private String[] newBaselineArgs(String... coupledData) {
        String[] base = testCaseArgs("-n",
            "-bvN", TEST_BASELINE_NAME,
            "-bvV", TEST_VALID_FROM_DATE,
            "-bvpE", TEST_TIFF_E_PATH,
            "-bvpP", TEST_TIFF_P_PATH);
        String[] args = java.util.Arrays.copyOf(base, base.length + coupledData.length);
        System.arraycopy(coupledData, 0, args, base.length, coupledData.length);
        return args;
    }

    private void removeLeftoverTestBaselineVersion() throws SQLException {
        Integer id = getDbInterface().getBaselineVersionByName(TEST_BASELINE_NAME);
        if (id != null) {
            getDbInterface().cleanBaselineVersion(id);
            getDbInterface().cleanCalculationAreas(id);
        }
    }

    @Test
    void aDeclinedConfirmationRemovesTheNewBaselineVersion() throws SQLException {
        String[] args = newBaselineArgs("-md", csvMetaFileCompleteEN, "-mdL", "en");

        try {
            // Confirms the baseline version, declines the metadata
            queueInteraction(() -> assertTrue(new SymphonySetup(args).hasFailed()), "y", "n");

            assertNull(getDbInterface().baselineVersionIdByName(TEST_BASELINE_NAME));
            assertTrue(displaceErr.toString().contains("has been removed again"), displaceErr.toString());
        } finally {
            removeLeftoverTestBaselineVersion();
        }
    }

    @Test
    void aFailureAfterMetadataAndMatrixRemovesTheNewBaselineVersion() throws SQLException {
        // Metadata and matrix are written before the calculation areas are refused for their CRS
        String[] args = newBaselineArgs(
            "-md", csvMetaFileCompleteEN, "-mdL", "en",
            "-mx", csvMatrixFileEN, "-mxN", csvMatrixCompleteName, "-mxL", "en",
            "-caF", calculationAreaPackageEpsg3035, "-caDA");

        try {
            queueInteraction(() -> assertTrue(new SymphonySetup(args).hasFailed()), "y", "y", "y", "y", "y");

            assertNull(getDbInterface().baselineVersionIdByName(TEST_BASELINE_NAME));
            String err = displaceErr.toString();
            assertTrue(err.contains("EPSG:3035") && err.contains("has been removed again"), err);
        } finally {
            removeLeftoverTestBaselineVersion();
        }
    }

    @Test
    void anErrorMidRunStillRemovesTheNewBaselineVersion() throws SQLException {
        String[] args = newBaselineArgs("-md", csvMetaFileCompleteEN, "-mdL", "en");
        InputStream originalIn = System.in;
        // Confirms the baseline version, then fails at the metadata prompt the way an
        // OutOfMemoryError or a failed class initialisation would: with an Error, not an Exception
        System.setIn(new InputStream() {
            private boolean answered;

            @Override
            public int read(byte[] b, int off, int len) {
                if (answered) {
                    throw new Error("simulated failure");
                }
                answered = true;
                b[off] = 'y';
                b[off + 1] = '\n';
                return 2;
            }

            @Override
            public int read() {
                throw new UnsupportedOperationException();
            }
        });

        try {
            SymphonySetup setup = null;
            Throwable escaped = null;
            try {
                setup = new SymphonySetup(args);
            } catch (Throwable t) {
                escaped = t;
            }

            assertNull(getDbInterface().baselineVersionIdByName(TEST_BASELINE_NAME),
                "An Error must not leave the new baseline version behind");
            assertNull(escaped, "The Error should be reported as a failed run");
            assertTrue(setup.hasFailed());
            assertTrue(displaceErr.toString().contains("simulated failure"), displaceErr.toString());
        } finally {
            System.setIn(originalIn);
            removeLeftoverTestBaselineVersion();
        }
    }

    @Test
    void failOnAmbiguosNewBaselineInvocation() {
        String[] failingArgs = testCaseArgs("-n",
                "-bvN", TEST_BASELINE_NAME,
                "-bvT", TEST_BASELINE_TITLE,
                "-bvD", TEST_BASELINE_DESC,
                "-bvV", TEST_VALID_FROM_DATE,
                "-bvpE", TEST_TIFF_E_PATH,
                "-bvpP", TEST_TIFF_P_PATH,
                "-bv", "1");

        queueInteraction(() -> {
            new SymphonySetup(failingArgs);

            assertEquals(
                String.format("Error: ambiguos invocation.%n-n and -bv options cannot be issued at the same time."),
                displaceErr.toString().trim()
            );
        });
    }

    void assertTestBaselineVersion() throws SQLException {
        Integer bvId = getDbInterface().baselineVersionIdByName(TEST_BASELINE_NAME);
        assertNotNull(bvId);
        this.bvId = bvId;

        BaselineVersion installedBaselineVersion = getDbInterface().getBaselineVersion(bvId);
        assertNotNull(installedBaselineVersion);
        assertEquals(TEST_BASELINE_DESC, installedBaselineVersion.getDescription());
        assertEquals(TEST_VALID_FROM_DATE, installedBaselineVersion.getValidFrom().toString());
        assertEquals(TEST_TIFF_E_PATH, installedBaselineVersion.getEcoFilePath());
        assertEquals(TEST_TIFF_P_PATH, installedBaselineVersion.getPressureFilePath());
    }

    @Test
    void invokeInstallNewBaselineWithBilingualMetaAndMatrix() {
        queueInteraction(() -> {
            new SymphonySetup(installBilingualWithMatrixArgs());

            try {
                assertTestBaselineVersion();
                Baseline bl = getDbInterface().getBaseline(bvId); // relies on bvId getting set as side effect
                assertBilingualMatrixBaseline(bl);

            } catch (SQLException ex) {
                fail(ex.getMessage());
            }
        }, "y", "y", "y", "y", "y");
    }

    @Test
    void newBaselineStopsBeforeThePromptWhenTheStacksAreOnDifferentGrids() throws SQLException {
        String[] args = testCaseArgs("-n",
            "-bvN", TEST_BASELINE_NAME,
            "-bvpE", TEST_TIFF_E_PATH,
            "-bvpP", OTHER_GRID_TIFF);

        // No answer queued: the import must stop before asking
        queueInteraction(() -> assertTrue(new SymphonySetup(args).hasFailed()));

        String err = displaceErr.toString();
        assertTrue(err.contains("origin: ") && err.contains("gdalwarp"), err);
        assertFalse(displaceOut.toString().contains("Pending baseline version installation"), displaceOut.toString());
        assertNull(getDbInterface().baselineVersionIdByName(TEST_BASELINE_NAME));
    }
}
