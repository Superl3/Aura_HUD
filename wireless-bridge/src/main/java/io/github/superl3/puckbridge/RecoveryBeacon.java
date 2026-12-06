package io.github.superl3.puckbridge;

import android.bluetooth.*;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import java.io.*;
import java.security.SecureRandom;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;

/** Optional secure selected-bond readiness channel. Never changes Wi-Fi, VPN or AUH4 state. */
final class RecoveryBeacon {
    private static final UUID SERVICE=UUID.fromString("eb3a8486-d2ae-4de0-907d-9313b3a7fd2d");
    private static final long IO_MS=6000;
    private static byte[] nonce(){byte[] n=new byte[RecoveryAuth.NONCE];new SecureRandom().nextBytes(n);return n;}
    private static byte[] read(DataInputStream in,int length)throws IOException{byte[] b=new byte[length];in.readFully(b);return b;}
    private static void closeQuiet(Closeable c){if(c!=null)try{c.close();}catch(IOException ignored){}}
    private static BluetoothAdapter adapter(Context app)throws IOException{
        BluetoothManager m=app.getSystemService(BluetoothManager.class);
        BluetoothAdapter a=m==null?null:m.getAdapter();
        if(a==null||!a.isEnabled())throw new IOException("Bluetooth unavailable");
        return a;
    }
    private static boolean selected(BluetoothDevice d,String address){
        return d!=null&&address.equals(d.getAddress())&&d.getBondState()==BluetoothDevice.BOND_BONDED;
    }
    static final class Server implements AutoCloseable{
        private final Context app;private final PairingProfile profile;private final String address;
        private final BooleanSupplier ready;
        private final ExecutorService worker=Executors.newSingleThreadExecutor();
        private final ScheduledExecutorService timer=Executors.newSingleThreadScheduledExecutor();
        private volatile boolean closed;
        private BluetoothServerSocket listener;private BluetoothSocket active;
        private volatile String status="Starting";
        private volatile long proofs;
        Server(Context app,PairingProfile profile,String address,BooleanSupplier ready){
            this.app=app.getApplicationContext();this.profile=profile;this.address=address;this.ready=ready;
        }
        String status(){return status+" / proofs="+proofs;}
        void start(){worker.execute(this::run);}
        private synchronized boolean track(Closeable c,boolean listening){
            if(closed){closeQuiet(c);return false;}
            if(listening)listener=(BluetoothServerSocket)c;else active=(BluetoothSocket)c;
            return true;
        }
        private void run(){
            try{
                BluetoothAdapter a=adapter(app);
                if(!selected(a.getRemoteDevice(address),address))throw new IOException("Selected bond unavailable");
                try(BluetoothServerSocket s=a.listenUsingRfcommWithServiceRecord("Aura private recovery",SERVICE)){
                    if(!track(s,true))return;status="Listening";
                    while(!closed){
                        BluetoothSocket accepted;
                        try{accepted=s.accept();}
                        catch(IOException e){if(!closed)status="Listener unavailable";break;}
                        try(BluetoothSocket c=accepted){
                            if(!track(c,false))return;
                            ScheduledFuture<?> guard=timer.schedule(()->closeQuiet(c),IO_MS,TimeUnit.MILLISECONDS);
                            try{
                                if(!selected(c.getRemoteDevice(),address))continue;
                                DataInputStream in=new DataInputStream(c.getInputStream());
                                DataOutputStream out=new DataOutputStream(c.getOutputStream());
                                byte[] server=nonce();out.writeInt(RecoveryAuth.MAGIC);out.write(server);out.flush();
                                byte[] client=read(in,RecoveryAuth.NONCE),proof=read(in,RecoveryAuth.MAC);
                                if(closed||!selected(c.getRemoteDevice(),address)||
                                        !RecoveryAuth.matches(RecoveryAuth.client(profile.token,server,client),proof))continue;
                                boolean isReady=ready.getAsBoolean();
                                out.writeByte(isReady?1:0);out.write(RecoveryAuth.server(profile.token,server,client,isReady));out.flush();
                                proofs++;status=isReady?"Ready proof sent":"Waiting proof sent";
                            }finally{guard.cancel(false);synchronized(this){if(active==c)active=null;}}
                        }catch(IOException|RuntimeException e){if(!closed)status="Listening / exchange failed";}
                    }
                }
            }catch(IOException|RuntimeException e){if(!closed)status="Unavailable / "+e.getClass().getSimpleName();}
        }
        @Override public synchronized void close(){
            if(closed)return;closed=true;closeQuiet(active);closeQuiet(listener);active=null;listener=null;
            timer.shutdownNow();worker.shutdownNow();status="Off";
        }
    }
    enum Result { READY, WAITING, UNAVAILABLE, BLUETOOTH_OFF, BOND_MISSING, PERMISSION_DENIED, REJECTED }
    interface Reply{void done(Result result);}
    static final class Probe implements AutoCloseable{
        private final Context app;private final PairingProfile profile;private final String address;private final Reply reply;
        private final Handler main=new Handler(Looper.getMainLooper());
        private BluetoothSocket socket;private boolean closed,finished;
        private final Runnable timeout=this::timedOut;
        Probe(Context app,PairingProfile p,String address,Reply reply){
            this.app=app.getApplicationContext();profile=p;this.address=address;this.reply=reply;
        }
        void start(){main.postDelayed(timeout,IO_MS);new Thread(this::run,"AuraRecoveryProbe").start();}
        private void timedOut(){
            synchronized(this){
                if(closed||finished)return;
                finished=true;closeQuiet(socket);socket=null;
            }
            reply.done(Result.UNAVAILABLE);
        }
        private Result exchange()throws IOException{
            BluetoothManager manager=app.getSystemService(BluetoothManager.class);
            BluetoothAdapter adapter=manager==null?null:manager.getAdapter();
            if(adapter==null||!adapter.isEnabled())return Result.BLUETOOTH_OFF;
            BluetoothDevice peer=adapter.getRemoteDevice(address);
            if(!selected(peer,address))return Result.BOND_MISSING;
            try(BluetoothSocket c=peer.createRfcommSocketToServiceRecord(SERVICE)){
                synchronized(this){if(closed||finished)return Result.UNAVAILABLE;socket=c;}
                c.connect();
                if(!selected(c.getRemoteDevice(),address))return Result.REJECTED;
                DataInputStream in=new DataInputStream(c.getInputStream());
                DataOutputStream out=new DataOutputStream(c.getOutputStream());
                if(in.readInt()!=RecoveryAuth.MAGIC)return Result.REJECTED;
                byte[] server=read(in,RecoveryAuth.NONCE),client=nonce();
                out.write(client);out.write(RecoveryAuth.client(profile.token,server,client));out.flush();
                int flag=in.readUnsignedByte();byte[] proof=read(in,RecoveryAuth.MAC);
                if(flag>1||!RecoveryAuth.matches(RecoveryAuth.server(profile.token,server,client,flag==1),proof))return Result.REJECTED;
                return flag==1?Result.READY:Result.WAITING;
            }
        }
        private void run(){
            Result result;
            try{result=exchange();}
            catch(SecurityException denied){result=Result.PERMISSION_DENIED;}
            catch(IOException|RuntimeException unavailable){result=Result.UNAVAILABLE;}
            final Result value=result;
            main.post(()->{
                synchronized(this){
                    if(closed||finished)return;
                    finished=true;socket=null;main.removeCallbacks(timeout);
                }
                reply.done(value);
            });
        }
        @Override public synchronized void close(){closed=true;main.removeCallbacks(timeout);closeQuiet(socket);socket=null;}
    }
}
