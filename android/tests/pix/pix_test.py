"""Run only on the ephemeral emulator. Fixture has no internet permission."""
from pathlib import Path
import subprocess as sp, sys, re, time, xml.etree.ElementTree as ET, json
root=Path(__file__).resolve().parent
adb=str(Path.home()/'Library/Android/sdk/platform-tools/adb')
serial='emulator-5586'
package='com.adriano.lumemusic.debug'
out=root/(sys.argv[1] if len(sys.argv)>1 else "results")
out.mkdir(exist_ok=True)
def cmd(*args,binary=False):
    r=sp.check_output([adb,'-s',serial,*map(str,args)], timeout=65)
    return r if binary else r.decode(errors='replace').strip()
def sh(*a):return cmd('shell',*a)
def capture(name):
    (out/(name+'.png')).write_bytes(cmd('exec-out','screencap','-p',binary=True))
def ui():
    for _ in range(4):
        try:
            data=cmd('exec-out','uiautomator','dump','/dev/tty')
            return list(ET.fromstring(data[:data.index('</hierarchy>')+12]).iter('node'))
        except (ValueError,ET.ParseError):time.sleep(.3)
    raise AssertionError('UI unavailable')
def coords(n):
    l,t,r,b=map(int,re.findall('[0-9]+',n.get('bounds')))
    return ((l+r)//2,(t+b)//2)
def find(nodes,typ='android.widget.EditText',label=''):
    return next((n for n in nodes if (not typ or n.get('class')==typ) and (not label or label in n.get('text',''))),None)
def keyboard():
    d=sh('dumpsys','window','displays')
    return bool(re.search(r'type=ime .*visible=true',d))
def tap(n):sh('input','tap',*coords(n))
def launch(case):
    sh('am','force-stop',package)
    print(sh('am','start','-W','-n',package+'/com.adriano.lumemusic.PixRegressionActivity','--es','case',case))
    time.sleep(1.5)
    if case=='recovery':
        button=find(ui(),'', 'Esqueci meu código')
        assert button is not None,'Missing recovery link'
        tap(button)
        time.sleep(1.25)
def inspect(case):
    nodes=ui(); f=find(nodes)
    if f is None:
        print([n.get('text') for n in nodes if n.get('text')][:15])
        capture(case+'-missing')
        raise AssertionError('missing Pix field')
    x,y=coords(f)
    print('Before tap', x,y)
    if case.startswith('checkout'):
        # Tap the envelope on the left, then the middle of the same active field.
        left=int(re.findall('[0-9]+',f.get('bounds'))[0])
        sh('input','tap',left+42,y)
        # The IME process may still be cold when the emulator first boots.
        for _ in range(16):
            time.sleep(.35)
            if keyboard():break
        proof=find(ui())
        capture(case+'-icon')
        if proof is None or proof.get('focused')!='true' or not keyboard():
            print("No focused field after tapping the envelope")
            return False
        tap(proof)
    else:tap(f)
    time.sleep(2.3)
    f=find(ui())
    ime=keyboard()
    capture(case+'-open')
    focus=f is not None and f.get('focused')=='true'
    print('Tap / keyboard / focus:', case,ime,focus,flush=True)
    if not (ime and focus):return False
    if 'scroll' in case:
        # A small vertical nudge above the field should not dismiss an active editor.
        x,y=coords(f)
        sh('input','swipe',x,max(170,y-180),x,max(90,y-315),290)
        time.sleep(.75)
        if not keyboard():
            capture(case+'-lost')
            print('Focus lost during scroll')
            return False
    name='Comprador' if case.startswith('checkout') else 'comprador'
    domain='@Example.com' if case.startswith('checkout') else '@example.com'
    if case=='restore':
        name,domain='LM-','TESTE1'
    sh('input','text',name)
    time.sleep(1)
    sh('input','text',domain)
    time.sleep(.5)
    f=find(ui())
    capture(case+'-typed')
    if f is None or f.get('text')!=name+domain or f.get('focused')!='true' or not keyboard():
        print('typing failed',f is None)
        return False
    if case.startswith('checkout'):
        sh('input','keyevent','66');time.sleep(1)
        button=find(ui(),'', 'Gerar Pix')
        if button is None: button=find(ui(),'', 'Generate Pix')
        if button is None:
            sh('input','swipe',540,1500,540,620,310)
            time.sleep(.8)
            button=find(ui(),'', 'Gerar Pix')
            if button is None:button=find(ui(),'', 'Generate Pix')
        if button is None:
            print("Generate button not visible")
            capture("checkout-no-button")
            return False
        tap(button);time.sleep(1.5)
        # The debug-only transport only produces this state for one matching request.
        capture(case+'-mock')
        after=ui()
        labels=[n.get('text','') for n in after]
        marker=cmd('exec-out','run-as',package,'cat','cache/pix-qa.txt')
        print("Normalized request count is 1:",marker=='single-normalized-pix')
        copy=next((x for x in labels if 'Copy Pix' in x or 'Copiar Pix' in x),None)
        if not copy: print("Copy control missing after Pix generation")
        close=next((n for n in after if n.get('content-desc','') in ('Fechar','Close')),None)
        if close is None:
            print('X missing after Pix generation')
            return False
        x,y=coords(close)
        width,height=map(int,re.findall(r'(\d+)x(\d+)',sh('wm','size'))[-1])
        print('X and copy visible:', 0<x<width and 0<y<height and bool(copy),close.get('bounds'))
        if not (marker=='single-normalized-pix' and copy and not keyboard()
                and 0<x<width and 0<y<height and y<coords(find(after,'',copy))[1]):return False
        tap(close)
        time.sleep(.8)
        closed=not any(n.get('text')==copy or n.get('content-desc')=='Fechar' for n in ui())
        print('X dismissed the sheet:',closed)
        return closed
    if case=='error':
        sh('input','keyevent','66')
    else:sh('input','keyevent','4')
    time.sleep(1.6)
    f=find(ui())
    capture(case+'-back')
    print('Back',case, f is not None,keyboard(),flush=True)
    if f is None or f.get('text')!=name+domain or keyboard():return False
    tap(f);time.sleep(1.7)
    capture(case+'-reopen')
    print('Reopen',case, keyboard(),flush=True)
    return keyboard()
print(cmd('wait-for-device'))
assert sh('getprop','ro.kernel.qemu')=='1', 'Use the dedicated emulator only'
assert cmd('emu','avd','name').splitlines()[0]=='LumeTeste', 'Unexpected emulator'
for i in range(100):
    if sh('getprop','sys.boot_completed')=='1':break
    time.sleep(.6)
else:raise AssertionError('emulator did not finish booting')
sh('wm','size','reset');sh('wm','density','reset')
sh('settings','put','secure','show_ime_with_hard_keyboard','1')
sh('input','keyevent','KEYCODE_WAKEUP');sh('wm','dismiss-keyguard')
sh('settings','put','system','screen_off_timeout','1800000')
apk=sys.argv[2] if len(sys.argv)>2 else root.parents[1]/'app/build/outputs/apk/debug/app-debug.apk'
print(cmd('install','-r','-d',apk))
assert 'android.permission.INTERNET: granted=true' not in sh('dumpsys','package',package)
results={}
for case in (sys.argv[3:] or ['tap','scroll','error','checkout','recovery','restore','compact','checkout-compact']):
    if case.endswith('compact'):
        sh('wm','size','900x1680');sh('wm','density','410')
    elif case not in ('compact','checkout-compact'):
        sh('wm','size','reset');sh('wm','density','reset')
    launch(case)
    if case=='error':
        btn=find(ui(),'', 'Gerar Pix')
        if btn is None:btn=find(ui(),'', 'Generate Pix')
        assert btn is not None
        tap(btn);time.sleep(.8)
        assert any('válido' in n.get('text','') or 'valid' in n.get('text','').lower() for n in ui()), 'invalid email warning missing'
    if case=='compact':sh('input','swipe',500,1200,500,550,280);time.sleep(.45)
    capture(case+'-before')
    if case=='checkout-compact':
        nodes=ui()
        field=find(nodes)
        generate=find(nodes,'','Gerar Pix para pagar')
        assert field is not None and generate is not None,'Compact view hides the email or the action before scrolling'
        assert 0<coords(field)[1]<coords(generate)[1]<1530,'Compact action too close to bottom'
        print('Initial compact view includes email and generate button without scrolling.')
    results[case]=inspect(case)
    (out/'results.json').write_text(json.dumps(results))
print(results)
sh('am','force-stop',package)
assert all(results.values())
