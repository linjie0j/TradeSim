import com.tradesim.TradesimApplication;
import com.tradesim.order.service.OrderTime;
import com.zaxxer.hikari.*;
import java.sql.*;
import java.time.*;
import java.io.*;
import java.util.concurrent.atomic.*;
import java.lang.management.*;
import org.springframework.boot.SpringApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.beans.factory.config.BeanPostProcessor;

public class PerformanceLab {
 static int port=Integer.getInteger("tradesim.perf.mysql-port",11973);
 static String url="jdbc:mysql://127.0.0.1:"+port+"/trade_sim_perf";
 static AtomicLong ns=new AtomicLong(), calls=new AtomicLong(), failures=new AtomicLong();
 static HikariDataSource pool;
 @Bean static BeanPostProcessor clockFixture(){
   return new BeanPostProcessor(){
     public Object postProcessAfterInitialization(Object bean,String name){
       return bean instanceof OrderTime ? new OrderTime(Clock.fixed(Instant.parse(Boolean.getBoolean("lab.history") ? "2026-12-21T08:00:00Z" : "2026-12-21T02:00:00Z"),ZoneId.of("Asia/Shanghai"))):bean;
     }
   };
 }
 // Verify the full server identity before each physical connection enters Hikari.
 static Connection checked(Connection c) throws SQLException {
       try(var s=c.createStatement();var r=s.executeQuery("select database(),@@port,@@server_uuid,version(),@@datadir,@@foreign_key_checks,@@unique_checks,@@bind_address,(select count(*) from information_schema.key_column_usage where referenced_table_schema<>table_schema)")){
         if(!r.next()||!url.equals(c.getMetaData().getURL())||!"trade_sim_perf".equals(r.getString(1))||port!=r.getInt(2)||!System.getenv("P6_UUID").equals(r.getString(3))||!"8.0.46".equals(r.getString(4))||!new File(System.getenv("P6_HOME"),Integer.toString(port)).equals(new File(r.getString(5)))||1!=r.getInt(6)||1!=r.getInt(7)||!"127.0.0.1".equals(r.getString(8))||0!=r.getInt(9))throw new SQLException("PerformanceDatabaseGuard");
         return c;
       }catch(SQLException e){failures.incrementAndGet();c.close();throw e;}

 }
 @Bean HikariDataSource dataSource(){
   var source=new com.mysql.cj.jdbc.MysqlDataSource(){
     @Override public Connection getConnection(String username,String password)throws SQLException {
       return checked(super.getConnection(username,password));
     }
   };
   source.setURL(url);
   pool=new HikariDataSource(){
     public Connection getConnection() throws SQLException {
       long start=System.nanoTime();
       Connection c;
       try {c=super.getConnection();} catch(SQLException ex){failures.incrementAndGet();throw ex;}
       calls.incrementAndGet();ns.addAndGet(System.nanoTime()-start);
       if(!"trade_sim_perf".equals(c.getCatalog()) || !url.equals(c.getMetaData().getURL())){
         c.close();
         throw new SQLException("unexpected catalog");
       }
       return c;
     }
   };
   pool.setDataSource(source);pool.setUsername("root");pool.setPassword(System.getenv("DB_PASSWORD"));
   pool.setMaximumPoolSize(Integer.parseInt(System.getenv("P6_POOL")));
   pool.setConnectionInitSql("SET SESSION time_zone = '+08:00', SESSION lc_messages = 'en_US'");
   return pool;
 }
 public static void main(String[] args)throws Exception{
   var app=new SpringApplication(TradesimApplication.class,PerformanceLab.class);
   try(var context=app.run("--server.address=127.0.0.1","--server.port=11974","--tradesim.orders.expiry-enabled=false","--tradesim.positions.t1-release-enabled=false","--tradesim.jwt.cookie-secure=false","--tradesim.jwt.ttl=2h","--logging.level.root=WARN")){
     try(var con=pool.getConnection()){System.out.println("READY "+pool.getMaximumPoolSize()+" "+pool.getMinimumIdle()+" "+pool.getConnectionTimeout()+" "+pool.getIdleTimeout()+" "+pool.getMaxLifetime());}
     var os=(com.sun.management.OperatingSystemMXBean)ManagementFactory.getOperatingSystemMXBean();
     var mx=pool.getHikariPoolMXBean();
     var stop=new File(System.getenv("P6_HOME"),System.getenv().getOrDefault("P6_STOP_NAME","stop"));
     while(!stop.exists()){
       String gc="";
       for(var g:ManagementFactory.getGarbageCollectorMXBeans())gc+=" "+g.getCollectionCount()+" "+g.getCollectionTime();
       System.out.println("METRIC "+System.currentTimeMillis()+" "+os.getProcessCpuTime()+" "+ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed()+" "+Thread.activeCount()+" "+mx.getActiveConnections()+" "+mx.getIdleConnections()+" "+mx.getThreadsAwaitingConnection()+" "+calls+" "+ns+" "+failures+gc);
       Thread.sleep(1000);
     }
   }
 }
}
