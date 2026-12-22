import datetime
import gzip
import hashlib
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest


ROOT = Path(__file__).resolve().parents[2]
SCRIPTS = ROOT / "deploy" / "scripts"


def run_script(name, *args, environment=None):
    env = os.environ.copy()
    if environment:
        env.update(environment)
    return subprocess.run(
        [sys.executable, str(SCRIPTS / name), *map(str, args)],
        cwd=ROOT,
        env=env,
        capture_output=True,
        text=True,
    )


class OperationalScriptTests(unittest.TestCase):
    def test_log_redaction_covers_headers_bearer_and_jwt(self):
        secret = "eyJhbGci.eyJzdWI.abcdefghijk"
        content = (
            f"Authorization: Bearer {secret}\n"
            f"Set-Cookie: session={secret}; HttpOnly; Secure\n"
            f"token={secret}\n"
        )
        result = subprocess.run(
            [sys.executable, str(SCRIPTS / "redact-log.py")],
            input=content,
            capture_output=True,
            text=True,
            check=True,
        )
        self.assertNotIn(secret, result.stdout)
        self.assertEqual(3, result.stdout.count("[REDACTED"))

    def test_update_verification_requires_same_database_contract(self):
        base = {
            "MYSQL_IMAGE": "mysql:8.4.13@sha256:sample",
            "TRADESIM_DATABASE": "trade_sim_prod",
            "TRADESIM_CONFIG_DIR": "/etc/tradesim",
            "TRADESIM_STATE_DIR": "/var/lib/tradesim",
            "TRADESIM_BACKUP_DIR": "/var/backups/tradesim",
            "TRADESIM_HTTP_PORT": "18080",
            "SCHEMA_CONTRACT": "tradesim-v0.10.0-21tables",
            "BACKEND_IMAGE": "tradesim-backend:0.11.0",
            "BACKEND_IMAGE_ID": "sha256:backend",
            "FRONTEND_IMAGE": "tradesim-frontend:0.11.0",
            "FRONTEND_IMAGE_ID": "sha256:frontend",
        }
        with tempfile.TemporaryDirectory() as temporary:
            current = Path(temporary) / "current.env"
            target = Path(temporary) / "target.env"
            current.write_text(
                "\n".join(f"{key}={value}" for key, value in base.items()),
                encoding="utf-8",
            )
            accepted = dict(base)
            accepted["BACKEND_IMAGE_ID"] = "sha256:new-backend"
            target.write_text(
                "\n".join(f"{key}={value}" for key, value in accepted.items()),
                encoding="utf-8",
            )
            result = run_script("verify-update.py", current, target)
            self.assertEqual(0, result.returncode, result.stderr)

            changed = dict(accepted)
            changed["TRADESIM_DATABASE"] = "other"
            target.write_text(
                "\n".join(f"{key}={value}" for key, value in changed.items()),
                encoding="utf-8",
            )
            result = run_script("verify-update.py", current, target)
            self.assertNotEqual(0, result.returncode)

    def test_backup_retention_keeps_recent_and_weekly_files(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            today = datetime.date(2026, 12, 22)
            for days_ago in range(35):
                day = today - datetime.timedelta(days=days_ago)
                timestamp = day.strftime("%Y%m%dT030000Z")
                filename = f"tradesim-trade_sim_prod-{timestamp}.sql.gz"
                archive = root / filename
                with gzip.open(archive, "wb") as output:
                    output.write(f"schema {days_ago}".encode())
                digest = hashlib.sha256(archive.read_bytes()).hexdigest()
                (root / (filename + ".sha256")).write_text(
                    f"{digest}  {filename}\n", encoding="ascii"
                )

            result = run_script(
                "retain-backups.py", root, "trade_sim_prod"
            )
            self.assertEqual(0, result.returncode, result.stderr)
            remaining = sorted(root.glob("tradesim-trade_sim_prod-*.sql.gz"))
            self.assertGreaterEqual(len(remaining), 7)
            self.assertLessEqual(len(remaining), 11)
            self.assertIn("20261222T030000Z", remaining[-1].name)
            for archive in remaining:
                checksum = Path(str(archive) + ".sha256").read_text(
                    encoding="ascii"
                )
                self.assertEqual(hashlib.sha256(archive.read_bytes()).hexdigest(),
                                 checksum.split()[0])


if __name__ == "__main__":
    unittest.main()
