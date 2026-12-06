package io.github.superl3.puckbridge;

import android.bluetooth.*;
import android.os.*;
import java.io.*;
import java.util.UUID;
import java.util.concurrent.*;

/** One explicit selected-bond bidirectional exchange. No insecure sockets or automatic bonding. */
public final class BluetoothPairing {
    private static final UUID SERVICE=UUID.fromString("48f9b620-43bb-4d84-9526-869202c8328a");
    private static final int MAGIC=0x4e503102;
    private final ExecutorService executor=Executors.newSingleThreadExecutor();
    private final Handler main=new Handler(Looper.getMainLooper());
    private Closeable listening, connection;
    private int generation;
    public interface Result { void done(String envelope,String status); }
    public interface Progress { void update(String status); }
    private static void close(Closeable c){if(c!=null)try{c.close();}catch(IOException ignored){}}
    public synchronized void cancel(){generation++;close(listening);close(connection);listening=null;connection=null;}
    public void destroy(){cancel();executor.shutdownNow();main.removeCallbacksAndMessages(null);}
    private synchronized boolean live(int epoch){return epoch==generation;}
    private synchronized boolean track(int epoch,Closeable c,boolean server){
        if(!live(epoch)){close(c);return false;}
        if(server)listening=c;else connection=c;return true;
    }
    private void progress(int e,Progress cb,String s){main.post(()->{if(live(e))cb.update(s);});}
    private void complete(int e,Result cb,String value,String s){
        main.post(()->{synchronized(this){if(!live(e))return;cancel();}cb.done(value,s);});
    }
    /** Listen on one device, connect on the other; reverse direction uses identical wire semantics. */
    public void exchange(BluetoothAdapter adapter,BluetoothDevice peer,boolean listen,boolean phone,
                         boolean saved,String outgoing,Progress progress,Result result){
        Provisioning.expect(outgoing,!phone,saved);
        final int epoch;
        synchronized(this){cancel();epoch=generation;}
        main.postDelayed(()->{synchronized(this){if(!live(epoch))return;cancel();}result.done(null,"Bluetooth timed out");},60000);
        executor.execute(()->{
            try {
                if(peer.getBondState()!=BluetoothDevice.BOND_BONDED)throw new IOException("Bond required");
                try{if(adapter.isDiscovering())adapter.cancelDiscovery();}catch(RuntimeException ignored){}
                if(listen){
                    try(BluetoothServerSocket server=adapter.listenUsingRfcommWithServiceRecord("Aura private pairing",SERVICE)){
                        if(!track(epoch,server,true))return;
                        progress(epoch,progress,"Secure listener ready; start the other device");
                        while(live(epoch)){
                            try(BluetoothSocket socket=server.accept()){
                                if(!track(epoch,socket,false))return;
                                BluetoothDevice remote=socket.getRemoteDevice();
                                if(remote==null||!peer.getAddress().equals(remote.getAddress())||remote.getBondState()!=BluetoothDevice.BOND_BONDED)continue;
                                String incoming=transfer(epoch,socket,phone,saved,outgoing,false);
                                complete(epoch,result,incoming,"Bluetooth exchange complete; AUH4 authentication pending");return;
                            }catch(IOException|RuntimeException e){if(live(epoch))progress(epoch,progress,"Exchange failed: "+e.getClass().getSimpleName());}
                        }
                    }
                }else{
                    for(int attempt=1;attempt<=5&&live(epoch);attempt++){
                        progress(epoch,progress,"Secure RFCOMM attempt "+attempt+"/5");
                        try(BluetoothSocket socket=peer.createRfcommSocketToServiceRecord(SERVICE)){
                            if(!track(epoch,socket,false))return;
                            String incoming=transfer(epoch,socket,phone,saved,outgoing,true);
                            complete(epoch,result,incoming,"Bluetooth exchange complete; AUH4 authentication pending");return;
                        }catch(IOException|RuntimeException e){
                            if(live(epoch))progress(epoch,progress,"RFCOMM/exchange: "+e.getClass().getSimpleName());
                            if(attempt<5&&live(epoch))Thread.sleep(Math.min(2500,400L<<attempt));
                        }
                    }
                    complete(epoch,result,null,"Bluetooth failed; try reverse direction or check bonding");
                }
            }catch(InterruptedException e){Thread.currentThread().interrupt();}
             catch(IOException|RuntimeException e){complete(epoch,result,null,"Bluetooth failed: "+e.getClass().getSimpleName());}
        });
    }
    private String transfer(int epoch,BluetoothSocket s,boolean phone,boolean saved,String outgoing,boolean connect)throws IOException {
        Runnable watchdog=()->{synchronized(this){if(live(epoch)&&connection==s)close(s);}};
        main.postDelayed(watchdog,10000);
        try{
            if(connect)s.connect();
            if(!live(epoch)||s.getRemoteDevice().getBondState()!=BluetoothDevice.BOND_BONDED)throw new IOException("Cancelled/bond changed");
            DataInputStream in=new DataInputStream(s.getInputStream());DataOutputStream out=new DataOutputStream(s.getOutputStream());
            // Puck sends auth first; phone checks fresh/saved state before disclosing its profile.
            if(phone){
                if(in.readInt()!=MAGIC)throw new IOException("Protocol");
                Provisioning incoming=Provisioning.expect(in.readUTF(),true,saved);
                if(!live(epoch))throw new IOException("Cancelled");
                out.writeInt(MAGIC);out.writeUTF(outgoing);out.flush();
                if(in.readUnsignedByte()!=1)throw new IOException("No receipt");
                return incoming.code();
            }else{
                out.writeInt(MAGIC);out.writeUTF(outgoing);out.flush();
                if(in.readInt()!=MAGIC)throw new IOException("Protocol");
                Provisioning incoming=Provisioning.expect(in.readUTF(),false,saved);
                if(!live(epoch))throw new IOException("Cancelled");
                out.writeByte(1);out.flush();return incoming.code();
            }
        }finally{main.removeCallbacks(watchdog);}
    }
}
