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
    packages[role]={file:games[0],bytes:Number(st.size),sha256:hashFile(zip),
        fileId:st.dev+'/'+st.ino,webDisplay:hashFile(path.join(mods,jar))};
    assert.equal(st.size,BigInt(fs.statSync(file("host","run","config","webdisplay-krkr","少女领域","data.xp3")).size+fs.statSync(file("host","run","config","webdisplay-krkr","少女领域","patch.tjs")).size+208));
    if(role!=='host')assert.equal(txt(role,'before-1.txt'),'');
}
for(const key of ['sha256','webDisplay']) assert.equal(new Set(roles.map(r=>packages[r][key])).size,1);
assert.equal(new Set(roles.map(r=>packages[r].fileId)).size,3);

const result={phase,packages,transfer:{},room:[],logs:{},states:{}};
for(const role of ['host','guest']){
    const log=txt(role,'phase-1.log');
    const match=log.match(/complete ([a-f0-9]{64}).*?bytes=(\d+) durationMs=(\d+)/);
    assert(match,'missing verification event '+role);
    const [_,sha,len,ms]=match;
    assert.equal(sha,packages[role].sha256);assert.equal(Number(len),packages[role].bytes);
    result.transfer[role]={bytes:+len,ms:+ms,MiBps:+(Number(len)*1000/Number(ms)/1048576).toFixed(3),
        boss:[...log.matchAll(/boss .+? +(\d+)%/g)].map(x=>Number(x[1]))};
    assert(result.transfer[role].boss.includes(90));
}
const nbtPath=file('server','run','dedicated-test','data','webdisplay_krkr_rooms.dat');
if(fs.existsSync(nbtPath)){
  const nbt=readNBT(fs.readFileSync(nbtPath));result.worldId=nbt.World;
  for(const {Bookmark,Hash,Key,State} of nbt.Rooms){
    assert.equal(digest(Bookmark),Hash);
    assert(Key.includes('/'+signal('wall')+'/SOUTH/')&&Key.endsWith('/'+packages.host.sha256));
    const [storage,label,line,column,depth,mode,tag,auto,skip,dialogue,chart,...buttons]=State.toString().split('\t');
    result.room.push({bookmarkBytes:Bookmark.length,bookmarkHash:Hash,keyHash:digest(Key),storage,label,line,column,depth,mode,tag,auto,skip,dialogue,chart,buttons:buttons.length/3});
  }
}
for(const k of fs.readdirSync(file("signals"))){
    if(!k.startsWith("state-"+phase+"-"))continue;
    result.states[k]=signal(k);
}
for(const role of roles){
  const log=txt(role,'phase-'+phase+'.log');
  result.logs[role]=log.split(/\r?\n/).filter(l=>l.includes("WD_TEST")&&/ (command |PROTOCOL|READY |VM |TIMING|space\/|joined WD|online-at-stop|halt-|boot-|outside-|returned-|wall-|capture|protocol (?:SYNC|APPLY|START|INPUT|KEY|LEAVE)|remote |focus )/.test(l)
    ||/KRKR (?:saved room|sync room|local restore)|All dimensions are saved|BUILD SUCCESSFUL|BUILD FAILED/.test(l));
}
fs.writeFileSync(file('audit-'+phase+'.json'),JSON.stringify(result,null,2)+'\n');
console.log(JSON.stringify({transfer:result.transfer,room:result.room,browserEvents:result.logs.host.length}));
