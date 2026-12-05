package io.github.superl3.puckbridge;

import android.net.Network;
import android.os.SystemClock;
import java.io.IOException;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** Untrusted endpoint hints bound to the exact private group address, then AUH3 pinned TLS. */
final class Rendezvous implements AutoCloseable {
    static final int PORT=37182;
    static final long TTL=12000;
    static final class Hint {
        final Inet4Address address,source; final int port; final long expiry;
        Hint(Inet4Address address,Inet4Address source,int port,long expiry){this.address=address;this.source=source;this.port=port;this.expiry=expiry;}
    }
    static String encode(String name,int port){
        if(!name.matches("AuraHUD-[0-9a-f]{12}")||port<1||port>65535)throw new IllegalArgumentException("Hint");
        return "N1 "+name+" "+port;
    }
    static String[] parse(String raw){
        if(raw.length()>40||!raw.matches("N1 AuraHUD-[0-9a-f]{12} [1-9][0-9]{0,4}"))return null;
        String[] p=raw.split(" ");
        return Integer.parseInt(p[2])<=65535?p:null;
    }
    private final DatagramSocket socket;
    private final Inet4Address local;
    private final AtomicLong received=new AtomicLong(),accepted=new AtomicLong();
    String diagnostics(){return "rx="+received.get()+", accepted="+accepted.get();}
    private final ConcurrentHashMap<String,Hint> hints=new ConcurrentHashMap<>();
    Rendezvous(Inet4Address local)throws IOException {
        this.local=local; socket=new DatagramSocket(null);
        try{socket.bind(new InetSocketAddress(local,PORT));}
        catch(IOException|RuntimeException e){socket.close();throw e;}
        Thread worker=new Thread(this::run,"Aura-N-discovery");worker.setDaemon(true);worker.start();
    }
    private void run(){
        byte[] b=new byte[64];
        while(!socket.isClosed()){
            try{
                DatagramPacket p=new DatagramPacket(b,b.length);socket.receive(p);received.incrementAndGet();
                if(!(p.getAddress() instanceof Inet4Address)||!PairingProfile.privateIpv4(p.getAddress().getHostAddress())||p.getAddress().equals(local))continue;
                String[] parts=parse(new String(p.getData(),0,p.getLength(),StandardCharsets.US_ASCII));
                if(parts==null||!onLink(local,(Inet4Address)p.getAddress()))continue;
                long now=SystemClock.elapsedRealtime();
                hints.entrySet().removeIf(e->e.getValue().expiry<=now);
                if(hints.size()>=16&&!hints.containsKey(parts[1]))continue;
                hints.put(parts[1],new Hint((Inet4Address)p.getAddress(),local,Integer.parseInt(parts[2]),now+TTL));accepted.incrementAndGet();
            }catch(IOException|RuntimeException e){if(socket.isClosed())return;}
        }
    }
    private static boolean onLink(Inet4Address local,Inet4Address peer)throws SocketException {
        NetworkInterface iface=NetworkInterface.getByInetAddress(local);
        if(iface==null)return false;
        for(InterfaceAddress a:iface.getInterfaceAddresses()){
            if(!local.equals(a.getAddress()))continue;
            int bits=a.getNetworkPrefixLength();
            if(bits<1||bits>32)continue;
            byte[] l=local.getAddress(),p=peer.getAddress();
            int diff=0;for(int i=0;i<4;i++)diff=(diff<<8)|((l[i]^p[i])&255);
            if((diff >>> (32-bits))==0)return true;
        }return false;
    }
    Hint hint(String name){Hint h=hints.get(name);return h!=null&&h.expiry>SystemClock.elapsedRealtime()?h:null;}
    static boolean announce(Network network,Inet4Address local,String host,String name,int port)throws IOException {
        if(!PairingProfile.privateIpv4(host))return false;
        InetAddress target=InetAddress.getByName(host);
        if(!(target instanceof Inet4Address)||!onLink(local,(Inet4Address)target))return false;
        byte[] bytes=encode(name,port).getBytes(StandardCharsets.US_ASCII);
        try(DatagramSocket s=new DatagramSocket(null)){
            network.bindSocket(s);s.bind(new InetSocketAddress(local,0));
            s.send(new DatagramPacket(bytes,bytes.length,target,PORT));
            return true;
        }
    }
    @Override public void close(){socket.close();hints.clear();}
}
