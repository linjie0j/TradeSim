"""Run F003–F005 HTTP acceptance against a guarded loopback service.

Reuse the installed project acceptance harness via --legacy-script-dir.
The Maven test classes and AccountIntegrationTest Surefire result must be current.
"""

import argparse
from decimal import Decimal
import http.client
import json
from pathlib import Path
import sys
import tempfile
from uuid import uuid4

FUNDS = "/api/v1/funds/me"
DEPOSITS = FUNDS + "/deposits"
WITHDRAWALS = FUNDS + "/withdrawals"
FLOWS = FUNDS + "/flows"
TABLES = ("sys_user", "trade_account", "fund_account", "fund_flow")
MESSAGES = {
    1008: "权限不足",
    2003: "模拟证券账户已销户",
    2004: "资金账户尚未初始化",
    2005: "可用资金不足",
    2006: "幂等请求内容不一致",
    2007: "账户存在资金，无法销户",
    2008: "资金余额超过上限",
}


def run(args, legacy, client):
    dev = legacy.SchemaDatabase(args.project, legacy.DEV_DB)
    test = legacy.SchemaDatabase(args.project, legacy.TEST_DB)
    suite = legacy.IsolatedSuite(args, test)
    check = client.check
    client.MESSAGES.update(MESSAGES)
    a, b = suite.a, suite.b
    registered = []
    before_dev = before_test = None
    original = {}
    credit = str(uuid4())
    debit = str(uuid4())
    full_withdrawal = str(uuid4())

    def verify_isolation():
        check(test.query("SELECT JSON_ARRAY(DATABASE());") == [[legacy.TEST_DB]], "测试库连接错误")
        links = test.query("""
            SELECT JSON_ARRAY(TABLE_NAME, REFERENCED_TABLE_SCHEMA, REFERENCED_TABLE_NAME)
            FROM information_schema.KEY_COLUMN_USAGE
            WHERE TABLE_SCHEMA=DATABASE() AND REFERENCED_TABLE_NAME IS NOT NULL
            ORDER BY TABLE_NAME;
        """)
        check(links == [["fund_account", legacy.TEST_DB, "trade_account"],
                        ["fund_flow", legacy.TEST_DB, "fund_account"],
                        ["trade_account", legacy.TEST_DB, "sys_user"]], "存在不符合预期的外键")
        external = test.query("""
            SELECT JSON_ARRAY(COUNT(*)) FROM information_schema.KEY_COLUMN_USAGE
            WHERE TABLE_SCHEMA<>DATABASE() AND REFERENCED_TABLE_SCHEMA=DATABASE();
        """)
        check(external == [[0]], "发现跨库写入风险")
        return "已确认 JDBC Guard 前置检查、同库外键及账号隔离"

    def preflight():
        nonlocal before_dev, before_test
        before_dev, before_test = dev.snapshot(), test.snapshot()
        verify_isolation()
        check(all(before_test[table]["rows"] == 0 for table in TABLES), "测试库含既有数据，停止写入")
        check(all(before_dev[table]["ddl"] == before_test[table]["ddl"]
                  for table in ("trade_account", "fund_account", "fund_flow")), "两库资金或账户 DDL 不同")
        return "测试库四表为空，资金及证券表结构一致"

    def transfer(path, user, amount, keys, *, status=200, code=0, origins=(client.TRUSTED_ORIGIN,)):
        body = json.dumps({"amount": amount}).encode("utf-8")
        connection = http.client.HTTPConnection("127.0.0.1", args.port, timeout=12)
        try:
            connection.putrequest("POST", path)
            connection.putheader("Accept", "application/json")
            connection.putheader("Content-Type", "application/json")
            connection.putheader("Content-Length", str(len(body)))
            if user is not None:
                connection.putheader("Cookie", "JSESSIONID=" + client.need(user.session, "有效会话"))
            for origin in origins:
                connection.putheader("Origin", origin)
            for key in keys:
                connection.putheader("Idempotency-Key", key)
            connection.endheaders(body)
            result = connection.getresponse()
            response = client.Response(result.status, result.headers, result.read())
            response.expect(status, code, "object" if status == 200 else "null")
            return response.data
        finally:
            connection.close()

    def state(user):
        account = client.need(user.account, "证券账户")["id"]
        check(client.user_id(account), "无效的证券账户 ID")
        balances = test.query(f"""
            SELECT JSON_ARRAY(CAST(available_balance AS CHAR),CAST(frozen_balance AS CHAR),
                              CAST(create_time AS CHAR),CAST(update_time AS CHAR))
            FROM fund_account WHERE account_id={account};
        """)
        rows = test.query(f"""
            SELECT JSON_ARRAY(CAST(id AS CHAR),CAST(account_id AS CHAR),flow_type,CAST(amount AS CHAR),
                CAST(balance_before AS CHAR),CAST(balance_after AS CHAR),request_id,CAST(create_time AS CHAR))
            FROM fund_flow WHERE account_id={account} ORDER BY id;
        """)
        check(len(balances) == 1, "资金账户不是一条")
        return balances[0], rows

    def fixture(user):
        # Track attempted registrations so cleanup can recover ownership after a lost response.
        registered.append(user)
        suite.register(user)
        suite.login(user)
        suite.request("POST", client.ACCOUNTS, {"accountName": user.account_name}, user.session).expect(201, 0, "null")
        suite.get_account(user)
        suite.request("POST", FUNDS + "/initialize", cookie=user.session).expect(200, 0, "null")
        balance, rows = state(user)
        check(balance[:2] == ["1000000.00", "0.00"] and len(rows) == 1 and rows[0][2] == "INIT",
              "初始化账务不符")
        return "已通过独立 Session 完成注册、登录、开户与初始化"

    def snapshot_to_http(row):
        names = ("flowId", "accountId", "flowType", "amount", "balanceBefore",
                 "balanceAfter", "requestId", "createTime")
        return dict(zip(names, row[:-1] + [row[-1].replace(" ", "T") + "+08:00"]))

    def initial_transfers():
        original["credit"] = transfer(DEPOSITS, a, "50000", (credit,))
        original["debit"] = transfer(WITHDRAWALS, a, "200000.00", (debit,))
        balance, rows = state(a)
        check(balance[:2] == ["850000.00", "0.00"] and len(rows) == 3, "转入转出数据库结果不符")
        check(original["credit"] == snapshot_to_http(rows[1]) and original["debit"] == snapshot_to_http(rows[2]),
              "HTTP 响应与数据库流水字段不符")
        other = transfer(DEPOSITS, b, "1.00", (credit,))
        check(other["accountId"] == b.account["id"] and other["flowId"] != original["credit"]["flowId"],
              "跨账户同键未隔离")
        return "原始流水字段和数据库一致，跨账户同键各自生效"

    def no_side_effects():
        saved = state(a)
        check(transfer(DEPOSITS, a, "50000.0", (credit,)) == original["credit"], "等值重放快照不同")
        transfer(DEPOSITS, a, "1", (credit,), status=409, code=2006)
        transfer(WITHDRAWALS, a, "850000.01", (str(uuid4()),), status=409, code=2005)
        transfer(DEPOSITS, a, "1000000000.00", (str(uuid4()),), status=409, code=2008)
        transfer(DEPOSITS, a, "1", (credit, credit), status=400, code=1001)
        transfer(DEPOSITS, a, "1", (credit,), status=403, code=1008, origins=())
        transfer(DEPOSITS, None, "1", (credit,), status=401, code=1006)
        check(saved == state(a), "失败或等值重放有资金副作用")
        return "同键重放、冲突、余额不足、上限、重复头、Origin 和无会话均无业务副作用"

    def pagination():
        before = state(a)
        for page, size, expected_indexes in [(1, 2, [2, 1]), (2, 2, [0]),
                                              (1073741825, 4, []), (2147483647, 100, [])]:
            path = f"{FLOWS}?page={page}&pageSize={size}&accountId={b.account['id']}"
            result = suite.request("GET", path, cookie=a.session)
            result.expect(200, 0, "object")
            expected = [snapshot_to_http(before[1][i]) for i in expected_indexes]
            check(result.data == {"total": 3, "page": page, "pageSize": size, "records": expected},
                  f"流水分页字段不符，page={page}, size={size}")
        check(before == state(a), "分页请求更改资金数据")
        return "第一页、第二页、整数边界、本人作用域及只读快照通过"

    def close_and_capture():
        suite.request("POST", legacy.CLOSE_ACCOUNT, cookie=a.session).expect(409, 2007, "null")
        original["final"] = transfer(WITHDRAWALS, a, "850000", (full_withdrawal,))
        suite.request("POST", legacy.CLOSE_ACCOUNT, cookie=a.session).expect(200, 0, "null")
        original["account"] = test.accounts(a.name)
        original["state"] = state(a)
        check(original["account"][0][3] == "CLOSED" and original["account"][0][6] is not None,
              "销户状态或时间不符")
        return "清零后销户，保留首次销户时间及原始资金和流水快照"

    def restart_and_replay(service):
        service.stop()
        service.start()
        suite.request("GET", FLOWS, cookie=a.session).expect(401, 1007, "null")
        a.old_session, a.session = a.session, None
        suite.login(a)
        check(transfer(DEPOSITS, a, "50000.00", (credit,)) == original["credit"], "重启后转入重放不一致")
        check(transfer(WITHDRAWALS, a, "200000", (debit,)) == original["debit"], "重启后转出重放不一致")
        check(transfer(WITHDRAWALS, a, "850000.0", (full_withdrawal,)) == original["final"], "全额转出重放不一致")
        transfer(DEPOSITS, a, "2", (credit,), status=409, code=2006)
        transfer(WITHDRAWALS, a, "1", (str(uuid4()),), status=409, code=2003)
        result = suite.request("GET", FLOWS, cookie=a.session)
        result.expect(200, 0, "object")
        check(result.data["records"] == [snapshot_to_http(row) for row in reversed(original["state"][1])],
              "重启后 CLOSED 历史流水不同")
        check(original["state"] == state(a) and original["account"] == test.accounts(a.name),
              "重启重放更改了资金或证券记录")
        return "进程实际重启，原 Session 失效，重新登录后原三条响应与账务快照完全一致"

    def audit_ledgers():
        count = 0
        for user in (a, b):
            balance, rows = state(user)
            check(rows and rows[0][2] == "INIT" and rows[0][6] == "INIT", "首行 INIT 不符")
            check(sum(row[2] == "INIT" for row in rows) == 1, "INIT 条数不符")
            last = Decimal("0.00")
            keys = set()
            for row in rows:
                amount, before, after = map(Decimal, row[3:6])
                kind, request = row[2], row[6]
                check(last == before and before + amount == after, "流水金额或连续性不符")
                check((kind, request) not in keys, "存在重复成功幂等键")
                check((kind in ("INIT", "DEPOSIT") and amount > 0)
                      or (kind == "WITHDRAW" and amount < 0), "流水方向不符")
                keys.add((kind, request))
                last = after
            total = sum(Decimal(row[3]) for row in rows)
            check(total == last == Decimal(balance[0]) and Decimal("0") <= last <= Decimal("1000000000")
                  and balance[1] == "0.00", "累计、尾余额或资金边界不符")
            check(user is b or last == 0, "CLOSED 账户非零")
            count += len(rows)
        return f"2 个测试账户、{count} 条流水均通过累计值、连续性、幂等和销户核对"

    def clean(user):
        verify_isolation()
        if user.id is None:
            rows = test.user(user.name)
            if not rows:
                return "无已登记测试记录"
            check(user.register_status != 409 and len(rows) == 1, "注册冲突或身份不唯一，保留既有记录")
            if user.register_status != 201:
                login = suite.request("POST", client.LOGIN, {"username": user.name, "password": user.password})
                login.expect(200, 0, "null")
                cookie = login.session_cookie()
                check(cookie and cookie.value, "无法用本轮凭证恢复清理身份")
                me = suite.request("GET", client.USERS + "/me", cookie=cookie.value)
                me.expect(200, 0, "object")
                check(me.data["id"] == rows[0][0] and me.data["username"] == user.name, "恢复的清理身份不符")
            suite.bind_identity(user)
        check(client.user_id(user.id), "无法确认清理 ID")
        name = client.sql_name(user.name)
        scope = f"u.id={user.id} AND BINARY u.username={name}"
        removed = test.query(f"""
            START TRANSACTION;
            DELETE f FROM fund_flow f JOIN trade_account a ON a.id=f.account_id
                JOIN sys_user u ON u.id=a.user_id WHERE {scope};
            DELETE b FROM fund_account b JOIN trade_account a ON a.id=b.account_id
                JOIN sys_user u ON u.id=a.user_id WHERE {scope};
            DELETE a FROM trade_account a JOIN sys_user u ON u.id=a.user_id WHERE {scope};
            DELETE u FROM sys_user u WHERE {scope};
            SELECT JSON_ARRAY(ROW_COUNT());
            COMMIT;
        """)
        check(removed == [[1]] and not test.user(user.name), "登记用户清理结果不符")
        return "按外键顺序删除该测试用户所属记录"

    def after():
        check(dev.snapshot() == before_dev, "开发库快照不同")
        now = test.snapshot()
        check(all(now[t]["rows"] == 0 and now[t]["ddl"] == before_test[t]["ddl"] for t in TABLES),
              "测试库记录或结构发生异常")
        return "开发库快照一致，测试库四表均为空且 DDL 一致"

    def record(group, name, expected, handler):
        suite.case(group, name, expected, handler)
        return suite.rows[-1][-1] == "通过"

    with tempfile.TemporaryDirectory(prefix="tradesim-fund-batch-two-") as temp:
        service = legacy.DedicatedService(args.project, args.port, Path(temp))
        try:
            steps = [
                ("环境", "测试库预检", "同库外键、空测试库，保存开发库快照", preflight),
                ("环境", "启动隔离 Spring Boot", "回环监听并通过 Java JDBC Guard", service.start),
                ("环境", "确认服务与测试用户", "测试用户未预先存在", suite.preflight),
                ("资金", "准备测试用户 A", "真实 HTTP 初始化", lambda: fixture(a)),
                ("资金", "准备测试用户 B", "真实 HTTP 初始化", lambda: fixture(b)),
                ("资金", "转入转出和同键作用域", "账务与实际响应一致", initial_transfers),
                ("资金", "错误与幂等快照", "拒绝或重放无写入", no_side_effects),
                ("分页", "分页与极大页码", "顺序、总额和越界空页正确", pagination),
                ("销户", "清零销户", "保留历史", close_and_capture),
                ("幂等", "服务重启后重放", "真实重启后历史原样返回", lambda: restart_and_replay(service)),
                ("账务", "清理前核对", "累计、连续性和尾余额一致", audit_ledgers),
            ]
            for group, name, expected, handler in steps:
                if not record(group, name, expected, handler):
                    break
        finally:
            for user in registered:
                record("清理", "清理登记测试用户", "只删除本轮记录", lambda user=user: clean(user))
            if service.process is not None:
                record("清理", "关闭独立测试服务", "进程退出及端口关闭", service.stop)
            if before_dev is not None and before_test is not None:
                record("清理", "核对两库快照", "开发库一致，测试库零残留", after)

    passed, failed, skipped = legacy.totals(suite.rows)
    args.report.parent.mkdir(parents=True, exist_ok=True)
    lines = ["# TradeSim v0.4.0 第二批资金 HTTP 验收", "",
             f"- 回环端口 {args.port}，数据库 {legacy.TEST_DB}",
             f"- 共执行 {len(suite.rows)} 项，通过 {passed}，失败 {failed}，跳过 {skipped}。",
             "", "| 分组 | 检查 | 预期 | 实际 | 结果 |", "|---|---|---|---|---|"]
    for row in suite.rows:
        lines.append("| " + " | ".join(field.replace("|", "\\|").replace("\n", " ") for field in row) + " |")
    args.report.write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(f"Funds HTTP: {passed}/{len(suite.rows)} passed, {failed} failed, {skipped} skipped", flush=True)
    return 0 if (len(suite.rows) == 15 and failed == skipped == 0) else 1


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--project", type=Path, default=Path(__file__).resolve().parents[1])
    parser.add_argument("--legacy-script-dir", type=Path, required=True)
    parser.add_argument("--port", type=int, default=9718)
    parser.add_argument("--report", type=Path, required=True)
    args = parser.parse_args()
    args.project = args.project.resolve(strict=True)
    args.report = args.report.resolve()
    target = args.project / "target"
    if not args.report.is_relative_to(target.resolve()):
        parser.error("--report must be inside the project's target directory")
    sys.dont_write_bytecode = True
    sys.path.insert(0, str(args.legacy_script_dir.resolve(strict=True)))
    import tradesim_http_acceptance as client
    import tradesim_http_acceptance_batch2 as legacy

    return run(args, legacy, client)


if __name__ == "__main__":
    raise SystemExit(main())
