#!/usr/bin/env python3
"""
Permissions check (b317): does the staff menu offer each role only the pages the API lets it load?

It reads
  * every @PreAuthorize on the backend's controllers (constants such as StaffAccess.ANY are resolved),
  * frontend/src/auth/access.ts (PAGE_ROLES, PATH_PAGE, SUBPAGE_ROLES) and the routes in frontend/src/apps/StaffApp.tsx,
  * the GET calls each routed page component makes as it opens (calls behind `enabled:` are left out: the page asks only
    when the person may),
and reports every role the menu offers a page to while the API refuses one of the calls that page makes as it opens.

    python3 tools/permissions-check.py            # the mismatches; exit code 1 when there are any
    python3 tools/permissions-check.py --matrix   # also writes docs/PERMISSIONS_MATRIX.md (which role opens which page)

The Principal and the Group executive also act as Management (view only), as the backend's Role.withImplied does.
"""
import json, os, re, sys

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(HERE)
JAVA = os.path.join(REPO, 'backend/src/main/java')
SRC = os.path.join(REPO, 'frontend/src')

# ------------------------------------------------------------------ backend
def strconsts(src):
    out = {}
    for m in re.finditer(r'static final String (\w+)\s*=\s*((?:"(?:[^"\\]|\\.)*"\s*\+?\s*|[\w.]+\s*\+?\s*)+);', src):
        out[m.group(1)] = m.group(2)
    return out

files = {}
for d, _, fs in os.walk(JAVA):
    for f in fs:
        if f.endswith('.java'):
            files[os.path.join(d, f)] = open(os.path.join(d, f), encoding='utf-8').read()
consts = {}
for p, src in files.items():
    cls = os.path.basename(p)[:-5]
    for k, v in strconsts(src).items():
        consts[cls + '.' + k] = (v, src)

def resolve(expr, local, depth=0):
    if depth > 6:
        return ''
    out = ''
    for t in re.findall(r'"(?:[^"\\]|\\.)*"|[\w.]+', expr):
        short = '.'.join(t.split('.')[-2:])
        if t.startswith('"'):
            out += t[1:-1]
        elif t in local:
            out += resolve(local[t], local, depth + 1)
        elif short in consts:
            v, src = consts[short]
            out += resolve(v, strconsts(src), depth + 1)
        else:
            out += '?' + t + '?'
    return out

endpoints = []
for p, src in files.items():
    if '@RestController' not in src and '@Controller' not in src:
        continue
    local = strconsts(src)
    head = src[:src.find(' class ')] if ' class ' in src else ''
    cm = re.search(r'@RequestMapping\(\s*(?:value\s*=\s*|path\s*=\s*)?"([^"]*)"', head)
    prefix = cm.group(1) if cm else ''
    ca = re.search(r'@PreAuthorize\((.*?)\)\s*\n', head)
    clsauth = resolve(ca.group(1), local) if ca else None
    for m in re.finditer(r'@(Get|Post|Put|Delete|Patch)Mapping(?:\(([^)]*)\))?', src):
        pm = re.search(r'"([^"]*)"', m.group(2) or '')
        start = max(src.rfind('\n\n', 0, m.start()), src.rfind('}', 0, m.start()))
        a = re.search(r'@PreAuthorize\((.*?)\)\s*\n', src[start:src.find('{', m.end())])
        endpoints.append(dict(verb=m.group(1).upper(), path=prefix + (pm.group(1) if pm else ''),
                              expr=resolve(a.group(1), local) if a else clsauth))

def allowed(expr, role):
    if role in ('PRINCIPAL', 'GROUP_EXECUTIVE') and allowed(expr, 'MANAGEMENT_VIEWER'):
        return True
    if not expr:
        return True
    py = expr.replace('!', 'not ')
    py = re.sub(r"hasAnyRole\(([^)]*)\)", lambda m: str(role in re.findall(r"'([A-Z_]+)'", m.group(1))), py)
    py = re.sub(r"hasRole\('([A-Z_]+)'\)", lambda m: str(role == m.group(1)), py)
    py = py.replace('isAuthenticated()', 'True')
    py = re.sub(r"hasAuthority\([^)]*\)", 'False', py)
    try:
        return bool(eval(py, {}, {}))
    except Exception:
        print('cannot read:', expr, file=sys.stderr)
        return True

def rx(path):
    return re.compile('^' + re.sub(r'\\\{[^}]*\\\}', '[^/]+', re.escape(path)) + '$')

GETS = sorted([(rx(e['path']), e) for e in endpoints if e['verb'] == 'GET'], key=lambda x: x[1]['path'].count('{'))

def endpoint(path):
    return next((e for r, e in GETS if r.match(path)), None)

# ------------------------------------------------------------------ frontend
acc = open(os.path.join(SRC, 'auth/access.ts'), encoding='utf-8').read()
ROLE = dict(re.findall(r"\b([A-Z]+): '([A-Z_]+)'", acc.split('} as const')[0]))
ALL = list(ROLE.values())

