import asyncio, json, sys
from playwright.async_api import async_playwright
MOCK = """
window.__calls=[];
const st={running:false,total:0,done:0,failed:0,bytes:0,cur:'',curSize:0,curDone:0,phase:'',lastOk:Date.now()-3600e3,lastMsg:'12 Dateien gesichert',wifi:true,charging:true,doneTotal:798};
window.N={version:()=>'1.0',deviceInfo:()=>'Android 16 (API 36) · Samsung Test',updatedTo:()=>'',
 cfg:()=>JSON.stringify({host:'192.168.1.20',share:'Fotos',base:'Fotos/SM-S918B',user:'chris',pass:'x',auto:true,charge:true,initial:true,configured:true}),
 setCfg:j=>__calls.push(['setCfg',j]),test:j=>{setTimeout(()=>onTest(true,'Verbunden. Anmeldung, Freigabe und Zielordner funktionieren.'),200)},
 perms:()=>JSON.stringify({media:true,notif:true,overlay:false,install:true}),askAll:()=>__calls.push('askAll'),
 status:()=>JSON.stringify(st),scan:()=>setTimeout(()=>onScan({pending:41,bytes:312e6}),50),
 startBackup:()=>{st.running=true;st.total=41;st.done=7;st.phase='sichere';st.cur='IMG_20261201_184455.jpg';st.curSize=4e6;st.curDone=1.5e6;st.bytes=52e6;setTimeout(onProgress,100);return 'ok'},
 stopBackup:()=>{},folders:()=>JSON.stringify([{id:'1',name:'Camera',n:412,on:true},{id:'2',name:'Screenshots',n:96,on:false},{id:'3',name:'WhatsApp Images',n:230,on:true}]),
 setFolder:()=>{},cleanPrep:d=>setTimeout(()=>onCleanPrep({count:388,bytes:2.1e9}),60),cleanRun:d=>{},log:()=>JSON.stringify([[Date.now(),'12 Dateien gesichert (48 MB)']]),clearLog:()=>{},resetDone:()=>{},
 canOverlay:()=>false,canInstall:()=>true,allowOverlay:()=>{},allowInstall:()=>{},openUrl:()=>{},share:()=>{},installUpdate:()=>{}};
"""
async def main():
    async with async_playwright() as p:
        b = await p.chromium.launch()
        pg = await b.new_page(viewport={'width':390,'height':800}, device_scale_factor=2)
        errs=[]
        pg.on('pageerror', lambda e: errs.append(str(e)))
        pg.on('console', lambda m: errs.append('console:'+m.text) if m.type=='error' else None)
        await pg.add_init_script(MOCK)
        await pg.goto('file:///home/claude/work/sicherwerk/assets/index.html')
        await pg.wait_for_timeout(500); await pg.screenshot(path='build/shots/0splash.png')
        await pg.wait_for_timeout(1500); await pg.screenshot(path='build/shots/1intro.png')
        for i in range(10):
            if await pg.is_hidden('#news'): break
            await pg.click('#newsNext'); await pg.wait_for_timeout(350)
        await pg.wait_for_timeout(300); await pg.screenshot(path='build/shots/2perm.png')
        if await pg.locator('#permGo').count(): await pg.click('#permGo')
        await pg.evaluate("document.querySelector('#sheet').hidden=true")
        await pg.screenshot(path='build/shots/3home.png')
        await pg.click('#goBtn'); await pg.wait_for_timeout(500)
        await pg.evaluate("document.querySelector('#sheet').hidden=true")
        await pg.screenshot(path='build/shots/4running.png')
        for v in ['fold','clean','set']:
            await pg.click(f'#nav [data-v={v}]'); await pg.wait_for_timeout(400)
            await pg.screenshot(path=f'build/shots/5{v}.png')
        await pg.evaluate("document.querySelector('#v-set').scrollTo(0,9999)"); await pg.wait_for_timeout(200)
        await pg.screenshot(path='build/shots/6set2.png')
        await pg.click('#nav [data-v=fb]'); await pg.wait_for_timeout(300); await pg.screenshot(path='build/shots/7fb.png')
        print('calls', await pg.evaluate('__calls'))
        print('errors', errs)
        await b.close()
asyncio.run(main())
