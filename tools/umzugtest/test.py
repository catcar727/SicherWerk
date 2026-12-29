#!/usr/bin/env python3
"""Prüft im Emulator den Umstieg 1.17 (GitHub) -> Direkt 1.18 -> Play bzw. 1.17 -> Play mit echter Sicherung auf einen Samba-Server.
Aufruf: test.py ueber-direkt|direkt-play   (apks/: alt.apk, direkt.apk, play.apk · Freigabe "Fotos" auf dem Rechner = Ordner server/)"""
import glob, hashlib, json, os, re, subprocess, sys, time, urllib.request
import websocket
from PIL import Image
A = 'de.hitzler.sicherwerk'; OUT = 'out'; os.makedirs(OUT, exist_ok=True); fehler = []
def adb(*a, **k): return subprocess.run(['adb', *a], capture_output=True, text=True, timeout=k.get('t', 90)).stdout
def sh(c): return adb('shell', c)
def ok(name, wert):
    print(('OK     ' if wert else 'FEHLER ') + name, flush=True)
    if not wert: fehler.append(name)
def bild(n): open(f'{OUT}/{n}.png', 'wb').write(subprocess.run(['adb', 'exec-out', 'screencap', '-p'], capture_output=True).stdout)

class Seite:
    """Spricht mit der WebView (auf google_apis-Emulatoren ist ihr Debug-Anschluss offen)."""
    def __init__(s):
        for _ in range(40):
            pid = sh(f'pidof {A}').strip()
            if pid and f'webview_devtools_remote_{pid}' in sh('cat /proc/net/unix'):
                adb('forward', 'tcp:9222', f'localabstract:webview_devtools_remote_{pid}')
                try:
                    t = [x for x in json.load(urllib.request.urlopen('http://localhost:9222/json', timeout=5)) if x['type'] == 'page']
                    s.ws = websocket.create_connection(t[0]['webSocketDebuggerUrl'], suppress_origin=True, timeout=30); s.n = 0; return
                except Exception as e: print('warte', e)
            time.sleep(1)
        raise SystemExit('WebView nicht erreichbar')
    def js(s, c):
        s.n += 1; s.ws.send(json.dumps({'id': s.n, 'method': 'Runtime.evaluate', 'params': {'expression': c, 'returnByValue': True, 'awaitPromise': True}}))
        while True:
            r = json.loads(s.ws.recv())
            if r.get('id') == s.n: return r['result'].get('result', {}).get('value', r['result'].get('exceptionDetails'))
    def warte(s, c, sek=60):
        for _ in range(sek):
            if s.js(c): return True
            time.sleep(1)
        return False

def start():
    sh(f'am force-stop {A}'); time.sleep(1); sh(f'am start -W -n {A}/.MainActivity'); p = Seite(); time.sleep(5); return p
def version(): return re.findall(r'version(?:Name|Code)=(\S+)', sh(f'dumpsys package {A}'))
def install(f):
    sh('input keyevent HOME'); time.sleep(1)  # Android 17 öffnet eine App nach dem Update von selbst wieder, wenn sie gerade vorn war
    r = subprocess.run(['adb', 'install', '-r', f'apks/{f}.apk'], capture_output=True, text=True); ok(f'{f}.apk installiert ({r.stdout.strip()[-60:]}{r.stderr.strip()[-200:]})', 'Success' in r.stdout)
def foto(ordner, name, farbe):
    f = f'fotos/{name}.jpg'; os.makedirs('fotos', exist_ok=True); Image.effect_noise((800, 600), farbe).convert('RGB').save(f)
    sh(f'mkdir -p "/sdcard/{ordner}"'); adb('push', f, f'/sdcard/{ordner}/{name}.jpg')
    sh(f'am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "file:///sdcard/{ordner}/{name}.jpg"'); sh('content call --uri content://media --method scan_volume --arg external_primary'); time.sleep(3)
