#!/usr/bin/env python3
"""b453: makes backend/src/main/resources/geo/tz-places.csv from the Tanzania_GPS pack (Regions.csv, Districts.csv, Wards.csv).

The points come from GeoNames (https://www.geonames.org, CC BY 4.0): CIMS shows "Place data: GeoNames (CC BY 4.0)" wherever it uses
them. Mainland_localities.csv of the same pack is GPL-3.0 (derived from TheAfricanBits) and is deliberately NOT read.

    python tools/tz-places-convert.py <folder with the unzipped pack> backend/src/main/resources/geo/tz-places.csv
"""
import csv
import sys

src, out = sys.argv[1], sys.argv[2]
rows = []
for kind, name in (('REGION', 'Regions.csv'), ('DISTRICT', 'Districts.csv'), ('WARD', 'Wards.csv')):
    for r in csv.DictReader(open(f'{src}/{name}', encoding='utf-8-sig')):
        region = (r['Region'] or '').strip()
        district = (r['District_or_council'] or '').strip()
        ward = (r['Ward_or_shehia'] or '').strip()
        if not region or (kind != 'REGION' and not district) or (kind == 'WARD' and not ward):
            continue   # a point whose parent GeoNames could not name
        rows.append((kind, region, district if kind != 'REGION' else '', ward if kind == 'WARD' else '',
                     round(float(r['Latitude']), 5), round(float(r['Longitude']), 5), r['GeoNames_ID']))
seen = set()
with open(out, 'w', encoding='utf-8', newline='') as f:
    w = csv.writer(f, lineterminator='\n')
    w.writerow(['kind', 'region', 'district', 'ward', 'latitude', 'longitude', 'geonames_id'])
    for r in rows:
        key = r[:4]
        if key in seen:
            continue
        seen.add(key)
        w.writerow(r)
print(len(seen), 'places written to', out)
