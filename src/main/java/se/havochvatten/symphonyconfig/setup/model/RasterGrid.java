package se.havochvatten.symphonyconfig.setup.model;

import java.util.ArrayList;
import java.util.List;

/**
 * The grid a raster's pixels lie on.
 *
 * @param geoTransform in GDAL order {originX, pixelWidth, rowRotation, originY, columnRotation, pixelHeight},
 *                     the origin being the outer corner of the first pixel (PixelIsArea)
 */
public record RasterGrid(RasterCrs crs, int width, int height, double[] geoTransform) {

    /** Differences smaller than this share of a pixel are rounding, not a different grid. */
    private static final double TOLERANCE_IN_PIXELS = 1e-6;

    /**
     * @return one line per property that differs, each starting with the property's name ("CRS: ",
     * "size: ", "origin: ", "pixel size: ", "rotation: "), this grid's value first. Empty for the same grid.
     */
    public List<String> differencesFrom(RasterGrid other) {
        double tolerance = TOLERANCE_IN_PIXELS * Math.max(Math.abs(pixelWidth()), Math.abs(pixelHeight()));
        double[] t = geoTransform, o = other.geoTransform;
        List<String> differences = new ArrayList<>();

        if (!crs.sameAs(other.crs)) {
            differences.add("CRS: " + crs.describeDifferenceFrom(other.crs));
        }
        if (width != other.width || height != other.height) {
            differences.add(String.format("size: %d x %d vs %d x %d pixels", width, height, other.width, other.height));
        }
        if (differ(t[0], o[0], tolerance) || differ(t[3], o[3], tolerance)) {
            differences.add(String.format("origin: (%s, %s) vs (%s, %s)", t[0], t[3], o[0], o[3]));
        }
        if (differ(t[1], o[1], tolerance) || differ(t[5], o[5], tolerance)) {
            differences.add(String.format("pixel size: %s x %s vs %s x %s", t[1], -t[5], o[1], -o[5]));
        }
        if (differ(t[2], o[2], tolerance) || differ(t[4], o[4], tolerance)) {
            differences.add(String.format("rotation: (%s, %s) vs (%s, %s)", t[2], t[4], o[2], o[4]));
        }
        return differences;
    }

    public double originX() {
        return geoTransform[0];
    }

    public double originY() {
        return geoTransform[3];
    }

    public double pixelWidth() {
        return geoTransform[1];
    }

    /** Negative for a north-up raster. */
    public double pixelHeight() {
        return geoTransform[5];
    }

    public boolean isRotated() {
        return geoTransform[2] != 0 || geoTransform[4] != 0;
    }

    private static boolean differ(double a, double b, double tolerance) {
        return Math.abs(a - b) > tolerance;
    }
}
