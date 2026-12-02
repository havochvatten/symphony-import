"""Generates the GeoTIFF edge-case fixtures used by GeoTiffTest.

Requires GDAL's Python bindings. Run from anywhere:

    python3 generate-geotiff-fixtures.py

The fixtures are written next to this script. They are a few pixels each, since the tests only
read their tags.
"""
import os

from osgeo import gdal, osr

gdal.UseExceptions()
# No .aux.xml files: the fixtures must hold everything themselves
gdal.SetConfigOption('GDAL_PAM_ENABLED', 'NO')
OUT = os.path.dirname(os.path.abspath(__file__))

srs = osr.SpatialReference()
srs.ImportFromEPSG(3035)
LAEA = srs.ExportToWkt()
GEOTRANSFORM = (4500000.0, 250.0, 0.0, 3800000.0, 0.0, -250.0)


def create(name, bands, options=(), geotransform=GEOTRANSFORM, crs=LAEA, size=4):
    path = os.path.join(OUT, name)
    ds = gdal.GetDriverByName('GTiff').Create(path, size, size, bands, gdal.GDT_Byte, list(options))
    if geotransform is not None:
        ds.SetGeoTransform(geotransform)
    if crs is not None:
        ds.SetProjection(crs)
    for band in range(1, bands + 1):
        ds.GetRasterBand(band).Fill(band)
    ds = None
    return path


create('geotiff-13-bands-tiled-deflate.tif', 13, ['TILED=YES', 'BLOCKXSIZE=16', 'BLOCKYSIZE=16', 'COMPRESS=DEFLATE'])
create('geotiff-5-bands-bigtiff.tif', 5, ['BIGTIFF=YES'])
create('geotiff-rotated-model-transformation.tif', 2,
       geotransform=(4500000.0, 250.0, 10.0, 3800000.0, 10.0, -250.0))
create('geotiff-georeferencing-without-crs.tif', 2, crs=None)
create('geotiff-crs-without-georeferencing.tif', 2, geotransform=None)

# A plain TIFF with its georeferencing in .tfw/.prj files next to it. Symphony could read it, but
# the tool rejects it: the rasters must carry their georeferencing themselves.
gdal.Translate(os.path.join(OUT, 'tiff-with-world-file.tif'),
               os.path.join(OUT, 'geotiff-5-bands-bigtiff.tif'), creationOptions=['PROFILE=BASELINE', 'TFW=YES'])
with open(os.path.join(OUT, 'tiff-with-world-file.prj'), 'w') as f:
    f.write(srs.ExportToWkt(['FORMAT=WKT1_ESRI']))

# An internal mask is stored as a second image with one sample per pixel
gdal.SetConfigOption('GDAL_TIFF_INTERNAL_MASK', 'YES')
ds = gdal.Open(create('geotiff-3-bands-internal-mask.tif', 3), gdal.GA_Update)
ds.CreateMaskBand(gdal.GMF_PER_DATASET)
ds.GetRasterBand(1).GetMaskBand().Fill(255)
ds = None
gdal.SetConfigOption('GDAL_TIFF_INTERNAL_MASK', None)

# Tags intact, pixel data cut off. GDAL writes the image directory before the pixel data.
complete = create('pixel-data-source.tmp.tif', 4, size=32)
ds = gdal.Open(complete)
first_block = min(int(ds.GetRasterBand(b).GetMetadataItem('BLOCK_OFFSET_0_0', 'TIFF')) for b in range(1, 5))
ds = None
with open(complete, 'rb') as f:
    head = f.read(first_block)
with open(os.path.join(OUT, 'geotiff-4-bands-pixel-data-missing.tif'), 'wb') as f:
    f.write(head)
os.remove(complete)

# Grid comparison: each differs from geotiff-grid-reference.tif in one way, unless its name says otherwise
create('geotiff-grid-reference.tif', 2)
create('geotiff-grid-shifted-origin.tif', 2, geotransform=(4500125.0, 250.0, 0.0, 3800000.0, 0.0, -250.0))
create('geotiff-grid-pixel-size-200.tif', 2, geotransform=(4500000.0, 200.0, 0.0, 3800000.0, 0.0, -200.0))
create('geotiff-grid-size-5.tif', 2, size=5)
create('geotiff-grid-size-5-pixel-size-200.tif', 2, size=5,
       geotransform=(4500000.0, 200.0, 0.0, 3800000.0, 0.0, -200.0))
sweref = osr.SpatialReference()
sweref.ImportFromEPSG(3006)
create('geotiff-grid-epsg-3006.tif', 2, crs=sweref.ExportToWkt())
wgs84 = osr.SpatialReference()
wgs84.ImportFromEPSG(4326)
create('geotiff-grid-epsg-4326.tif', 2, crs=wgs84.ExportToWkt(),
       geotransform=(36.0, 0.00224, 0.0, -1.0, 0.0, -0.00224))

# The reference grid stored as PixelIsPoint: GDAL writes the tiepoint at the centre of the first pixel
point = os.path.join(OUT, 'geotiff-grid-pixel-is-point.tif')
ds = gdal.GetDriverByName('GTiff').Create(point, 4, 4, 2, gdal.GDT_Byte)
ds.SetMetadataItem('AREA_OR_POINT', 'Point')
ds.SetGeoTransform(GEOTRANSFORM)
ds.SetProjection(LAEA)
ds = None
gdal.SetConfigOption('GTIFF_POINT_GEO_IGNORE', 'TRUE')
assert gdal.Open(point).GetGeoTransform()[0] == 4500125.0, 'the fixture must be stored as PixelIsPoint'
gdal.SetConfigOption('GTIFF_POINT_GEO_IGNORE', None)

# The reference grid's CRS without its EPSG code, as from a .prj without an authority: user-defined GeoKeys
LAEA_PROJ4 = '+proj=laea +lat_0=52 +lon_0={} +x_0=4321000 +y_0=3210000 +ellps=GRS80 +units=m +no_defs'
for name, lon_0 in (('geotiff-grid-laea-without-code.tif', 10), ('geotiff-grid-laea-without-code-lon-0-11.tif', 11)):
    without_code = osr.SpatialReference()
    without_code.ImportFromProj4(LAEA_PROJ4.format(lon_0))
    create(name, 2, crs=without_code.ExportToWkt())

# The Kenya grid as GDAL writes it for ArcGIS: ModelType user-defined, GeographicType 4326
create('geotiff-grid-epsg-4326-esri.tif', 2, ['GEOTIFF_KEYS_FLAVOR=ESRI_PE'], crs=wgs84.ExportToWkt(),
       geotransform=(36.0, 0.00224, 0.0, -1.0, 0.0, -0.00224))

# The Kenya grid with its GeoAsciiParams padded with an extra NUL, as some writers align tags.
# GDAL reads it; the citation text is not part of the CRS.
padded = os.path.join(OUT, 'geotiff-grid-epsg-4326-ascii-nul.tif')
with open(os.path.join(OUT, 'geotiff-grid-epsg-4326.tif'), 'rb') as f:
    content = f.read()
assert content.count(b'WGS 84|\x00') == 1, 'expected one GeoAsciiParams citation to pad'
with open(padded, 'wb') as f:
    f.write(content.replace(b'WGS 84|\x00', b'WGS 8|\x00\x00'))
