package se.havochvatten.symphonyconfig.setup.model;

import org.apache.commons.cli.ParseException;
import org.apache.commons.imaging.FormatCompliance;
import org.apache.commons.imaging.bytesource.ByteSource;
import org.apache.commons.imaging.formats.tiff.TiffDirectory;
import org.apache.commons.imaging.formats.tiff.TiffField;
import org.apache.commons.imaging.formats.tiff.TiffReader;
import org.apache.commons.imaging.formats.tiff.constants.GeoTiffTagConstants;
import org.apache.commons.imaging.formats.tiff.constants.TiffTagConstants;

import javax.annotation.Nullable;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The tags of a baseline raster's first image. Only the image directory is read, never the pixel
 * data: a baseline raster can be gigabytes.
 */
public final class GeoTiff {
    private final String path;
    private final int bandCount;
    private final boolean hasCrs;
    private final boolean hasGeoreferencing;
    /** Null unless the raster has both a CRS and georeferencing. */
    private final @Nullable RasterGrid grid;

    private static final int GEO_KEY_USER_DEFINED = 32767;
    private static final int GEO_KEY_MODEL_TYPE = 1024, MODEL_TYPE_PROJECTED = 1, MODEL_TYPE_GEOGRAPHIC = 2;
    private static final int GEO_KEY_RASTER_TYPE = 1025, RASTER_PIXEL_IS_POINT = 2;
    private static final int GEO_KEY_GEOGRAPHIC_TYPE = 2048, GEO_KEY_PROJECTED_CS_TYPE = 3072;
    private static final int GEO_DOUBLE_PARAMS_TAG = 34736, GEO_ASCII_PARAMS_TAG = 34737;

    private GeoTiff(String path, int bandCount, boolean hasCrs, boolean hasGeoreferencing,
                    @Nullable RasterGrid grid) {
        this.path = path;
        this.bandCount = bandCount;
        this.hasCrs = hasCrs;
        this.hasGeoreferencing = hasGeoreferencing;
        this.grid = grid;
    }

    public static GeoTiff read(String path) throws ParseException {
        try {
            TiffDirectory image = new TiffReader(false)
                .readFirstDirectory(ByteSource.file(new File(path)), false, FormatCompliance.getDefault())
                .directories.get(0);
            TiffField samplesPerPixel = image.findField(TiffTagConstants.TIFF_TAG_SAMPLES_PER_PIXEL);
            boolean hasCrs = image.findField(GeoTiffTagConstants.EXIF_TAG_GEO_KEY_DIRECTORY_TAG) != null;
            boolean hasGeoreferencing = image.findField(GeoTiffTagConstants.EXIF_TAG_MODEL_TRANSFORMATION_TAG) != null
                || (image.findField(GeoTiffTagConstants.EXIF_TAG_MODEL_PIXEL_SCALE_TAG) != null
                    && image.findField(GeoTiffTagConstants.EXIF_TAG_MODEL_TIEPOINT_TAG) != null);

            return new GeoTiff(path,
                // TIFF 6.0: SamplesPerPixel defaults to 1
                samplesPerPixel == null ? 1 : samplesPerPixel.getIntValue(),
                hasCrs,
                hasGeoreferencing,
                hasCrs && hasGeoreferencing ? readGrid(image) : null);
        } catch (ParseException e) {
            throw new ParseException(String.format("Could not read the georeferencing of %s: %s", path, e.getMessage()));
        } catch (IOException e) {
            throw new ParseException(String.format("Could not read %s as a TIFF file: %s", path, e.getMessage()));
        }
    }

