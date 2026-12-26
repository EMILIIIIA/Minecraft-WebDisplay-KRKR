// Run in tools/keyboard with Node.js after npm install. No source photos or game assets are inputs.
// Units below are sixteenths of a block. The player faces north along -Z.
const {createCanvas} = require('@napi-rs/canvas');
const fs = require('node:fs'), path = require('node:path');
const root = path.resolve(__dirname, '../../src/main/resources/assets/webdisplays');
const write = (file, data) => fs.writeFileSync(path.join(root, file), data);
const cap = createCanvas(1024, 512), deck = createCanvas(512, 256), digits = createCanvas(256, 32);
const ctx = cap.getContext('2d'), base = deck.getContext('2d');
const objects = [], keys = [];
const round = x => Math.round(x * 100000) / 100000;
const key = (label, x,z,w, color='ivory', sub='') => keys.push({label, x,z,w,color,sub});
const u=1.875, start=.65;
const rows=[3.57,5.62,7.56,9.50,11.44,13.38];
const pen=(row,unit,width,text,color='ivory',small='') =>
    key(text,start+unit*u+.06,rows[row],width*u-.12,color,small);
for (let n=0; n<=12; n++)
    key(n ? 'F'+n : 'Esc', .71+n*1.83+(n>0?.28:0)+(n>4?.28:0)+(n>8?.28:0),rows[0],1.71,n===0?'coral':n>=5&&n<=8?'blue':'ivory');
const shifted=['~','!','@','#','$','%','^','&','*','(',')','_','+'];
['\u0060','1','2','3','4','5','6','7','8','9','0','-','='].forEach((ch,i)=>pen(1,i,1,ch,'ivory',shifted[i]));
pen(1,13,2,'LEFT','blue');
pen(2,0,1.5,'Tab','blue');
[...'QWERTYUIOP'].forEach((c,i)=>pen(2,i+1.5,1,c));
pen(2,11.5,1,'[','ivory','{'); pen(2,12.5,1,']','ivory','}'); pen(2,13.5,1.5,'\\','ivory','|');
pen(3,0,1.75,'Caps','blue');
[...'ASDFGHJKL'].forEach((c,i)=>pen(3,i+1.75,1,c));
pen(3,10.75,1,';','ivory',':'); pen(3,11.75,1,"'",'ivory','"'); pen(3,12.75,2.25,'Enter','coral');
pen(4,0,2.25,'Shift','blue');
[...'ZXCVBNM'].forEach((c,i)=>pen(4,i+2.25,1,c));
[',','.','/'].forEach((c,i)=>pen(4,i+9.25,1,c,'ivory','<>?'[i]));
pen(4,12.25,1.75,'Shift','blue'); pen(4,14.34,1,'UP','blue');
['Del','Home','End','PgUp'].forEach((c,i)=>pen(i+1,15.34,1,c,'blue'));
['Ctrl','Win','Alt'].forEach((c,i)=>pen(5,i*1.25,1.25,c,'blue'));
pen(5,3.75,6.25,'Space','coral');
['Alt','Fn','Ctrl'].forEach((c,i)=>pen(5,i+10,1,c,'blue'));
['LEFT','DOWN','RIGHT'].forEach((c,i)=>pen(5,i+13.34,1,c,'blue'));

