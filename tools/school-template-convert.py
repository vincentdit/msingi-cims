#!/usr/bin/env python3
"""
b438: turns a school's filled data template (Cavendish_Data_Template.xlsx) into the CIMS import files
(Administration > Data import): Students and Balances, plus a list of what still needs setting up by hand.

    python tools/school-template-convert.py <filled template.xlsx> [--out <folder>] [--pre PRE] [--pri PRI] [--intake JANUARY]

Pre-primary pupils go to the programme with code --pre (PP1 = year 1, PP2 = year 2) and primary pupils to --pri
(Standard 1-7 = years 1-7). Each pupil's campus code comes from the Campus column (b439: Cavendish has Mkuzo and Mwengemshindo). Both programmes, and the intake, must exist in CIMS before the Students file is
uploaded. The guardian's mobile becomes the pupil's phone (invoices, reminders and receipts go to it) and the next of kin.
Needs openpyxl (pip install openpyxl).
"""
import argparse
import datetime as dt
import os
import re
import sys

from openpyxl import Workbook, load_workbook
from openpyxl.styles import Font, PatternFill

CLASS_YEAR = {'pp1': 1, 'pp2': 2, 'baby class': 1, 'middle class': 2}
CAMPUS = {'mkuzo': 'MKUZO', 'mwengemshindo': 'MWENGEMSHINDO'}
STATUS = {'active': 'ACTIVE', 'suspended': 'SUSPENDED', 'left the school': 'WITHDRAWN', '': 'ACTIVE'}
STUDENT_COLS = ['registration_no', 'first_name', 'middle_name', 'surname', 'sex', 'date_of_birth', 'phone', 'email', 'nationality',
                'programme_code', 'entry_year', 'intake_code', 'year_of_study', 'status', 'campus_code',
                'next_of_kin_name', 'next_of_kin_phone', 'next_of_kin_relation']
BALANCE_COLS = ['registration_no', 'amount', 'as_at', 'description']


def text(v):
    return '' if v is None else str(v).strip()


def date(v):
    if isinstance(v, dt.datetime):
        return v.date().isoformat()
    if isinstance(v, dt.date):
        return v.isoformat()
    s = text(v)
    for fmt in ('%d/%m/%Y', '%Y-%m-%d', '%d-%m-%Y', '%d.%m.%Y'):
        try:
            return dt.datetime.strptime(s, fmt).date().isoformat()
        except ValueError:
            pass
    return s


def phone(v):
    s = re.sub(r'[^0-9]', '', text(v))
    if s.endswith('.0'):
        s = s[:-2]
    if len(s) == 9:
        s = '0' + s
    if len(s) == 12 and s.startswith('255'):
        s = '0' + s[3:]
    return s


def rows(ws, needed):
    head = [text(c.value) for c in ws[1]]
    for r in ws.iter_rows(min_row=3, values_only=True):
        rec = dict(zip(head, r))
        if text(rec.get(needed)):
            yield rec


