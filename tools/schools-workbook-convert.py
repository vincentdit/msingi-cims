#!/usr/bin/env python3
"""
b441: turns the national schools workbook (Tanzania_Schools_MoE_NECTA.xlsx) into one CSV for the console's
Schools register > Bring in a list.

The workbook has the Ministry of Education's registered mainland schools (SaS, sheet "Mainland"), NECTA's PSLE centres
("Primary centres"), NECTA's secondary centres ("Secondary centres", no place given) and Zanzibar's examination centres
("Zanzibar"). They overlap, so each school comes out once:

  * a Ministry school, with its NECTA centre number when the workbook ties them (same name, region and council: LIKELY);
  * a Ministry secondary school whose name is unique in both lists, tied to that NECTA centre (NAME_ONLY);
  * a NECTA centre the Ministry list does not tie (no exact match, or more than one candidate), on its own;
  * a Zanzibar examination centre (ZP/ZS), region ZANZIBAR, source BMZ.

The sheet "Review" (records with sample places) is left out. Nothing about candidates or results is read.

    python tools/schools-workbook-convert.py Tanzania_Schools_MoE_NECTA.xlsx schools-register.csv
"""
import collections
import csv
import re
import sys

import openpyxl

LEVEL = {'Pre-primary': 'PRE_PRIMARY', 'Pre-primary + primary': 'PRIMARY', 'Primary only': 'PRIMARY', 'Secondary': 'SECONDARY'}
COLUMNS = ['centre_number', 'name', 'registered_name', 'other_names', 'level', 'category', 'ownership', 'owner_type', 'registration_no',
           'region', 'district', 'ward', 'street', 'accommodation', 'registered_on', 'sas_id', 'centre_match', 'source']


def rows(wb, sheet):
    it = wb[sheet].iter_rows(values_only=True)
    head = [str(h).strip() if h is not None else '' for h in next(it)]
    for r in it:
        if any(v not in (None, '') for v in r):
            yield {h: ('' if v is None else str(v).strip()) for h, v in zip(head, r)}


def secondary_key(name):
    n = name.upper()
    n = re.sub(r"SECONDARY SCHOOL|SEC\.? SCHOOL|SECONDARY|HIGH SCHOOL|SCHOOL", '', n)
    return re.sub(r'[^A-Z0-9]', '', n)


def main(src, out):
    wb = openpyxl.load_workbook(src, read_only=True)
    result, centres, regs = [], set(), set()

    def add(rec):
        c, r = rec.get('centre_number', ''), rec.get('registration_no', '')
        if c and c in centres:
            return False
        if r and r in regs:
            return False
        if c:
            centres.add(c)
        if r:
            regs.add(r)
        result.append(rec)
        return True

    # secondary: NECTA centres whose name is unique in both lists
    necta_sec = []
    for r in rows(wb, 'Secondary centres'):
        names = [r.get('Form 2 • 2025', ''), r.get('Form 4 • 2025', ''), r.get('Form 6 • 2026', '')]   # Form 2's list gives the full name
        full = next((n for n in names if n.upper().endswith('SCHOOL')), '') or next((n for n in names if n), '')
        others = sorted({n for n in names if n and n.upper() != full.upper()})
        necta_sec.append((r['NECTA code'], full, others))
    mainland = list(rows(wb, 'Mainland'))
    moe_sec = collections.Counter(secondary_key(m['School name']) for m in mainland if m['Level'] == 'Secondary')
    necta_count = collections.Counter(secondary_key(f) for _, f, _ in necta_sec)
    sec_tie = {secondary_key(f): (c, f, o) for c, f, o in necta_sec if necta_count[secondary_key(f)] == 1 and moe_sec.get(secondary_key(f)) == 1}

    tied = collections.Counter()
    for m in mainland:
        rec = {
            'name': m['School name'], 'registered_name': m['School name'], 'level': LEVEL.get(m['Level'], m['Level']),
            'category': m['Registered category'], 'ownership': m['Ownership'], 'owner_type': m['Owner type'], 'registration_no': m['Registration no.'],
            'region': m['Region'], 'district': m['District'], 'ward': m['Ward'], 'street': m['Street or village'], 'accommodation': m['School type'],
            'registered_on': m['Registration date'][:10], 'sas_id': m['SaS ID'], 'source': 'MOEST SAS',
        }
        if m.get('PSLE candidate'):
            rec.update(centre_number=m['PSLE candidate'], name=m['NECTA candidate name'] or m['School name'], centre_match='LIKELY')
            tied['PSLE, same name and place'] += 1
        elif m['Level'] == 'Secondary' and secondary_key(m['School name']) in sec_tie:
            c, full, others = sec_tie[secondary_key(m['School name'])]
            rec.update(centre_number=c, name=full, other_names='; '.join(others), centre_match='NAME_ONLY')
            tied['CSEE, same name only'] += 1
        add(rec)

    necta_only = collections.Counter()
    for p in rows(wb, 'Primary centres'):
        if add({'centre_number': p['NECTA code'], 'name': p['NECTA school'], 'level': 'PRIMARY', 'region': p['Region'],
                'district': p['Council'], 'source': 'NECTA PSLE'}):
            necta_only['PSLE'] += 1
    for c, full, others in necta_sec:
        if add({'centre_number': c, 'name': full, 'other_names': '; '.join(others), 'level': 'SECONDARY', 'source': 'NECTA CSEE'}):
            necta_only['CSEE'] += 1
    for z in rows(wb, 'Zanzibar'):
        if add({'centre_number': z['Exam code'], 'name': z['Centre name'], 'level': 'PRIMARY' if z['Level'] == 'Primary' else 'SECONDARY',
                'region': 'ZANZIBAR', 'source': 'BMZ'}):
            necta_only['Zanzibar'] += 1

    with open(out, 'w', newline='', encoding='utf-8') as f:
        w = csv.DictWriter(f, fieldnames=COLUMNS)
        w.writeheader()
        for r in result:
            w.writerow({k: r.get(k, '') for k in COLUMNS})
    print(f'{len(result)} schools written to {out}')
    print(f'  Ministry schools: {len(mainland)}; tied to a NECTA centre: ' + ', '.join(f'{k} {v}' for k, v in tied.items()))
    print('  NECTA / BMZ centres on their own: ' + ', '.join(f'{k} {v}' for k, v in necta_only.items()))


if __name__ == '__main__':
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    main(sys.argv[1], sys.argv[2])
