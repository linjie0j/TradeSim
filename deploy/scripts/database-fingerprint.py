#!/usr/bin/env python3
"""Hash schema and every logical row without exposing values or credentials."""
import hashlib
import json
import re
import subprocess
import sys

container, database = sys.argv[1:3]
if not re.fullmatch(r'[A-Za-z][A-Za-z0-9_]{0,63}', database):
    raise ValueError('Invalid database identifier')

def query(statement):
    return subprocess.check_output(['docker', 'exec', '-i', container, 'mysql',
        '--defaults-extra-file=/run/secrets/admin.cnf', '--batch', '--raw', '--skip-column-names',
        database], input=statement.encode()).decode('utf-8')

tables = query("SELECT table_name FROM information_schema.tables WHERE table_schema=DATABASE() AND table_type='BASE TABLE' ORDER BY table_name").splitlines()
report = {'tables': {}}
for table in tables:
    if not re.fullmatch(r'[A-Za-z0-9_]+', table):
        raise ValueError('Unexpected table name')
    columns = query("SELECT column_name FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='" + table + "' ORDER BY ordinal_position").splitlines()
    if not all(re.fullmatch(r'[A-Za-z0-9_]+', column) for column in columns):
        raise ValueError('Unexpected column name')
    expressions = ["IFNULL(HEX(CAST(`" + column + "` AS BINARY)),'NULL')" for column in columns]
    rows = sorted(query("SELECT CONCAT_WS('|'," + ','.join(expressions) + ") FROM `" + table + "`").splitlines())
    create = query('SHOW CREATE TABLE `' + table + '`')
    create = re.sub(r'AUTO_INCREMENT=\d+\s*', '', create).replace('`' + database + '`.', '`DATABASE`.')
    report['tables'][table] = {'rows': len(rows),
        'data_sha256': hashlib.sha256('\n'.join(rows).encode()).hexdigest(),
        'schema_sha256': hashlib.sha256(create.encode()).hexdigest()}
report['constraints'] = query("SELECT constraint_type,COUNT(*) FROM information_schema.table_constraints WHERE table_schema=DATABASE() GROUP BY constraint_type ORDER BY constraint_type").splitlines()
report['unenforced_checks'] = int(query("SELECT COUNT(*) FROM information_schema.table_constraints WHERE table_schema=DATABASE() AND constraint_type='CHECK' AND enforced<>'YES'").strip())
report['foreign_key_orphans'] = []
foreign_keys = query("SELECT table_name,constraint_name,GROUP_CONCAT(column_name ORDER BY ordinal_position),referenced_table_name,GROUP_CONCAT(referenced_column_name ORDER BY ordinal_position) FROM information_schema.key_column_usage WHERE table_schema=DATABASE() AND referenced_table_name IS NOT NULL GROUP BY table_name,constraint_name,referenced_table_name ORDER BY table_name,constraint_name")
for line in foreign_keys.splitlines():
    table, name, columns, parent, references = line.split('\t')
    pairs = list(zip(columns.split(','), references.split(',')))
    join = ' AND '.join('c.`' + child + '`=p.`' + target + '`' for child, target in pairs)
    nonnull = ' AND '.join('c.`' + child + '` IS NOT NULL' for child, _ in pairs)
    missing = int(query('SELECT COUNT(*) FROM `' + table + '` c LEFT JOIN `' + parent + '` p ON ' + join + ' WHERE ' + nonnull + ' AND p.`' + pairs[0][1] + '` IS NULL').strip())
    if missing:
        report['foreign_key_orphans'].append({'constraint': name, 'count': missing})
report['funds'] = query('SELECT COUNT(*),COALESCE(SUM(available_balance),0),COALESCE(SUM(frozen_balance),0) FROM fund_account').splitlines()
report['position_cost'] = query('SELECT COUNT(*),COALESCE(SUM(cost_amount),0),COALESCE(SUM(total_quantity),0) FROM trade_position').splitlines()
print(json.dumps(report, sort_keys=True, indent=2))
