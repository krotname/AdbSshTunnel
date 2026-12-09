#!/usr/bin/env python3
"""Translate upstream's MSVC stack option for the GNU cross linker only."""
import os
import sys
from pathlib import Path

args = []
for arg in sys.argv[1:]:
    if arg == '/STACK:8388608':
        arg = '-Wl,--stack,8388608'
    elif arg.startswith('@'):
        response = Path(arg[1:])
        content = response.read_text()
        if '/STACK:8388608' in content:
            rewritten = Path('/cache/link-libs') / (response.name + '.gnu')
            rewritten.write_text(content.replace('/STACK:8388608', '-Wl,--stack,8388608'))
            arg = '@' + str(rewritten)
    args.append(arg)
os.execvp('x86_64-w64-mingw32-gcc', ['x86_64-w64-mingw32-gcc', '-L/cache/link-libs', *args])
