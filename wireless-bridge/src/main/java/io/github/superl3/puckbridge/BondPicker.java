package io.github.superl3.puckbridge;

import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.*;
import android.content.Intent;
import android.provider.Settings;
import android.widget.Toast;
import java.util.ArrayList;

/** A bond is selected explicitly on each device; no address guessing or insecure fallback. */
public final class BondPicker {
    private BondPicker(){}
    public interface Selected{void choose(BluetoothAdapter adapter,BluetoothDevice device);}
    public static void choose(Activity activity,Selected selected){
        try{
            BluetoothManager manager=activity.getSystemService(BluetoothManager.class);
            BluetoothAdapter adapter=manager==null?null:manager.getAdapter();
            if(adapter==null||!adapter.isEnabled()||adapter.getBondedDevices().isEmpty()){
                new AlertDialog.Builder(activity).setTitle("Bluetooth bonding required")
                    .setMessage("Use Android Bluetooth settings to bond the phone and Puck first. Then return here.")
                    .setPositiveButton("Bluetooth settings",(d,w)->{try{activity.startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));}catch(RuntimeException ignored){}})
                    .setNegativeButton(android.R.string.cancel,null).show();return;
            }
            ArrayList<BluetoothDevice> devices=new ArrayList<>(adapter.getBondedDevices());
            String[] labels=new String[devices.size()];
            for(int i=0;i<labels.length;i++){
                BluetoothDevice device=devices.get(i);
                String address=device.getAddress();
                labels[i]=(device.getName()==null?"Bonded device":device.getName())+" ("+address.substring(Math.max(0,address.length()-5))+")";
            }
            new AlertDialog.Builder(activity).setTitle("Select your own paired device")
                .setItems(labels,(d,w)->selected.choose(adapter,devices.get(w)))
                .setNegativeButton(android.R.string.cancel,null).show();
        }catch(RuntimeException e){Toast.makeText(activity,"Bluetooth permission or device unavailable",Toast.LENGTH_LONG).show();}
    }
}
