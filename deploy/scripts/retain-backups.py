#!/usr/bin/env python3
"""Keep seven recent backups and one per ISO week for four recent weeks."""
import datetime
import hashlib
import os
from pathlib import Path
import re
import sys

root = Path(sys.argv[1]).resolve()
database = sys.argv[2]
recent_count = int(os.environ.get('BACKUP_RECENT_COUNT', '7'))
week_count = int(os.environ.get('BACKUP_WEEK_COUNT', '4'))
if recent_count < 1 or week_count < 0:
    raise ValueError('Keep at least one recent backup and a nonnegative week count')
pattern = re.compile(r'tradesim-' + re.escape(database) + r'-(\d{8}T\d{6}Z)\.sql\.gz')
valid = []
for path in root.iterdir():
    match = pattern.fullmatch(path.name)
    checksum = path.with_name(path.name + '.sha256')
    if match and path.is_file() and not path.is_symlink() and checksum.is_file():
        expected = checksum.read_text().split()[0]
        digest = hashlib.sha256()
        with path.open('rb') as stream:
            for block in iter(lambda: stream.read(1024 * 1024), b''):
                digest.update(block)
        if digest.hexdigest() == expected:
            valid.append((match.group(1), path))
valid.sort(reverse=True)
keep = {path for _, path in valid[:recent_count]}
weeks = set()
for stamp, path in valid:
    week = datetime.datetime.strptime(stamp, '%Y%m%dT%H%M%SZ').isocalendar()[:2]
    if week not in weeks and len(weeks) < week_count:
        weeks.add(week)
        keep.add(path)
for _, path in valid:
    if keep and path not in keep:
        path.unlink()
        path.with_name(path.name + '.sha256').unlink()
