package io.github.superl3.puckbridge;

import org.junit.Test;
import static org.junit.Assert.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** Real SOCKS connections, no network/device outside loopback. */
public class RelayBurstRegressionTest {
    private static final InetAddress LOOP=InetAddress.getLoopbackAddress();
    private static final String TOKEN="test-fixture-only";
    private static SocksRelay.Dialer dialer(){
        return new SocksRelay.Dialer(){
            public InetAddress resolve(String h){return LOOP;}
            public Socket connect(InetAddress a,int p)throws IOException{return new Socket(a,p);}
            public DatagramSocket udp()throws IOException{return new DatagramSocket();}
        };
    }
    private static void greeting(Socket s)throws IOException{
        s.setTcpNoDelay(true);s.setSoTimeout(5000);
        DataOutputStream out=new DataOutputStream(s.getOutputStream());
        DataInputStream in=new DataInputStream(s.getInputStream());
        out.write(new byte[]{5,1,2});out.flush();
        assertEquals(5,in.readUnsignedByte());assertEquals(2,in.readUnsignedByte());
    }
    private static void connect(Socket s,int port)throws IOException{
        DataOutputStream out=new DataOutputStream(s.getOutputStream());
        DataInputStream in=new DataInputStream(s.getInputStream());
        byte[] password=TOKEN.getBytes(StandardCharsets.US_ASCII);
        ByteArrayOutputStream b=new ByteArrayOutputStream();
        DataOutputStream auth=new DataOutputStream(b);
        auth.writeByte(1);auth.writeByte(4);auth.writeBytes("puck");auth.writeByte(password.length);auth.write(password);
        out.write(b.toByteArray());out.flush();
        assertEquals(1,in.readUnsignedByte());assertEquals(0,in.readUnsignedByte());
        out.write(new byte[]{5,1,0,1,127,0,0,1,(byte)(port>>>8),(byte)port});out.flush();
        assertEquals(5,in.readUnsignedByte());assertEquals(0,in.readUnsignedByte());assertEquals(0,in.readUnsignedByte());
        int type=in.readUnsignedByte();assertTrue(type==1||type==4);
        in.readFully(new byte[type==1?4:16]);in.readUnsignedShort();
    }
    @Test public void thirtyTwoConcurrentHandshakesAndParallelHealth()throws Exception{
        final int count=32;
        ExecutorService clients=Executors.newFixedThreadPool(count);
        CountDownLatch greeted=new CountDownLatch(count),proceed=new CountDownLatch(1);
        List<Socket> connections=Collections.synchronizedList(new ArrayList<>());
        List<Socket> peers=new ArrayList<>();
        try(ServerSocket upstream=new ServerSocket(0,128,LOOP);
            SocksRelay relay=new SocksRelay(LOOP,0,"puck",TOKEN,dialer())){
            upstream.setSoTimeout(5000);
            List<Future<?>> jobs=new ArrayList<>();
            try{
                for(int i=0;i<count;i++)jobs.add(clients.submit(()->{
                    Socket s=new Socket();connections.add(s);
                    s.connect(new InetSocketAddress(LOOP,relay.port()),3000);
                    greeting(s);greeted.countDown();
                    if(!proceed.await(8,TimeUnit.SECONDS))throw new IOException("barrier timeout");
                    connect(s,upstream.getLocalPort());return null;
                }));
                boolean admitted=greeted.await(5,TimeUnit.SECONDS);
                assertTrue("Only "+(count-greeted.getCount())+" of 32 legitimate greetings admitted; rejected="+relay.rejected.get(),admitted);
                // All 32 are in the pre-auth phase, not yet using a data permit.
                assertEquals(0,relay.activeDataSessions());
                assertEquals(count,relay.activeHandshakes());
                assertTrue(SocksProbe.test(Socket::new,LOOP.getHostAddress(),relay.port(),TOKEN)>=0);
                proceed.countDown();
                for(Future<?> job:jobs)job.get(8,TimeUnit.SECONDS);
                for(int i=0;i<count;i++)peers.add(upstream.accept());
                assertEquals(count,relay.activeDataSessions());
                assertEquals(1,relay.healthRequests.get());
                assertEquals(count+1,relay.authenticated.get());
                assertEquals(0,relay.rejected.get());
                assertTrue(relay.peakWorkers()<=SocksRelay.WORKER_LIMIT);
                for(Socket s:connections)s.close();
                for(Socket s:peers)s.close();
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
                while(relay.activeDataSessions()!=0&&System.nanoTime()<deadline)Thread.sleep(10);
                assertEquals(0,relay.activeDataSessions());
            }finally{
                proceed.countDown();clients.shutdownNow();
                synchronized(connections){for(Socket s:connections)s.close();}
                for(Socket s:peers)s.close();
            }
        }finally{clients.shutdownNow();assertTrue(clients.awaitTermination(5,TimeUnit.SECONDS));}
    }
    @Test public void admissionAndWorkerBudgetBoundedAndCloseReclaims()throws Exception{
        List<Socket> pending=new ArrayList<>();
        try(SocksRelay relay=new SocksRelay(LOOP,0,"puck",TOKEN,dialer())){
            try{
                for(int i=0;i<SocksRelay.AUTH_LIMIT;i++){
                    Socket client=new Socket(LOOP,relay.port());pending.add(client);greeting(client);
                }
                assertEquals(SocksRelay.DATA_LIMIT+SocksRelay.HEALTH_HEADROOM,relay.activeHandshakes());
                assertEquals(0,relay.activeDataSessions());
                try(Socket excess=new Socket(LOOP,relay.port())){
                    excess.setSoTimeout(3000);
                    try{excess.getOutputStream().write(new byte[]{5,1,2});
                        assertEquals(-1,excess.getInputStream().read());
                    }catch(SocketException expected){}
                }
                assertEquals(1,relay.rejected.get());
                assertTrue(relay.peakWorkers()<=SocksRelay.WORKER_LIMIT);
                relay.close();
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
                while(relay.activeHandshakes()!=0&&System.nanoTime()<deadline)Thread.sleep(10);
                assertEquals(0,relay.activeHandshakes());
                assertEquals(0,relay.activeDataSessions());
                for(Socket client:pending){
                    try{assertEquals(-1,client.getInputStream().read());}catch(SocketException expected){}
                }
            }finally{for(Socket client:pending)client.close();}
        }
    }
    @Test public void trickleCannotExtendAbsoluteAuthenticationDeadline()throws Exception{
        ScheduledExecutorService writer=Executors.newSingleThreadScheduledExecutor();
        java.util.concurrent.atomic.AtomicInteger sent=new java.util.concurrent.atomic.AtomicInteger();
        try(SocksRelay relay=new SocksRelay(LOOP,0,"puck",TOKEN,dialer());
            Socket client=new Socket(LOOP,relay.port())){
            long began=System.nanoTime();
            greeting(client);
            client.setSoTimeout(14000);
            OutputStream out=client.getOutputStream();
            out.write(new byte[]{1,(byte)255});out.flush(); // incomplete long username
            writer.scheduleAtFixedRate(()->{
                try{out.write(42);out.flush();sent.incrementAndGet();}catch(IOException ignored){}
            },0,500,TimeUnit.MILLISECONDS);
            try{assertEquals(-1,client.getInputStream().read());}catch(SocketException expected){}
            long elapsed=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-began);
            assertTrue("closed too early: "+elapsed+" ms",elapsed>=8000);
            assertTrue("deadline stretched: "+elapsed+" ms",elapsed<14000);
            assertTrue("did not exercise trickle",sent.get()>=3);
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
            while(relay.activeHandshakes()!=0&&System.nanoTime()<deadline)Thread.sleep(10);
            assertEquals(0,relay.activeHandshakes());
            assertEquals(0,relay.activeDataSessions());
        }finally{writer.shutdownNow();assertTrue(writer.awaitTermination(3,TimeUnit.SECONDS));}
    }
}
