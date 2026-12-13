import java.nio.file.*;
import java.sql.*;
import java.util.*;

// Standalone JDBC test, from repository root. No Spring context or application writes.
// DB_PASSWORD via environment. The 11971 port is for a dedicated portable instance only.
public class OrderDatabaseAcceptance {
    static final String DB = "trade_sim_test";
    static final String TABLES = "auth_jwt_revocation,fund_account,fund_flow,market_sync_log,"
        + "market_trade_calendar,security,security_daily_bar,sys_user,trade_account,user_watchlist_item";
    static Statement s;
    static int passed;

    static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    static String query(String sql) throws SQLException {
        try (ResultSet r = s.executeQuery(sql)) {
            require(r.next(), sql);
            return r.getString(1);
        }
    }

    static void check(String sql, String expected) throws SQLException {
        String value = query(sql);
        require(expected.equals(value), sql + " got " + value);
    }

    static void guard(Connection c, int port) throws SQLException {
        require(port == 3306 || port == 11971, "unexpected port");
        String url = "jdbc:mysql://127.0.0.1:" + port + "/" + DB;
        require(url.equals(c.getMetaData().getURL()), "JDBC");
        String version = port == 3306 ? "26.10.0" : "8.0.46";
        String info = query("SELECT CONCAT_WS('/',DATABASE(),VERSION(),@@version_comment,@@port,"
            + "@@foreign_key_checks,@@unique_checks)");
        System.out.println(url + " " + info);
        require(info.equals(DB+"/"+version+"/MySQL Community Server - GPL/"+port+"/1/1"), "server");
        require(query("SELECT @@sql_mode").contains("STRICT_TRANS_TABLES"), "strict mode");
        check("SELECT COUNT(*) FROM information_schema.key_column_usage WHERE "
            + "(table_schema=DATABASE() AND referenced_table_schema<>DATABASE()) OR "
            + "(table_schema<>DATABASE() AND referenced_table_schema=DATABASE())", "0");
        check("SELECT COUNT(*) FROM information_schema.triggers WHERE trigger_schema=DATABASE()", "0");
        check("SELECT COUNT(*) FROM information_schema.events WHERE event_schema=DATABASE()", "0");
        check("SELECT COUNT(*) FROM information_schema.processlist WHERE db=DATABASE() AND id<>CONNECTION_ID()", "0");
    }

    static void empty() throws SQLException {
        String names = TABLES.replace("trade_account,", "trade_account,trade_order,");
        check("SELECT GROUP_CONCAT(table_name ORDER BY table_name) FROM information_schema.tables "
            + "WHERE table_schema=DATABASE()", names);
        check("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND engine='InnoDB'",
            "11");
        for (String table : names.split(",")) check("SELECT COUNT(*) FROM "+table, "0");
        check("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND "
            + "table_name='fund_flow' AND column_name IN ('order_id','frozen_before','frozen_after')", "3");
        check("SELECT COUNT(*) FROM information_schema.table_constraints WHERE constraint_schema=DATABASE() "
            + "AND constraint_type='CHECK' AND table_name='fund_flow' AND enforced='YES'", "9");
    }

    static List<String> statements(String file) throws Exception {
        String sql = Files.readString(Path.of("sql", file)).replaceAll("(?m)^\\s*--[^\\r\\n]*", "");
        return Arrays.stream(sql.split(";")).map(String::strip).filter(x -> !x.isEmpty()).toList();
    }

