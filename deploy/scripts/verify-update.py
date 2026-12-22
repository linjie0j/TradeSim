#!/usr/bin/env python3
"""Reject unsupported database/configuration transitions before application updates."""
from pathlib import Path
import sys

def environment(path):
    result = {}
    for line in Path(path).read_text().splitlines():
        line = line.strip()
        if line and not line.startswith('#'):
            key, value = line.split('=', 1)
            result[key] = value
    return result

current, target = map(environment, sys.argv[1:3])
for key in ('MYSQL_IMAGE', 'TRADESIM_DATABASE', 'TRADESIM_CONFIG_DIR', 'TRADESIM_STATE_DIR',
            'TRADESIM_BACKUP_DIR', 'TRADESIM_HTTP_PORT', 'SCHEMA_CONTRACT'):
    if not current.get(key) or current[key] != target.get(key):
        raise ValueError('This application-only transition requires an unchanged ' + key)
if current['SCHEMA_CONTRACT'] != 'tradesim-v0.10.0-21tables':
    raise ValueError('Database migration review required')
for key in ('BACKEND_IMAGE', 'BACKEND_IMAGE_ID', 'FRONTEND_IMAGE', 'FRONTEND_IMAGE_ID'):
    if not target.get(key):
        raise ValueError('Missing target image identity')
print('Application image transition uses the reviewed unchanged schema contract')
