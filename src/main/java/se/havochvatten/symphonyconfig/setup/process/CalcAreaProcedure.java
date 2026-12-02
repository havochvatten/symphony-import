package se.havochvatten.symphonyconfig.setup.process;

import org.apache.commons.cli.ParseException;
import org.geotools.api.data.SimpleFeatureReader;
import org.geotools.api.feature.Property;
import org.geotools.api.feature.simple.SimpleFeature;
import org.geotools.geopkg.FeatureEntry;
import org.geotools.geopkg.GeoPackage;
import org.locationtech.jts.geom.Geometry;
import se.havochvatten.symphonyconfig.setup.config.CalcAreaImportSettings;
import se.havochvatten.symphonyconfig.setup.model.CalculationArea;

import java.io.File;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import java.util.stream.Collectors;

public class CalcAreaProcedure extends ImportProcedure<CalcAreaImportSettings> {

    private static final String DEFAULT_MX_PROPERTY = "matrixName";
    private static final String ADDITIONAL_MX_PROPERTY = "addMatrices";
    private static final String AREA_TYPE_PROPERTY = "areaType";
    private static final String MAX_VALUE_PROPERTY = "maxValue";

    /** Symphony stores calculation areas as WGS 84 longitude/latitude. */
    private static final int WGS84_SRS_ID = 4326;

    public record AreaMatrixTuple(CalculationArea area, List<Integer> matrixIds){}

    public AreaMatrixTuple[] areaTuples;

    @Override
    protected String getImportItemName() {
        return String.join(", ",
            Arrays.stream(areaTuples)
                  .map(t -> t.area.getAreaName())
                  .toArray(String[]::new));
    }

    public CalcAreaProcedure(CalcAreaImportSettings settings) throws ParseException {
        super(settings);
        process();
    }

    @Override
    public boolean validate() {
        if (!new File(settings.inputFilePath).exists()) {
            validationErrors.add("The specified calculation area GeoPackage file was not found on the given path.");
            return false;
        }

        return true;
    }

    @Override
    public boolean collect() {
        Set<Integer> invalidAreaTypes = new HashSet<>();
        Set<String> invalidMatrixNames = new HashSet<>();
        List<String> invalidMaxValues = new ArrayList<>();
        List<AreaMatrixTuple> calcAreasList = new ArrayList<>();
        List<String> layersInOtherCrs = new ArrayList<>();

        try (GeoPackage geoPackage = new GeoPackage(new File(settings.inputFilePath))) {
            SimpleFeatureReader featureReader;

            for (FeatureEntry f : geoPackage.features()) {
                if (!Integer.valueOf(WGS84_SRS_ID).equals(f.getSrid())) {
                    layersInOtherCrs.add(String.format("%s (%s)", f.getTableName(), describeSrs(geoPackage, f.getSrid())));
                    continue;
                }

                featureReader = geoPackage.reader(f, null, null);
                CalculationArea calculationArea;
                List<Integer> additionalMatrixIds = new ArrayList<>();

                while (featureReader.hasNext()) {
                    SimpleFeature feature = featureReader.next();

                    Property areaNameProperty = feature.getProperty(settings.nameProperty);
                    Property sensMatrixNameProperty = feature.getProperty(DEFAULT_MX_PROPERTY);

                    if (areaNameProperty != null &&
                        sensMatrixNameProperty != null &&
                        areaNameProperty.getValue() != null &&
                        sensMatrixNameProperty.getValue() != null) {
                        String areaName = areaNameProperty.getValue().toString();
                        calculationArea = new CalculationArea(
                                areaName,
                                sensMatrixNameProperty.getValue().toString(),
                                (Geometry) feature.getDefaultGeometry(),
                                settings.allDefault || settings.defaultAreaNames.contains(areaName)
                        );
                    } else {
                        throw new RuntimeException(
                            String.format(
                                "Area name property ('%s') or matrix name property ('%s') " +
                                "missing on polygon feature",
                                settings.nameProperty, DEFAULT_MX_PROPERTY));
                    }

                    Property areaTypeProperty = feature.getProperty(AREA_TYPE_PROPERTY);
                    Property additionalMatricesProperty = feature.getProperty(ADDITIONAL_MX_PROPERTY);

                    if (areaTypeProperty != null && areaTypeProperty.getValue() != null) {
                        Integer areaType = Integer.parseInt(areaTypeProperty.getValue().toString());
                        if (settings.availableAreaTypes.contains(areaType)){
                            calculationArea.setAreaType(areaType);
                        } else {
                            invalidAreaTypes.add(areaType);
                        }
                    }

                    if (additionalMatricesProperty != null && additionalMatricesProperty.getValue() !=  null) {
                        List<String> additionalMatrixNames =
                            Arrays.stream(additionalMatricesProperty.getValue().toString().split(","))
                                  .map(String::trim).toList();
                        for (String matrixName : additionalMatrixNames) {
                            if (settings.matrixNamesMap.containsKey(matrixName)) {
                                additionalMatrixIds.add(settings.matrixNamesMap.get(matrixName));
                            } else {
                                invalidMatrixNames.add(matrixName);
                            }
                        }
                    }

                    Property maxValueProperty = feature.getProperty(MAX_VALUE_PROPERTY);

                    if (maxValueProperty != null && maxValueProperty.getValue() != null) {
                        String rawMaxValue = maxValueProperty.getValue().toString();
                        Double maxValue = parseMaxValue(rawMaxValue);

                        if (maxValue != null) {
                            calculationArea.setMaxValue(maxValue);
                        } else {
                            invalidMaxValues.add(
                                String.format("%s ('%s')", calculationArea.getAreaName(), rawMaxValue));
                        }
                    }

                    calcAreasList.add(new AreaMatrixTuple(calculationArea, additionalMatrixIds));
                }

                featureReader.close();
            }

            areaTuples  = calcAreasList.toArray(new AreaMatrixTuple[calcAreasList.size()]);

        } catch (IOException e) {
            validationErrors.add("The specified calculation area file is not a valid GeoPackage.");
        } catch (RuntimeException e) {
            validationErrors.add("Error during calculation area import procedure: " + e.getMessage());
        }

        if (!layersInOtherCrs.isEmpty()) {
            validationErrors.add(String.format(
                "Calculation areas must be in EPSG:%1$d (WGS 84 longitude/latitude), which is how Symphony stores " +
                "them before projecting them onto the raster grid. Not in EPSG:%1$d: %2$s.%n" +
                "To reproject the file: ogr2ogr -t_srs EPSG:%1$d <new>.gpkg %3$s%n" +
                "If the coordinates already are longitude/latitude and only the CRS is missing: " +
                "ogr2ogr -a_srs EPSG:%1$d <new>.gpkg %3$s",
                WGS84_SRS_ID, String.join(", ", layersInOtherCrs), settings.inputFilePath));
        }

        if (!invalidAreaTypes.isEmpty()) {
            validationMessages.add(String.format("The following area type ids are not present in the db: %s",
                String.join(", ", invalidAreaTypes.stream().map(String::valueOf).toList())));
        }

        if (!invalidMaxValues.isEmpty()) {
            validationErrors.add(String.format(
                "Unusable '%s' on calculation area(s): %s. The value must be a number greater than 0, " +
                "with '.' as decimal separator. Set the attribute to NULL for an area without a calibration value.",
                MAX_VALUE_PROPERTY, String.join(", ", invalidMaxValues)));
        }

        return validationErrors.isEmpty();
    }

