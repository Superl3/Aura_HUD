package io.github.superl3.puckbridge;
import org.junit.Test;
import static org.junit.Assert.*;
import java.io.*;
import java.net.*;
import java.util.*;

public class R2BaselineHealthTest {
    @Test public void healthWhileAll64DataSessionsAreOpen()throws Exception{
        InetAddress loop=InetAddress.getByName("127.0.0.1");
        try(ServerSocket upstream=new ServerSocket(0,128,loop);
            SocksRelay relay=new SocksRelay(loop,0,"puck","secret",new SocksRelay.Dialer(){
                public InetAddress resolve(String h){return loop;}
                public Socket connect(InetAddress a,int p)throws IOException{return new Socket(a,p);}
                public DatagramSocket udp()throws IOException{return new DatagramSocket();}
            })){
            upstream.setSoTimeout(5000);List<Socket> sockets=new ArrayList<>();
            try{
                for(int i=0;i<64;i++){
                    Socket s=new Socket(loop,relay.port());sockets.add(s);auth(s);
                    int p=upstream.getLocalPort();DataOutputStream out=new DataOutputStream(s.getOutputStream());
                    out.write(new byte[]{5,1,0,1,127,0,0,1,(byte)(p>>>8),(byte)p});out.flush();
                    DataInputStream in=new DataInputStream(s.getInputStream());
                    assertEquals(5,in.readUnsignedByte());assertEquals(0,in.readUnsignedByte());in.readUnsignedByte();
                    int t=in.readUnsignedByte();in.readFully(new byte[t==1?4:16]);in.readUnsignedShort();
                    sockets.add(upstream.accept());
                }
                assertEquals(64,relay.tcp.get());
                try(Socket health=new Socket(loop,relay.port())){
                    auth(health);
                    DataOutputStream out=new DataOutputStream(health.getOutputStream());
                    out.write(new byte[]{5,(byte)0xf0,0,1,0,0,0,0,0,0});out.flush();
                    DataInputStream in=new DataInputStream(health.getInputStream());
                    assertEquals(5,in.readUnsignedByte());assertEquals(0,in.readUnsignedByte());
                }
            }finally{for(Socket s:sockets)s.close();}
        }
    }
    private static void auth(Socket s)throws IOException{
        s.setSoTimeout(5000);s.setTcpNoDelay(true);
        DataInputStream in=new DataInputStream(s.getInputStream());DataOutputStream out=new DataOutputStream(s.getOutputStream());
        out.write(new byte[]{5,1,2});out.flush();
        assertEquals(5,in.readUnsignedByte());assertEquals(2,in.readUnsignedByte());
        out.write(new byte[]{1,4,'p','u','c','k',6,'s','e','c','r','e','t'});out.flush();
        assertEquals(1,in.readUnsignedByte());assertEquals(0,in.readUnsignedByte());
    }
}
