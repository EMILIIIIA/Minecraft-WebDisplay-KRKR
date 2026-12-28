// Local adapter round trips. Synthetic data only. Run with node RoomStreams.cjs.
const assert = require('node:assert/strict');
const zlib = require('node:zlib');
const fs = { _entries:new Map(), open:()=>-1,
    registerOverlayFile(path,data){this._entries.set(path,{data});} };
let wire;
global.location = {href:'http://localhost/fixture/'};
global.window = { VLFS:fs, addEventListener(){} };
global.fetch = async (url,opt={})=>{
    if(url==='StorySync.tjs')return {ok:true,text:async()=>''};
    assert.match(url,/^room-\d+$/);
    if(opt.method==='POST')wire=Buffer.from(opt.body);
    else return {ok:true,arrayBuffer:async()=>Uint8Array.from(wire).buffer};
};
require('../../src/main/resources/krkr/story-sync.js');
const port=window.WDStory;
const text=Buffer.from('(const) %["message" => "room"]','utf16le');
const zip=zlib.deflateSync(text);
const header=Buffer.alloc(21);
header.set([254,254,2,255,254]);
header.writeBigUInt64LE(BigInt(zip.length),5);
header.writeBigUInt64LE(BigInt(text.length),13);
const raw=[Buffer.concat([Buffer.from([255,254]),text]),Buffer.concat([header,zip])];
const thumb=Buffer.alloc(54+12*2);
thumb.write('BM');
thumb.writeUInt32LE(thumb.length,2);
thumb.writeUInt32LE(54,10);
thumb.writeUInt32LE(40,14);
thumb.writeUInt32LE(3,18);
thumb.writeUInt32LE(2,22);
thumb.writeUInt16LE(1,26);
thumb.writeUInt16LE(24,28);
let id=0;
async function save(input) {
    wire=null;
    await port.checkpoint(++id,false);
    fs.registerOverlayFile('/wd-room.ksd',input);
    port.finished(Buffer.from(id+'\n1\n','utf16le'));
}
(async()=>{
    await port.mount(fs);
    for(const payload of raw)for(const bmp of [true,false]){
        const source=bmp?Buffer.concat([thumb,payload]):payload;
        await save(source);
        assert.deepEqual(wire.subarray(4),payload);
        assert.equal(wire.readUInt16LE(0),bmp?3:0);
        assert.equal(wire.readUInt16LE(2),bmp?2:0);
        await port.checkpoint(++id,true);
        assert.deepEqual(Buffer.from(fs._entries.get('/wd-room.ksd').data),source);
        port.finished(Buffer.from(id+'\n2\n','utf16le'));
    }
    for(const bad of [Buffer.alloc(0),Buffer.alloc(64),thumb,Buffer.concat([raw[0],Buffer.alloc(1048576)])]){
        await save(bad);
        assert.equal(wire.length,0);
    }
    console.log('PASS: four KAG round trips and four invalid inputs');
})().catch(e=>{console.error(e);process.exitCode=1;});
