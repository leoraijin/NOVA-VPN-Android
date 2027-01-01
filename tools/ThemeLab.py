import re, subprocess as sp, xml.etree.ElementTree as ET, time
pkg="com.nova.vpn.android.usbtest.completionpreview"
def adb(*args):
    return sp.check_output(['adb','shell',*args],text=True,timeout=45)
assert adb('getprop','ro.kernel.qemu').strip()=='1'
def tree():
    adb('uiautomator','dump','/sdcard/qa-tree.xml')
    return ET.fromstring(adb('cat','/sdcard/qa-tree.xml'))
def tab(root,label):
    for n in root.iter('node'):
        if n.get('package')!=pkg or n.get('clickable')!='true' or n.get('enabled')!='true':continue
        if not any(label==a.get('text') or label==a.get('content-desc') for a in n.iter('node')):continue
        l,t,r,b=map(int,re.findall(r'\d+',n.get('bounds')))
        if r>l and b>t:return str((l+r)//2),str((t+b)//2)
    raise RuntimeError("Missing enabled labeled tab "+label)
for style in ['MATERIAL_YOU','WINDOWS_11','IOS_LIQUID_GLASS','ONE_UI']:
    for mode in ['LIGHT','DARK']:
        result=adb('am','instrument','-w','-r','-e','testStyle',style,'-e','testMode',mode,pkg+'.test/com.nova.vpn.android.RealityCoreSmokeRunner')
        assert 'Appearance ready' in result and 'INSTRUMENTATION_CODE: -1' in result
        adb('am','start','-W','-n',pkg+'/com.nova.vpn.android.MainActivity')
        time.sleep(2)
        for label in ['Серверы','Маршруты','Настройки','Главная']:
            xy=tab(tree(),label)
            adb('input','tap',*xy)
            time.sleep(.65)
            adb('input','keyevent','TAB')
            root=tree()
            assert any(n.get('package')==pkg and n.get('focused')=='true' for n in root.iter('node')), (style,mode,label,'focus')
            tab(root,label)
        print('PASS: reachable labeled tabs and focus',style,mode,flush=True)
