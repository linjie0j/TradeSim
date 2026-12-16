package com.tradesim.fund;

import com.tradesim.TradesimApplication;
import com.tradesim.exception.BusinessException;
import com.tradesim.order.mapper.TradeOrderMapper;
import com.tradesim.order.service.*;
import com.tradesim.position.service.T1ReleaseService;
import com.tradesim.testing.TestDatabaseGuard;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.annotation.Import;

import java.io.*;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.*;

@Import(OrderFixture.Config.class)
class ReleaseProcessTest extends OrderFixture {
    // Child processes accept commands on their private stdin only. No test HTTP endpoints.
    public static void main(String[] args) throws Exception {
        try (var context = new SpringApplicationBuilder(TradesimApplication.class, Config.class)
                .profiles("test").initializers(new TestDatabaseGuard())
                .run("--server.address=127.0.0.1", "--server.port=0",
                     "--tradesim.market-data.scheduler.enabled=false",
                     "--tradesim.positions.t1-release-enabled=false", "--tradesim.orders.expiry-enabled=false")) {
            var input = new BufferedReader(new InputStreamReader(System.in));
            var clock = (TestClock) context.getBean(OrderTime.class).clock();
            var probe = context.getBean(Probe.class);
            var web = (ServletWebServerApplicationContext) context;
            System.out.println("@ready " + web.getWebServer().getPort());
            for (String line; (line = input.readLine()) != null;) {
                String[] p = line.split(" ");
                long user = Long.parseLong(p[0]), account = Long.parseLong(p[1]), stock = Long.parseLong(p[2]);
                String action = p[3], key = p[4];
                clock.instant = LocalDateTime.parse(p[5]).atZone(OrderRules.ZONE).toInstant();
                if ("hold".equals(p[6])) {
                    probe.hook.set((sql, connection) -> {
                        if (!sql.startsWith("update trade_position") && !sql.startsWith("insert into fund_flow")) return;
                        probe.hook.remove();
                        rc(connection);
                        try (var st = connection.createStatement(); var r = st.executeQuery("SELECT CONNECTION_ID()")) {
                            r.next();
                            System.out.println("@locked " + r.getLong(1) + " " + sql.split(" ")[0]);
                        }
                        assertEquals("resume", input.readLine());
                    });
                }
                try {
                    String result = "done";
                    switch (action) {
                        case "buy", "sell" -> {
                            var order = context.getBean(OrderService.class).submit(user, account, key,
                                    OrderRules.input("" + stock, "10", 100, action.equals("sell")));
                            result = order.created() ? "created" : "replay";
                        }
                        case "match" -> context.getBean(BuyMatchingWorker.class).match(
                                context.getBean(TradeOrderMapper.class).find(account, Long.parseLong(key)));
                        case "release" -> context.getBean(T1ReleaseService.class).releaseDue(RELEASE);
                        default -> throw new IllegalArgumentException();
                    }
                    System.out.println("@" + result);
                } catch (BusinessException e) {
                    System.out.println("@" + e.getErrorCode().name());
                } finally {
                    probe.hook.remove();
                }
            }
        }
    }

    private final class Node implements AutoCloseable {
        final Process process;
        final PrintWriter writer;
        final BlockingQueue<String> events = new LinkedBlockingQueue<>();
        int port;

        Node() throws Exception {
            String cp = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
            Path args = Files.createTempFile("tradesim-release", ".args");
            try {
                Files.writeString(args, "-cp \"" + cp.replace("\\", "/") + "\"\n" + ReleaseProcessTest.class.getName());
                process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                        "-Xmx256m", "@" + args).redirectErrorStream(true).start();
                writer = new PrintWriter(process.getOutputStream(), true);
                var reader = new Thread(() -> {
                    try (var stream = process.inputReader()) {
                        stream.lines().filter(line -> line.startsWith("@") || line.contains("Exception")
                                || line.contains("ERROR")).forEach(line -> {
                            if (line.startsWith("@")) events.add(line.substring(1));
                            else System.err.println(line);
                        });
                    } catch (IOException | UncheckedIOException ignored) {
                        // Forced process death closes the pipe.
                    } finally {
                        events.add("exit");
                    }
                });
                reader.setDaemon(true);
                reader.start();
                try {
                    String ready = next();
                    assertTrue(ready.startsWith("ready "), ready);
                    port = Integer.parseInt(ready.split(" ")[1]);
                } catch (Throwable failure) {
                    close();
                    throw failure;
                }
            } finally {
                Files.deleteIfExists(args);
            }
        }

        String next() throws Exception {
            String result = events.poll(75, SECONDS);
            assertNotNull(result);
            System.out.printf("JVM pid=%d port=%d %s%n", process.pid(), port, result);
            return result;
        }

        void send(String action, String key, boolean hold) {
            writer.println(a.userId()+" "+a.accountId()+" "+security+" "+action+" "+key+" "+time.now()
                    + (hold ? " hold" : " run"));
        }

        long hold(String action, String key) throws Exception {
            send(action, key, true);
            String event = next();
            assertTrue(event.startsWith("locked "), event);
            return Long.parseLong(event.split(" ")[1]);
        }

        void kill() throws Exception {
            process.destroyForcibly();
            assertTrue(process.waitFor(15, SECONDS));
            assertNotEquals(0, process.exitValue());
        }

