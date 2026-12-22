#!/usr/bin/env python3
"""Provision one new schema, or finalize grants after the guarded SQL initializer."""
import argparse
from pathlib import Path
import re
import subprocess

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--container', required=True)
parser.add_argument('--database', required=True)
parser.add_argument('--expected-uuid', required=True)
parser.add_argument('--finalize', action='store_true')
args = parser.parse_args()
if not re.fullmatch(r'[A-Za-z][A-Za-z0-9_]{0,63}', args.database) or args.database.lower() in {'mysql','sys','information_schema','performance_schema'}:
    raise ValueError('Invalid target database')
command = ['docker','exec','-i',args.container,'mysql','--defaults-extra-file=/run/secrets/admin.cnf','--batch','--skip-column-names']

def sql(statement):
    result = subprocess.run(command,input=statement.encode(),stdout=subprocess.PIPE,stderr=subprocess.PIPE)
    if result.returncode:
        raise RuntimeError('Database provisioning failed. Inspect protected database server logs.')
    return result.stdout.decode().strip()

identity = sql('SELECT @@server_uuid,VERSION(),@@port').split('\t')
if identity != [args.expected_uuid,'8.4.13','3306']:
    raise ValueError('Unexpected production database identity')
database = '`' + args.database + '`'
if args.finalize:
    if sql("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='" + args.database + "' AND table_type='BASE TABLE'") != '21':
        raise ValueError('Expected the complete initialized schema')
    sql('GRANT SELECT,INSERT,UPDATE,DELETE ON ' + database + ".* TO 'tradesim_app'@'%';" +
        'GRANT SELECT,SHOW VIEW,TRIGGER ON ' + database + ".* TO 'tradesim_backup'@'localhost';" +
        "ALTER USER 'tradesim_migration'@'%' ACCOUNT LOCK;")
    print('Application DML and backup grants finalized. Migration account locked.')
else:
    if sql("SELECT COUNT(*) FROM information_schema.schemata WHERE schema_name='" + args.database + "'") != '0':
        raise ValueError('Target database already exists. Inspect its ownership before proceeding.')
    if sql("SELECT COUNT(*) FROM mysql.user WHERE User IN ('tradesim_migration','tradesim_app','tradesim_backup')") != '0':
        raise ValueError('Dedicated users already exist. Inspect before proceeding.')
    passwords = {}
    for role in ('migration','app','backup'):
        password = (Path('/etc/tradesim/mysql') / (role+'-password')).read_text().strip()
        if not re.fullmatch('[0-9a-f]{64}',password):
            raise ValueError('Unexpected secret encoding')
        passwords[role] = password
    statements = ['CREATE DATABASE ' + database + ' CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci']
    for role, host in (('migration','%'),('app','%'),('backup','localhost')):
        statements.append("CREATE USER 'tradesim_" + role + "'@'" + host + "' IDENTIFIED WITH caching_sha2_password BY '" + passwords[role] + "'")
    statements.append('GRANT ALL PRIVILEGES ON ' + database + ".* TO 'tradesim_migration'@'%'")
    sql(';\n'.join(statements) + ';')
    print('Fresh independent schema and dedicated roles provisioned')
