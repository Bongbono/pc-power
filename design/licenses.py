#!/usr/bin/env python3
"""shared/licenses.txt(오픈소스 정보)를 만든다. tailnet/build.sh를 실행한 뒤 부른다.
앱에 실제로 들어가는 Go 묶음을 물어보고, 각 묶음에 든 저작권 글을 그대로 옮긴다."""
import collections, os, pathlib, re, subprocess, urllib.request

root = pathlib.Path(__file__).resolve().parent.parent
KEEP = re.compile(r'^(LICEN[SC]E|COPYING|NOTICE|COPYRIGHT)', re.I)

def kind(text):
    t = ' '.join(text.split())
    if 'GNU GENERAL PUBLIC LICENSE Version 3' in t: return 'GPL 3.0'
    if 'Apache License' in t: return 'Apache 2.0'
    if 'Mozilla Public License' in t: return 'MPL 2.0'
    if 'SIL OPEN FONT LICENSE' in t: return 'OFL 1.1'
    if 'Permission is hereby granted, free of charge' in t: return 'MIT'
    if 'Permission to use, copy, modify' in t: return 'ISC'
    if 'Redistribution and use in source and binary forms' in t: return 'BSD'
    if 'CC0' in t: return 'CC0'
    raise SystemExit('모르는 종류: ' + t[:200])

mods = collections.defaultdict(dict)  # 이름 -> {글: None}
for arch in ('arm64', 'arm'):
    out = subprocess.run(['go', 'list', '-deps', '-f', '{{with .Module}}{{.Path}}\t{{.Dir}}{{end}}\t{{.Dir}}', '.', 'golang.org/x/mobile/bind', 'golang.org/x/mobile/bind/seq'],
                         cwd=root / 'android/tailnet', env={**os.environ, 'GOOS': 'android', 'GOARCH': arch, 'CGO_ENABLED': '1'}, capture_output=True, text=True, check=True).stdout
    for line in out.splitlines():
        p = line.split('\t')
        if len(p) != 3: continue  # Go에 들어 있는 것
        name, top, here = p[0], pathlib.Path(p[1]), pathlib.Path(p[2])
        while True:
            for f in sorted(here.iterdir()):
                if f.is_file() and KEEP.match(f.name) and not f.name.endswith('.go'):
                    mods[name][f.read_text(errors='replace').strip()] = None
            if here == top: break
            here = here.parent
missing = [m for m in mods if not mods[m]]
goroot = pathlib.Path(subprocess.check_output(['go', 'env', 'GOROOT'], text=True).strip())
go = (goroot / 'LICENSE').read_text().strip()

OURS = '''Copyright (C) 2026 Bongbono

This program is free software: you can redistribute it and/or modify
it under the terms of the GNU General Public License as published by
the Free Software Foundation, version 3.

This program is distributed in the hope that it will be useful,
but WITHOUT ANY WARRANTY; without even the implied warranty of
MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
GNU General Public License for more details.'''
items = [('WakeRidge', [OURS + '\n\n' + (root / 'LICENSE').read_text().strip()]), ('Pretendard', [(root / 'design/font-license.txt').read_text().strip()]), ('Go', [go])]
apache = next(t for m in mods.values() for t in m if 'Apache License' in t and 'END OF TERMS' in t)
items.append(('Kotlin', ['Copyright 2010-2024 JetBrains s.r.o. and Kotlin Programming Language contributors.\n\n' + apache[:apache.index('END OF TERMS AND CONDITIONS') + 27]]))
items.append(('QRCoder', [urllib.request.urlopen('https://raw.githubusercontent.com/codebude/QRCoder/v1.6.0/LICENSE.txt').read().decode('utf-8-sig').strip()]))
first = lambda m: (m != 'tailscale.com', m.lower())
items += [(m, list(mods[m])) for m in sorted(mods, key=first) if mods[m]]
if missing: raise SystemExit('저작권 글이 없는 묶음: ' + ', '.join(missing))
out = []
for name, texts in items:
    kinds = list(dict.fromkeys(kind(t) for t in texts if len(t) > 400))
    out.append(f'===== {name} | {", ".join(kinds)}\n' + '\n\n----------\n\n'.join(texts).replace('\r', '').replace('\n=====', '\n ====') + '\n')
(root / 'shared/licenses.txt').write_text('\n'.join(out))
print(len(items), '개')