def write(path, cols, data):
    wb = Workbook()
    ws = wb.active
    ws.title = 'Data'
    ws.append(cols)
    for c in ws[1]:
        c.font = Font(bold=True, color='FFFFFF')
        c.fill = PatternFill('solid', fgColor='0F5A78')
    for d in data:
        ws.append([d.get(c, '') for c in cols])
    ws.freeze_panes = 'A2'
    wb.save(path)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('template')
    ap.add_argument('--out', default='.')
    ap.add_argument('--pre', default='PRE', help='CIMS programme code for pre-primary')
    ap.add_argument('--pri', default='PRI', help='CIMS programme code for primary')
    ap.add_argument('--intake', default='JANUARY', help='CIMS intake code')
    a = ap.parse_args()

    wb = load_workbook(a.template, data_only=True)
    problems, students, balances, setup = [], [], [], []

    seen = set()
    for i, p in enumerate(rows(wb['Pupils'], 'First name'), start=3):
        reg = text(p.get('Admission number'))
        cls = text(p.get('Class')).lower()
        if not reg:
            problems.append(f'Pupils row {i}: no admission number')
        elif reg.upper() in seen:
            problems.append(f'Pupils row {i}: admission number {reg} appears twice')
        seen.add(reg.upper())
        if cls in CLASS_YEAR:
            prog, yos = a.pre, CLASS_YEAR[cls]
        elif m := re.match(r'standard\s*(\d)', cls):
            prog, yos = a.pri, int(m.group(1))
        else:
            problems.append(f'Pupils row {i}: class "{p.get("Class")}" is not one of PP1, PP2, Standard 1-7')
            continue
        joined = text(p.get('Joined this school (year)'))[:4]
        year = int(joined) if joined.isdigit() else dt.date.today().year
        guardian = phone(p.get('Guardian mobile'))
        if len(guardian) != 10:
            problems.append(f'Pupils row {i}: guardian mobile "{p.get("Guardian mobile")}" is not a Tanzanian mobile number')
        students.append({
            'registration_no': reg, 'first_name': text(p.get('First name')), 'middle_name': text(p.get('Middle name')),
            'surname': text(p.get('Surname')), 'sex': text(p.get('Sex (M/F)')).upper()[:1], 'date_of_birth': date(p.get('Date of birth')),
            'phone': guardian, 'email': '', 'nationality': '', 'programme_code': prog, 'entry_year': f'{year}/{year + 1}',
            'intake_code': a.intake, 'year_of_study': yos, 'status': STATUS.get(text(p.get('Status')).lower(), 'ACTIVE'),
            'campus_code': CAMPUS.get(text(p.get('Campus')).lower()) or ('MKUZO' if prog == a.pre or yos <= 2 else 'MWENGEMSHINDO'), 'next_of_kin_name': text(p.get('Guardian name')), 'next_of_kin_phone': guardian,
            'next_of_kin_relation': text(p.get('Relationship')),
        })
        if yos in (6, 7) and prog == a.pri and text(p.get('Hostel (Yes/No)')).lower() != 'yes':
            problems.append(f'Pupils row {i}: Standard {yos} without hostel (hostel is compulsory for Standards 6 and 7)')
        extra = [f'stream {text(p.get("Stream"))}' if text(p.get('Stream')) else '',
                 'hostel' if text(p.get('Hostel (Yes/No)')).lower() == 'yes' else '',
                 f'transport: {text(p.get("Transport route (if any)"))}' if text(p.get('Transport route (if any)')) else '',
                 'school health insurance' if text(p.get('School health insurance (Yes/No)')).lower() == 'yes' else '',
                 f'second guardian {phone(p.get("Second guardian mobile"))}' if text(p.get('Second guardian mobile')) else '']
        extra = [e for e in extra if e]
        if extra:
            setup.append(f'{reg} {text(p.get("First name"))} {text(p.get("Surname"))}: ' + ', '.join(extra))

    for i, b in enumerate(rows(wb['Opening balances'], 'Admission number'), start=3):
        reg = text(b.get('Admission number'))
        if reg.upper() not in seen:
            problems.append(f'Opening balances row {i}: {reg} is not on the Pupils sheet')
        amount = b.get('Amount (TZS)')
        try:
            amount = int(round(float(str(amount).replace(',', ''))))
        except (TypeError, ValueError):
            problems.append(f'Opening balances row {i}: amount "{amount}" is not a number')
            continue
        if amount == 0:
            continue
        balances.append({'registration_no': reg, 'amount': amount, 'as_at': date(b.get('As at (date)')),
                         'description': text(b.get('Description')) or 'Balance brought forward'})

    for i, d in enumerate(rows(wb['Fee relief'], 'Admission number'), start=3):
        if not text(d.get('Management letter ref.')):
            problems.append(f'Fee relief row {i}: no management letter')
        setup.append(f'Fee relief {text(d.get("Admission number"))}: {text(d.get("Fee relief type"))} {text(d.get("Value"))} '
                     f'{"%" if text(d.get("Relief as")) == "Percent" else "TZS"} on {text(d.get("Applies to fee item")) or "fees"}'
                     f' (letter {text(d.get("Management letter ref."))})')

    os.makedirs(a.out, exist_ok=True)
    write(os.path.join(a.out, '01_Students.xlsx'), STUDENT_COLS, students)
    write(os.path.join(a.out, '03_Balances.xlsx'), BALANCE_COLS, balances)
    with open(os.path.join(a.out, 'to_set_up_by_hand.txt'), 'w', encoding='utf-8') as fh:
        fh.write('Problems to fix in the template first:\n' + ('\n'.join(problems) or 'none') + '\n\n')
        fh.write('Streams, hostel, transport, insurance, second guardians and fee relief (set up in CIMS by hand for now):\n' + '\n'.join(setup) + '\n')
    total = sum(b['amount'] for b in balances)
    print(f'{len(students)} pupils, {len(balances)} balances (net TZS {total:,}), {len(problems)} problems -> {a.out}')
    return 1 if problems else 0


if __name__ == '__main__':
    sys.exit(main())
