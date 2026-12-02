package se.havochvatten.symphonyconfig.setup.database;

import org.apache.commons.dbutils.handlers.ArrayListHandler;
import org.apache.commons.dbutils.handlers.ScalarHandler;
import org.apache.commons.io.IOUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.text.MessageFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static java.sql.Statement.RETURN_GENERATED_KEYS;
import static se.havochvatten.symphonyconfig.TestBase.*;

public class DbTestInterface extends DbInterface {
    private static final String BASELINE_EXTENT_POLY_PATH ="/baseline/test-baseline-extent.json";
    public static final String DEFAULT_TEST_BASELINE_NAME = "TEST-Baseline";

    private static final String deleteBaselineVersionStatement =
        "DELETE FROM %s.baselineversion bv WHERE bv.bver_id = ?";
    private static final String deleteSensitivityMatricesStatement =
        "DELETE FROM %s.sensitivitymatrix WHERE sensm_bver_id = ?";
    private static final String deleteNationalAreasStatement =
        "DELETE FROM %s.nationalarea WHERE true";
    private static final String deleteCalculationAreasStatement =
        "DELETE FROM %1$s.calculationarea ca " +
            "USING %1$s.sensitivitymatrix sm " +
        "WHERE ca.carea_default_sensm_id = sm.sensm_id " +
          "AND sm.sensm_bver_id = ?";
    private static final String deleteCalculationAreaPolygonsStatement =
        "DELETE FROM %1$s.capolygon cap " +
            "USING %1$s.calculationarea ca, %1$s.sensitivitymatrix sm " +
        "WHERE cap.cap_carea_id = ca.carea_id " +
          "AND ca.carea_default_sensm_id = sm.sensm_id " +
          "AND sm.sensm_bver_id = ?";

    private static final String getBaselineVersionIdSequenceQuery =
        "SELECT seq FROM (SELECT pg_get_serial_sequence('%s.baselineversion', 'bver_id') seq) res";
    private static final String resetSequenceStatement =
        "ALTER SEQUENCE %s RESTART WITH %d";

    private static String provideDummySensitivityMatrixForCalcAreaStatement(String schema) {
        return String.format("INSERT INTO %s.sensitivitymatrix (sensm_name, sensm_bver_id, sensm_owner) VALUES (?, ?, NULL)", schema);
    }

    private static final ScalarHandler<String> stringHandler = new ScalarHandler<>();

    private Integer testBvId = null;

    public static String getAllNatAreasForCountryCodeQuery(String schema) {
        return String.format("SELECT narea_id, narea_type, narea_areas, narea_countryiso3 " +
            "FROM %s.nationalarea WHERE narea_countryiso3 = ?", schema);
    }

    public String sensitivityControlQuery(String isoLang, String ecoTitle, String prTitle, String mxName) {
        return MessageFormat.format("SELECT sens_value FROM {0}.sensitivity s " +
            "JOIN {0}.sensitivitymatrix sm ON sm.sensm_id = s.sens_sensm_id " +
            "JOIN {0}.meta_bands mbe ON mbe.metaband_id = s.sens_eco_band_id " +
            "JOIN {0}.meta_bands mbp ON mbp.metaband_id = s.sens_pres_band_id " +
            "JOIN {0}.meta_values mbev ON mbev.metaval_band_id = mbe.metaband_id " +
            "JOIN {0}.meta_values mbpv ON mbpv.metaval_band_id = mbp.metaband_id " +
            "WHERE sm.sensm_name = ''{4}'' " +
            "AND mbev.metaval_language = ''{1}'' AND mbev.metaval_field = ''title'' " +
            "AND mbpv.metaval_language = ''{1}'' AND mbpv.metaval_field = ''title'' " +

            "AND   mbev.metaval_value = ''{2}'' " +
            "AND   mbpv.metaval_value = ''{3}''", schema, isoLang, ecoTitle, prTitle, mxName);
    }

    public Double readSensitivityValue(String isoLang, String ecoTitle, String prTitle, String mxName)
        throws SQLException {
        return getFirstDoubleValueByQuery(
            sensitivityControlQuery(isoLang, ecoTitle, prTitle, mxName)
        );
    }

    public DbTestInterface(String database, String username, String password,
                           String schema, String port, String host) {
        super(database, username, password, schema, port, host);
    }