def server(): return {os.path.basename(f): hashlib.sha256(open(f, 'rb').read()).hexdigest() for f in glob.glob('server/**/*.jpg', recursive=True)}
def lokal(n): return hashlib.sha256(open(f'fotos/{n}.jpg', 'rb').read()).hexdigest()
def jobs(): return len(re.findall(A + r'/\.BackupJob', sh('dumpsys jobscheduler')))
FENSTER = "['news','upd','sheet','fb'].filter(i=>!document.getElementById(i).hidden).join()"
ZU = "closeNews();$('#upd').hidden||closeUpd();$('#sheet').hidden=true;1"
STAND = "JSON.stringify({cfg:JSON.parse(N.cfg()),done:JSON.parse(N.status()).doneTotal,ordner:JSON.parse(N.folders()).map(f=>[f.path,f.on]).sort(),auto:app.autoUpdate})"
OFFEN = "new Promise(r=>{const a=window.onScan;window.onScan=x=>{window.onScan=a;a(x);r(x.pending)};N.scan()})"

def sichern(p, soll):
    print('  Start:', p.js('N.startBackup()')); return p.warte(f'JSON.parse(N.status()).doneTotal>={soll}&&!JSON.parse(N.status()).running', 90)

weg = sys.argv[1]; sdk = 0
adb('root'); time.sleep(3); adb('wait-for-device'); sdk = int(sh('getprop ro.build.version.sdk'))
print('Android', sh('getprop ro.build.version.release').strip(), '· API', sdk)
sh('settings put global window_animation_scale 0'); sh('svc wifi enable'); sh('svc data disable'); time.sleep(8)
foto('DCIM/Camera', 'kamera1', 40); foto('DCIM/Camera', 'kamera2', 60); foto('Pictures/Screenshots', 'schirm1', 80)
install('alt'); print(version())
rechte = ['POST_NOTIFICATIONS', 'READ_MEDIA_IMAGES', 'READ_MEDIA_VIDEO'] if sdk >= 33 else ['READ_EXTERNAL_STORAGE']
for r in rechte + (['ACCESS_MEDIA_LOCATION'] if sdk >= 29 else []) + (['ACCESS_LOCAL_NETWORK'] if sdk >= 37 else []): sh(f'pm grant {A} android.permission.{r}')
sh(f'dumpsys deviceidle whitelist +{A}')
p = start(); bild('1-alt-start'); p.js("LS.set('permAsked',true);" + ZU)
print('Status', p.js('N.status()'), p.js('N.perms()'))
p.js("""(()=>{const f=JSON.parse(N.folders());N.setFolder(f.find(x=>x.path.includes('Screenshots')).id,false);
 N.setNoClean(JSON.stringify([f.find(x=>x.path.includes('Camera')).id]));app.autoUpdate=false;saveApp();
 N.setCfg(JSON.stringify({host:'10.0.2.2',share:'Fotos',base:'Test/Handy',user:'sicher',pass:'ge"heim ä1',auto:true,charge:false,initial:true,icon:false,tree:true}));return 1})()""")
ok('1.17 sichert zwei Fotos', sichern(p, 2)); time.sleep(3)
s0 = server(); print('Server', list(s0)); ok('Fotos liegen unverändert auf dem Server', s0 == {f'{n}.jpg': lokal(n) for n in ('kamera1', 'kamera2')})
vor = json.loads(p.js(STAND)); prot = p.js('JSON.parse(N.log()).length'); print('vorher', vor, 'Protokoll', prot); ok('Stand vor dem Umstieg', vor['done'] == 2 and vor['cfg']['pass'] == 'ge"heim ä1'); p.js('N.setCfg(N.cfg())'); time.sleep(2); ok('Automatik geplant', jobs() > 0)
p.ws.close(); neu = 0

