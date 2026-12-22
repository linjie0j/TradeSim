"""Install the reviewed v0.10.0 chain into an explicitly selected empty schema.

Requires PyMySQL and a password environment variable. Never supplies a default
host, schema or server identity. DDL commits implicitly. Failures require manual
inspection of the disposable/new target, and this program never deletes objects.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re


CHAIN = (
    ("schema.sql", "19abb253b111cdae00bed134f4e40c582d5be9855f8040a889706007ea878f9f"),
    ("v4.1-market-data.sql", "6e1fffe3a7621d0c0b1d4c86c6ae702e35af21427cb5328f43e57832992f84b7"),
    ("v0.6.0-jwt-revocation.sql", "0e75466c0d4f90df46e6670e3a067831776744f425303b2eafc233003870ba66"),
    ("v0.7.0-user-watchlist.sql", "451f42e6b44eadeac682d78bb58497a519cd4a8dd7e679954330c17be059792a"),
    ("v0.8.0-order-fund.sql", "ae99b1280891c81c9f6aec84ea981cb354e02069e98f30172a0cdb5aa29b2460"),
    ("v0.8.0-order-finalize.sql", "1a535948ffab92f843d3ebaec11c7e3a2a8a931b7442bba21a9acd535974e989"),
    ("v0.9.0-trading.sql", "f9f234170cf1395ee5c0494de3a54e466e4204ebdbdf51c47e55c848664839fa"),
    ("v0.9.0-sell-constraints.sql", "6752bb0ec371a5f48ba55039332d3aa0b6370f3c8afd5b982da35bcb8fce3b94"),
    ("v0.10.0-portfolio.sql", "fd4aae5f3292d0997b858b4679f59aefbb6db1d032338d1afaf70634d88d86dd"),
    ("v0.10.0-market-price-basis.sql", "b62014228ae438ca2532b1427ba0a75d1d8a277ba1745f753a194fa0f018fb72"),
    ("v0.10.0-portfolio-constraints.sql", "a229d51df5bcda3bbb740854e216a36d0a082376b61df81794121eef0340ead1"),
    ("v0.10.0-snapshot-publication.sql", "9b93fecc4ba08c2b62e3cd53403170536d5708985cd075a6077cbea669d11983"),
    ("v0.10.0-phase62-return-reasons.sql", "e366d04de38049c0311c37664d2136e8e614ba3f501cc379bbaa632a53bba964"),
)


def validate_database(name):
    if not re.fullmatch(r"[A-Za-z][A-Za-z0-9_]{0,63}", name):
        raise ValueError("Schema must be a simple ASCII identifier")
    if name.lower() in {"mysql", "sys", "information_schema", "performance_schema"}:
        raise ValueError("System schema is forbidden")
    return name


def split_sql(text):
    """Split frozen SQL, including its DELIMITER procedure block and quoted ';'."""
    delimiter, quote, block = ";", None, False
    pending = ""
    for line in text.splitlines(keepends=True):
        if quote is None and not block and not pending.strip() and line.strip().upper().startswith("DELIMITER "):
            delimiter = line.strip().split(None, 1)[1]
            continue
        i = 0
        while i < len(line):
            ch = line[i]
            nxt = line[i:i + 2]
            if block:
                if nxt == "*/":
                    block = False
                    pending += " "
                    i += 2
                else:
                    i += 1
                continue
            if quote:
                pending += ch
                if ch == "\\" and i + 1 < len(line):
                    pending += line[i + 1]
                    i += 2
                    continue
                if ch == quote:
                    if i + 1 < len(line) and line[i + 1] == quote:
                        pending += line[i + 1]
                        i += 2
                        continue
                    quote = None
                i += 1
                continue
            if nxt == "/*":
                block = True
                i += 2
            elif ch == "#" or (nxt == "--" and (i + 2 == len(line) or line[i + 2].isspace())):
                pending += "\n"
                break
            elif ch in "'\"`":
                quote = ch
                pending += ch
                i += 1
            elif line.startswith(delimiter, i):
                if pending.strip():
                    yield pending.strip()
                pending = ""
                i += len(delimiter)
            else:
                pending += ch
                i += 1
    if quote or block or pending.strip():
        raise ValueError("Unterminated SQL input")


def render(name, source, database):
    validate_database(database)
    statements = []
    for statement in split_sql(source):
        # These are the only target-dependent tokens in the frozen chain.
        if re.fullmatch(r"USE\s+(trade_sim|trade_sim_test)", statement, re.I):
            continue
        statement = re.sub(r"\b(?:trade_sim_test|trade_sim)\.(?=[A-Za-z_])",
                           "`" + database + "`.", statement)
        if name == "v0.9.0-trading.sql":
            old = "IF DATABASE() <> 'trade_sim_test' THEN"
            if old in statement:
                statement = statement.replace(old, "IF DATABASE() <> '" + database + "' THEN")
        statements.append(statement)
    return statements


def load_chain(repository):
    out = []
    for name, expected in CHAIN:
        data = (repository / "sql" / name).read_bytes()
        if hashlib.sha256(data).hexdigest() != expected:
            raise ValueError("Frozen SQL hash mismatch for " + name)
        out.append((name, data.decode("utf-8-sig")))
    return out


def verify_identity(cursor, args):
    cursor.execute("SELECT DATABASE(),@@server_uuid,@@port,VERSION(),@@foreign_key_checks,@@unique_checks,@@sql_mode,@@datadir")
    identity = cursor.fetchone()
    expected_port = getattr(args, "expected_server_port", None) or args.port
    if identity[:3] != (args.database, args.expected_uuid, expected_port):
        raise ValueError("Target identity differs from explicit expectations")
    series = getattr(args, "mysql_series", "8.0")
    if series not in {"8.0", "8.4"} or not identity[3].startswith(series + ".") or tuple(identity[4:6]) != (1, 1):
        raise ValueError("Require the explicitly selected MySQL series with foreign keys and uniqueness enabled")
    if "STRICT_TRANS_TABLES" not in identity[6] and "STRICT_ALL_TABLES" not in identity[6]:
        raise ValueError("Strict SQL mode is required")
    return identity


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--host", required=True)
    parser.add_argument("--port", required=True, type=int)
    parser.add_argument("--expected-server-port", type=int,
                        help="Explicit server-side port when a controlled SSH tunnel translates the port")
    parser.add_argument("--database", required=True, type=validate_database)
    parser.add_argument("--user", required=True)
    parser.add_argument("--expected-uuid", required=True)
    parser.add_argument("--mysql-series", choices=("8.0", "8.4"), default="8.0",
                        help="Explicitly select 8.4 for a reviewed LTS installation")
    parser.add_argument("--password-env", required=True)
    parser.add_argument("--evidence-dir", required=True, type=Path)
    parser.add_argument("--apply", action="store_true", help="Without this flag, verify and render only")
    args = parser.parse_args()
    chain = load_chain(Path(__file__).resolve().parents[2])
    args.evidence_dir.mkdir(parents=True, exist_ok=False)
    rendered = [(name, render(name, source, args.database)) for name, source in chain]
    for name, statements in rendered:
        (args.evidence_dir / name).write_text("DELIMITER //\n" + "//\n\n".join(statements)
                                            + "//\nDELIMITER ;\n", encoding="utf-8")
    import pymysql
    connection = pymysql.connect(host=args.host, port=args.port, user=args.user,
                                 password=os.environ[args.password_env], database=args.database,
                                 charset="utf8mb4", autocommit=True)
    report = {"database": args.database, "applied": False, "files": []}
    try:
        cursor = connection.cursor()
        report["identity"] = verify_identity(cursor, args)
        cursor.execute("SELECT DEFAULT_CHARACTER_SET_NAME,DEFAULT_COLLATION_NAME FROM information_schema.schemata WHERE SCHEMA_NAME=DATABASE()")
        if cursor.fetchone() != ("utf8mb4", "utf8mb4_0900_ai_ci"):
            raise ValueError("Target schema must use utf8mb4 / utf8mb4_0900_ai_ci")
        for kind, field in (("tables", "table_schema"), ("routines", "routine_schema"),
                            ("triggers", "trigger_schema"), ("events", "event_schema")):
            cursor.execute("SELECT COUNT(*) FROM information_schema." + kind + " WHERE " + field + "=DATABASE()")
            if cursor.fetchone()[0]:
                raise ValueError("Target schema must be completely empty")
        if not args.apply:
            return
        for name, statements in rendered:
            entry = {"file": name, "sha256": dict(CHAIN)[name], "completed_statements": 0}
            report["files"].append(entry)
            for statement in statements:
                verify_identity(cursor, args)
                cursor.execute(statement)
                entry["completed_statements"] += 1
                cursor.execute("SHOW WARNINGS")
                warnings = cursor.fetchall()
                if warnings:
                    raise ValueError("SQL warnings for " + name + " require inspection")
        cursor.execute("SELECT TABLE_NAME FROM information_schema.tables WHERE TABLE_SCHEMA=DATABASE() AND TABLE_TYPE='BASE TABLE' ORDER BY TABLE_NAME")
        tables = [row[0] for row in cursor.fetchall()]
        if len(tables) != 21:
            raise ValueError("Expected 21 base tables")
        cursor.execute("SELECT singleton_id,legacy_max_execution_id FROM portfolio_legacy_sell_cost_watermark")
        if cursor.fetchall() != ((1, 0),):
            raise ValueError("Empty-install legacy watermark must be (1,0)")
        cursor.execute("SELECT COUNT(*) FROM information_schema.table_constraints WHERE TABLE_SCHEMA=DATABASE() AND CONSTRAINT_TYPE='CHECK' AND ENFORCED<>'YES'")
        if cursor.fetchone()[0]:
            raise ValueError("All CHECK constraints must be enforced")
        cursor.execute("SELECT COUNT(*) FROM information_schema.key_column_usage WHERE TABLE_SCHEMA=DATABASE() AND REFERENCED_TABLE_SCHEMA<>DATABASE()")
        if cursor.fetchone()[0]:
            raise ValueError("Cross-schema foreign key detected")
        schema = []
        for table in tables:
            cursor.execute("SHOW CREATE TABLE `" + table + "`")
            schema.append({"table": table, "create": cursor.fetchone()[1]})
        (args.evidence_dir / "schema.json").write_text(json.dumps(schema, ensure_ascii=False, indent=2), encoding="utf-8")
        report.update(applied=True, table_count=len(tables), watermark=[1, 0])
    finally:
        connection.close()
        (args.evidence_dir / "result.json").write_text(json.dumps(report, ensure_ascii=False, indent=2, default=str), encoding="utf-8")


if __name__ == "__main__":
    main()