    public boolean confirmImport() {
        String notice = settings.noDefaultArea() ?
                "Notice: No default calculation area specified. This may be a valid condition when importing partial data." :
                "";

        notice += !validationMessages.isEmpty() ?
            validationMessages.stream().map(
                msg -> String.format("%nNotice: %s", msg)).collect(Collectors.joining()) :
                "";

        return confirmPendingImport(notice.isEmpty() ? null : notice);
    }

    /**
     * Names a layer's CRS from the GeoPackage's own gpkg_spatial_ref_sys table: "EPSG:3035, ETRS89-extended /
     * LAEA Europe", the name alone when no organization defines it, or "no CRS" for the undefined systems
     * (srs_id 0 and -1 by the standard, 99999 "Undefined SRS" as GDAL and QGIS write it).
     */
    private static String describeSrs(GeoPackage geoPackage, Integer srsId) {
        if (srsId == null || srsId == 0 || srsId == -1) {
            return "no CRS";
        }
        try (Connection connection = geoPackage.getDataSource().getConnection();
             PreparedStatement query = connection.prepareStatement(
                 "SELECT srs_name, organization, organization_coordsys_id FROM gpkg_spatial_ref_sys WHERE srs_id = ?")) {
            query.setInt(1, srsId);
            try (ResultSet srs = query.executeQuery()) {
                if (!srs.next()) {
                    return "srs_id " + srsId;
                }
                String name = srs.getString(1), organization = srs.getString(2);
                if (name != null && name.toLowerCase(Locale.ROOT).startsWith("undefined")) {
                    return "no CRS";
                }
                if (organization == null || organization.equalsIgnoreCase("NONE")) {
                    return name != null ? name : "srs_id " + srsId;
                }
                return String.format("%s:%d, %s", organization.toUpperCase(Locale.ROOT), srs.getInt(3), name);
            }
        } catch (SQLException e) {
            return "srs_id " + srsId;
        }
    }

    /**
     * Parses a calibration value. MSP-Symphony treats a missing value as 0, so only a finite number
     * above 0 is a usable calibration.
     *
     * @return the value, or null when the input is not a finite number greater than 0
     */
    private static Double parseMaxValue(String raw) {
        try {
            double value = Double.parseDouble(raw.trim());
            return Double.isFinite(value) && value > 0 ? value : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
