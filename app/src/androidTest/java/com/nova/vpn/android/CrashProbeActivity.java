package com.nova.vpn.android;
import android.app.Activity;
import android.os.Bundle;
import java.net.*;
import android.widget.TextView;

// Independent .test UID, only on the synthetic emulator. No binding to a physical network.
public class CrashProbeActivity extends Activity {
    private void mark(android.net.ConnectivityManager cm,int number,java.util.concurrent.atomic.AtomicInteger seen){
        if(getIntent().getIntExtra("phase",0)!=2) return;
        int vpn=0;
        for(android.net.Network n: cm.getAllNetworks()){
            android.net.NetworkCapabilities c=cm.getNetworkCapabilities(n);
            if(c!=null && c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)) vpn++;
        }
        android.util.Log.i("NovaCrashLab","window "+android.os.SystemClock.elapsedRealtime()+" "+number+" "+vpn+" "+seen.get());
    }
    // Independent UID in the disposable AVD. Only the emulator host echo endpoint is used.
    private void edge(long deadline, boolean tcp) {
        long now=android.os.SystemClock.elapsedRealtime();
        if(deadline-now>5000 || deadline<=now) return;
        android.os.SystemClock.sleep(Math.max(0,deadline-now-450));
        String kind=tcp?"tcp":"udp";
        while(android.os.SystemClock.elapsedRealtime()<deadline+1150){
            long attempt=-1;
            try {
                InetSocketAddress endpoint=new InetSocketAddress("10.0.2.2",18193);
                if(tcp){
                    try(Socket s=new Socket()){
                        attempt=android.os.SystemClock.elapsedRealtime();
                        s.connect(endpoint,40);
                        s.getOutputStream().write(65);
                    }
                } else {
                    try(DatagramSocket d=new DatagramSocket()){
                        DatagramPacket packet=new DatagramPacket(new byte[]{66},1,endpoint);
                        attempt=android.os.SystemClock.elapsedRealtime();
                        d.send(packet);
                    }
                }
            }catch(java.io.IOException expected){ /* host receipts are checked independently */ }
            if(attempt>=0) android.util.Log.i("NovaCrashLab","edge "+kind+" "+attempt);
            android.os.SystemClock.sleep(16);
        }
        android.util.Log.i("NovaCrashLab","finished "+kind);
    }
    // Same process, destination and payload as the rapid probes. A direct echo
    // returns A/B. Only the authenticated second exit returns T/U.
    private void verifyTunnel(long deadline, boolean tcp) {
        android.net.ConnectivityManager cm=getSystemService(android.net.ConnectivityManager.class);
        long now=android.os.SystemClock.elapsedRealtime();
        if(deadline-now>5000 || deadline<=now) return;
        android.os.SystemClock.sleep(Math.max(0,deadline-now-1600));
        String kind=tcp?"tcp":"udp";
        while(android.os.SystemClock.elapsedRealtime()<deadline){
            try {
                InetSocketAddress endpoint=new InetSocketAddress("10.0.2.2",18193);
                android.net.Network net=cm.getActiveNetwork();
                android.net.NetworkCapabilities caps=cm.getNetworkCapabilities(net);
                int marker;
                if(tcp){
                    try(Socket s=new Socket()){
                        s.connect(endpoint,450);
                        s.setSoTimeout(550);
                        s.getOutputStream().write(65);
                        marker=s.getInputStream().read();
                    }
                } else {
                    try(DatagramSocket d=new DatagramSocket()){
                        d.connect(endpoint);
                        d.setSoTimeout(550);
                        d.send(new DatagramPacket(new byte[]{66},1,endpoint));
                        DatagramPacket reply=new DatagramPacket(new byte[4],4);
                        d.receive(reply);
                        marker=reply.getLength()==1?reply.getData()[0]:-1;
                    }
                }
                boolean vpn=caps!=null && caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)
                    && net.equals(cm.getActiveNetwork());
                android.util.Log.i("NovaCrashLab","reply "+kind+" "+android.os.SystemClock.elapsedRealtime()+" "+marker+" "+(vpn?net.getNetworkHandle():0));
            }catch(java.io.IOException e){android.util.Log.i("NovaCrashLab","control-failure "+kind+" "+e.getClass().getSimpleName());}
            android.os.SystemClock.sleep(55);
        }
    }
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (!getPackageName().equals("com.nova.vpn.android.usbtest.completionpreview.test")
                || !("ranchu".equals(android.os.Build.HARDWARE) || "goldfish".equals(android.os.Build.HARDWARE))) {
            finish(); return;
        }
        android.util.Log.i("NovaCrashLab","probeUid "+getIntent().getIntExtra("phase",0)+" "+android.os.Process.myUid());
        if(getIntent().getIntExtra("phase",0)==3){
            long deadline=getIntent().getLongExtra("edgeAt",0);
            java.util.concurrent.atomic.AtomicInteger unfinished=new java.util.concurrent.atomic.AtomicInteger(2);
            for(boolean tcp:new boolean[]{true,false}){
                new Thread(()->verifyTunnel(deadline,tcp)).start();
                new Thread(()->{
                    try { edge(deadline,tcp); }
                    finally {
                        if(unfinished.decrementAndGet()==0) runOnUiThread(this::finish);
                    }
                }).start();
            }
            return;
        }
        TextView view=new TextView(this); setContentView(view);
        new Thread(()->{
            android.net.ConnectivityManager cm=getSystemService(android.net.ConnectivityManager.class);
            java.util.concurrent.atomic.AtomicInteger seen=new java.util.concurrent.atomic.AtomicInteger();
            android.net.ConnectivityManager.NetworkCallback listener=new android.net.ConnectivityManager.NetworkCallback(){
                @Override public void onAvailable(android.net.Network network){seen.incrementAndGet();}
            };
            cm.registerNetworkCallback(new android.net.NetworkRequest.Builder()
                .removeCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .addTransportType(android.net.NetworkCapabilities.TRANSPORT_VPN).build(),listener);
            int connections=0, datagrams=0;
            for(int i=0;i<8;i++){
                mark(cm,i*2,seen);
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
                mark(cm,i*2+1,seen);
                android.os.SystemClock.sleep(260);
            }
            cm.unregisterNetworkCallback(listener);
            String text="attempts=8 tcp="+connections+" udp="+datagrams;
            android.util.Log.i("NovaCrashLab",getIntent().getIntExtra("phase",0)+" "+text); runOnUiThread(()->view.setText(text));
        }).start();
    }
}
