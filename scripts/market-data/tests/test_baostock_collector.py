import contextlib
import io
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import Mock, patch

import baostock_collector as collector


DATE = "2026-12-08"
STOCK = ["sh.600000", "浦发银行", "1999-11-10", "", "1", "1"]


def response(fields=(), rows=(), *, code="0", message="success"):
    result = Mock(error_code=code, error_msg=message, fields=fields, data=list(rows))
    result.next.side_effect = [True] * len(rows) + [False]
    result.get_row_data.side_effect = iter(rows)
    return result


class CollectorTests(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.output = Path(directory.name)
        self.stock_path = self.output / "stock_basic.jsonl"
        self.sdk = Mock()
        self.sdk.login.return_value = response()
        self.sdk.logout.return_value = response()
        self.sdk.query_stock_basic.return_value = response(collector.STOCK_FIELDS, [STOCK])

    def run_command(self, *args):
        stdout, stderr = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(stdout), contextlib.redirect_stderr(stderr):
            status = collector.main([*args, "--output-dir", str(self.output)], sdk=self.sdk)
        return status, stdout.getvalue(), stderr.getvalue()

    def assert_no_output(self):
        self.assertEqual(list(self.output.rglob("*.jsonl")), [])
        self.assertEqual(list(self.output.rglob("*.tmp")), [])

    def test_stock_rows_are_utf8_jsonl_with_nulls_and_source_order(self):
        second = ["sz.000001", "平安银行", "1991-04-03", "", "1", "1"]
        self.sdk.query_stock_basic.return_value = response(collector.STOCK_FIELDS, [STOCK, second])
        status, stdout, stderr = self.run_command("stock-basic")
        self.assertEqual((status, stderr), (0, ""))
        self.assertIn("2 条", stdout)
        data = self.stock_path.read_bytes()
        self.assertIn("浦发银行".encode("utf-8"), data)
        self.assertTrue(data.endswith(b"\n"))
        rows = [json.loads(line) for line in data.decode("utf-8").splitlines()]
        self.assertEqual([row["code"] for row in rows], ["sh.600000", "sz.000001"])
        self.assertIsNone(rows[0]["outDate"])
        self.assertEqual(list(rows[0]), list(collector.STOCK_FIELDS))
        self.assertEqual(rows[1]["type"], "1")
        self.sdk.query_stock_basic.assert_called_once_with()
        self.sdk.login.assert_called_once_with()
        self.sdk.logout.assert_called_once_with()

    def test_calendar_preserves_non_trading_days(self):
        start = "2026-12-06"
        self.sdk.query_trade_dates.return_value = response(
            collector.CALENDAR_FIELDS, [[start, "0"], ["2026-12-07", "1"], [DATE, "1"]],
        )
        status, _, _ = self.run_command("trade-calendar", "--start-date", start, "--end-date", DATE)
        self.assertEqual(status, 0)
        self.sdk.query_trade_dates.assert_called_once_with(start_date=start, end_date=DATE)
        path = self.output / f"trade_calendar_{start}_{DATE}.jsonl"
        rows = [json.loads(line) for line in path.read_text(encoding="utf-8").splitlines()]
        self.assertEqual([row["is_trading_day"] for row in rows], ["0", "1", "1"])

    def test_daily_keeps_all_fields_and_decimal_text(self):
        fields = (*collector.DAILY_FIELDS, "extra")
        row = dict.fromkeys(fields, "0")
        row.update(adjustflag="3", date=DATE, code="sh.600000", open="12.3400", volume="",
                   amount="9007199254740993.0100", turn="", pctChg="", extra="  ")
        result = response(fields, [list(row.values())])
        self.sdk.query_daily_history_k_AStock.return_value = result
        status, _, _ = self.run_command("daily", "--date", DATE)
        self.assertEqual(status, 0)
        self.sdk.query_daily_history_k_AStock.assert_called_once_with(date=DATE)
        result.next.assert_not_called()
        path = self.output / "daily" / f"daily_bar_{DATE}.jsonl"
        row.update(volume=None, turn=None, pctChg=None)
        self.assertEqual(json.loads(path.read_text(encoding="utf-8")), row)

    def test_daily_basis(self):
        def fetch(date, adjustflag):
            self.assertEqual((DATE, "3"), (date, adjustflag))
            return True
        self.assertTrue(collector.daily_request(fetch, date=DATE, adjustflag="3"))
        for flag in ["1", "2", "", "x", None, "3"]:
            for status in ["1","0"]:
                row = dict.fromkeys(collector.DAILY_FIELDS, "0")
                row.update(tradestatus=status)
                if flag is None:
                    del row["adjustflag"]
                else:
                    row["adjustflag"] = flag
                self.sdk.query_daily_history_k_AStock.return_value = response(list(row), [list(row.values())])
                rc, _, _ = self.run_command("daily", "--date", DATE)
                self.assertEqual(rc == 0, flag == "3")
                if flag != "3":
                    self.assert_no_output()

    def test_atomic_replace_after_close_and_logout(self):
        self.stock_path.write_text("original\n", encoding="utf-8")
        original_replace = collector.os.replace

        def observe_replace(source, destination):
            self.sdk.logout.assert_called_once_with()
            self.assertEqual(destination, self.stock_path)
            self.assertEqual(source.parent, self.stock_path.parent)
            self.assertEqual(source.suffix, ".tmp")
            self.assertEqual(self.stock_path.read_text(encoding="utf-8"), "original\n")
            self.assertEqual(json.loads(source.read_text(encoding="utf-8"))["code"], STOCK[0])
            original_replace(source, destination)

        with patch.object(collector.os, "replace", side_effect=observe_replace) as rename:
            self.assertEqual(self.run_command("stock-basic")[0], 0)
        rename.assert_called_once()
        self.assertEqual(list(self.output.glob("*.tmp")), [])
        self.assertEqual(json.loads(self.stock_path.read_text(encoding="utf-8"))["code"], STOCK[0])

    def test_login_error_returns_nonzero_and_calls_logout(self):
        self.sdk.login.return_value = response(code="10002007", message="登录失败")
        status, _, stderr = self.run_command("stock-basic")
        self.assertEqual(status, 1)
        self.assertIn("10002007", stderr)
        self.sdk.query_stock_basic.assert_not_called()
        self.sdk.logout.assert_called_once_with()
        self.assert_no_output()

    def test_query_error_never_publishes(self):
        self.sdk.query_stock_basic.return_value = response(code="10002010", message="网络接收错误")
        status, _, stderr = self.run_command("stock-basic")
        self.assertEqual(status, 1)
        self.assertIn("query_stock_basic", stderr)
        self.assertIn("10002010", stderr)
        self.sdk.logout.assert_called_once_with()
        self.assert_no_output()

    def test_pagination_error_after_first_row_never_publishes(self):
        result = response(collector.STOCK_FIELDS, [STOCK])

        def next_page():
            if result.get_row_data.call_count == 0:
                return True
            result.error_code = "10002010"
            return False

        result.next.side_effect = next_page
        self.sdk.query_stock_basic.return_value = result
        status, _, stderr = self.run_command("stock-basic")
        self.assertEqual(status, 1)
        self.assertIn("10002010", stderr)
        self.assert_no_output()

    def test_sdk_silent_pagination_failure_preserves_previous_complete_file(self):
        page = [STOCK] * collector.METADATA_PAGE_SIZE
        self.sdk.query_stock_basic.return_value = response(collector.STOCK_FIELDS, page)
        self.stock_path.write_text("previous\n", encoding="utf-8")
        status, _, stderr = self.run_command("stock-basic")
        self.assertEqual(status, 1)
        self.assertIn("分页中断", stderr)
        self.assertEqual(self.stock_path.read_text(encoding="utf-8"), "previous\n")
        self.assertEqual(list(self.output.glob("*.tmp")), [])

    def test_exact_page_size_allows_server_confirmed_empty_last_page(self):
        page = [STOCK] * collector.METADATA_PAGE_SIZE
        result = response(collector.STOCK_FIELDS, page)

        def next_page():
            if result.get_row_data.call_count < len(page):
                return True
            result.data = []
            return False

        result.next.side_effect = next_page
        self.sdk.query_stock_basic.return_value = result
        self.assertEqual(self.run_command("stock-basic")[0], 0)
        self.assertEqual(len(self.stock_path.read_bytes().splitlines()), len(page))

    def test_empty_success_is_distinct_from_query_failure(self):
        self.sdk.query_daily_history_k_AStock.return_value = response()
        status, stdout, stderr = self.run_command("daily", "--date", DATE)
        self.assertEqual((status, stderr), (0, ""))
        self.assertIn("0 条", stdout)
        path = self.output / "daily" / f"daily_bar_{DATE}.jsonl"
        self.assertEqual(path.read_bytes(), b"")
        self.sdk.query_daily_history_k_AStock.return_value = response(code="1")
        self.assertEqual(self.run_command("daily", "--date", "2026-12-07")[0], 1)
        self.assertEqual(list(path.parent.glob("*.jsonl")), [path])

    def test_malformed_row_never_publishes_partial_file(self):
        self.sdk.query_stock_basic.return_value = response(collector.STOCK_FIELDS, [STOCK, STOCK[:-1]])
        status, _, stderr = self.run_command("stock-basic")
        self.assertEqual(status, 1)
        self.assertIn("第 2 行", stderr)
        self.assert_no_output()

    def test_logout_failure_never_publishes(self):
        self.sdk.logout.return_value = response(code="10002010")
        status, _, stderr = self.run_command("stock-basic")
        self.assertEqual(status, 1)
        self.assertIn("退出", stderr)
        self.assert_no_output()

    def test_replace_failure_cleans_temporary_file(self):
        with patch.object(collector.os, "replace", side_effect=PermissionError("destination locked")):
            status, _, stderr = self.run_command("stock-basic")
        self.assertEqual(status, 1)
        self.assertIn("destination locked", stderr)
        self.sdk.logout.assert_called_once_with()
        self.assert_no_output()

    def test_invalid_calendar_range_exits_before_login(self):
        with contextlib.redirect_stderr(io.StringIO()), self.assertRaises(SystemExit) as error:
            self.run_command("trade-calendar", "--start-date", DATE, "--end-date", "2026-12-07")
        self.assertEqual(error.exception.code, 2)
        self.sdk.login.assert_not_called()


if __name__ == "__main__":
    unittest.main()
