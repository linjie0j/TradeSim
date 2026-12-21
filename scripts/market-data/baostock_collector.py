"""Collect lossless BaoStock rows into local JSONL files."""

import argparse
import inspect
from datetime import date
import json
import os
from pathlib import Path
import socket
import sys
from tempfile import NamedTemporaryFile


STOCK_FIELDS = ("code", "code_name", "ipoDate", "outDate", "type", "status")
CALENDAR_FIELDS = ("calendar_date", "is_trading_day")
DAILY_FIELDS = (
    "date", "code", "open", "high", "low", "close", "preclose", "volume",
    "amount", "adjustflag", "turn", "tradestatus", "pctChg", "peTTM",
    "pbMRQ", "psTTM", "pcfNcfTTM", "isST",
)
METADATA_PAGE_SIZE = 2000  # ResultData.next() in BaoStock 0.9.4.


class CollectionError(Exception):
    """BaoStock returned an error or an incomplete response."""


def check_result(result, operation):
    code = getattr(result, "error_code", None)
    if code != "0":
        detail = getattr(result, "error_msg", None) or "无错误说明"
        raise CollectionError(f"{operation} 失败，error_code={code!r}，{detail}")


def metadata_rows(result, operation):
    while True:
        previous_page = result.data
        has_row = result.next()
        check_result(result, operation)
        if not has_row:
            # The SDK can return False with code 0 after a failed page fetch.
            # An empty last page from the server replaces result.data with [].
            if len(previous_page) == METADATA_PAGE_SIZE and result.data is previous_page:
                raise CollectionError(f"{operation} 分页中断，未收到下一页响应")
            return
        yield result.get_row_data()


def write_rows(output, result, operation, required_fields, *, single_page):
    fields = tuple(result.fields)
    rows = iter(result.data) if single_page else metadata_rows(result, operation)
    count = 0
    for count, row in enumerate(rows, start=1):
        if count == 1:
            missing = set(required_fields).difference(fields)
            if missing or len(set(fields)) != len(fields) or not all(fields):
                raise CollectionError(f"{operation} 字段无效，缺少字段 {sorted(missing)}，实际字段 {fields}")
        if len(row) != len(fields):
            raise CollectionError(f"{operation} 第 {count} 行字段数为 {len(row)}，应为 {len(fields)}")
        record = {name: None if value == "" else value for name, value in zip(fields, row)}
        if "adjustflag" in required_fields and record.get("adjustflag") != "3":
            raise CollectionError(f"{operation} 第 {count} 行 adjustflag 非不复权标记")
        output.write(json.dumps(record, ensure_ascii=False, allow_nan=False) + "\n")
    return count


def daily_request(fetch, *, date, adjustflag):
    # 0.9.4's market-wide endpoint only takes date. Never fabricate its response.
    if adjustflag != "3":
        raise CollectionError("仅接受不复权日线")
    if "adjustflag" in inspect.signature(fetch).parameters:
        return fetch(date=date, adjustflag=adjustflag)
    return fetch(date=date)


def collect(sdk, operation, parameters, required_fields, destination, *, single_page=False):
    # Keep the file unpublished until both SDK operations and the file write succeed.
    temporary = None
    try:
        try:
            check_result(sdk.login(), "BaoStock 登录")
            fetch = getattr(sdk, operation)
            result = (daily_request(fetch, adjustflag="3", **parameters)
                      if operation == "query_daily_history_k_AStock" else fetch(**parameters))
            check_result(result, operation)
            destination.parent.mkdir(parents=True, exist_ok=True)
            with NamedTemporaryFile(
                mode="w", encoding="utf-8", newline="\n", dir=destination.parent,
                prefix=f".{destination.name}.", suffix=".tmp", delete=False,
            ) as output:
                temporary = Path(output.name)
                count = write_rows(output, result, operation, required_fields, single_page=single_page)
        finally:
            active_error = sys.exception()
            try:
                check_result(sdk.logout(), "BaoStock 退出")
            except Exception as logout_error:
                if active_error is None:
                    raise
                active_error.add_note(str(logout_error))
        os.replace(temporary, destination)
        return count
    finally:
        if temporary is not None:
            temporary.unlink(missing_ok=True)


def iso_date(value):
    try:
        if date.fromisoformat(value).isoformat() == value:
            return value
    except ValueError:
        pass
    raise argparse.ArgumentTypeError("日期须为有效的 YYYY-MM-DD")


def parse_args(argv):
    parser = argparse.ArgumentParser(description="采集 BaoStock 证券基础信息、交易日历和全市场日线。")
    commands = parser.add_subparsers(dest="command", required=True)
    basic = commands.add_parser("stock-basic", help="采集完整证券基础信息")
    calendar = commands.add_parser("trade-calendar", help="采集指定日期范围的交易日历")
    daily = commands.add_parser("daily", help="采集指定交易日的全市场日线")
    for command in (basic, calendar, daily):
        command.add_argument("--output-dir", required=True, type=Path, help="JSONL 输出目录")
    calendar.add_argument("--start-date", required=True, type=iso_date)
    calendar.add_argument("--end-date", required=True, type=iso_date)
    daily.add_argument("--date", required=True, type=iso_date)
    args = parser.parse_args(argv)
    if args.command == "trade-calendar" and args.start_date > args.end_date:
        calendar.error("--start-date 不能晚于 --end-date")
    return args


def main(argv=None, *, sdk=None):
    args = parse_args(argv)
    if args.command == "stock-basic":
        operation, parameters, fields = "query_stock_basic", {}, STOCK_FIELDS
        destination = args.output_dir / "stock_basic.jsonl"
    elif args.command == "trade-calendar":
        operation = "query_trade_dates"
        parameters = {"start_date": args.start_date, "end_date": args.end_date}
        fields = CALENDAR_FIELDS
        destination = args.output_dir / f"trade_calendar_{args.start_date}_{args.end_date}.jsonl"
    else:
        operation, parameters, fields = "query_daily_history_k_AStock", {"date": args.date}, DAILY_FIELDS
        destination = args.output_dir / "daily" / f"daily_bar_{args.date}.jsonl"

    try:
        if sdk is None:
            import baostock as sdk
        count = collect(sdk, operation, parameters, fields, destination, single_page=args.command == "daily")
    except KeyboardInterrupt:
        print("采集已取消。", file=sys.stderr)
        return 130
    except Exception as error:
        print(f"{args.command} 采集失败：{error}", file=sys.stderr)
        for note in getattr(error, "__notes__", ()):
            print(note, file=sys.stderr)
        return 1
    print(f"{operation} 成功（error_code=0），已写入 {count} 条记录：{destination}")
    return 0


if __name__ == "__main__":
    socket.setdefaulttimeout(30)
    sys.exit(main())