    private static RasterGrid readGrid(TiffDirectory image) throws IOException, ParseException {
        Map<Integer, Object> geoKeys = parseGeoKeys(
            image.findField(GeoTiffTagConstants.EXIF_TAG_GEO_KEY_DIRECTORY_TAG).getIntArrayValue(),
            doubles(image.findField(GeoTiffTagConstants.EXIF_TAG_GEO_DOUBLE_PARAMS_TAG)),
            bytes(image.findField(GeoTiffTagConstants.EXIF_TAG_GEO_ASCII_PARAMS_TAG)));
        double[] geoTransform = geoTransform(
            doubles(image.findField(GeoTiffTagConstants.EXIF_TAG_MODEL_TRANSFORMATION_TAG)),
            doubles(image.findField(GeoTiffTagConstants.EXIF_TAG_MODEL_TIEPOINT_TAG)),
            doubles(image.findField(GeoTiffTagConstants.EXIF_TAG_MODEL_PIXEL_SCALE_TAG)));

        if (Integer.valueOf(RASTER_PIXEL_IS_POINT).equals(geoKeys.get(GEO_KEY_RASTER_TYPE))) {
            // The origin is given at the centre of the first pixel: move it to the pixel's outer corner
            geoTransform[0] -= 0.5 * (geoTransform[1] + geoTransform[2]);
            geoTransform[3] -= 0.5 * (geoTransform[4] + geoTransform[5]);
        }

        return new RasterGrid(new RasterCrs(epsgCode(geoKeys), geoKeys),
            image.findField(TiffTagConstants.TIFF_TAG_IMAGE_WIDTH).getIntValue(),
            image.findField(TiffTagConstants.TIFF_TAG_IMAGE_LENGTH).getIntValue(),
            geoTransform);
    }

    private static @Nullable double[] doubles(@Nullable TiffField field) throws IOException {
        return field == null ? null : field.getDoubleArrayValue();
    }

    /** The raw bytes: an ASCII tag with an inner NUL would not read as one String. */
    private static @Nullable byte[] bytes(@Nullable TiffField field) {
        return field == null ? null : field.getByteArrayValue();
    }

    /**
     * The GeoKeyDirectory is a header of four shorts followed by one entry of four shorts per key:
     * key id, where the value is (0: in the entry itself, or the tag holding it), value count, and the
     * value or its offset in that tag. Citations are skipped unread: they do not define the CRS, and
     * writers pad and word them in ways that need not parse.
     */
    static Map<Integer, Object> parseGeoKeys(int[] directory, @Nullable double[] doubleParams,
                                             @Nullable byte[] asciiParams) throws ParseException {
        Map<Integer, Object> keys = new HashMap<>();

        for (int entry = 4; entry + 3 < directory.length; entry += 4) {
            int keyId = directory[entry], location = directory[entry + 1],
                count = directory[entry + 2], valueOrOffset = directory[entry + 3];

            if (RasterCrs.CITATION_KEYS.contains(keyId)) {
                continue;
            }
            if (location == 0) {
                keys.put(keyId, valueOrOffset);
            } else if (location == GEO_DOUBLE_PARAMS_TAG && doubleParams != null) {
                if (valueOrOffset + count > doubleParams.length) {
                    throw new ParseException(String.format(
                        "GeoKey %d points past the end of the GeoDoubleParams tag", keyId));
                }
                keys.put(keyId, Arrays.copyOfRange(doubleParams, valueOrOffset, valueOrOffset + count));
            } else if (location == GEO_ASCII_PARAMS_TAG && asciiParams != null) {
                if (valueOrOffset + count > asciiParams.length) {
                    throw new ParseException(String.format(
                        "GeoKey %d points past the end of the GeoAsciiParams tag", keyId));
                }
                String value = new String(asciiParams, valueOrOffset, count, StandardCharsets.ISO_8859_1)
                    .replaceAll("[|\\x00]+$", "");
                keys.put(keyId, value);
            }
        }
        return keys;
    }

    /** Follows ModelType when it is given, as GDAL does; ArcGIS-flavoured files leave it user-defined. */
    private static @Nullable Integer epsgCode(Map<Integer, Object> geoKeys) {
        Object modelType = geoKeys.get(GEO_KEY_MODEL_TYPE);
        Integer projected = definedCode(geoKeys.get(GEO_KEY_PROJECTED_CS_TYPE));
        Integer geographic = definedCode(geoKeys.get(GEO_KEY_GEOGRAPHIC_TYPE));

        if (Integer.valueOf(MODEL_TYPE_GEOGRAPHIC).equals(modelType)) {
            return geographic;
        }
        if (Integer.valueOf(MODEL_TYPE_PROJECTED).equals(modelType)) {
            return projected;
        }
        return projected != null ? projected : geographic;
    }

    private static @Nullable Integer definedCode(@Nullable Object key) {
        return key instanceof Integer code && code != GEO_KEY_USER_DEFINED ? code : null;
    }

