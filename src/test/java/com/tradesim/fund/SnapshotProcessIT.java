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
import com.tradesim.portfolio.*;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.*;

@Import(OrderFixture.Config.class)
class SnapshotProcessIT extends SnapshotFixture {
    private final class Node implements AutoCloseable {
        final Process process;
        final PrintWriter writer;
        final BlockingQueue<String> events = new LinkedBlockingQueue<>();
        int port;

        Node() throws Exception {
            String cp = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
            Path args = Files.createTempFile("tradesim-release", ".args");
            try {
                Files.writeString(args, "-cp \"" + cp.replace("\\", "/") + "\"\n" + SnapshotProcessIT.class.getName());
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
    public static void main(String[] args)throws Exception{
        try(var ctx=new SpringApplicationBuilder(TradesimApplication.class,Config.class)
                .profiles("test").initializers(new TestDatabaseGuard())
                .run("--server.address=127.0.0.1","--server.port=0","--tradesim.snapshot.enabled=false",
                     "--tradesim.market-data.scheduler.enabled=false","--tradesim.positions.t1-release-enabled=false",
                     "--tradesim.orders.expiry-enabled=false","--tradesim.snapshot.lease-seconds=5")){
            var input=new BufferedReader(new InputStreamReader(System.in));
            var leases=ctx.getBean(SnapshotLease.class);
            var pub=ctx.getBean(SnapshotPublication.class);
            var scheduler=ctx.getBean(PortfolioSnapshotScheduler.class);
            var end=RELEASE.plusDays(2);
            ((TestClock)ctx.getBean(OrderTime.class).clock()).instant=end.atTime(20,0).atZone(OrderRules.ZONE).toInstant();
            var stop=new java.util.concurrent.atomic.AtomicReference<>("");
            ctx.addApplicationListener(e->{
                if(e instanceof org.springframework.context.PayloadApplicationEvent<?> ev &&
                   ev.getPayload() instanceof SnapshotPublication.Step step && stop.compareAndSet(step.stage(),"")){
                    System.out.println("@paused "+step.stage()+" "+step.batch());
                    try{assertEquals("resume",input.readLine());}catch(IOException x){throw new UncheckedIOException(x);}
                }
            });
            System.out.println("@ready "+((ServletWebServerApplicationContext)ctx).getWebServer().getPort());
            SnapshotLease.Ticket t=null;
            for(String line;(line=input.readLine())!=null;){
                var cmd=line.split(" ");
                try{
                    switch(cmd[0]){
                        case "claim" -> {
                            t=leases.claim(cmd.length>1?end.plusDays(1):end);
                            System.out.println(t==null?"@busy":"@owned "+t.owner()+" "+t.token());
                        }
                        case "renew" -> {leases.renew(t);System.out.println("@renewed");}
                        case "finish" -> {leases.finish(t,"COMPLETE",0);System.out.println("@finished");}
                        case "ready" -> {
                            var flag=PortfolioSnapshotScheduler.class.getDeclaredField("enabled");
                            flag.setAccessible(true);
                            flag.setBoolean(scheduler,true);
                            try{
                                for(int i=0;i<2;i++)ctx.publishEvent(new org.springframework.boot.context.event.ApplicationReadyEvent(
                                    new org.springframework.boot.SpringApplication(TradesimApplication.class),args,ctx,java.time.Duration.ZERO));
                            }finally{flag.setBoolean(scheduler,false);}
                            System.out.println("@readyTwice");
                        }
                        case "later" -> {
                            ((TestClock)ctx.getBean(OrderTime.class).clock()).instant=end.plusDays(1).atTime(20,0).atZone(OrderRules.ZONE).toInstant();
                            System.out.println("@later");
                        }
                        case "scan" -> {scheduler.scan(end);System.out.println("@scanned");}
                        case "build" -> {
                            stop.set(cmd[2].intern());
                            System.out.println("@built "+pub.rebuild(t,Long.parseLong(cmd[1])));
                        }
                        default -> throw new IllegalArgumentException();
                    }
                }catch(SnapshotLease.Lost ex){System.out.println("@lost");}
                catch(SnapshotPublication.Conflict ex){System.out.println("@conflict");}
            }
        }
    }
    @Test void killAndRecover()throws Exception{
        series();
        var cookie=login(a);
        int price=13;
        String build="build "+a.accountId()+" ";
        var end=sale.plusDays(1);
        try(var survivor=new Node()){
            for(var stage:List.of("summary","detail","committed","pointer","published")){
                var before=get(history,cookie);
                var count=count("account_asset_snapshot");
                change(RELEASE,price++);
                try(var writer=new Node()){
                    assertNotEquals(writer.port,survivor.port);
                    writer.writer.println("claim");
                    var ticket=writer.next();
                    assertTrue(ticket.startsWith("owned "),ticket);
                    survivor.writer.println("claim");
                    assertEquals("busy",survivor.next());
                    writer.writer.println("renew");
                    assertEquals("renewed",writer.next());
                    writer.writer.println(build+stage);
                    var signal=writer.next();
                    assertTrue(signal.startsWith("paused "+stage),signal);
                    writer.kill();
                    if(!stage.equals("published"))assertEquals(before,get(history,cookie));
                    if(stage.equals("summary") || stage.equals("detail"))assertEquals(count,count("account_asset_snapshot"));
                    Thread.sleep(5300);
                    survivor.writer.println("claim");
                    String next=survivor.next();
                    assertTrue(next.startsWith("owned "),next);
                    assertNotEquals(ticket.split(" ")[1],next.split(" ")[1]);
                    assertTrue(Long.parseLong(next.split(" ")[2])>Long.parseLong(ticket.split(" ")[2]));
                    survivor.writer.println(build+"run");
                    assertEquals("built "+!stage.equals("published"),survivor.next());
                    survivor.writer.println("finish");
                    assertEquals("finished",survivor.next());
                    assertEquals(count+3,count("account_asset_snapshot"));
                    assertFalse(SnapshotProcessIT.this.build(end));
                    assertNotEquals(before,get(history,cookie));
                }
            }
            try(var peer=new Node()){
                peer.writer.println("scan");
                survivor.writer.println("scan");
                assertEquals("scanned",peer.next());
                assertEquals("scanned",survivor.next());
                peer.writer.println("ready");
                assertEquals("readyTwice",peer.next());
                assertEquals(6,count("portfolio_snapshot_batch where status='PUBLISHED'"));
                change(RELEASE,18);
                peer.writer.println("claim");
                assertTrue(peer.next().startsWith("owned "));
                peer.writer.println(build+"planned");
                assertTrue(peer.next().startsWith("paused planned"));
                Thread.sleep(5300);
                survivor.writer.println("claim");
                assertTrue(survivor.next().startsWith("owned "));
                survivor.writer.println(build+"run");
                assertEquals("built true",survivor.next());
                peer.writer.println("resume");
                assertEquals("lost",peer.next());
                peer.writer.println("renew");
                assertEquals("lost",peer.next());
                survivor.writer.println("finish");
                assertEquals("finished",survivor.next());

                // Different run dates, same account and parent. Only the valid parent can win.
                change(RELEASE,19);
                market(end.plusDays(1),"12","20");
                basis();
                runs.add(end.plusDays(1));
                peer.writer.println("claim");
                assertTrue(peer.next().startsWith("owned "));
                peer.writer.println(build+"planned");
                assertTrue(peer.next().startsWith("paused planned"));
                survivor.writer.println("later");
                assertEquals("later",survivor.next());
                survivor.writer.println("claim later");
                assertTrue(survivor.next().startsWith("owned "));
                survivor.writer.println(build+"run");
                assertEquals("built true",survivor.next());
                peer.writer.println("resume");
                assertEquals("conflict",peer.next());
                for(var node:List.of(peer,survivor)){
                    node.writer.println("finish");
                    assertEquals("finished",node.next());
                }
                assertEquals(8,count("portfolio_snapshot_batch where status='PUBLISHED'"));
            }
        }
    }
}