    /**
     * Makes every {@code operation} ("INSERT", "DELETE") on a table fail with {@code message}, to
     * simulate a database error in the middle of a run. Undo with {@link #stopFailing(String)}.
     */
    public void failEvery(String operation, String table, String message) throws SQLException {
        qr.update(getConnection(), String.format(
            "CREATE OR REPLACE FUNCTION %1$s.simulated_failure() RETURNS trigger LANGUAGE plpgsql AS "
                + "$$ BEGIN RAISE EXCEPTION '%2$s'; END $$", schema, message));
        qr.update(getConnection(), String.format(
            "CREATE TRIGGER simulated_failure BEFORE %3$s ON %1$s.%2$s "
                + "FOR EACH ROW EXECUTE FUNCTION %1$s.simulated_failure()", schema, table, operation));
    }

    public void stopFailing(String table) throws SQLException {
        qr.update(getConnection(), String.format("DROP TRIGGER IF EXISTS simulated_failure ON %s.%s", schema, table));
        qr.update(getConnection(), String.format("DROP FUNCTION IF EXISTS %s.simulated_failure()", schema));
    }

    public int installTestBaselineVersion() {
        if (testBvId == null) {
            testBvId = installBaselineVersion(DEFAULT_TEST_BASELINE_NAME, LocalDate.now());
        }
        return testBvId;
    }

    /**
     * Installs a second, independently-named baseline version, distinct from the cached
     * {@link #installTestBaselineVersion()} fixture. Unlike that method, this one is never cached:
     * every call inserts a new row and returns its own generated id. Callers must clean it up
     * themselves via {@link #cleanBaselineVersion(int)}.
     */
    public int installSecondaryBaselineVersion(String name) {
        // A day before the primary fixture's 'today', avoiding collision
        return installBaselineVersion(name, LocalDate.now().minus(1, ChronoUnit.DAYS));
    }

    private int installBaselineVersion(String name, LocalDate validFrom) {
        String insertQuery = String.format("INSERT INTO %s.baselineversion " +
            "(bver_name, bver_desc, bver_validfrom, " +
            "bver_ecofilepath, bver_presfilepath, bver_locale) " +
            "VALUES ('%s', '', ?, ?, ?, 'en')", schema, name);

        String isoValidFrom = validFrom.format(DateTimeFormatter.ISO_DATE);

        try (Connection conn = getConnection()) {
            PreparedStatement insertStmt =
                conn.prepareStatement(insertQuery, RETURN_GENERATED_KEYS);

            insertStmt.setObject(1, isoValidFrom, Types.DATE);
            insertStmt.setString(2, TEST_TIFF_E_PATH);
            insertStmt.setString(3, TEST_TIFF_P_PATH);

            insertStmt.executeUpdate();
            ResultSet rs = insertStmt.getGeneratedKeys();

            if (rs.next()) {
                int newBvId = rs.getInt(1);
                insertStmt.close();
                return newBvId;
            } else {
                insertStmt.close();
                throw new SQLException("Failure inserting secondary baseline version for test");
            }

        } catch (SQLException e) {
            throw new RuntimeException("Database transaction error");
        }
    }

    public int provideDummySensitivityMatrixForCalcArea(int bvId, String matrixName) throws SQLException {
        return qr.insert(getConnection(), provideDummySensitivityMatrixForCalcAreaStatement(schema), idHandler, matrixName, bvId);
    }