    /** In GDAL order, see {@link RasterGrid}. */
    static double[] geoTransform(@Nullable double[] transformation, @Nullable double[] tiepoint,
                                 @Nullable double[] scale) throws ParseException {
        if (transformation != null) {
            if (transformation.length < 16) {
                throw new ParseException(String.format(
                    "The ModelTransformation tag has %d values, 16 expected", transformation.length));
            }
            double[] m = transformation;
            return new double[]{m[3], m[0], m[1], m[7], m[4], m[5]};
        }
        if (tiepoint == null || tiepoint.length < 6) {
            throw new ParseException(String.format(
                "The ModelTiepoint tag has %d values, at least 6 expected", tiepoint == null ? 0 : tiepoint.length));
        }
        if (scale == null || scale.length < 2) {
            throw new ParseException(String.format(
                "The ModelPixelScale tag has %d values, at least 2 expected", scale == null ? 0 : scale.length));
        }
        double i = tiepoint[0], j = tiepoint[1], x = tiepoint[3], y = tiepoint[4];
        return new double[]{x - i * scale[0], scale[0], 0, y + j * scale[1], 0, -scale[1]};
    }

    public int bandCount() {
        return bandCount;
    }

    /**
     * Symphony reads a raster without a coordinate reference system as WGS84, which places it on the
     * wrong area, and cannot read one without georeferencing at all. Both must be in the raster's own
     * GeoTIFF tags: Symphony stores only the raster's path, so .tfw/.prj files next to it are easily lost.
     */
    public void validateGeoreferencing() throws ParseException {
        if (!hasCrs) {
            throw new ParseException(String.format(
                "%s has no coordinate reference system (GeoTIFF GeoKeyDirectory tag). To embed one, " +
                "e.g. from a .prj file next to it: gdal_translate -a_srs <raster>.prj <raster> <new raster>", path));
        }
        if (!hasGeoreferencing) {
            throw new ParseException(String.format(
                "%s has no georeferencing (GeoTIFF ModelTransformation tag, or ModelPixelScale and " +
                "ModelTiepoint tags). To embed it from a .tfw file next to it: gdal_translate <raster> <new raster>", path));
        }
    }

    /**
     * Symphony pairs the ecosystem and pressure values by pixel position, so both rasters must lie on
     * the same grid: same CRS, size, origin and pixel size. Nothing in Symphony checks this.
     */
    public void validateSameGrid(GeoTiff other) throws ParseException {
        validateGeoreferencing();
        other.validateGeoreferencing();

        List<String> differences = grid.differencesFrom(other.grid);
        if (!differences.isEmpty()) {
            String newLine = String.format("%n");
            throw new ParseException(String.format(
                "%s and %s are not on the same grid. Symphony pairs their values by pixel position, so they " +
                "must have the same CRS, size, origin and pixel size. They differ in%n  %s%n%s",
                path, other.path, String.join(newLine + "  ", differences), String.join(newLine, fixes(other))));
        }
    }

    private List<String> fixes(GeoTiff other) {
        List<String> fixes = new ArrayList<>();
        RasterCrs crs = grid.crs(), otherCrs = other.grid.crs();

        if (!crs.sameAs(otherCrs) && (crs.epsg() == null) != (otherCrs.epsg() == null)) {
            fixes.add(String.format(
                "If both are in the same CRS, only one of them naming its EPSG code, assign the code to the other:%n" +
                "  gdal_translate -a_srs EPSG:%d <raster> <new raster>",
                crs.epsg() != null ? crs.epsg() : otherCrs.epsg()));
        }
        if (grid.isRotated()) {
            fixes.add(String.format(
                "The grid of %s is rotated, which an extent (gdalwarp -te) cannot describe: warp both rasters onto one " +
                "north-up grid with gdalwarp -t_srs, -tr and -te.", path));
        } else {
            fixes.add(String.format("To warp a raster onto the grid of %s:%n  %s", path, gdalwarpHint()));
        }
        return fixes;
    }

    private String gdalwarpHint() {
        double xMin = grid.originX(), yMax = grid.originY();
        double xMax = xMin + grid.width() * grid.pixelWidth(), yMin = yMax + grid.height() * grid.pixelHeight();
        return String.format("gdalwarp -t_srs %s -tr %s %s -te %s %s %s %s <raster> <new raster>",
            grid.crs().epsg() != null ? grid.crs() : "<crs>",
            grid.pixelWidth(), Math.abs(grid.pixelHeight()), xMin, yMin, xMax, yMax);
    }
}
