// Read-only checks on an isolated WD test world. Only state and hashes leave these directories.
const fs = require('node:fs');
const path = require('node:path');
const {gunzipSync} = require('node:zlib');
const {createHash} = require('node:crypto');
const assert = require('node:assert/strict');
const base = path.resolve(process.argv[2]);
const phase = Number(process.argv[3]);
const file = (...parts)=>path.join(base,...parts);
const txt = (...parts)=>fs.readFileSync(file(...parts),'utf8').trim();
const signal = key=>txt('signals',key);
const digest = buf=>createHash('sha256').update(buf).digest('hex');
function hashFile(filename) {
    const hash=createHash('sha256'), fd=fs.openSync(filename,'r'), buf=Buffer.alloc(1024*1024);
    try {
        for(let n;(n=fs.readSync(fd,buf))>0;) hash.update(buf.subarray(0,n));
        return hash.digest('hex');
    } finally {fs.closeSync(fd);}
}
function readNBT(compressed) {
    const raw=gunzipSync(compressed); let pos=0;
    function get(n) {
        assert(n>=0 && n<=raw.length-pos);
        const bytes=raw.subarray(pos,pos+n); pos+=n; return bytes;
    }
    const byte=()=>get(1).readUInt8();
    const int=()=>get(4).readInt32BE();
    const str=()=>get(get(2).readUInt16BE()).toString('utf8');
    function value(tag) {
        switch(tag) {
            case 1: return byte();
            case 2: return get(2).readInt16BE();
            case 3: return int();
            case 4: return get(8).readBigInt64BE().toString();
            case 5: return get(4).readFloatBE();
            case 6: return get(8).readDoubleBE();
            case 7: return get(int());
            case 8: return str();
            case 9: {
                const t=byte(), n=int();
                assert(n>=0 && n<=raw.length);
                return Array.from({length:n},()=>value(t));
            }
            case 10: {
                const fields=Object.create(null);
                for(let t;(t=byte())!==0;) fields[str()]=value(t);
                return fields;
            }
            case 11: return get(int()*4).toString('hex');
            case 12: return get(int()*8).toString('hex');
            default: throw new Error('Unknown NBT tag '+tag);
        }
    }
    assert.equal(byte(),10);str();
    const root=value(10);
    assert.equal(pos,raw.length);
    return root.data;
}
const roles=['host','server','guest'];
const packages={};
for(const role of roles) {
    const lib=file(role,'run','config','webdisplay-krkr');
    const files=fs.readdirSync(lib,{recursive:true});
    assert(!files.some(s=>s.endsWith('.part')));
    const games=files.filter(s=>s.endsWith('.zip'));
    assert.equal(games.length,1);
    const zip=path.join(lib,games[0]),st=fs.statSync(zip,{bigint:true});
    const mods=file(role,'run','mods');
    const jar=fs.readdirSync(mods).find(s=>s.startsWith('WebDisplay-KRKR')&&s.endsWith('.jar'));
    assert.deepEqual(fs.readdirSync(mods).filter(f=>f.endsWith('.jar')), [jar]);
    packages[role]={file:games[0],bytes:Number(st.size),sha256:hashFile(zip),
        fileId:st.dev+'/'+st.ino,webDisplay:hashFile(path.join(mods,jar))};
    assert.equal(st.size,BigInt(signal('length')));
    if(role!=='host')assert.equal(txt(role,'before-1.txt'),'');
}
for(const key of ['sha256','webDisplay']) assert.equal(new Set(roles.map(r=>packages[r][key])).size,1);
assert.equal(new Set(roles.map(r=>packages[r].fileId)).size,3);
if(!phase){console.log(JSON.stringify(packages,null,2));process.exit(0);}
const world=fs.readFileSync(file('server','run','dedicated-test','data','webdisplay_krkr_rooms.dat'));
const nbt=readNBT(world);
assert.equal(nbt.Rooms.length,1);
const {Bookmark,Hash,Key,State}=nbt.Rooms[0];
assert.equal(digest(Bookmark),Hash);
assert(Key.includes('/'+signal('wall')+'/SOUTH/')&&Key.endsWith('/'+packages.host.sha256));
const state=State.toString().split('\t');
const [storage,label,line,column,depth,mode,tag,auto,skip,dialogue,chart]=state;
assert.equal(state.length,11);
assert.equal(mode,'WAIT');assert(chart.endsWith('*001_01A'));
const actual='StoryState[storage='+storage+', label='+label+', line='+line+', column='+column+', depth='+depth+', mode='+mode+', tag='+tag+', auto='+auto+', skip='+skip+', dialogue='+dialogue+', chart='+chart+', choices=[]]';
// On an agreed idle page the server checkpoints after 30 ticks. Both
// phases 2 and 3 hold the next line long enough for a new checkpoint.
const stateSource=phase===1?'saved':phase===2?'next':'next-3';
assert.equal(actual,signal(stateSource+'.host'));
assert.equal(actual,signal(stateSource+'.guest'));
const before=phase>1?JSON.parse(txt('verified-'+(phase-1)+'.json')):null;
const suffix=phase>2?'-'+phase:'';
const serverLog=txt('server','phase-'+phase+'.log');
assert(/All dimensions are saved/.test(serverLog)&&serverLog.includes('BUILD SUCCESSFUL'));
const loaded=txt('server','run','wd-classes.log');
assert(loaded.includes('net.montoyo.wd.WebDisplays '));
assert(!/\] (com\.cinemamod\.mcef\.|org\.cef\.)/.test(loaded),'Browser classes loaded on the server');
for(const dir of ['mods/mcef-libraries','config/mcef','config/webdisplay-krkr/.runtime'])
    assert(!fs.existsSync(file('server','run',dir)), 'Unexpected server files in '+dir);