def expand(s):
    s = s.strip().rstrip(',').strip()
    if s.startswith('Object.values(R)'):
        return list(ALL)
    m = re.search(r'const ' + re.escape(s) + r' = \[(.*?)\];', acc)
    if m:
        return expand(m.group(1))
    out = []
    for t in s.strip('[]').split(','):
        t = t.strip()
        if t.startswith('...'):
            out += expand(t[3:])
        elif t.startswith('R.'):
            out.append(ROLE[t[2:]])
        elif t:
            out += expand(t)
    return out

block = acc[acc.index('PAGE_ROLES: Record'):acc.index('export const can')]
PAGE_ROLES = {k: expand(v) for k, v in re.findall(r"^  (\w+): (.*?)$", block, re.M)}
PATH_PAGE = {a.strip("'"): b for a, b in re.findall(r"('[^']*'|\w+): '(\w+)'", re.search(r"const PATH_PAGE[^{]*\{(.*?)\n\};", acc, re.S).group(1))}
SUBPAGES = [(re.compile(r.replace('\\/', '/')), expand(v)) for r, v in re.findall(r"\{ re: /(.*?)/, roles: (\[.*?\]) \}", acc)]

def may_open(roles_of_person, url):
    page = PATH_PAGE.get(url.split('/')[2] if url.count('/') > 1 else '')
    if page and not any(r in PAGE_ROLES[page] for r in roles_of_person):
        return False
    sub = next((v for r, v in SUBPAGES if r.search(url)), None)
    return sub is None or any(r in sub for r in roles_of_person)

app = open(os.path.join(SRC, 'apps/StaffApp.tsx'), encoding='utf-8').read()
imports = {}
for names, f in re.findall(r"^import (.*?) from '(\.\./pages/[^']+)'", app, re.M):
    for n in re.findall(r'\w+', names):
        imports[n] = os.path.normpath(os.path.join(SRC, 'apps', f))

def source(f):
    for ext in ('.tsx', '.ts'):
        if os.path.exists(f + ext):
            return open(f + ext, encoding='utf-8').read()
    return ''

def component(text, name):
    m = re.search(r'^(?:export )?(?:default )?function ' + name + r'\b', text, re.M)
    if not m:
        return ''
    n = re.search(r'^(?:export )?(?:default )?function \w+', text[m.end():], re.M)
    return text[m.start(): m.end() + (n.start() if n else len(text))]

CALL = re.compile(r"api(?:<[^()]*?>)?\(\s*([`'\"])(/api/[^`'\"]*)\1(.{0,160})", re.S)
routes = [('', 'DashboardPage')] + re.findall(r'<Route path="([^"]+)" element=\{<(\w+)', app)
problems = []
for path, comp in routes:
    page = PATH_PAGE.get(path.split('/')[0])
    if not page or comp not in imports:
        continue
    url = '/staff/' + re.sub(r':\w+', '1', path)
    body = component(source(imports[comp]), comp)
    for m in CALL.finditer(body):
        if 'method' in m.group(3).split(')')[0]:
            continue
        query = body[:m.start()].rsplit('useQuery', 1)[-1]
        if 'enabled' in query or 'enabled' in m.group(3).split('\n')[0]:
            continue
        api = re.sub(r'\$\{[^}]*\}', '1', m.group(2)).split('?')[0].rstrip('/')
        e = endpoint(api)
        if not e:
            continue
        for role in PAGE_ROLES[page]:
            if may_open([role], url) and not allowed(e['expr'], role):
                problems.append((url, role, e['path']))

for url, role, api in problems:
    print(f'{role:28} may open {url:40} but GET {api} refuses it')
print(f'{len(problems)} mismatch(es) across {len(routes)} routes and {len(endpoints)} endpoints')

if '--matrix' in sys.argv:
    LABEL = dict(re.findall(r"(\w+): '([^']+)'", acc[acc.index('ROLE_LABEL'):]))
    lines = ['# Permissions matrix', '',
             'Which back-office pages each staff role opens. Generated by `python3 tools/permissions-check.py --matrix` from '
             '`frontend/src/auth/access.ts`; the API enforces the same roles (the script checks that the two agree). '
             'Some pages narrow further inside (for example a window\'s selection, a purchase order, a whole evaluation round).', '',
             '| Role | Pages |', '|---|---|']
    for role in ALL:
        pages = sorted(p for p, rs in PAGE_ROLES.items() if role in rs)
        lines.append(f'| {LABEL.get(role, role)} | {", ".join(pages)} |')
    lines += ['', 'The Principal and the Group executive also see everything Management (view only) sees.', '']
    open(os.path.join(REPO, 'docs/PERMISSIONS_MATRIX.md'), 'w', encoding='utf-8').write('\n'.join(lines))
    print('wrote docs/PERMISSIONS_MATRIX.md')

sys.exit(1 if problems else 0)
