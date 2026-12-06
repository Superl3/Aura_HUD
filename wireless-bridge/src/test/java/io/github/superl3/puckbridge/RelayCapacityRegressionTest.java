package io.github.superl3.puckbridge;

import org.junit.Test;
import static org.junit.Assert.*;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;

/** Actual SOCKS sockets; no external networking or Android devices. */
public class RelayCapacityRegressionTest {
    private static final InetAddress LOOP=InetAddress.getLoopbackAddress();
    private static final String TOKEN="0123456789abcdef0123456789abcdef0123456789abcdef";
    private static Socket open(SocksRelay relay,int port)throws IOException {
        Socket s=new Socket(LOOP,relay.port());
        try {
            s.setSoTimeout(5000);s.setTcpNoDelay(true);
            DataInputStream in=new DataInputStream(s.getInputStream());
            DataOutputStream out=new DataOutputStream(s.getOutputStream());
            out.write(new byte[]{5,1,2});out.flush();
            assertEquals(5,in.readUnsignedByte());assertEquals(2,in.readUnsignedByte());
            byte[] password=TOKEN.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
            ByteArrayOutputStream b=new ByteArrayOutputStream();
            DataOutputStream a=new DataOutputStream(b);
            a.writeByte(1);a.writeByte(4);a.writeBytes("puck");a.writeByte(password.length);a.write(password);
            out.write(b.toByteArray());out.flush();assertEquals(1,in.readUnsignedByte());assertEquals(0,in.readUnsignedByte());
            out.write(new byte[]{5,1,0,1,127,0,0,1,(byte)(port>>>8),(byte)port});out.flush();
            assertEquals(5,in.readUnsignedByte());
            int status=in.readUnsignedByte();assertEquals(0,in.readUnsignedByte());
            int type=in.readUnsignedByte();in.readFully(new byte[type==1?4:16]);in.readUnsignedShort();
            if(status!=0)throw new IOException("SOCKS data limit");
            return s;
        }catch(IOException|RuntimeException|Error e){s.close();throw e;}
    }
    private static SocksRelay.Dialer dialer(){
        return new SocksRelay.Dialer(){
            public InetAddress resolve(String h){return LOOP;}
            public Socket connect(InetAddress a,int p)throws IOException{return new Socket(a,p);}
            public DatagramSocket udp()throws IOException{return new DatagramSocket();}
        };
    }
    private static void waitForSlots(SocksRelay relay,int expected)throws Exception{
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
        while(relay.activeDataSessions()!=expected&&System.nanoTime()<until)Thread.sleep(5);
        assertEquals(expected,relay.activeDataSessions());
    }
    @Test public void healthSurvivesAll64DataSlotsAndRevocationClosesThem()throws Exception{
        try(ServerSocket upstream=new ServerSocket(0,128,LOOP);
            SocksRelay relay=new SocksRelay(LOOP,0,"puck",TOKEN,dialer())){
            upstream.setSoTimeout(5000);
            List<Socket> clients=new ArrayList<>(),peers=new ArrayList<>();
            try{
                for(int i=0;i<64;i++){clients.add(open(relay,upstream.getLocalPort()));peers.add(upstream.accept());}
                waitForSlots(relay,64);
                assertTrue(SocksProbe.test(Socket::new,LOOP.getHostAddress(),relay.port(),TOKEN)>=0);
                assertEquals(1,relay.healthRequests.get());
                try{SocksProbe.test(Socket::new,LOOP.getHostAddress(),relay.port(),"wrong");fail("auth bypass");}
                catch(IOException expected){}
                try(Socket ignored=open(relay,upstream.getLocalPort())){fail("data cap exceeded");}catch(IOException expected){}
                relay.close();
                try{SocksProbe.test(Socket::new,LOOP.getHostAddress(),relay.port(),TOKEN);fail("revoked relay");}
                catch(IOException expected){}
                for(Socket s:clients){try{assertEquals(-1,s.getInputStream().read());}catch(SocketException expected){}}
                for(Socket s:peers){s.setSoTimeout(5000);try{assertEquals(-1,s.getInputStream().read());}catch(SocketException expected){}}
            }finally{for(Socket s:clients)s.close();for(Socket s:peers)s.close();}
        }
    }
    @Test public void eitherHalfCloseReleasesBothSocketsAndPermit()throws Exception{
        try(ServerSocket upstream=new ServerSocket(0,4,LOOP);
            SocksRelay relay=new SocksRelay(LOOP,0,"puck",TOKEN,dialer(),200)){
            upstream.setSoTimeout(5000);
            for(boolean upstreamFirst:new boolean[]{true,false}){
                try(Socket client=open(relay,upstream.getLocalPort());Socket peer=upstream.accept()){
                    client.setSoTimeout(3000);peer.setSoTimeout(3000);
                    Socket first=upstreamFirst?peer:client, second=upstreamFirst?client:peer;
                    first.shutdownOutput();
                    assertEquals(-1,second.getInputStream().read()); // propagate FIN
                    // Other direction never sends EOF. The grace timer must close both.
                    assertEquals(-1,first.getInputStream().read());
                }
                waitForSlots(relay,0);
                try(Socket fresh=open(relay,upstream.getLocalPort());Socket peer=upstream.accept()){
                    peer.setSoTimeout(3000);
                    fresh.getOutputStream().write(42);assertEquals(42,peer.getInputStream().read());
                }
                waitForSlots(relay,0);
            }
        }
    }
    @Test public void transientProbeFailuresRecoverWithoutMaskingSustainedFailure(){
        RelayHealth h=new RelayHealth();
        assertFalse(h.failure());assertEquals(2000L,h.delay());
        assertFalse(h.failure());assertEquals(4000L,h.delay());
        h.success();assertEquals(0,h.failures());
        assertFalse(h.failure());assertFalse(h.failure());assertTrue(h.failure());
    }
}
