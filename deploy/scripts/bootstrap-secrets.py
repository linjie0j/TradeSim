#!/usr/bin/env python3
"""Create dedicated, durable secrets once without printing their values."""
import base64
import os
from pathlib import Path
import secrets

root = Path('/etc/tradesim')
os.umask(0o077)
root.mkdir(mode=0o700, exist_ok=True)
for directory in ('mysql', 'backend'):
    (root / directory).mkdir(mode=0o700, exist_ok=True)

def persistent(path, value):
    try:
        with path.open('x') as output:
            output.write(value)
    except FileExistsError:
        if not path.is_file() or not path.read_text().strip():
            raise RuntimeError('Existing secret file is invalid')
    return path.read_text().strip()

passwords = {}
for role in ('root', 'migration', 'app', 'backup'):
    passwords[role] = persistent(root / 'mysql' / (role + '-password'), secrets.token_hex(32))
for role, user in (('admin', 'root'), ('backup', 'tradesim_backup')):
    value = passwords['root' if role == 'admin' else 'backup']
    persistent(root / 'mysql' / (role + '.cnf'),
               '[client]\nuser=' + user + '\npassword=' + value + '\nprotocol=socket\n')
persistent(root / 'backend' / 'spring.datasource.password', passwords['app'])
persistent(root / 'backend' / 'tradesim.jwt.secret', base64.b64encode(secrets.token_bytes(48)).decode())
os.chown(str(root), 0, 10001)
os.chmod(str(root), 0o710)
os.chown(str(root / 'backend'), 0, 10001)
os.chmod(str(root / 'backend'), 0o750)
for path in (root / 'backend').iterdir():
    os.chown(str(path), 0, 10001)
    os.chmod(str(path), 0o640)
print('Dedicated persistent secret files ready')
