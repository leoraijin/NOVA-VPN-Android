import re, subprocess as sp, socketserver, threading, time, xml.etree.ElementTree as ET
from pathlib import Path
import os,sys
pkg="com.nova.vpn.android.usbtest.completionpreview"
assert os.getenv('RUNNER_ENVIRONMENT') == 'github-hosted'
def adb(*args,timeout=30):
    return sp.check_output(['adb','shell',*args],text=True, timeout=timeout).strip()
assert adb("getprop","ro.kernel.qemu")=="1"
counts=[0,0]
class Tcp(socketserver.BaseRequestHandler):
    def handle(self):
        counts[0]+=1
        self.request.settimeout(3)
        if self.request.recv(1)==b'A':
            self.request.sendall(b'A')
            # Keep the host socket alive until the guest acknowledges receipt.
            if self.request.recv(1)==b'C':print('TCP acknowledged')
class Udp(socketserver.BaseRequestHandler):
    def handle(self):
        counts[1]+=1
        data,sock=self.request
        if data==b'B': sock.sendto(b'B',self.client_address)
peers=[socketserver.ThreadingTCPServer(('127.0.0.1',18193),Tcp), socketserver.ThreadingUDPServer(('127.0.0.1',18193),Udp)]
for p in peers: threading.Thread(target=p.serve_forever,daemon=True).start()
def tree():
    for _ in range(4):
        adb("uiautomator","dump","/sdcard/qa.xml")
        try: return list(ET.fromstring(adb('cat','/sdcard/qa.xml')).iter('node'))
        except ET.ParseError: time.sleep(.5)
    raise RuntimeError("UI unavailable")
def tap(n):
    l,t,r,b=map(int,re.findall(r'\d+',n.get("bounds")))
    adb('input','tap',str((l+r)//2),str((t+b)//2));time.sleep(.8)
def ui(label):
    nodes=tree()
    for n in nodes:
        if n.get('package')=='com.android.settings' and n.get("text","").lower()==label.lower():
            tap(n);return
    print('settings labels',[(n.get('text'),n.get('content-desc')) for n in nodes if n.get('package')=='com.android.settings' and (n.get('text') or n.get('content-desc'))][:15])
    raise RuntimeError(label)
def lockdown():
    adb('am','start','-W','-a','android.settings.VPN_SETTINGS')
    nodes=tree()
    assert any('NOVA' in n.get('text','') for n in nodes)
    gears=[n for n in nodes if n.get('package')=='com.android.settings' and ('settings' in n.get('content-desc','').lower() or n.get('resource-id','').endswith('/settings_button')) and n.get('clickable')=='true']
    if not gears: print([(n.get('resource-id'),n.get('content-desc')) for n in nodes if n.get('clickable')=='true'])
    assert len(gears)==1
    tap(gears[0])
    ui('Always-on VPN')
    ui('Block connections without VPN')
    for n in tree():
        if n.get('package')=='com.android.settings' and n.get('resource-id')=='android:id/button1' and n.get('text','').lower() in ['turn on','ok','enable']:tap(n);break
    assert adb('settings','get','secure','always_on_vpn_app')==pkg
    assert adb('settings','get','secure','always_on_vpn_lockdown')=='1'
    print('PASS: Android Settings enabled always-on + lockdown')
def probe(block):
    before=counts.copy()
    phase="2" if block else "1"
    print("Probe launch",adb("am","start","-W","-n",pkg+".test/com.nova.vpn.android.CrashProbeActivity","--ei","phase",phase)[:250])
    for _ in range(17):
        time.sleep(1)
        v=[n.get('text') for n in tree() if n.get('text','').startswith('attempts=8')]
        if not v:
            v=[l[2:] for l in adb('logcat','-d','-v','raw','-s','NovaCrashLab:I').splitlines() if l.startswith(phase+" attempts=8")]
        if v:break
    print('Synthetic receipts',adb('logcat','-d','-v','raw','-s','NovaCrashLab:I')[-450:])
    assert len(v)==1
    time.sleep(.5)
    delta=[a-b for a,b in zip(counts,before)]
    print('Probe:',v[0], 'host receipts',delta)
    if block:
        assert v[0]=='attempts=8 tcp=0 udp=0' and delta==[0,0]
    else:
        assert all(delta) and 'tcp=0' not in v[0] and 'udp=0' not in v[0]
    adb('input','keyevent','BACK')
def instrument(phase):
    r=sp.run(['adb','shell','am','instrument','-w','-r','-e','multiExitOnly','true','-e','isolatedEngine','SING_BOX','-e','multiProcessPhase',phase,pkg+'.test/com.nova.vpn.android.RealityCoreSmokeRunner'],timeout=150,capture_output=True,text=True)
    for line in r.stdout.splitlines():
        if any(x in line for x in ('PASS','Exception','INSTRUMENTATION_CODE','Process crashed','Error','at com.nova')):print(line[:190])
    if phase=='cut':
        assert 'PASS cancellation before process death' in r.stdout
        assert 'Process crashed' in r.stdout or 'INSTRUMENTATION_FAILED' in r.stdout or 'INSTRUMENTATION_CODE: 0' in r.stdout
    else:
        assert 'Native active process cut restored exact saved app/site/DNS exits PASS' in r.stdout and 'INSTRUMENTATION_CODE: -1' in r.stdout
print("Emulated hardware",adb('getprop','ro.hardware'))
control=False
try:
    probe(False)
    control=True
except Exception as error:
    print('HOLD initial independent probe',type(error).__name__)
locked=False
try:
    lockdown(); locked=True
except Exception as error:
    print('HOLD Android lockdown setup',type(error).__name__)
instrument('cut')
try:
    if locked:
        assert adb('settings','get','secure','always_on_vpn_lockdown')=='1'
        probe(True)
        print('PASS post-crash lockdown, independent UID')
finally:
    instrument('resume')
assert locked and control
