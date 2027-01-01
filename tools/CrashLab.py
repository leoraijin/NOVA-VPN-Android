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
def sample():
    cmd = (f"cat /proc/uptime; pidof {pkg} || echo absent; "
           "ls -1 /sys/class/net | grep -E '^tun[0-9]+$' | wc -l; "
           f"dumpsys activity services | grep -F '{pkg}/' | grep -E 'ServiceRecord.*NovaVpnService' | wc -l; "
           "cat /proc/uptime")
    a,pid,tun,service,b=adb(cmd).splitlines()
    return int(1000*float(a.split()[0])),pid,int(tun),int(service),int(1000*float(b.split()[0]))
def observe():
    while not done.is_set():
        try:
            row=sample()
            samples.append(row)
        except Exception as error:
            print('HOLD sampler error',type(error).__name__)
            return
        done.wait(.08)
def check_window():
    lines=adb('logcat','-d','-v','raw','-s','NovaCrashLab:I').splitlines()
    marks=[list(map(int,l.split()[1:])) for l in lines if l.startswith('window ')]
    death=[list(map(int,l.split()[1:])) for l in lines if l.startswith('cut ')]
    assert len(death)==1 and len(marks)==16, (len(death),len(marks))
    cut,pid=death[0]
    start,end=marks[0][0],marks[-1][0]
    assert cut<start<end
    pre=[r for r in samples if r[4]<=cut and r[1]==str(pid) and r[2]>0 and r[3]>0]
    span=[r for r in samples if r[4]>=start and r[0]<=end]
    print('pre samples', [r for r in samples if r[4]<=cut][-10:])
    print('cut ms/PID',cut,pid,'last active',pre[-1:], 'window ms',start,end, 'observations',len(span))
    print('ms, PID, tunCount, serviceRecords, ms',span)
    print('guest elapsed ms, attempt, VPN transport, callbacks observed',marks)
    assert pre and cut-pre[-1][4] < 1200 and len(span)>=3 and all(r[1]=="absent" and r[2]==0 and r[3]==0 for r in span)
    assert all(v==0 and cb==0 for _,_,v,cb in marks)
    assert [i for _,i,_,_ in marks]==list(range(16))
    assert max(b[0]-a[0] for a,b in zip(span,span[1:]))<1200
    assert span[0][0]-start<600 and end-span[-1][4]<600
    print('PASS sampled TUN absent and no VPN transport during probes; restarted process samples',sum(r[1]!='absent' for r in span))
def active_control():
    lines=adb('logcat','-d','-v','raw','-s','NovaCrashLab:I').splitlines()
    death,=[int(l.split()[1]) for l in lines if l.startswith('cut ')]
    tun,=[int(l.split()[1]) for l in lines if l.startswith('expectedTun ')]
    ids=[l.split()[1:] for l in lines if l.startswith('probeUid ')]
    print('Independent UID phases',ids)
    assert tun>0 and {p for p,u in ids}=={'1','2','3'} and len({u for p,u in ids})==1
    for kind,marker in [('tcp',84),('udp',85)]:
        received=[int(l.split()[2])-death for l in lines if l.startswith('exit2 '+kind+' ')]
        replies=[tuple(map(int,l.split()[2:])) for l in lines if l.startswith('reply '+kind+' ')]
        valid=[t-death for t,m,n in replies if m==marker and n==tun and t<death]
        print('Active control',kind,'second exit receipts',len(received),'last ms',received[-3:],
              'validated responses',len(valid),'last ms',valid[-3:],'errors',sum(l.startswith('control-failure '+kind) for l in lines))
        assert valid and received and -450<=valid[-1]<0 and -450<=received[-1]<=0
        assert all(m==marker for t,m,n in replies if t<death)
    print('PASS same UID active VPN-2 round trips under lockdown immediately before crash')
def early_window(before):
    time.sleep(1.65)
    lines=adb('logcat','-d','-v','raw','-s','NovaCrashLab:I').splitlines()
    death=[int(l.split()[1]) for l in lines if l.startswith('cut ')]
    assert len(death)==1
    delta=[a-b for a,b in zip(counts,before)]
    print('Edge host receipts',delta)
    for kind in ['tcp','udp']:
        seq=[int(l.split()[2])-death[0] for l in lines if l.startswith('edge '+kind+' ')]
        print('Edge offsets ms',kind,seq)
        assert 'finished '+kind in lines and seq and seq[0]<0 and seq[-1]>761
        in_gap=[t for t in seq if 0<=t<=761]
        gaps=[b-a for a,b in zip(seq,seq[1:]) if b>=0 and a<=761]
        print('Early coverage',kind,'attempts',len(in_gap),'first ms',in_gap[:1],'max gap',max(gaps))
        assert len(in_gap)>=6 and max(gaps)<=180
    assert delta==[0,0]
    print('PASS prearmed probes across the first 761 ms')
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
samples=[];done=threading.Event();watch=threading.Thread(target=observe,daemon=True);watch.start()
assert locked and control and adb('settings','get','secure','always_on_vpn_lockdown')=='1'
baseline=counts.copy()
instrument('cut')
try:
    if locked:
        assert adb('settings','get','secure','always_on_vpn_lockdown')=='1'
        early_window(baseline)
        probe(True)
        assert counts==baseline
        done.set();watch.join(5)
        check_window()
        active_control()
        print('PASS post-crash lockdown, independent UID')
finally:
    done.set()
    instrument('resume')
assert locked and control
