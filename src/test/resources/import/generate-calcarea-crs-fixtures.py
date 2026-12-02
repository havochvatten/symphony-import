"""Generates the calculation area GeoPackages in the wrong CRS used by ImportCalculationAreasTest.

Requires GDAL's Python bindings. Run from anywhere:

    python3 generate-calcarea-crs-fixtures.py

The fixtures are written next to this script, from calcarea-package.gpkg.
"""
import os
import shutil
import sqlite3

from osgeo import gdal

gdal.UseExceptions()
OUT = os.path.dirname(os.path.abspath(__file__))
SOURCE = os.path.join(OUT, 'calcarea-package.gpkg')

# Reprojected: valid areas, but not in EPSG:4326, so they would land in the wrong place
projected = os.path.join(OUT, 'calcarea-package-faulty-epsg3035.gpkg')
if os.path.exists(projected):
    os.remove(projected)
gdal.VectorTranslate(projected, SOURCE, format='GPKG', dstSRS='EPSG:3035')

# No CRS at all: srs_id -1 is the GeoPackage's "undefined Cartesian" system
undefined = os.path.join(OUT, 'calcarea-package-faulty-no-crs.gpkg')
shutil.copyfile(SOURCE, undefined)
with sqlite3.connect(undefined) as db:
    db.execute('UPDATE gpkg_contents SET srs_id = -1')
    db.execute('UPDATE gpkg_geometry_columns SET srs_id = -1')
db.close()

# No CRS the way GDAL and QGIS write it: srs_id 99999, "Undefined SRS"
undefined_gdal = os.path.join(OUT, 'calcarea-package-faulty-undefined-srs.gpkg')
if os.path.exists(undefined_gdal):
    os.remove(undefined_gdal)
gdal.VectorTranslate(undefined_gdal, SOURCE, format='GPKG', options='-a_srs None')

# OGC:CRS84 has no EPSG code: GDAL stores it as srs_id 100000, organization NONE
crs84 = os.path.join(OUT, 'calcarea-package-faulty-crs84.gpkg')
if os.path.exists(crs84):
    os.remove(crs84)
gdal.VectorTranslate(crs84, SOURCE, format='GPKG', dstSRS='OGC:CRS84')