        public void close() throws Exception {
            writer.close();
            if (!process.waitFor(10, SECONDS)) kill();
        }
    }

    private void compete(Node first, Node second, String action, String key, String expected) throws Exception {
        long blocker = first.hold(action, key);
        second.send(action, action.equals("sell") ? key() : key, false);
        Future<String> waiter = pool.submit(second::next);
        try {
            assertWaiting(blocker, "trade_account", waiter);
        } finally {
            first.writer.println("resume");
        }
        assertEquals(Set.of("buy","sell").contains(action) ? "created" : "done", first.next());
        assertEquals(expected, waiter.get(15, SECONDS));
    }

    private List<?> snapshot() {
        return List.of("fund_account","trade_order","trade_execution","trade_position","position_t1_release","fund_flow")
                .stream().map(table -> jdbc.queryForList("SELECT * FROM "+table+" ORDER BY 1")).toList();
    }

    private void crash(String action, String key) throws Exception {
        var before = snapshot();
        try (var child = new Node()) {
            long id = child.hold(action, key);
            assertNotEquals(id, jdbc.queryForObject("SELECT CONNECTION_ID()", Long.class));
            assertEquals(before, snapshot());
            child.kill();
            transactions.executeWithoutResult(tx -> jdbc.queryForList(
                    "SELECT id FROM trade_account WHERE id=? FOR UPDATE", a.accountId()));
            assertEquals(before, snapshot());
            System.out.println("rollback confirmed " + action + " " + key);
        }
    }

    private String order(String side) {
        return jdbc.queryForObject("SELECT id FROM trade_order WHERE account_id=? AND side=?",
                String.class, a.accountId(), side);
    }

    @Test void independentProcessesAndRecovery() throws Exception {
        var nextDay = RELEASE.plusDays(1);
        jdbc.update("INSERT INTO market_trade_calendar(market_code,calendar_date,is_trading_day) VALUES('CN_A',?,1)",nextDay);
        try (var first = new Node(); var second = new Node()) {
            assertNotEquals(first.process.pid(), second.process.pid());
            assertNotEquals(first.port, second.port);
            jdbc.update("UPDATE market_sync_log SET task_type='TRADE_CALENDAR',target_start_date=?,target_end_date=? WHERE id=?",
                    DAY, nextDay, log("SUCCESS"));
            compete(first,second,"buy",key(),"replay");
            String buy = order("BUY");
            bar("9","9",1,0);
            success();
            crash("match",buy);
            assertEquals(1,count("fund_account WHERE frozen_balance=1005"));
            assertEquals(1,count("trade_order WHERE status='PENDING'"));
            assertEquals(0,count("trade_execution"));
            assertEquals(0,count("trade_position"));
            try (var restarted = new Node()) {
                compete(restarted,second,"match",buy,"done");
                at(RELEASE+"T10:00");
                crash("release","0");
                assertEquals(1,count("trade_position WHERE t1_locked_quantity=100 AND available_quantity=0"));
                assertEquals(1,count("position_t1_release WHERE status='PENDING'"));
            }
            try (var restarted = new Node()) {
                compete(restarted,second,"release","0","done");
                compete(first,second,"sell",key(),"INSUFFICIENT_SHARES");
            }
            String sell = order("SELL");
            at(nextDay+"T15:05");
            jdbc.update("""
                    INSERT INTO security_daily_bar(security_id,trade_date,open_price,high_price,low_price,close_price,
                    volume,amount,trade_status,is_st) VALUES(?,?,12,12,12,12,10000,100000,1,0)
                    """,security,nextDay);
            jdbc.update("UPDATE market_sync_log SET target_start_date=?,target_end_date=? WHERE id=?",nextDay,nextDay,log("SUCCESS"));
            crash("match",sell);
            assertEquals(1,count("trade_position WHERE frozen_quantity=100 AND cost_amount=905"));
            assertEquals(1,count("trade_order WHERE side='SELL' AND status='PENDING'"));
            try (var restarted = new Node()) {
                compete(restarted,second,"match",sell,"done");
                assertEquals(2,count("trade_execution"));
                assertEquals(2,count("fund_flow WHERE execution_id IS NOT NULL AND flow_type LIKE '%SETTLEMENT'"));
                assertEquals(1,count("fund_account WHERE available_balance=1000290 AND frozen_balance=0"));
                var committed = snapshot();
                restarted.kill();
                try (var retry = new Node()) {
                    for (var id : List.of(buy,sell)) {
                        retry.send("match",id,false);
                        assertEquals("done",retry.next());
                    }
                    retry.send("release","0",false);
                    assertEquals("done",retry.next());
                    assertEquals(committed,snapshot());
                }
            }
            var hits = new ArrayList<Integer>();
            for (String script : List.of("position","trade")) {
                for (String sql : Files.readString(Path.of("sql/v0.9.0-"+script+"-reconcile.sql")).split(";"))
                    if (!sql.isBlank()) hits.add(jdbc.queryForList(sql).size());
            }
            System.out.println("JVM BUY="+buy+" SELL="+sell+" hits="+hits);
            assertEquals(Collections.nCopies(9,0),hits);
        } finally {
            jdbc.update("DELETE FROM market_trade_calendar WHERE market_code='CN_A' AND calendar_date=?",nextDay);
        }
    }
}