const palette = {
    ivory:['#fffef5','#f1eee0','#cecabc','#343e59','#e6e2d3'],
    blue: ['#345dd2','#2448b8','#102574','#f4fbff','#1b3894'],
    coral:['#ff6772','#e84459','#a22241','#fff8e9','#bf3048']
};
function gradient(c,x,y,X,Y,colors) {
    let g=c.createLinearGradient(x,y,X,Y);
    colors.forEach((v,i)=>g.addColorStop(i/(colors.length-1),v));
    return g;
}
function rounded(c,x,y,w,h,r,fill) {
    c.fillStyle=fill; c.beginPath(); c.roundRect(x,y,w,h,r); c.fill();
}
const rect=(c,x,y,w,h,fill)=>{c.fillStyle=fill; c.fillRect(x,y,w,h);};
rect(ctx,0,0,1024,512,'#e9e8db');
rect(base,0,0,512,256,'#e8e8dc');
// Diffused under-key lighting. Gaps and cutouts use continuous coordinates across the 2 block halves.
const frost=['#daebff','#f5fbff','#edf7ff','#ffffff','#e2efff'];
rect(base,0,0,512,208,gradient(base,0,190,512,16,frost));
for(const k of keys){
    const x=k.x*16, z=(k.z-3)*16;
    rounded(base,x-1,z-1,k.w*16+2,30.5,3,'#56648215');
    rounded(base,x,z,k.w*16,28.5,3,'#44659e3c');
}
// The last rows of the base texture are material swatches, away from the key bed.
const paints={
    shell:['#fffdf4','#ecebdd','#d0cfc3'], rim:['#fffef7','#fffdf2','#eeeede'],
    line:['#9aa4b8','#7c889f','#6b7690'], feet:['#293048','#202842','#161d36'],
    panel:['#2e467b','#213561','#0d1738'], lcd:['#0e1c3f','#0a1733','#101e41'],
    edge:['#4969ac','#3a5090','#304279'], red:['#fa5972','#ed4352','#c9324e'],
    bounce:['#adbdce','#d2dfe9','#aabccc'],
    ...Object.fromEntries(Object.entries(palette).flatMap(([id,cs])=>
       [[id,[cs[0],cs[1],cs[4]]],[id+'Base',[cs[4],cs[4],cs[2]]]]))
};
const materials={}; let sw=0;
for(const [name,colors] of Object.entries(paints)){
    const x=sw++*32;
    if(x+32>deck.width) throw new RangeError('Material atlas full at '+name);
    rect(base,x,216,32,40,gradient(base,x,221,x,251,colors));
    materials[name]=[x+4,221,x+28,251];
}
function printKey(k){
    const colors=palette[k.color], x=k.x*32,y=(k.z-3)*32,w=k.w*32,h=1.80*32;
    const c=ctx;
    c.save(); c.translate(x,y);
    rect(c,-1,-1,w+2,h+2,colors[2]);
    rounded(c,1,1,w-2,h-2,6,colors[0]);
    rounded(c,2.5,3,w-5,h-6,5,gradient(c,0,3,0,h-2,[colors[0],colors[1],colors[4]]));
    rounded(c,4.5,4,w-9,h-10,5,gradient(c,0,3,w*.32,h,[colors[1],colors[0],colors[1]]));
    c.fillStyle=c.strokeStyle=colors[3];
    c.textAlign='center';c.textBaseline='middle';c.lineJoin='round';c.lineCap='round';
    let l=k.label;
    if(l==='Space'){
        rounded(c,w/2-22,12,44,3,1.5,colors[3]);
    }else if(['UP','DOWN','LEFT','RIGHT'].includes(l)){
        c.save();c.translate(w/2,h/2);c.rotate({UP:-Math.PI/2,DOWN:Math.PI/2,LEFT:Math.PI,RIGHT:0}[l]);
        let r=w>72?19:10;
        c.lineWidth=3.4; c.beginPath();c.moveTo(-r,0);c.lineTo(r,0);c.lineTo(r-8,-8);c.moveTo(r,0);c.lineTo(r-8,8);c.stroke();c.restore();
    }else if(l==='Win'){
        for(const dx of [-10,1])for(const dy of [-10,1]) rect(c,w/2+dx,h/2+dy,9,9,colors[3]);
    }else{
        const large=l.length===1;
        const size=large?(k.sub?21:25):l==='Enter'?20:l.length>3&&w<64?15:w<64?17:19;
        c.font='bold '+size+'px "Segoe UI", "DejaVu Sans", sans-serif';
        c.fillText(l,w*.5-(k.sub?8:0),h*.46,w-12);
        if(k.sub){c.font='bold 15px "Segoe UI", "DejaVu Sans", sans-serif';c.fillText(k.sub,w*.5+10,h*.45);}
        if(['F','J'].includes(l))rounded(c,w/2-7,h-13,14,2.5,1,colors[2]);
    }
    c.restore();
}
keys.forEach(printKey);

