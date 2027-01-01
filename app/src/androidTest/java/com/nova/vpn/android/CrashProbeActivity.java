package com.nova.vpn.android;
import android.app.Activity;
import android.os.Bundle;
import java.net.*;
import android.widget.TextView;

// Independent .test UID, only on the synthetic emulator. No binding to a physical network.
public class CrashProbeActivity extends Activity {
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (!getPackageName().equals("com.nova.vpn.android.usbtest.completionpreview.test")
                || !("ranchu".equals(android.os.Build.HARDWARE) || "goldfish".equals(android.os.Build.HARDWARE))) {
            finish(); return;
        }
        TextView view=new TextView(this); setContentView(view);
        new Thread(()->{
            int connections=0, datagrams=0;
            for(int i=0;i<8;i++){
                try(Socket s=new Socket()){
                    s.connect(new InetSocketAddress("10.0.2.2",18193),350);
                    s.setSoTimeout(1800);s.getOutputStream().write(65);
                    int r=s.getInputStream().read(); if(r==65){ connections++; s.getOutputStream().write(67); } else android.util.Log.i("NovaCrashLab","TCP reply="+r);
                } catch(Exception e){android.util.Log.i("NovaCrashLab",e.getClass().getSimpleName());}
                try(DatagramSocket sock=new DatagramSocket()){
                    sock.setSoTimeout(350);
                    sock.send(new DatagramPacket(new byte[]{66},1,InetAddress.getByName("10.0.2.2"),18193));
                    DatagramPacket reply=new DatagramPacket(new byte[4],4);
                    sock.receive(reply);
                    if(reply.getLength()==1 && reply.getData()[0]==66) datagrams++;
                }catch(Exception e){android.util.Log.i("NovaCrashLab",e.getClass().getSimpleName());}
                android.os.SystemClock.sleep(120);
            }
            String text="attempts=8 tcp="+connections+" udp="+datagrams;
            android.util.Log.i("NovaCrashLab",getIntent().getIntExtra("phase",0)+" "+text); runOnUiThread(()->view.setText(text));
        }).start();
    }
}