const proc=signal('boot-'+phase).split(' ');
assert.equal(proc[1],'127.0.0.1');
assert.equal(proc[2],signal('port'));
const clients={};
for(const role of ['host','guest']){
    const log=txt(role,'phase-'+phase+'.log');
    assert.equal(signal('pass-'+role+'-'+phase),'ok');
    const cleanExit=log.includes('BUILD SUCCESSFUL');
    assert(cleanExit,role+' must exit cleanly');
    const protocol=log.match(/PROTOCOL \{([^}]+)\}/)[1];
    const pid=Number(log.match(/joined WD\w+ pid=(\d+)/)[1]);
    if(phase===1) {
        const chunkCount=Math.ceil(packages.host.bytes/24576);
        assert(protocol.includes((role==='host'?'tx':'rx')+'-CHUNK='+chunkCount));
        const ms=Number(log.match(/durationMs=(\d+)/)[1]);
        const boss=[...log.matchAll(/boss .+? +(\d+)%/g)].map(m=>Number(m[1]));
        assert(boss.length>1 && Math.max(...boss)>=80);
        clients[role]={pid,cleanExit,protocol,ms,MiBps:Number((packages.host.bytes*1000/ms/1048576).toFixed(3)),boss};
    }else{
        assert(!/CHUNK|UPLOAD|DOWNLOAD/.test(protocol));
        const timing=log.match(/TIMING seq=(\d+) activeMs=(\d+) downloadAndBootMs=(\d+) tailMs=(\d+) actions=(\d+) bytes=(\d+)/).slice(1).map(Number);
        assert.equal(timing[4],0);assert.equal(timing[5],before.room.bookmarkBytes);
        assert.equal(signal('restored'+suffix+'.'+role),before.room.state);
        if(phase!==4) {
            assert.equal(signal('next'+suffix+'.host'),signal('next'+suffix+'.guest'));
            assert.notEqual(signal('next'+suffix+'.host'),before.room.state);
        }
        const clicked=Number(txt('host','phase-'+phase+'.log').match(/WD_TEST (\d+) click continue/)[1]);
        const caught=Number(log.match(/WD_TEST (\d+) TIMING/)[1]);
        assert(caught>=clicked && Math.abs(caught-clicked-timing[1])<5000);
        clients[role]={pid,cleanExit,protocol,clickToCaughtMs:caught-clicked,activeMs:timing[1],loadMs:timing[2],tailMs:timing[3],actions:timing[4],bookmarkBytes:timing[5]};
    }
}
const result={phase,packages,serverPid:Number(proc[0]),port:proc[2],wall:signal('wall-'+phase),clients,room:{
    worldId:nbt.World,worldDataHash:digest(world),worldDataBytes:world.length,keyHash:digest(Key),bookmarkHash:Hash,
    bookmarkBytes:Bookmark.length,state:actual}};
if(phase>1){
    assert.notEqual(before.serverPid,result.serverPid);
    assert.equal(before.wall,signal('existing'+suffix));
    assert.equal(before.room.worldId,nbt.World);
    if(phase===2 || phase===3) {
        assert.notEqual(before.room.bookmarkHash,Hash);
        assert.notEqual(before.room.state,actual);
        assert.equal(signal('next'+suffix+'.host'),actual);
        assert(serverLog.includes('KRKR saved room='));
    } else {
        assert.equal(before.room.bookmarkHash,Hash);
        assert.equal(before.room.state,actual);
    }
    if(phase===3) {
        assert.equal(signal('online-at-stop'),'2');
        assert.equal(before.next, signal('restored-3.host'));
        result.onlineWhenStopped=2;
        result.periodicSave=true;
    }
    assert.deepEqual(before.packages,packages);
    for(const role of ['host','guest'])assert.notEqual(before.clients[role].pid,clients[role].pid);
    result.restored=signal('restored'+suffix+'.host');
    if(phase!==4)result.next=signal('next'+suffix+'.host');
}
fs.writeFileSync(file('verified-'+phase+'.json'),JSON.stringify(result,null,2)+'\n');
console.log(JSON.stringify(result,null,2));
if(Object.values(clients).some(c=>!c.cleanExit))process.exitCode=2;