    static void expect(String name, String sql, int error) throws SQLException {
        try {
            s.execute(sql);
            require(error == 0, name + " should fail " + error);
        } catch (SQLException e) {
            if (error == 0 || e.getErrorCode() != error) {
                System.err.println(name+" expected "+error+" got "+e.getErrorCode());
                throw e;
            }
        }
        passed++;
        System.out.println("PASS "+name+" "+error);
    }

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        require(port==3306 || port==11971, "port");
        try (var c = DriverManager.getConnection("jdbc:mysql://127.0.0.1:"+port+"/"+DB,
                "root", Objects.requireNonNull(System.getenv("DB_PASSWORD"))); var st=c.createStatement()) {
            s=st;
            guard(c,port);
            empty();
            check("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() "
                + "AND table_name='fund_flow' AND column_name IN ('frozen_before','frozen_after') "
                + "AND is_nullable='NO' AND column_default IS NULL", "2");
            c.setAutoCommit(false);
            try {
                tests();
                System.out.println("Assertions: "+passed);
            } finally {
                c.rollback();
                c.setAutoCommit(true);
                empty();
                System.out.println("Rollback verified");
            }
        }
    }
    static final String ORDER = "INSERT INTO trade_order (account_id,security_id,side,order_type,"
        + "order_price,order_quantity,order_amount,estimated_fee,frozen_amount,status,request_id,"
        + "trade_date,expire_time,create_time,update_time,close_time) ";
    static final String VALUES = "VALUES (@a,@sec,'BUY','LIMIT',10.00,100,1000.00,5.00,1005.00,"
        + "'PENDING',UUID(),'2026-12-09','2026-12-09 15:00:00','2026-12-09 09:30:00','2026-12-09 09:30:00',NULL)";
    static final String FLOW = "INSERT INTO fund_flow (account_id,flow_type,amount,balance_before,"
        + "balance_after,request_id,order_id,frozen_before,frozen_after) VALUES ";
    static final String FREEZE = "(@a,'ORDER_FREEZE',-1005,1000000,998995,CONCAT('OF:',@o),@o,0,1005)";
    static final String RELEASE = "(@a,'ORDER_UNFREEZE',1005,998995,1000000,CONCAT('OU:',@o),@o,1005,0)";

    static void trial(String label, String sql, int code) throws SQLException {
        s.execute("SAVEPOINT tmp_case");
        expect(label,sql,code);
        s.execute("ROLLBACK TO tmp_case");
    }

    static void recon(String expected) throws Exception {
        StringBuilder hits=new StringBuilder();
        for (String q:statements("v0.8.0-order-reconcile.sql")) {
            try (var r=s.executeQuery(q)) {
                int n=0;
                while(r.next()) n++;
                hits.append(n);
            }
        }
        require(expected.contentEquals(hits), "reconciliation: "+hits);
        System.out.println("R1-R4: "+hits);
    }

    static void tests() throws Exception {
        for (String v:List.of("a","b")) {
            s.execute("INSERT INTO sys_user(username,password_hash,status) VALUES ('ts080"+v+"','dummy','DISABLED')");
            s.execute("INSERT INTO trade_account(user_id,account_name) VALUES (LAST_INSERT_ID(),'ts080')");
            s.execute("SET @"+v+"=LAST_INSERT_ID()");
            s.execute("INSERT INTO fund_account(account_id,available_balance) VALUES (@"+v+",1000000)");
            expect("legacy-init-"+v,"INSERT INTO fund_flow(account_id,flow_type,amount,balance_before,"
                +"balance_after,request_id,frozen_before,frozen_after) VALUES (@"+v+",'INIT',1000000,0,1000000,'INIT',0,0)",0);
        }
        trial("required-snapshots","INSERT INTO fund_flow(account_id,flow_type,amount,balance_before,"
            +"balance_after,request_id) VALUES (@a,'DEPOSIT',1,1000000,1000001,UUID())",1364);
        s.execute("INSERT INTO security(code,name,exchange,board,security_type,listing_status,"
            +"current_st_status,st_status_date) VALUES ('600001','ts080','SSE','MAIN','STOCK','LISTED','NORMAL','2026-12-08')");
        s.execute("SET @sec=LAST_INSERT_ID(), @k=UUID()");
        String base=ORDER+VALUES;
        expect("09:30",base.replace("UUID()","@k"),0);
        s.execute("SET @o=LAST_INSERT_ID()");
        trial("same-key",base.replace("UUID()","@k"),1062);
        trial("different-owner",base.replace("@a","@b").replace("UUID()","@k"),0);
        trial("account-fk",base.replace("@a","-1"),1452);
        trial("security-fk",base.replace("@sec","-1"),1452);
        trial("security-restrict","DELETE FROM security WHERE id=@sec",1451);
        s.execute("INSERT INTO sys_user(username,password_hash,status) VALUES ('ts080c','dummy','DISABLED')");
        s.execute("INSERT INTO trade_account(user_id,account_name) VALUES (LAST_INSERT_ID(),'ts080')");
        s.execute("SET @c=LAST_INSERT_ID()");
        s.execute("SAVEPOINT account_case");
        s.execute(base.replace("@a","@c"));
        trial("order-account-restrict","DELETE FROM trade_account WHERE id=@c",1451);
        s.execute("ROLLBACK TO account_case");
        for(String[] item:new String[][]{
            {"side","'BUY'","'SELL'"},{"type","'LIMIT'","'MARKET'"},{"case","'BUY'","'buy'"},
            {"bad-key","UUID()","'NOT-A-UUID'"},{"zero-price","10.00,100","0.00,100"},
            {"negative","10.00,100","-1.00,100"},{"qty-low",",100,",",99,"},
            {"qty-high",",100,",",1000001,"},{"amount",",1000.00,",",1001.00,"},
            {"fee",",5.00,",",4.99,"},{"reserve",",1005.00,",",1004.99,"},
            {"status","PENDING","FILLED"},{"missing-close","PENDING","EXPIRED"},
            {"pending-close","NULL","'2026-12-09 10:00:00'"},
            {"wrong-day","'2026-12-09',","'2026-12-08',"},{"expiry","15:00:00","14:59:59"},
            {"early","09:30:00","09:29:59"},{"lunch","09:30:00","11:30:00"},
            {"before-pm","09:30:00","12:59:59"},{"closed","09:30:00","15:00:00"}
        }) trial(item[0],base.replace(item[1],item[2]),3819);
        for(String time:List.of("11:29:59","13:00:00","14:59:59"))
            trial(time,base.replace("09:30:00",time),0);
        String nums="10.00,100,1000.00,5.00,1005.00";
        trial("min-price",base.replace(nums,"0.01,100,1,5,6"),0);
        trial("max-qty",base.replace(nums,"0.01,1000000,10000,5,10005"),0);
        trial("max-price",base.replace(nums,"9997000.89,100,999700089,299910.03,999999999.03"),0);
        trial("max-amount",base.replace(nums,"3545035.78,282,999700089.96,299910.03,999999999.99"),0);
        trial("over-price",base.replace(nums,"9997000.90,100,999700090,299910.03,1000000000.03"),3819);
        trial("over-total",base.replace(nums,"1000000,1000,1000000000,300000,1000300000"),3819);
        trial("decimal12",base.replace(nums,"10000000000,100,1000,5,1005"),1264);
        trial("decimal18",base.replace(nums,"10,100,10000000000000000,5,1005"),1264);
        trial("round-up",base.replace(nums,"166.67,100,16667,5.01,16672.01"),0);
        trial("round-down",base.replace(nums,"166.67,100,16667,5,16672"),3819);
        trial("converted-scale",base.replace(nums,"10.001,100,1000,5,1005"),0);
        for(String[] row:new String[][]{
            {"CANCELED","09:29:59","3819"},{"CANCELED","12:00:00","0"},{"CANCELED","15:00:00","3819"},
            {"EXPIRED","14:59:59","3819"},{"EXPIRED","15:00:00","0"},{"EXPIRED","next","0"}
        }) {
            String date=row[1].equals("next")?"2026-12-10 00:00:00":"2026-12-09 "+row[1];
            trial(row[0]+row[1],"UPDATE trade_order SET status='"+row[0]+"',close_time='"+date
                +"',update_time='"+date+"' WHERE id=@o",Integer.parseInt(row[2]));
        }
        recon("1100");
        trial("wrong-owner",FLOW+FREEZE.replace("@a","@b"),1452);
        trial("no-order",FLOW+FREEZE.replace(",@o,0",",NULL,0"),3819);
        trial("wrong-freeze-sign",FLOW+RELEASE.replace("UNFREEZE","FREEZE"),3819);
        trial("wrong-release-sign",FLOW+FREEZE.replace("FREEZE","UNFREEZE"),3819);
        trial("bad-available",FLOW+FREEZE.replace("998995","998996"),3819);
        trial("bad-frozen",FLOW+FREEZE.replace(",0,1005",",0,1006"),3819);
        trial("negative-frozen",FLOW+RELEASE.replace(",1005,0)",",1004,-1)"),3819);
        trial("flow-limit",FLOW+"(@a,'DEPOSIT',1,999999999,1000000000,UUID(),NULL,1,1)",3819);
        trial("transfer-drift",FLOW+"(@a,'WITHDRAW',-1,3,2,UUID(),NULL,1,2)",3819);
        trial("transfer-order",FLOW+"(@a,'DEPOSIT',1,1,2,UUID(),@o,1,1)",3819);
        trial("init-reserve",FLOW+"(@a,'INIT',1000000,0,1000000,'INIT',NULL,1,1)",3819);
        trial("transfer-sign",FLOW+"(@a,'DEPOSIT',-1,3,2,UUID(),NULL,1,1)",3819);
        trial("bad-type",FLOW+"(@a,'UNKNOWN',1,3,4,UUID(),NULL,0,0)",3819);
        trial("account-limit","UPDATE fund_account SET frozen_balance=999000000.01 WHERE account_id=@a",3819);
        trial("exact-limit","UPDATE fund_account SET frozen_balance=999000000 WHERE account_id=@a",0);
        expect("freeze",FLOW+FREEZE,0);
        s.execute("UPDATE fund_account SET available_balance=998995,frozen_balance=1005 WHERE account_id=@a");
        trial("order-restrict","DELETE FROM trade_order WHERE id=@o",1451);
        trial("dup-freeze",FLOW+FREEZE.replace("CONCAT('OF:',@o)","UUID()"),1062);
        expect("deposit",FLOW+"(@a,'DEPOSIT',5,998995,999000,UUID(),NULL,1005,1005)",0);
        expect("withdraw",FLOW+"(@a,'WITHDRAW',-5,999000,998995,UUID(),NULL,1005,1005)",0);
        recon("0000");
        s.execute("UPDATE trade_order SET status='EXPIRED',close_time=expire_time,update_time=expire_time WHERE id=@o");
        expect("release",FLOW+RELEASE,0);
        s.execute("UPDATE fund_account SET available_balance=1000000,frozen_balance=0 WHERE account_id=@a");
        trial("dup-release",FLOW+RELEASE.replace("CONCAT('OU:',@o)","UUID()"),1062);
        recon("0000");
        s.execute("UPDATE fund_flow SET frozen_before=1,frozen_after=1 WHERE account_id=@a AND flow_type='DEPOSIT'");
        recon("0020");
        plans();
    }

    static void plans() throws SQLException {
        // Synthetic SQL distribution only. Rolled back together with fixtures.
        s.execute(ORDER+"WITH ts080_digit(n) AS (SELECT 0 UNION ALL SELECT 1 UNION ALL SELECT 2 "
            +"UNION ALL SELECT 3 UNION ALL SELECT 4 UNION ALL SELECT 5 UNION ALL SELECT 6 "
            +"UNION ALL SELECT 7 UNION ALL SELECT 8 UNION ALL SELECT 9) SELECT IF(MOD(n,10)=0,@a,@b),@sec,'BUY','LIMIT',10,100,1000,5,1005,"
            +"IF(MOD(n,7)=0,'PENDING','EXPIRED'),UUID(),d,TIMESTAMP(d,'15:00:00'),TIMESTAMP(d,'10:00:00'),"
            +"TIMESTAMP(d,IF(MOD(n,7)=0,'10:00:00','15:00:00')),IF(MOD(n,7)=0,NULL,TIMESTAMP(d,'15:00:00')) "
            +"FROM (SELECT n,DATE_ADD('2026-01-01',INTERVAL (n DIV 100) DAY) d FROM "
            +"(SELECT a.n+b.n*10+c.n*100+e.n*1000 n FROM ts080_digit a CROSS JOIN ts080_digit b "
            +"CROSS JOIN ts080_digit c CROSS JOIN ts080_digit e) nums) sample_rows");
        check("SELECT COUNT(*) FROM trade_order","10001");
        s.execute("INSERT INTO fund_flow(account_id,flow_type,amount,balance_before,balance_after,request_id,"
            +"order_id,frozen_before,frozen_after) SELECT account_id,'ORDER_FREEZE',-1005,1000000,998995,"
            +"CONCAT('OF:',id),id,0,1005 FROM trade_order WHERE id<>@o");
        for(String q:List.of(
            "SELECT * FROM trade_order WHERE account_id=@a ORDER BY trade_date DESC,id DESC LIMIT 20",
            "SELECT * FROM trade_order WHERE account_id=@a AND status='PENDING' AND trade_date BETWEEN "
                +"'2026-01-01' AND '2026-01-31' ORDER BY trade_date DESC,id DESC LIMIT 20",
            "SELECT id,account_id,expire_time FROM trade_order WHERE status='PENDING' AND expire_time<='2026-01-15 15:00:00' "
                +"ORDER BY expire_time,id LIMIT 100",
            "SELECT * FROM trade_order WHERE account_id=@a AND request_id=@k",
            "SELECT * FROM fund_flow WHERE account_id=@a AND order_id=@o",
            "SELECT id FROM trade_order WHERE security_id=@sec LIMIT 20"
        )) {
            try(var r=s.executeQuery("EXPLAIN FORMAT=TRADITIONAL "+q)) {
                require(r.next(),"plan");
                System.out.println(r.getString("type")+" "+r.getString("key")+" "+r.getString("rows")+" "+r.getString("Extra"));
            }
        }
    }
}
