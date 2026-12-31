// Offline Web player test. All inputs are generated here. Needs Node.js, playwright-core and Edge.
'use strict';
const fs=require('node:fs'), path=require('node:path'), http=require('node:http');
const {chromium}=require('playwright-core');
const root=path.resolve(__dirname,'../..'), assets=path.join(root,'src/main/resources/krkr');
const JSZip=require(path.join(assets,'jszip.min.js'));
// Optional JAR argument runs the assets shipped to the client, including its JS/WASM pair.
const jar=process.argv.slice(2).find(arg=>arg!=='--timer');
const timer=process.argv.includes('--timer');

function bmp(width) {
  // A single row of 24-bit pixels, including BMP's 4-byte row alignment.
  const row=(width*3+3)&~3, b=Buffer.alloc(54+row,0);
  b.write('BM'); b.writeUInt32LE(b.length,2); b.writeUInt32LE(54,10);
  b.writeUInt32LE(40,14); b.writeUInt32LE(width,18); b.writeUInt32LE(1,22);
  b.writeUInt16LE(1,26); b.writeUInt16LE(24,28); b.writeUInt32LE(row,34);
  b.fill(123,54); return b;
}
async function makeGame(adapter) {
  const z=new JSZip(), bad=Buffer.from('unrecognized-format-test-input');
  const cases=[
    ['scenery.mtn',       3], // still exists
    ['CAPITAL.MTN',       8], // case-insensitive extension
    ['other.name.mtn',    6], // keep dots in the name
    ['real.mtn',          5], // a recognized image inside .mtn wins
    ['missing.mtn',      -1], // no source file, don't hide a missing storage
    ['noimage.mtn',      -1], // unrecognized with no companion
    ['notmotion.xyz',    -1], // other types retain the normal error
    ['broken.mtn',       -1], // recognized but damaged bitmap
    ['scenery.bmp',       3], // direct image
    ['scenery.mtn',       3]  // repeat after a cache hit
  ];
  for (const n of ['scenery.mtn','capital.mtn','other.name.mtn','noimage.mtn','notmotion.xyz']) z.file(n,bad);
  for (const [n,w] of Object.entries({'scenery.bmp':3,'capital.bmp':8,'real.mtn':5,'real.bmp':2,
      'missing.bmp':4,'notmotion.bmp':7,'broken.bmp':9,'other.name.bmp':6})) z.file(n,bmp(w));
  z.file('broken.mtn',bmp(2).subarray(0,23));
  const checks=cases.map(([n,w])=>'check("'+n+'",'+w+');').join('\n');
  const test=[
    'var testWindow = new Window();',
    'var testLayer = new Layer(testWindow, null);',
    'var count = 0, fail = "";',
    'function check(path, expected) {',
    '  var actual = -1;',
    '  try { testLayer.loadImages(path); actual = testLayer.imageWidth; } catch(e) { actual = -1; }',
    '  if(expected != actual) fail += path + "=" + actual + " wanted " + expected + " ";',
    '  count++;',
    '}',
    checks,
    'Scripts.execStorage("adapter.tjs");',
    'global.wdStoryPoll.enabled=false;',
    'Scripts.execStorage("restore-fixture.tjs");',
    'Scripts.execStorage("transitions.tjs");',
    'var transitions = transitionTestResult(testWindow,testLayer);',
    'System.inform("WD-LAYER:" + count + ":" + fail + "|" + restoreCount + ":" + restoreErrors + "|" + transitions);',
    timer?'Scripts.execStorage("clock.tjs");':''
  ].join('\n');
  z.file('startup.tjs',Buffer.from('\ufeff'+test,'utf16le'));
  z.file('adapter.tjs',Buffer.from('\ufeff'+adapter.toString('utf8'),'utf16le'));
  z.file('restore-fixture.tjs',Buffer.from('\ufeff'+fs.readFileSync(path.join(__dirname,'RestoreWait.tjs'),'utf8'),'utf16le'));
  z.file('transitions.tjs',Buffer.from('\ufeff'+fs.readFileSync(path.join(__dirname,'TransitionLifecycle.tjs'),'utf8'),'utf16le'));
  if(timer) z.file('clock.tjs',Buffer.from('\ufeff'+fs.readFileSync(path.join(__dirname,'PresentationTimer.tjs'),'utf8'),'utf16le'));
  return {archive:await z.generateAsync({type:'nodebuffer',compression:'STORE'}),count:cases.length};
}
async function test(){
  const files=jar?await JSZip.loadAsync(fs.readFileSync(jar),{checkCRC32:true}):null;
  async function asset(f) {
    if(files) return files.file('krkr/'+f).async('nodebuffer');
    if(f!=='index.wasm') return fs.readFileSync(path.join(assets,f));
    const version=fs.readFileSync(path.join(root,'build.gradle'),'utf8')
      .match(/^version\s*=\s*['"]([0-9A-Za-z._-]+)['"]/m)?.[1];
    const local=version && path.join(root,'libs',version,f);
    return fs.readFileSync(local && fs.existsSync(local) ? local : path.join(root,'libs',f));
  }
  const {archive,count}=await makeGame(await asset('StorySync.tjs'));
  const serve=new Map([['/index.wasm',['application/wasm',await asset('index.wasm')]],['/game.zip',['application/zip',archive]]]);
  for(const f of ['index.html','index.js','vlfs.js','story-sync.js','jszip.min.js','assets.zip'])
    serve.set('/'+f,[f.endsWith('.js')?'text/javascript':f.endsWith('.zip')?'application/zip':'text/html',await asset(f)]);
  let host;
  const server=http.createServer((q,r)=>{
    if(q.headers.host!==host || !['GET','HEAD'].includes(q.method)) return r.writeHead(403).end();
    const file=serve.get(q.url.split('?')[0]);
    if(!file)return r.writeHead(404).end();
    const [type,b]=file;
    let start=0,end=b.length-1;
    const range=/^bytes=(\d*)-(\d*)$/.exec(q.headers.range||'');
    if(range){
      if(!range[1])start=Math.max(0,b.length-Number(range[2]));
      else{start=Number(range[1]);if(range[2])end=Math.min(end,Number(range[2]));}
      if(start>end)return r.writeHead(416).end();
      r.setHeader('Content-Range','bytes '+start+'-'+end+'/'+b.length);
    }
    r.writeHead(range?206:200,{'Content-Type':type,'Content-Length':end-start+1,
      'Cross-Origin-Opener-Policy':'same-origin','Cross-Origin-Embedder-Policy':'require-corp',
      'Cross-Origin-Resource-Policy':'same-origin','Accept-Ranges':'bytes'});
    r.end(q.method==='HEAD'?undefined:b.subarray(start,end+1));
  });
  await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve));
  host='127.0.0.1:'+server.address().port;
  const origin='http://'+host;
  let browser;
  try {
    browser=await chromium.launch({channel:'msedge',headless:true,args:['--mute-audio']});
    const page=await browser.newPage({serviceWorkers:'block'});
    await page.route('**/*',route=>new URL(route.request().url()).origin===origin?route.continue():route.abort());
    let message;
    const result=new Promise(resolve=>{message=resolve;});
    let observed;
    const clock=new Promise(resolve=>{observed=resolve;});
    const receive=text=>{
      if(text.includes('WD-ISOLATION ')) observed(text);
      else if(text.includes('WD-LAYER:')) message(text);
      else { message(text); observed(text); }
    };
    page.on('console',m=>{if(/WD-LAYER:|WD-ISOLATION /.test(m.text()))receive(m.text());});
    page.on('dialog',async d=>{receive(d.message());await d.dismiss();});
    page.on('pageerror',e=>receive('page error '+e.message));
    await page.goto(origin+'/index.html?game=/game.zip&loadMode=lazy&fps=30',{waitUntil:'domcontentloaded'});
    const answer=await Promise.race([result,page.waitForTimeout(22000).then(()=>'(timeout)')]);
    const resultText=answer.trim().split('WD-LAYER:'+count+':').pop();
    const match=/^\|([1-9]\d*):\|112$/.exec(resultText);
    if(!answer.includes('WD-LAYER:'+count+':') || !match)
      throw Error('Player checks failed: '+answer.slice(0,460));
    console.log('Passed '+count+' layer checks, '+match[1]+' restore checks and 112 transition callbacks');
    if(timer){
      const notice=await Promise.race([clock,page.waitForTimeout(8500).then(()=>'(timer timeout)')]);
      const [wait,side,steps,fires,interval]=notice.split('WD-ISOLATION ').pop().trim().split(' ').map(Number);
      console.log('Conductor/ordinary (ms), steps, fires, unchanged interval:',wait,side,steps,fires,interval);
      if(!(wait>0&&wait<1600&&side>=2080&&side<4600&&steps>=2&&steps<=5&&fires===1&&interval===2100))
        throw Error('Timer isolation failed: '+notice.slice(0,250));
    }
  }finally{if(browser)await browser.close();server.closeAllConnections();server.close();}
}
test().catch(e=>{console.error(e);process.exitCode=1;});
