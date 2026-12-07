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
            out.append(tuple(cur))
            cur = None

want = [
    'SYSTEM_ALERT_WINDOW', 'REQUEST_INSTALL_PACKAGES', 'SCHEDULE_EXACT_ALARM',
    'ACCESS_NOTIFICATIONS', 'BIND_ACCESSIBILITY_SERVICE', 'QUERY_ALL_PACKAGES',
    'ACTIVATE_VPN', 'MANAGE_EXTERNAL_STORAGE', 'WRITE_SETTINGS', 'POST_NOTIFICATION',
    'GET_USAGE_STATS', 'START_FOREGROUND', 'RUN_IN_BACKGROUND', 'RUN_ANY_IN_BACKGROUND',
    'MUTE_MICROPHONE', 'WAKE_LOCK', 'ACCESS_FINE_LOCATION', 'ACCESS_COARSE_LOCATION',
    'NEARBY_WIFI_DEVICES', 'BLUETOOTH_SCAN', 'ACTIVITY_RECOGNITION', 'BODY_SENSORS',
    'READ_MEDIA_IMAGES', 'READ_MEDIA_VIDEO', 'READ_MEDIA_AUDIO', 'CAMERA', 'RECORD_AUDIO',
    'READ_PHONE_STATE', 'READ_CONTACTS', 'WRITE_CONTACTS', 'ACCESS_FINE_LOCATION',
]
for op in out:
    if op[2] in want:
        print('%-28s simple=%-24s perm=%s' % (op[1], op[2], op[3]))