    /**
     * Inserts a calculation area with one polygon, owned by whichever baseline version owns
     * the given matrix (calculationarea.carea_default_sensm_id is the ownership relation).
     * Never cached: every call inserts a new row and returns its own generated id, so a test
     * can install areas on two baseline versions at once.
     */
    public int installCalculationArea(String name, int matrixId, boolean makeDefault) {
        try (Connection conn = getConnection()) {
            String insertAreaQuery = String.format("INSERT INTO %s.calculationarea " +
                    "(carea_name, carea_default, carea_default_sensm_id, " +
                    "carea_maxvalue, carea_atype_id) " +
                    "VALUES (?, %s, ?, NULL, NULL)",
                schema, makeDefault ? "true" : "false");

            String polygonDef = IOUtils.resourceToString(BASELINE_EXTENT_POLY_PATH, StandardCharsets.UTF_8);

            PreparedStatement insertStmt =
                conn.prepareStatement(insertAreaQuery, RETURN_GENERATED_KEYS);

            insertStmt.setString(1, name);
            insertStmt.setObject(2, matrixId, Types.INTEGER);

            insertStmt.executeUpdate();
            ResultSet rs = insertStmt.getGeneratedKeys();

            if (!rs.next()) {
                insertStmt.close();
                throw new SQLException("Failure inserting calculation area for test");
            }

            int areaId = rs.getInt(1);
            insertStmt.close();

            String insertPolygonQuery =
                String.format("INSERT INTO %s.capolygon (cap_carea_id, cap_polygon) VALUES " +
                    "(%d, '%s')", schema, areaId, polygonDef);

            conn.createStatement().execute(insertPolygonQuery);

            return areaId;

        } catch (SQLException e) {
            throw new RuntimeException("Database transaction error", e);
        } catch (IOException ioe) {
            throw new RuntimeException("Test resource access error", ioe);
        }
    }

    public Double getFirstDoubleValueByQuery(String query) throws SQLException {
        Connection conn = getConnection();
        PreparedStatement stmt = conn.prepareStatement(query);

        ResultSet result = stmt.executeQuery();

        if (result.next()) {
            return result.getDouble(1);
        } else {
            return null;
        }
    }

    public void cleanBaselineVersion(int bvId) {
        try (Connection conn = getConnection()) {

            clearBandData(bvId);

            // Delete calculation areas
            qr.update(conn,
                String.format(deleteCalculationAreaPolygonsStatement, schema), bvId);
            qr.update(conn,
                String.format(deleteCalculationAreasStatement, schema), bvId);

            // Delete sensitivity matrix
            qr.update(conn,
                String.format(deleteSensitivityMatricesStatement, schema),
                bvId);

            // Delete dummy baseline
            qr.update(conn,
                String.format(deleteBaselineVersionStatement, schema),
                bvId);

            // Get IDENTITY sequence literal
            String idSequence = qr.query(conn,
                String.format(getBaselineVersionIdSequenceQuery, schema), stringHandler);

            if(!idSequence.isEmpty()) {
                qr.execute(conn,
                    String.format(resetSequenceStatement, idSequence, bvId));
            } else {
                // Would be a weird error. Should throw?
            }

        } catch (SQLException e) {
            throw new RuntimeException("Error cleaning up baseline version for test", e);
        }
    }

    public void cleanTestBaselineVersion() {
        cleanBaselineVersion(testBvId);
    }

    public void cleanNationalAreas() {
        try (Connection conn = getConnection()) {
            // Delete national areas
            qr.update(conn,
                String.format(deleteNationalAreasStatement, schema));
        } catch (SQLException e) {
            throw new RuntimeException("Error purging national areas table", e);
        }
    }

    public Integer getBaselineVersionByName(String name) {
        try {
            return query(
                String.format("SELECT bver_id FROM %s.baselineversion WHERE bver_name = ?", schema),
                idHandler, name);
        } catch (SQLException e) {
            throw new RuntimeException("Error querying baseline version by name", e);
        }
    }

    /** Insert a reliability partition polygon bound to the first band of the given baseline. */
    public void installReliabilityPartition(int bvId) throws SQLException {
        qr.update(getConnection(), String.format(
            "INSERT INTO %1$s.reliabilitypartition (rp_metaband_id, rp_value, rp_polygon) "
                + "SELECT metaband_id, 3, "
                + "ST_Multi(ST_GeomFromText('POLYGON((0 0,1 0,1 1,0 1,0 0))',4326)) "
                + "FROM %1$s.meta_bands WHERE metaband_bver_id = ? LIMIT 1", schema), bvId);
    }

    public void cleanReliabilityPartitions(int bvId) throws SQLException {
        qr.update(getConnection(), String.format(
            "DELETE FROM %1$s.reliabilitypartition rp USING %1$s.meta_bands mb "
                + "WHERE mb.metaband_id = rp.rp_metaband_id AND mb.metaband_bver_id = ?", schema), bvId);
    }