// Clock atlas: each tile is a 16 by 32 cell, sampled by the world and item renderers.
const dc=digits.getContext('2d');
const mask=['abcdef','bc','abdeg','abcdg','bcfg','acdfg','acdefg','abc','abcdefg','abcdfg'];
const segments={a:[3,3,10,3],b:[12,5,3,10],c:[12,17,3,10],d:[3,26,10,3],e:[1,17,3,10],f:[1,5,3,10],g:[3,14.5,10,3]};
for(let i=0;i<10;i++)for(const s of mask[i]){
    const [x,y,w,h]=segments[s];rounded(dc,i*16+x,y,w,h,1,'#e1f7ff');
}
for(const y of [10,20])rounded(dc,166,y-1,4,4,1,'#d9f2ff');
for(let i=0;i<8;i++){
    dc.save();dc.translate(184,16);dc.rotate(Math.PI*i/4);
    rect(dc,-1,-8,2,3,'#ffca54');dc.restore();
}
rounded(dc,180,12,8,8,3,'#ffda70');
rounded(dc,194,9,13,14,6,'#c6d9ff');
dc.save();dc.globalCompositeOperation='destination-out'; rounded(dc,199,7,12,12,6,'#fff');dc.restore();
for (let i=0;i<3;i++) rounded(dc,209+i*5,20-i*4,4,4+i*4,1,'#c5eeff');
// Geometry and surface materials for a single board in the north-facing coordinate system.
function box(name,x,z,X,Z,y,Y,paint,top=paint,bottom=false){
    objects.push({name,x,z,X,Z,y,Y,paint,top,bottom});
}
for(const x of [1.28,27.80])for(const z of [3.8,14.48])box('rubber foot',x,z,x+2.92,z+1.03,0,.14,'feet',null,true);
function layer(name,inset,corner,y,Y,paint,top=paint,bottom=false) {
    const a=3+inset,b=16-inset,l=inset,r=32-inset;
    box(name,l,a+corner,r,b-corner,y,Y,paint,top,bottom);
    box(name,l+corner*.38,a+corner*.37,r-corner*.38,a+corner,y,Y,paint,top,bottom);
    box(name,l+corner*.38,b-corner,r-corner*.38,b-corner*.37,y,Y,paint,top,bottom);
    box(name,l+corner,a,r-corner,a+corner*.37,y,Y,paint,top,bottom);
    box(name,l+corner,b-corner*.37,r-corner,b,y,Y,paint,top,bottom);
}
layer('lower shell',.13,.44,.12,.36,'shell','shell',true);
layer('gasket',.075,.4,.36,.44,'line','line',true);
layer('upper shell',.025,.43,.44,.84,'shell','shell',true);
layer('rim',.085,.415,.84,.93,'rim','rim');
box('light diffuser',.53,3.4,31.48,15.33,.93,.954,'shell','deck');
box('upper bezel',25.58,3.51,31.41,5.40,.94,1.83,'blueBase','edge');
box('glass',25.68,3.60,31.31,5.31,1.83,1.91,'panel','lcd');
box('status',30.94,3.95,31.07,4.42,1.91,1.925,'red');
box('status',30.94,4.55,31.07,4.99,1.91,1.925,'edge');
for(const k of keys){
    const {x,z,w,label,color}=k, X=x+w, Z=z+1.80;
    const h=1.90 + (k.z===rows[0]?.08:k.z===rows[5]?.03:0);
    box(label+' skirt',x,z,X,Z,.955,h-.38,color+'Base','bounce');
    box(label,x+.078,z+.074,X-.078,Z-.095,h-.38,h,color,'cap');
}
const textures={base:'webdisplays:block/kb_base',caps:'webdisplays:block/kb_key',particle:'#base'};
function model(half){
    const els=[];
    for(const b of objects) {
        const {name,x,z,X,Z,y,Y,paint,top,bottom}=b;
        const l=Math.max(half==='right'?16:0,x),r=Math.min(half==='left'?16:32,X);
        if(r<=l)continue;
        function point(x,y,z){
            return (half==='item' ? [x/2,7.5+y/2,8+(z-9.5)/2] : [x-(half==='right'?16:0),y,z]).map(round);
        }
        function face(id){
            const isCap=id==='cap';
            const raw=isCap||id==='deck'?[l/2,z-3,r/2,Z-3]:materials[id].map((p,i)=>p/(i%2?16:32));
            if(raw.some(coord=>!Number.isFinite(coord)||coord<0||coord>16))
                throw new RangeError('UV outside sprite for '+name+' / '+id);
            const result={texture:isCap?'#caps':'#base',uv:raw.map(round)};
            // Reflected light on the narrow lip below each cap is dimmer than the diffuser.
            if(id==='deck')result.neoforge_data={block_light:13,sky_light:15,ambient_occlusion:false};
            if(id==='bounce')result.neoforge_data={block_light:9,sky_light:11,ambient_occlusion:false};
            return result;
        }
        const faces={north:face(paint),south:face(paint)};
        if(l===x)faces.west=face(paint);
        if(r===X)faces.east=face(paint);
        if(top)faces.up=face(top);
        if(bottom)faces.down=face(paint);
        els.push({name,from:point(l,y,z),to:point(r,Y,Z),faces});
    }
    return {textures,elements:els};
}
for(const half of ['left','right','item']){
    const m=model(half), target=half==='item'?'item/keyboard_body':'block/kb_'+half;
    write('models/'+target+'.json','{\n  "textures": '+JSON.stringify(textures)+',\n  "elements": [\n    '+m.elements.map(e=>JSON.stringify(e)).join(',\n    ')+'\n  ]\n}\n');
}
write('textures/block/kb_base.png',deck.toBuffer('image/png'));
write('textures/block/kb_key.png',cap.toBuffer('image/png'));
const thumb=createCanvas(128,128), tc=thumb.getContext('2d');
rounded(tc,0,39,128,55,3,'#bfc7d6');
rounded(tc,0,35,128,53,3,'#fbfaf1');
tc.drawImage(deck,0,0,512,208,2,37,124,49);
for (const k of keys)tc.drawImage(cap,k.x*32,(k.z-3)*32,k.w*32,57.6,k.x*4,35+(k.z-3)*4,k.w*4,7.2);
rounded(tc,103,37,23,7,1,'#17244a');
write('textures/item/kb_inv.png',thumb.toBuffer('image/png'));
write('textures/item/kb_clock.png',digits.toBuffer('image/png'));
console.log('Keyboard:',keys.length,'keys and',objects.length,'elements.');
