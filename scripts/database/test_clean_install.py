import importlib.util
from pathlib import Path
import unittest
from types import SimpleNamespace
from unittest.mock import Mock

SPEC = importlib.util.spec_from_file_location("clean_install", Path(__file__).with_name("clean_install.py"))
module = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(module)


class CleanInstallTest(unittest.TestCase):
    def test_identifier_guard(self):
        for value in ("mysql", "trade_sim; DROP DATABASE x", "", "a`b", "a.b"):
            with self.assertRaises(ValueError):
                module.validate_database(value)
        self.assertEqual("ts_install", module.validate_database("ts_install"))

    def test_sql_quotes_comments_and_delimiter(self):
        source = "-- comment\nSELECT 'a;b';\nDELIMITER //\nCREATE PROCEDURE p() BEGIN SELECT 'x'; END//\nDELIMITER ;\nSELECT 3;"
        self.assertEqual(["SELECT 'a;b'", "CREATE PROCEDURE p() BEGIN SELECT 'x'; END", "SELECT 3"], list(module.split_sql(source)))

    def test_frozen_chain(self):
        chain = module.load_chain(Path(__file__).resolve().parents[2])
        self.assertEqual(13, len(chain))
        self.assertNotIn("v0.10.0-phase61-return-reasons.sql", dict(chain))
        for name, source in chain:
            rendered = module.render(name, source, "ts_install")
            self.assertTrue(rendered)
            self.assertFalse(any(x.upper().startswith("USE ") for x in rendered))
            self.assertFalse(any("trade_sim." in x or "trade_sim_test." in x for x in rendered))

    def test_target_guard_preserved(self):
        chain = dict(module.load_chain(Path(__file__).resolve().parents[2]))
        first = module.render("v0.9.0-trading.sql", chain["v0.9.0-trading.sql"], "ts_install")[0]
        self.assertIn("IF DATABASE() <> 'ts_install' THEN", first)
        self.assertIn("SIGNAL SQLSTATE", first)

    def test_invalid_sql_rejected(self):
        with self.assertRaises(ValueError):
            list(module.split_sql("SELECT 'unterminated"))

    def test_identity_mismatch_rejected(self):
        cursor = Mock()
        cursor.fetchone.return_value = ("trade_sim", "other", 3306, "8.0.46", 1, 1, "STRICT_TRANS_TABLES", "/data/")
        with self.assertRaises(ValueError):
            module.verify_identity(cursor, SimpleNamespace(database="ts_install", expected_uuid="expected", port=11986))

    def test_weakened_checks_rejected(self):
        cursor = Mock()
        cursor.fetchone.return_value = ("ts_install", "expected", 11986, "8.0.46", 0, 1, "STRICT_TRANS_TABLES", "/data/")
        with self.assertRaises(ValueError):
            module.verify_identity(cursor, SimpleNamespace(database="ts_install", expected_uuid="expected", port=11986))

    def test_expected_identity_accepted(self):
        cursor = Mock()
        identity = ("ts_install", "expected", 11986, "8.0.46", 1, 1, "STRICT_TRANS_TABLES", "/data/")
        cursor.fetchone.return_value = identity
        self.assertEqual(identity, module.verify_identity(cursor, SimpleNamespace(database="ts_install", expected_uuid="expected", port=11986)))

    def test_mysql84_requires_explicit_selection(self):
        cursor = Mock()
        identity = ("ts_install", "expected", 11988, "8.4.13", 1, 1, "STRICT_TRANS_TABLES", "/data/")
        cursor.fetchone.return_value = identity
        args = SimpleNamespace(database="ts_install", expected_uuid="expected", port=11988)
        with self.assertRaises(ValueError):
            module.verify_identity(cursor, args)
        args.mysql_series = "8.4"
        self.assertEqual(identity, module.verify_identity(cursor, args))
        cursor.fetchone.return_value = identity[:4] + (1, 0) + identity[6:]
        with self.assertRaises(ValueError):
            module.verify_identity(cursor, args)

    def test_tunnel_keeps_explicit_server_identity(self):
        cursor = Mock()
        identity = ("ts_install", "expected", 3306, "8.4.13", 1, 1, "STRICT_TRANS_TABLES", "/data/")
        cursor.fetchone.return_value = identity
        args = SimpleNamespace(database="ts_install", expected_uuid="expected", port=11989,
                               expected_server_port=3306, mysql_series="8.4")
        self.assertEqual(identity, module.verify_identity(cursor, args))
        args.expected_uuid = "wrong"
        with self.assertRaises(ValueError):
            module.verify_identity(cursor, args)


if __name__ == "__main__":
    unittest.main()