    /** Mark an existing matrix as user-owned, simulating a matrix created through the GUI. */
    public void setMatrixOwner(String matrixName, String owner) throws SQLException {
        qr.update(getConnection(), String.format(
            "UPDATE %s.sensitivitymatrix SET sensm_owner = ? WHERE sensm_name = ?", schema),
            owner, matrixName);
    }

    /** Count calculation areas flagged 'default' for the sensitivity matrices of the given baseline. */
    public int countDefaultCalculationAreas(int bvId) throws SQLException {
        Long n = query(String.format(
            "SELECT count(*) FROM %1$s.calculationarea ca "
                + "JOIN %1$s.sensitivitymatrix m ON m.sensm_id = ca.carea_default_sensm_id "
                + "WHERE m.sensm_bver_id = ? AND ca.carea_default", schema), longHandler, bvId);
        return n == null ? 0 : n.intValue();
    }

    /**
     * Whether the named calculation area, on the given baseline's sensitivity matrices, is flagged
     * as the default area. Scoped by name (not just counted) so a test can assert identity: which
     * area is default, not merely how many are.
     */
    public boolean isCalculationAreaDefault(int bvId, String careaName) throws SQLException {
        Boolean isDefault = query(String.format(
            "SELECT ca.carea_default FROM %1$s.calculationarea ca "
                + "JOIN %1$s.sensitivitymatrix m ON m.sensm_id = ca.carea_default_sensm_id "
                + "WHERE m.sensm_bver_id = ? AND ca.carea_name = ?", schema),
            new ScalarHandler<Boolean>(), bvId, careaName);
        return Boolean.TRUE.equals(isDefault);
    }

    /**
     * Counts polygons of the calculation areas on the given baseline's matrices whose pg_polygon is
     * missing, has the wrong SRID, or does not describe the same shape as the cap_polygon GeoJSON.
     * MSP-Symphony intersects scenario areas against pg_polygon, so any such polygon is invisible to it.
     */
    public int countCalculationAreaPolygonsWithoutGeometry(int bvId) throws SQLException {
        Long n = query(String.format(
            "SELECT count(*) FROM %1$s.capolygon cap "
                + "JOIN %1$s.calculationarea ca ON ca.carea_id = cap.cap_carea_id "
                + "JOIN %1$s.sensitivitymatrix m ON m.sensm_id = ca.carea_default_sensm_id "
                + "WHERE m.sensm_bver_id = ? AND (cap.pg_polygon IS NULL "
                + "OR public.ST_SRID(cap.pg_polygon) <> 4326 "
                + "OR NOT public.ST_Equals(cap.pg_polygon, "
                + "public.ST_Multi(public.ST_GeomFromGeoJSON(cap.cap_polygon))))", schema),
            longHandler, bvId);
        return n == null ? 0 : n.intValue();
    }

    /**
     * Largest distance, in degrees, between the given WKT geometry and the stored polygon of the named
     * calculation area on the given baseline's matrices, taking the worse of cap_polygon and pg_polygon.
     */
    public double calculationAreaDistanceFromSource(int bvId, String careaName, String wkt) throws SQLException {
        Double distance = query(String.format(
            "SELECT greatest("
                + "public.ST_HausdorffDistance(public.ST_GeomFromGeoJSON(cap.cap_polygon), source.geom), "
                + "public.ST_HausdorffDistance(cap.pg_polygon, source.geom)) "
                + "FROM %1$s.capolygon cap "
                + "JOIN %1$s.calculationarea ca ON ca.carea_id = cap.cap_carea_id "
                + "JOIN %1$s.sensitivitymatrix m ON m.sensm_id = ca.carea_default_sensm_id "
                + "CROSS JOIN (SELECT public.ST_GeomFromText(?, 4326) AS geom) source "
                + "WHERE m.sensm_bver_id = ? AND ca.carea_name = ?", schema),
            new ScalarHandler<Double>(), wkt, bvId, careaName);

        if (distance == null) {
            throw new IllegalStateException("No stored polygon for calculation area '" + careaName + "'");
        }
        return distance;
    }

