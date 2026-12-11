# BaoStock 行情采集

采集器通过 BaoStock 0.9.4 提供的接口获取证券基础信息、交易日历和指定日期的全市场日线。每个子命令独立登录和退出。本批次使用 Python 3.13.9 验收。

## 使用方法

从仓库的 `scripts/market-data` 目录执行。真实采集使用已授权且可连接 BaoStock 的 Windows 桌面账户主机 PowerShell。已有验收虚拟环境可直接复用。

```powershell
$python = Join-Path $env:TEMP 'TradeSimBaoStockStage1\.venv\Scripts\python.exe'
& $python .\baostock_collector.py stock-basic --output-dir data
& $python .\baostock_collector.py trade-calendar --start-date 2026-01-01 --end-date 2026-12-08 --output-dir data
& $python .\baostock_collector.py daily --date 2026-12-08 --output-dir data
```

新环境可用 `python -m venv .venv` 创建，再用 `.\.venv\Scripts\python.exe -m pip install -r requirements.txt` 安装依赖。`--output-dir` 支持绝对路径，或相对于当前目录的路径。

## 输出约定

| 子命令 | SDK 方法 | 输出路径（相对于输出目录） |
| --- | --- | --- |
| `stock-basic` | `query_stock_basic()` | `stock_basic.jsonl` |
| `trade-calendar` | `query_trade_dates(start_date=..., end_date=...)` | `trade_calendar_<起始日期>_<结束日期>.jsonl` |
| `daily` | `query_daily_history_k_AStock(date=...)` | `daily/daily_bar_<日期>.jsonl` |

文件为 UTF-8，每行一个 JSON 对象。保留 SDK 字段名、全部字段和记录顺序。数值、日期、标志位使用 SDK 原始字符串。空字符串输出为 `null`。

| 类型 | BaoStock 0.9.4 实测字段 |
| --- | --- |
| 证券基础信息 | `code`、`code_name`、`ipoDate`、`outDate`、`type`、`status` |
| 交易日历 | `calendar_date`、`is_trading_day` |
| 日线 | `date`、`code`、`open`、`high`、`low`、`close`、`preclose`、`volume`、`amount`、`adjustflag`、`turn`、`tradestatus`、`pctChg`、`peTTM`、`pbMRQ`、`psTTM`、`pcfNcfTTM`、`isST` |

采集成功后先关闭同目录临时文件，再在退出 SDK 成功后用 `os.replace()` 发布。SDK 成功且返回零条记录时生成零字节 JSONL，退出码为 `0`，终端报告 `0` 条。登录、查询、分页、退出或写入失败时，返回非零退出码，清理本次临时文件，保留目的路径已有的完整文件。

## 单元测试

```powershell
& $python -B -m unittest discover -s tests -v
```

单元测试使用 Mock，可以离线运行。