def pruefe(name, u, erster=True):
    global neu
    time.sleep(4); ok(f'{name}: Automatik nach dem Update ohne Öffnen wieder geplant', jobs() > 0)
    vorn = A in sh('dumpsys activity activities | grep -E "ResumedActivity"'); print('  nach dem Update im Vordergrund:', vorn)
    p = start(); print(name, version())
    if erster: ok(f'{name}: Fenster nach Start = Neuigkeiten', p.js(FENSTER) == 'news'); bild(f'{name}-neuigkeiten'); print('  ', p.js("$('#newsTrack').innerText"))
    nach = json.loads(p.js(STAND)); print('nachher', nach); soll = dict(vor, done=vor['done'] + neu)
    ok(f'{name}: Server, Zugang, Ordnerauswahl und Verlauf erhalten', nach == soll); ok(f'{name}: Protokoll erhalten', p.js('JSON.parse(N.log()).length') >= prot)
    ok(f'{name}: Nie aufräumen erhalten', p.js("new Promise(r=>{const a=window.onCleanPrep;window.onCleanPrep=x=>{window.onCleanPrep=a;r(x.folders.filter(f=>f.never).length)};cleanMode='all';N.cleanPrep(JSON.stringify(cleanFilter()))})") == 1)
    r = json.loads(p.js('N.perms()')); ok(f'{name}: Berechtigungen erhalten {r}', all(r.get(k) for k in ('media', 'notif', 'lan', 'battery')))
    ok(f'{name}: nichts wird doppelt gesichert', p.js(OFFEN) == 0)
    p.js(ZU); time.sleep(3); f = p.js(FENSTER); ok(f'{name}: Umzugshinweis {"erscheint" if u else "erscheint nicht"} ({f})', ('sheet' in f) == u); bild(f'{name}-danach')
    if u:
        print('  ', p.js("$('#sheet').innerText")); l = p.js('U.playLink()'); print('  Link', l)
        ok(f'{name}: Play-Link', bool(re.fullmatch(r'https://play\.google\.com/apps/internaltest/(\d{19}|PLAYLINK)', l)))
        p.js("$('#mvSent').click()"); ok(f'{name}: Adresse geschickt merkt sich', p.js('U.moveSent()') is True)
    ok(f'{name}: Selbst-Update {"da" if u else "weg"}', bool(p.js('!!U')) == u)
    p.js(ZU + ";show('set')"); time.sleep(1); t = p.js("$('#settings').innerText")
    ok(f'{name}: Einstellungen passen', all((x in t) == u for x in ('Apps installieren', 'Über anderen Apps', 'Umzug in den Play Store', 'Jetzt nach Updates suchen')) and ('Über Google Play' in t) != u); p.js("document.querySelectorAll('.sec-t').forEach(e=>e.textContent=='Updates'&&e.scrollIntoView())"); time.sleep(1); bild(f'{name}-einstellungen')
    p.js("openSheet('Datenschutz',PRIVACY)"); time.sleep(1); bild(f'{name}-datenschutz'); ok(f'{name}: Datenschutztext passt', ('GitHub' in p.js("$('#sheet').innerText")) == u); p.js(ZU)
    n = f'{name}neu'; foto('DCIM/Camera', n, 50); neu += 1; p.js("show('home')")
    ok(f'{name}: neues Foto gesichert', sichern(p, vor['done'] + neu)); time.sleep(2); s = server(); print('Server', list(s))
    ok(f'{name}: Server vollständig, nichts doppelt', s.get(n + '.jpg') == lokal(n) and len(s) == 2 + neu and all(s[k] == v for k, v in s0.items())); bild(f'{name}-start'); p.ws.close()
    if u: p = start(); time.sleep(4); ok(f'{name}: zweiter Start ohne Hinweis', p.js(FENSTER) == ''); p.ws.close()

def protokoll(art, wert, tb):
    print(''.join(__import__('traceback').format_exception(art, wert, tb))); print('\n'.join([l for l in sh('logcat -d').splitlines() if re.search(A + '|FATAL', l)][-60:]))
sys.excepthook = protokoll
sh('logcat -c')
if weg == 'ueber-direkt':
    install('direkt'); pruefe('direkt', True); install('play'); pruefe('play', False, erster=False)
else:
    install('play'); pruefe('play', False)
r = sh(f'dumpsys package {A}').split('requested permissions:')[1].split('User 0')[0]
ok('play: keine Update-Berechtigungen', not re.search('REQUEST_INSTALL|SYSTEM_ALERT|FULL_SCREEN', r))
abst = [l for l in sh('logcat -d').splitlines() if 'FATAL EXCEPTION' in l or (A in l and 'AndroidRuntime' in l)]
ok('keine Abstürze', not abst); print('\n'.join(abst[:20]))
print('ERGEBNIS', 'alles in Ordnung' if not fehler else f'{len(fehler)} Fehler: ' + '; '.join(fehler)); sys.exit(bool(fehler))
