// Run with Node and playwright-core. Does not read a game, a profile or an engine cache.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const http = require('node:http');
const path = require('node:path');
const {chromium} = require('playwright-core');
const bridge = fs.readFileSync(path.join(__dirname, '../../src/main/resources/krkr/story-sync.js'));

// A one-entry table contains a (i32)->void function. The exported go() calls
// an indirect ()->void at slot 0 (wrong type) or slot 1 (out of bounds).
function fixture(kind) {
    if (kind === 'noise') return 'throw new TypeError("function signature mismatch")';
    const binary = Buffer.from('0061736d0100000001080260000060017f000303020100040401700001' +
        '07060102676f00010907010041000b01000a0c0202000b070041001100000b', 'hex');
    if (kind === 'table') binary[binary.length - 5] = 1;
    return 'new WebAssembly.Instance(new WebAssembly.Module(Uint8Array.of(' + binary.join(',') + '))).exports.go()';
}

async function test() {
    const traps = [];
    const server = http.createServer((req,res) => {
        const {pathname,searchParams} = new URL(req.url, 'http://localhost');
        if (pathname === '/state' && req.method === 'POST') {
            let body = '';
            req.on('data', chunk => body += chunk);
            req.on('end', () => {traps.push(body); res.writeHead(204).end();});
        } else if (pathname === '/') {
            res.writeHead(200, {'Content-Type':'text/html'}).end('<script src="story-sync.js"></script>');
        } else if (pathname === '/StorySync.tjs') {
            res.end('');
        } else if (pathname === '/story-sync.js') {
            res.writeHead(200, {'Content-Type':'text/javascript'}).end(bridge);
        } else if (pathname === '/index.js') {
            const code = fixture(searchParams.get('kind'));
            const body = searchParams.get('async') === 'true'
                ? 'self.onunhandledrejection=e=>{throw e.reason};Promise.resolve().then(()=>{'+code+'})'
                : code;
            res.writeHead(200, {'Content-Type':'text/javascript'}).end(body);
        } else res.writeHead(404).end();
    });
    await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
    let browser;
    try {
        browser = await chromium.launch({channel:process.env.BROWSER_CHANNEL || 'msedge',chromiumSandbox:true,headless:true});
        const page = await browser.newPage();
        for (const [source,kind,async] of [
            ['main','table',false], ['main','signature',true],
            ['worker','signature',false], ['worker','table',true],
            ['worker','noise',false], ['worker','noise',true],
            ['blob','signature',false], ['blob','noise',false]
        ]) {
            traps.length = 0;
            await page.goto('http://127.0.0.1:'+server.address().port+'/');
            await page.evaluate(async ({source,kind,async,code}) => {
                await WDStory.mount({open:()=>-1,registerOverlayFile(){}});
                window.observed = 0;
                const url = 'index.js?kind='+kind+'&async='+async;
                if (source === 'main') {
                    addEventListener('error',()=>observed++);
                    addEventListener('unhandledrejection',()=>observed++);
                    document.head.appendChild(Object.assign(document.createElement('script'),{src:url}));
                } else {
                    const script = source === 'blob' ? URL.createObjectURL(new Blob([code],{type:'text/javascript'})) : url;
                    const worker = new Worker(script,{name:'em-pthread'});
                    worker.onerror = event => {observed++; throw event;};
                }
            }, {source,kind,async,code:fixture(kind)});
            await page.waitForFunction(()=>window.observed>0, null, {timeout:5000});
            if (kind !== 'noise') {
                for (let i=0; i<60 && !traps.length; ++i) await page.waitForTimeout(25);
            }
            await page.waitForTimeout(160);
            const expectation = kind==='noise' ? [] : source==='blob' ? ['TRAP:signature::worker'] :
                ['TRAP:'+kind+':1@0x38:'+source];
            assert.deepEqual(traps,expectation);
            console.log('OK',source,kind,async?'async':'sync',traps);
        }
    } finally {
        if (browser) await browser.close();
        server.close();
        server.closeAllConnections();
    }
}
test().catch(error => {console.error(error);process.exitCode=1;});
