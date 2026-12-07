import re

lines = open('/tmp/AOM.java').read().split('\n')
cur = None
out = []
for ln in lines:
    s = ln.strip()
    if s.startswith('new AppOpInfo.Builder('):
        m = re.search(r'\((OP_[A-Z_0-9]+),\s*(OPSTR_[A-Z_0-9]+),\s*"([A-Z_0-9]+)"\)', s)
        cur = [m.group(1), m.group(2), m.group(3), None] if m else None
        continue
    if cur is not None:
        pm = re.search(r'setPermission\((?:android\.Manifest\.permission\.)?(?:"([^"]+)"|([A-Z_0-9]+))\)', s)
        if pm:
            cur[3] = pm.group(1) or ('android.permission.' + pm.group(2))
        if '.build()' in s:
            if cur[3]:
                out.append(tuple(cur))
            cur = None

print(len(out))
for p in sorted(out):
    print('"%s" -> %s   (%s)' % (p[3], p[2], p[1]))
