package io.github.superl3.puckbridge;
import org.junit.Test;
import static org.junit.Assert.*;
import java.net.*;
import java.io.*;
public class SocksUdpTest {
    @Test public void udpRoundTripAndControlClose() throws Exception {
        InetAddress local=InetAddress.getByName("127.0.0.1");
        try(DatagramSocket echo=new DatagramSocket(new InetSocketAddress(local,0));
            SocksRelay relay=new SocksRelay(local,0,"puck","secret",new SocksRelay.Dialer(){
                public InetAddress resolve(String h)throws IOException{return local;}
                public Socket connect(InetAddress a,int p)throws IOException{return new Socket(a,p);}
                public DatagramSocket udp()throws IOException{return new DatagramSocket(new InetSocketAddress(local,0));}
            });
            Socket control=new Socket(local,relay.port());
            DatagramSocket client=new DatagramSocket(new InetSocketAddress(local,0))) {
            echo.setSoTimeout(0);
            Thread worker=new Thread(()->{
                try{
                    while(!echo.isClosed()){
                        DatagramPacket data=new DatagramPacket(new byte[64],64);
                        echo.receive(data);echo.send(data);
                    }
                }catch(IOException ignored){}
            });worker.setDaemon(true);worker.start();
            control.setTcpNoDelay(true);control.setSoTimeout(3000);client.setSoTimeout(3000);
            DataInputStream in=new DataInputStream(control.getInputStream());
            DataOutputStream out=new DataOutputStream(control.getOutputStream());
            out.write(new byte[]{5,1,2});out.flush();assertEquals(5,in.readUnsignedByte());assertEquals(2,in.readUnsignedByte());
            out.write(new byte[]{1,4,'p','u','c','k',6,'s','e','c','r','e','t'});out.flush();
            assertEquals(1,in.readUnsignedByte());assertEquals(0,in.readUnsignedByte());
            out.write(new byte[]{5,3,0,1,0,0,0,0,0,0});out.flush();
            assertEquals(5,in.readUnsignedByte());assertEquals(0,in.readUnsignedByte());assertEquals(0,in.readUnsignedByte());
            assertEquals(1,in.readUnsignedByte());byte[] address=new byte[4];in.readFully(address);int port=in.readUnsignedShort();
            ByteArrayOutputStream packet=new ByteArrayOutputStream();DataOutputStream d=new DataOutputStream(packet);
            d.write(new byte[]{0,0,0,1,127,0,0,1});d.writeShort(echo.getLocalPort());d.write(new byte[]{11,22,33});
            byte[] raw=packet.toByteArray();
            client.send(new DatagramPacket(raw,raw.length,InetAddress.getByAddress(address),port));
            DatagramPacket received=new DatagramPacket(new byte[64],64);client.receive(received);
            assertEquals(13,received.getLength());assertEquals(11,received.getData()[10]);assertEquals(22,received.getData()[11]);assertEquals(33,received.getData()[12]);
            assertEquals(1,relay.udp.get());
            assertEquals(1,relay.activeDataSessions());
            control.close();
            long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
            while(relay.activeDataSessions()!=0&&System.nanoTime()<deadline)Thread.sleep(10);
            assertEquals("UDP control close must release data admission",0,relay.activeDataSessions());
            // Prove the actual echo endpoint remains alive after control close.
            byte[] direct={44,55,66};
            client.send(new DatagramPacket(direct,direct.length,local,echo.getLocalPort()));
            received.setLength(received.getData().length);client.receive(received);
            assertEquals(3,received.getLength());assertEquals(44,received.getData()[0]);
            assertTrue(worker.isAlive());
            client.setSoTimeout(1500);
            received.setLength(received.getData().length);
            client.send(new DatagramPacket(raw,raw.length,InetAddress.getByAddress(address),port));
            try{client.receive(received);fail("UDP association must close with TCP");}catch(SocketTimeoutException expected){}
            echo.close();worker.join(3000);assertFalse(worker.isAlive());
        }
    }
    @Test public void wrongPasswordRejected() throws Exception {
        InetAddress local=InetAddress.getByName("127.0.0.1");
        try(SocksRelay relay=new SocksRelay(local,0,"puck","secret",new SocksRelay.Dialer(){
            public InetAddress resolve(String h)throws IOException{throw new IOException();}
            public Socket connect(InetAddress a,int p)throws IOException{throw new IOException();}
            public DatagramSocket udp()throws IOException{throw new IOException();}
        });Socket c=new Socket(local,relay.port())){
            c.setSoTimeout(3000);DataInputStream in=new DataInputStream(c.getInputStream());DataOutputStream out=new DataOutputStream(c.getOutputStream());
            out.write(new byte[]{5,1,2});out.flush();assertEquals(5,in.readUnsignedByte());assertEquals(2,in.readUnsignedByte());
            out.writeByte(1);out.writeByte(4);out.writeBytes("puck");out.writeByte(3);out.writeBytes("bad");out.flush();
            assertEquals(1,in.readUnsignedByte());assertEquals(1,in.readUnsignedByte());
        }
    }
}
