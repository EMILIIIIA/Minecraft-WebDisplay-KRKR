// Local adapter round trips. Synthetic data only. Run with node RoomStreams.cjs.
const assert = require('node:assert/strict');
const zlib = require('node:zlib');
const fs = { _entries:new Map(), open:()=>-1,
    registerOverlayFile(path,data){this._entries.set(path,{data});} };
let wire,lastState;
global.location = {href:'http://localhost/fixture/'};
const listeners={};
global.window = { VLFS:fs, addEventListener(type,cb){listeners[type]=cb;} };
global.fetch = async (url,opt={})=>{
    if(url==='StorySync.tjs')return {ok:true,text:async()=>''};
    if(url==='state'){lastState=opt.body;return {ok:true};}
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
    const keyEvents=[];
    window.wdControl=(key,down)=>keyEvents.push([key,down]);
    const stage=(mode,tag,tail=[],line=7,loaded=0)=>port.write(Buffer.from([
        'story.ks','*entry',line,4,0,mode,tag,0,0,'','',0,1,0,0,0,0,0,loaded,0,0,0,...tail
    ].join('\n')+'\n','utf16le'));
    stage('RUN','wait',['@opening']);
    assert.equal(keyEvents.length,0);
    // A cold load can see a movie before the KAG control accepts input.
    // An eager request cannot consume the single stationary opening action.
    stage('RUN','movie');
    port.skipMovie(7,4,true);
    assert.equal(keyEvents.length,0,'premature opening input');
    stage('RUN','movie',['@opening']);
    stage('RUN','movie',['@opening']);
    port.skipMovie(7,4,true);
    assert.deepEqual(keyEvents,[[6,true]]);
    await new Promise(resolve=>setTimeout(resolve,95));
    assert.deepEqual(keyEvents,[[6,true],[6,false]]);
    stage('STOP','s');
    stage('RUN','wm',['@opening'],9);
    assert.equal(keyEvents.length,2);
    port.skipMovie(9,4,true);
    port.skipMovie(10,4);
    assert.equal(keyEvents.length,2);
    port.skipMovie(9,4); // an explicit request still operates on a later movie
    await new Promise(resolve=>setTimeout(resolve,95));
    assert.deepEqual(keyEvents,[[6,true],[6,false],[6,true],[6,false]]);
    stage('WAIT','p',['@2,1600,900,960,211,314,669']);
    await new Promise(resolve=>setTimeout(resolve,10));
    assert.equal(lastState.split('\n')[1].split('\t').length,11);
    assert.equal(lastState.split('\n')[0].split(':').at(-1),'2,1600,900,960,211,314,669');
    const bounds=()=>Buffer.from(fs._entries.get('/wd-layout.txt').data).toString('utf16le').slice(1);
    const before=bounds();
    for(const invalid of [[0,2,1600,900,960,211,300,679],[1,0,1600,900,960,211,300,679],
       [1,2,1600,900,960,211,301,-2],[1,2,1600,900,960,211,301,884],[1,2,1600,900,960,211,301.5,679]]) {
        port.layout(...invalid);
        assert.equal(bounds(),before);
    }
    port.layout(7,14,1600,900,960,211,314,669);
    assert.equal(bounds(),'7\n14\n1600\n900\n960\n211\n314\n669\n');
    console.log('PASS: bounded geometry, stationary opening gate, no automatic skip after title, explicit movie input');
    async function stop(tag,changes={}) {
        const fields=['story.ks','*entry',7,4,0,'WAIT',tag,0,0,'line','',0,1,0,0,0,0,0,0,0,0,0];
        Object.assign(fields,changes);
        lastState=null;
        port.write(Buffer.from(fields.join('\n')+'\n','utf16le'));
        for(let i=0;i<100&&!lastState;i++)await new Promise(resolve=>setTimeout(resolve,4));
        assert.ok(lastState);
        return lastState.split('\n')[1].split('\t')[6];
    }
    assert.equal(await stop('quake'),'quake');
    for(const tag of ['p','l']){
        assert.equal(await stop(tag),tag);
        assert.equal(await stop('wd-dialog',{5:'MENU',9:''}),'wd-dialog');
        assert.equal(await stop('quake'),tag);
        assert.equal(await stop('stopquake'),tag);
        assert.equal(await stop('wait'),'wait');
        assert.equal(await stop('quake'),'quake');
    }
    for(const changed of [{0:'other.ks'},{1:'*other'},{2:8},{3:5},{4:1},{5:'RUN'},{7:1},
                          {8:1},{9:'different'},{9:''},{10:'route'},{11:1},{18:1}]){
        await stop('p');
        assert.equal(await stop('quake',changed),'quake');
    }
    await stop('p');
    assert.equal(await stop('select',{5:'CHOICE',9:''}),'select');
    assert.equal(await stop('quake'),'quake');
    console.log('PASS: click wait survives visual effects only on the same observed page');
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
    // The bookmark and its token are still live during initialization.
    const file=name=>Buffer.from(fs._entries.get('/wd-'+name+'.txt').data).toString('utf16le').slice(1);
    const events=[];
    const canvas={
        getBoundingClientRect:()=>({left:0,top:0,width:800,height:600}),
        dispatchEvent:e=>{
            listeners[e.type]?.(e);
            events.push([e.type,e.clientX,e.clientY,e.buttons]);
        }
    };
    global.document={getElementById:()=>canvas,elementFromPoint:()=>canvas};
    global.MouseEvent=class { constructor(type,props){this.type=type;Object.assign(this,props);} };
    const turn=()=>new Promise(resolve=>setTimeout(resolve,5));
    const request=(token,step,x=240,y=120)=>port.finished(
        Buffer.from([token,3,step,x,y,960,480].join('\n')+'\n','utf16le'));
    await save(raw[0]);
    await port.checkpoint(++id,true,false,true);
    assert.equal(file('room'),id+'\n3\n');
    request(id-1,1);
    request(id,2);
    request(id,1,960);
    request(id,1,-1);
    request(id,1,3.5);
    await turn();
    assert.equal(events.length,0);
    request(id,1);
    request(id,1);
    await turn();
    assert.deepEqual(events,[['mousemove',200,200,0],['mousedown',200,200,1],['mouseup',200,200,0]]);
    request(id,2);
    await turn();
    request(id,3);
    await turn();
    assert.equal(events.length,6);
    assert.deepEqual(Buffer.from(fs._entries.get('/wd-room.ksd').data),raw[0]);
    port.finished(Buffer.from(id+'\n2\n','utf16le'));
    await port.checkpoint(++id,true,false,true);
    request(id,1);
    await port.checkpoint(++id,true,true,true);
    assert.equal(file('room'),id+'\n2\n');
    request(id,1);
    await turn();
    assert.equal(events.length,6);
    port.finished(Buffer.from(id+'\n2\n','utf16le'));
    await port.checkpoint(++id,true,false,true);
    document.elementFromPoint=()=>null;
    request(id,1);
    await turn();
    assert.equal(events.length,6);
    port.finished(Buffer.from(id+'\n2\n','utf16le'));
    const permit=()=>file('restore-wait');
    const confirmLoad=()=>port.finished(Buffer.from(id+'\n2\n','utf16le'));
    const entry='80,20,640,360,40,10,90,24,new_game';
    for(const [hit,expected] of [[entry,entry+'\n'],[entry+"'",""],[entry+'\n1',''],['99,2','']]){
        await port.checkpoint(++id,true,false,true,true,hit);
        assert.equal(file('room'),id+'\n3\n1\n'+expected);
        confirmLoad();
    }
    for(const [hot,prepare,watch,kind] of [[true,false,true,2],[false,false,false,1],[false,true,false,3]]){
        await port.checkpoint(++id,true,hot,prepare,watch);
        assert.equal(file('room'),id+'\n'+kind+'\n');
        confirmLoad();
        port.restoreWait(id,true);
        assert.equal(permit(),'0\n');
    }
    document.elementFromPoint=()=>canvas;
    for(const prepare of [false,true]){
        await port.checkpoint(++id,true,false,prepare,true);
        assert.equal(file('room'),id+'\n'+(prepare?3:1)+'\n1\n');
        if(prepare){request(id,1);await turn();assert.equal(permit(),-id+'\n');}
        port.restoreWait(id,true);
        assert.equal(permit(),prepare?-id+'\n':'0\n');
        confirmLoad();
        assert.equal(permit(),'0\n');
        port.restoreWait(id-1,true);
        assert.equal(permit(),'0\n');
        port.restoreWait(id,true);
        assert.equal(permit(),id+'\n');
        stage('RUN','wt',[],7,id);
        assert.equal(permit(),id+'\n');
        stage('WAIT','p',[],7,id);
        port.restoreWait(id,true);
        assert.equal(permit(),'0\n');
    }
    for(const stop of [()=>port.user(5),()=>port.restoreWait(id,false),()=>listeners.keydown({}),
            ()=>listeners.mousedown({}),()=>listeners.wheel({}),()=>stage('CHOICE','s',[],7,id),
            ()=>stage('MENU','wd-dialog',[],7,id),()=>stage('TEXT','ch',[],7,id)]){
        await port.checkpoint(++id,true,false,false,true);
        confirmLoad();port.restoreWait(id,true);
        assert.equal(permit(),id+'\n');
        stop();port.restoreWait(id,true);
        assert.equal(permit(),'0\n');
    }
    await port.checkpoint(++id,true,false,false,true);
    confirmLoad();port.restoreWait(id,true);
    assert.equal(permit(),id+'\n');
    port.armPointer(1,5,0,30,80,900,704);
    assert.equal(permit(),'0\n');
    assert.equal(file('pointer'),'1\n1\n0\n5\n30\n80\n900\n704\n');
    port.armPointer(2,6,0,901,80,900,704);
    assert.equal(file('pointer'),'2\n1\n');
    console.log('PASS: KAG round trips, invalid inputs, guarded initialization, restore permits, cancellations and pointer arming');
})().catch(e=>{console.error(e);process.exitCode=1;});