    /** Most decimals on any coordinate of the stored cap_polygon GeoJSON of the named calculation area. */
    public int calculationAreaPolygonDecimals(int bvId, String careaName) throws SQLException {
        String geoJson = query(String.format(
            "SELECT cap.cap_polygon FROM %1$s.capolygon cap "
                + "JOIN %1$s.calculationarea ca ON ca.carea_id = cap.cap_carea_id "
                + "JOIN %1$s.sensitivitymatrix m ON m.sensm_id = ca.carea_default_sensm_id "
                + "WHERE m.sensm_bver_id = ? AND ca.carea_name = ?", schema),
            new ScalarHandler<String>(), bvId, careaName);

        if (geoJson == null) {
            throw new IllegalStateException("No stored polygon for calculation area '" + careaName + "'");
        }
        Matcher decimals = Pattern.compile("\\d\\.(\\d+)").matcher(geoJson);
        int most = 0;
        while (decimals.find()) {
            most = Math.max(most, decimals.group(1).length());
        }
        return most;
    }

    /** Stored meta values for one field of one band; bandNumber is 1-based, as in the input files. */
    public int countBandMetaValues(int bvId, String category, int bandNumber, String field) throws SQLException {
        Long n = query(String.format(
            "SELECT count(*) FROM %1$s.meta_values mv "
                + "JOIN %1$s.meta_bands mb ON mb.metaband_id = mv.metaval_band_id "
                + "WHERE mb.metaband_bver_id = ? AND mb.metaband_category = ? "
                + "AND mb.metaband_number = ? AND mv.metaval_field = ?", schema),
            longHandler, bvId, category, bandNumber - 1, field);
        return n == null ? 0 : n.intValue();
    }

    /**
     * carea_maxvalue of the named calculation area on the given baseline's matrices. Throws when the
     * area does not exist exactly once, so a null return always means "stored as NULL".
     */
    public Double getCalculationAreaMaxValue(int bvId, String careaName) throws SQLException {
        List<Object[]> rows = query(String.format(
            "SELECT ca.carea_maxvalue FROM %1$s.calculationarea ca "
                + "JOIN %1$s.sensitivitymatrix m ON m.sensm_id = ca.carea_default_sensm_id "
                + "WHERE m.sensm_bver_id = ? AND ca.carea_name = ?", schema),
            new ArrayListHandler(), bvId, careaName);

        if (rows.size() != 1) {
            throw new IllegalStateException(String.format(
                "Expected one calculation area named '%s' on baseline version %d, found %d",
                careaName, bvId, rows.size()));
        }

        return (Double) rows.get(0)[0];
    }

    public void cleanCalculationAreas(int bvId) {
        try (Connection conn = getConnection()) {
            // Delete calculation areas
            qr.update(conn,
                String.format(deleteCalculationAreaPolygonsStatement, schema), bvId);
            qr.update(conn,
                String.format(deleteCalculationAreasStatement, schema), bvId);
        } catch (SQLException e) {
            throw new RuntimeException("Error purging calculation areas", e);
        }
    }

    /** Adds a secondary calcareasensmatrix coupling, as the GUI does when an area gains a matrix. */
    public void linkCalculationAreaToMatrix(int areaId, int matrixId) throws SQLException {
        qr.update(getConnection(), String.format(
            "INSERT INTO %s.calcareasensmatrix (casen_carea_id, casen_sensm_id) VALUES (?, ?)",
            schema), areaId, matrixId);
    }

    public boolean calculationAreaExists(int areaId) throws SQLException {
        Long n = query(String.format(
            "SELECT count(*) FROM %s.calculationarea WHERE carea_id = ?", schema),
            longHandler, areaId);
        return n != null && n > 0;
    }

    /**
     * Removes one calculation area with its links and polygons, in foreign key order. Tests that
     * install an area on a second baseline call this before cleaning that baseline, so a failure
     * mid-test cannot leave a link row that then blocks cleanup on casen_carea_fk.
     */
    public void deleteCalculationArea(int areaId) {
        try (Connection conn = getConnection()) {
            qr.update(conn, String.format(
                "DELETE FROM %s.calcareasensmatrix WHERE casen_carea_id = ?", schema), areaId);
            qr.update(conn, String.format(
                "DELETE FROM %s.capolygon WHERE cap_carea_id = ?", schema), areaId);
            qr.update(conn, String.format(
                "DELETE FROM %s.calculationarea WHERE carea_id = ?", schema), areaId);
        } catch (SQLException e) {
            throw new RuntimeException("Error removing test calculation area", e);
        }
    }
}
