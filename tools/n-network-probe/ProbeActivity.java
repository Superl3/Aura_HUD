package io.github.superl3.aurahud.nprobe;
import android.app.Activity;
import android.os.Bundle;
import android.net.*;
import android.util.Log;
import android.widget.TextView;
import java.net.*;
import java.io.*;
import javax.net.ssl.HttpsURLConnection;
import java.util.Arrays;

public final class ProbeActivity extends Activity {
    private static final String TAG="AuraNProbe";
    private TextView view;
    @Override public void onCreate(Bundle b){
        super.onCreate(b);view=new TextView(this);view.setText("Synthetic VPN route test");setContentView(view);
        new Thread(this::runProbe,"n-probe").start();
    }
    private void report(String line){Log.i(TAG,line);runOnUiThread(()->view.append("\n"+line));}
    private void runProbe(){
        ConnectivityManager cm=getSystemService(ConnectivityManager.class);
        Network n=cm.getActiveNetwork();
        NetworkCapabilities c=n==null?null:cm.getNetworkCapabilities(n);
        boolean vpn=c!=null&&c.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
        report("BEGIN default_is_vpn="+vpn);
        // Never send a probe over fallback cellular or unrelated Wi-Fi.
        if(!vpn){report("END no VPN for probe UID");return;}
        try{
            report("UDP_DNS="+dns(n));
        }catch(Exception e){report("UDP_DNS_FAIL "+e.getClass().getSimpleName());}
        try{
            InetAddress[] resolved=n.getAllByName("connectivitycheck.gstatic.com");
            report("SYSTEM_DNS count="+resolved.length);
        }catch(Exception e){report("SYSTEM_DNS_FAIL "+e.getClass().getSimpleName());}
        try{
            report("HTTPS_DNS status="+https(n,"https://connectivitycheck.gstatic.com/generate_204"));
        }catch(Exception e){report("HTTPS_DNS_FAIL "+e.getClass().getSimpleName());}
        try{
            report("HTTPS_IP status="+https(n,"https://1.1.1.1/"));
        }catch(Exception e){report("HTTPS_IP_FAIL "+e.getClass().getSimpleName());}
        Network now=cm.getActiveNetwork();
        report("END same_vpn="+n.equals(now));
    }
    private static int https(Network n,String uri)throws Exception{
        HttpsURLConnection conn=(HttpsURLConnection)n.openConnection(new URL(uri),java.net.Proxy.NO_PROXY);
        try{
            conn.setInstanceFollowRedirects(false);conn.setConnectTimeout(6000);conn.setReadTimeout(6000);
            return conn.getResponseCode();
        }finally{conn.disconnect();}
    }
    private static boolean dns(Network n)throws Exception{
        // Synthetic example.com A query. No user input or personal content.
        byte[] query={0x4a,0x35,1,0,0,1,0,0,0,0,0,0,7,101,120,97,109,112,108,101,3,99,111,109,0,0,1,0,1};
        try(DatagramSocket s=new DatagramSocket(null)){
            n.bindSocket(s);s.bind(new InetSocketAddress(0));s.setSoTimeout(5000);
            s.connect(InetAddress.getByAddress(new byte[]{1,1,1,1}),53);
            s.send(new DatagramPacket(query,query.length));
            byte[] buf=new byte[1232];DatagramPacket response=new DatagramPacket(buf,buf.length);s.receive(response);
            return response.getLength()>=12&&buf[0]==query[0]&&buf[1]==query[1]&&(buf[2]&0x80)!=0&&(buf[3]&15)==0&&((buf[6]&255)*256+(buf[7]&255)>0);
        }
    }
}
