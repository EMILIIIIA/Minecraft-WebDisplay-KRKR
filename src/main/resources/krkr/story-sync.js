// Kirikiroid2-Web local story port. Commands use fixed numeric parameters.
// Game script and dialogue stay in this VM.
(() => {
  'use strict';
  // ErrorEvent.error is often null after crossing a worker boundary. Extract
  // the frames in the VM that raised the trap, before Emscripten rethrows it.
  function trapData(error) {
    const kind=/table index is out of bounds/i.test(error.message)?'table':
        /function signature mismatch/i.test(error.message)?'signature':
        /unreachable/i.test(error.message)?'unreachable':'other';
    const frames=[];
    for(const m of String(error.stack||'').matchAll(/wasm-function\[(\d{1,8})\]:(0x[\da-fA-F]{1,12})\b/g)) {
      frames.push(m[1]+'@'+m[2]);
      if(frames.length===8)break;
    }
    return kind+':'+frames.join(',');
  }
  if(typeof window==='undefined') {
    let sent=false;
    function forward(error) {
      if(sent||!(error instanceof WebAssembly.RuntimeError))return;
      sent=true;
      self.postMessage({wdWasm:trapData(error)});
    }
    self.addEventListener('error',ev=>forward(ev.error));
    self.addEventListener('unhandledrejection',ev=>forward(ev.reason));
    // Classic pthread. Keep the same directory, query and original handlers.
    importScripts('index.js'+self.location.search);
    return;
  }
  // Install before the SDL and OpenAL contexts are created. Preserve the game's
  // own mixer levels by routing just the final connection through a master gain.
  // Keep the destination lookup weak. Volume updates should never be the
  // only reason an abandoned Web Audio graph remains alive.
  const masters = new WeakMap(), volumeGains = new Set();
  function refreshVolume() {
    for(const ref of volumeGains) {
      const gain=ref.deref();
      if(!gain || gain.context.state==='closed') volumeGains.delete(ref);
      else gain.gain.value=level;
    }
  }
  let level = Math.max(0,Math.min(100,Number(new URL(location.href).searchParams.get('wdVolume') ?? 100))) / 100;
  if (!Number.isFinite(level)) level=1;
  if (window.AudioNode && window.AudioDestinationNode) {
    const proto=AudioNode.prototype, link=proto.connect, unlink=proto.disconnect;
    proto.connect=function(dest,...ports) {
      if (!(dest instanceof AudioDestinationNode) || dest.context!==this.context) return link.call(this,dest,...ports);
      let master=masters.get(dest);
      if (!master) {
        master=this.context.createGain();
        master.gain.value=level;
        link.call(master,dest);
        masters.set(dest,master);
        refreshVolume();
        const ref=typeof WeakRef==='function'?new WeakRef(master):{deref:()=>master};
        volumeGains.add(ref);
        this.context.addEventListener('statechange',()=>{
          if (dest.context.state==='closed') {
            masters.delete(dest);
            volumeGains.delete(ref);
          }
        });
      }
      link.call(this,master,...ports);
      return dest;
    };
    proto.disconnect=function(...args) {
      if (args.length && masters.has(args[0])) args[0]=masters.get(args[0]);
      return unlink.apply(this,args);
    };
  }
  const utf16 = new TextDecoder('utf-16le');
  function wide(str) {
    const a = new Uint16Array(str.length + 1);
    a[0] = 0xfeff;
    for (let i=0; i<str.length; ++i) a[i+1]=str.charCodeAt(i);
    return new Uint8Array(a.buffer);
  }
  let epoch=0, mounted=false, latest=null, busy=false, revision=0;
  // KAG can leave a visual effect in lastTagName when a confirmation
  // closes over a click wait. Retain only an observed page/line stop, never
  // infer one from the effect itself. The key contains no plaintext dialogue.
  let heldStop=null;
  function stopTag(mode,tag,idle,key) {
    if(mode==='MENU' && (tag==='wd-dialog'||tag==='wd-transition'))return tag;
    if(idle && (tag==='p'||tag==='l'))heldStop={key,tag};
    else if(idle && (tag==='quake'||tag==='stopquake') && heldStop?.key===key)return heldStop.tag;
    else heldStop=null;
    return tag;
  }
  let acknowledged=0, queued=0, pendingSince=0, timeouts=0;
  async function deliver() {
    if (busy) return;
    busy=true;
    try {
      while (latest) {
        // Identity matters. A later heartbeat can carry identical text.
        const packet=latest;
        const abort=typeof AbortController==='function'?new AbortController():null;
        const timer=abort?setTimeout(()=>{timeouts++;abort.abort();},3500):null;
        pendingSince=Date.now();
        try {
          const headers=packet.rev?{'X-WD-Revision':String(packet.rev)}:undefined;
          const res=await fetch('state',{method:'POST',body:packet.body,headers,cache:'no-store',signal:abort?.signal});
          if (!res.ok) throw Error('Story port '+res.status);
          acknowledged=packet.rev;
          if (latest===packet) latest=null;
        } finally {
          if(timer!==null)clearTimeout(timer);
          pendingSince=0;
        }
      }
    } catch (e) {
      if (latest) setTimeout(deliver,500);
    } finally { busy=false; }
  }
  // KAGEnv may save the same TextStream with or without a thumbnail.
  // Reserve 0x0 for bare streams. Keep existing BMP room saves unchanged.
  function bareStream(bytes) {
    return bytes.length>=20 && bytes[1]===0xfe &&
      (bytes[0]===0xff || (bytes[0]===0xfe && bytes[2]===2 && bytes[3]===0xff && bytes[4]===0xfe));
  }
  function archive(bytes) {
    if(bytes && bytes.length<=1048572 && bareStream(bytes)){
      const data=new Uint8Array(4+bytes.length);
      data.set(bytes,4);
      return data;
    }
    if (!bytes || bytes.length<56) throw Error('Missing room bookmark');
    const v=new DataView(bytes.buffer,bytes.byteOffset,bytes.byteLength);
    const off=v.getUint32(2,true), w=v.getUint32(18,true), h=v.getUint32(22,true);
    if (v.getUint16(0,true)!==0x4d42||v.getUint16(28,true)!==24||
        w<1||h<1||w>2048||h>2048||off!==54+((w*3+3)&~3)*h||
        off>=bytes.length||bytes.length-off>1048572) throw Error('Unknown KAG bookmark');
    const data=new Uint8Array(4+bytes.length-off);
    const meta=new DataView(data.buffer);
    meta.setUint16(0,w,true);meta.setUint16(2,h,true);
    data.set(bytes.subarray(off),4);
    return data;
  }
  function expand(bytes) {
    if (bytes.length<6||bytes.length>1048576) throw Error('Invalid bookmark length');
    const meta=new DataView(bytes.buffer,bytes.byteOffset,bytes.byteLength);
    const w=meta.getUint16(0,true),h=meta.getUint16(2,true);
    if(w===0 && h===0 && bareStream(bytes.subarray(4)))return bytes.slice(4);
    if(w<1||h<1||w>2048||h>2048) throw Error('Invalid bookmark dimensions');
    const off=54+((w*3+3)&~3)*h;
    const raw=new Uint8Array(off+bytes.length-4),v=new DataView(raw.buffer);
    v.setUint16(0,0x4d42,true);v.setUint32(2,off,true);v.setUint32(10,54,true);
    v.setUint32(14,40,true);v.setUint32(18,w,true);v.setUint32(22,h,true);
    v.setUint16(26,1,true);v.setUint16(28,24,true);
    raw.set(bytes.subarray(4),off);
    return raw;
  }
  let hoverSerial=0;
  let active=0, canAdvance=false, movie=null, opening=true, skippedOpening='', inputTimer=0;
  function endOpening() {
    opening=false;
    skippedOpening='';
  }
  // The bookmark acknowledgement precedes the first live dialogue. Keep
  // this local permission separate from the file transfer and opening skip.
  let waitLoad=0, bootstrapPress=null;
  function endRestoreWait() {
    if (!waitLoad) return;
    waitLoad=0;
    window.VLFS.registerOverlayFile('/wd-restore-wait.txt',wide('0\n'));
  }
  function reply(id,body) {
    if(id!==active)return;
    endRestoreWait();
    active=0;
    fetch('room-'+id,{method:'POST',body,cache:'no-store'}).catch(()=>{});
  }
  // Keep diagnostics outside the coalescing story queue. Each marker is
  // timestamped here, before loopback delivery, so arrival order is immaterial.
  let action=null, order=0;
  let probeTimer;
  function pulse(a,source) {
    if(a!==action||a?.kind!=='jump'||fault)return;
    try {
      const now=Date.now(), memory=window.performance?.memory;
      const body=['WDPULSE',a.id,source,now,revision,queued,acknowledged,
        pendingSince?Math.max(0,now-pendingSince):0,timeouts,
        memory?.usedJSHeapSize||0,memory?.totalJSHeapSize||0].join(':');
      fetch('state',{method:'POST',body,cache:'no-store'}).catch(()=>{});
    } catch {}
  }
  function armProbe(a,index=0) {
    if(typeof window.setTimeout!=='function'||index>=3)return;
    probeTimer=window.setTimeout(()=>{
      if(a!==action||fault)return;
      pulse(a,'timer'+index);
      armProbe(a,index+1);
    },[500,2000,5500][index]);
  }
  function stamp(phase) {
    try {
      const a=action;
      if (!a) return;
      const body=['WDTRACE',a.kind,a.id,a.step,phase,++order,Date.now()].join(':');
      fetch('state',{method:'POST',body,cache:'no-store'}).catch(()=>{});
    } catch {}
  }
  function startTrace(kind,id,step) {
    if(probeTimer!==undefined)clearTimeout(probeTimer);
    action={kind,id,step,called:false,returned:false,sampled:false,seen:new Set()};
    stamp('request');
    if(kind==='jump')pulse(action,'start');
  }
  // Only the first occurrence matters. Discard unrelated/late observations.
  function observe(phase) {
    if (!action?.returned || action.seen.has(phase)) return;
    action.seen.add(phase);
    stamp(phase);
  }
  function mark(lines) {
    const [,kind,id,phase]=lines, a=action;
    if (!a||a.kind!==kind||String(a.id)!==id) return;
    if (phase==='call'&&!a.called) a.called=true;
    else if (a.kind==='jump'&&!a.called&&/^(compact|noCompact|compactError)$/.test(phase)&&!a.prepared) a.prepared=true;
    else if ((phase==='return'||phase==='threw')&&a.called&&!a.returned) a.returned=true;
    else if (phase==='poll'&&a.returned&&!a.polled) a.polled=true;
    else return;
    stamp(phase);
    if(kind==='jump'&&phase==='return')armProbe(a);
  }
  // A trapped WASM instance can no longer produce truthful heartbeats.
  let fault=false, reported=false;
  function reportTrap(data,source) {
    if(!mounted||reported)return;
    endRestoreWait();
    fault=true;
    reported=true;
    stamp('trap');
    latest={body:'TRAP:'+data+':'+source,rev:0};
    deliver();
  }
  function mainTrap(error) {
    if(error instanceof WebAssembly.RuntimeError)reportTrap(trapData(error),'main');
  }
  // Only wrap the bundled classic worker, never a blob or a different script.
  if(typeof window.Worker==='function')window.Worker=new Proxy(window.Worker,{
    construct(target,args,ctor) {
      if(args[1]?.name!=='em-pthread')return Reflect.construct(target,args,ctor);
      const url=new URL(args[0],document.baseURI);
      const engine=new URL('index.js',document.baseURI);
      const local=url.origin===engine.origin&&url.pathname===engine.pathname&&args[1].type!=='module';
      if(local)args[0]=new URL('story-sync.js'+url.search,engine);
      const thread=Reflect.construct(target,args,ctor);
      if(local)thread.addEventListener('message',ev=>{
        const data=ev.data?.wdWasm;
        if(typeof data==='string'&&data.length<=208&&
            /^(table|signature|unreachable|other):(?:\d{1,8}@0x[\da-fA-F]{1,12}(?:,\d{1,8}@0x[\da-fA-F]{1,12}){0,7})?$/.test(data))
          reportTrap(data,'worker');
      });
      thread.addEventListener('error',ev=>{
        if(!mounted||fault)return;
        if(ev.error instanceof WebAssembly.RuntimeError)return reportTrap(trapData(ev.error),'worker');
        if(!/^(?:Uncaught (?:\(in promise\) )?)?(?:WebAssembly\.)?RuntimeError: /.test(ev.message))return;
        // A forwarded message may still be queued. Stop heartbeats now and
        // retain the old category-only fallback if the worker has exited.
        fault=true;
        setTimeout(()=>reportTrap(trapData(ev),'worker'),local?50:0);
      });
      return thread;
    }
  });
  window.addEventListener('error',ev=>mainTrap(ev.error));
  window.addEventListener('unhandledrejection',ev=>mainTrap(ev.reason));
  // CEF can deliver GLFW input with an empty DOM code. SDL uses the
  // physical code for its key-state table, independently of text input.
  const special={
    32:['Space',32,' '],39:['Quote',222,"'"],44:['Comma',188,','],45:['Minus',189,'-'],
    46:['Period',190,'.'],47:['Slash',191,'/'],59:['Semicolon',186,';'],61:['Equal',187,'='],
    91:['BracketLeft',219,'['],92:['Backslash',220,'\\'],93:['BracketRight',221,']'],96:['Backquote',192,'`'],
    161:['IntlBackslash',226],162:['IntlRo',226],
    256:['Escape',27],257:['Enter',13],258:['Tab',9],259:['Backspace',8],260:['Insert',45],
    261:['Delete',46],262:['ArrowRight',39],263:['ArrowLeft',37],264:['ArrowDown',40],265:['ArrowUp',38],
    266:['PageUp',33],267:['PageDown',34],268:['Home',36],269:['End',35],280:['CapsLock',20],
    281:['ScrollLock',145],282:['NumLock',144],283:['PrintScreen',44],284:['Pause',19],
    330:['NumpadDecimal',110,'.'],331:['NumpadDivide',111,'/'],332:['NumpadMultiply',106,'*'],
    333:['NumpadSubtract',109,'-'],334:['NumpadAdd',107,'+'],335:['NumpadEnter',13,'Enter'],
    336:['NumpadEqual',187,'='],348:['ContextMenu',93]
  };
  function keyInfo(k) {
    if (k>=65 && k<=90) return ['Key'+String.fromCharCode(k),k,String.fromCharCode(k+32)];
    if (k>=48 && k<=57) return ['Digit'+(k-48),k,String(k-48)];
    if (k>=290 && k<=314) return ['F'+(k-289),112+k-290];
    if (k>=320 && k<=329) return ['Numpad'+(k-320),96+k-320,String(k-320)];
    if (k>=340 && k<=347) {
      const i=(k-340)%4, key=['Shift','Control','Alt','Meta'][i];
      return [key+(k>=344?'Right':'Left'),[16,17,18,k>=344?92:91][i],key];
    }
    return special[k];
  }
  const pressed=new Map();
  function physicalKey(k,down,mods,repeat) {
    const info=keyInfo(k);
    if (!info) return;
    const [code,num,key=code]=info;
    const location=k>=320&&k<=336?3:k>=340&&k<=347?(k>=344?2:1):0;
    const dispatch=()=> {
      const event=new KeyboardEvent(down?'keydown':'keyup',{
        key:(mods&1)&&k>=65&&k<=90?key.toUpperCase():key,code,location,keyCode:num,which:num,
        repeat:down&&repeat,shiftKey:!!(mods&1),ctrlKey:!!(mods&2),altKey:!!(mods&4),
        metaKey:!!(mods&8),bubbles:true,cancelable:true
      });
      (document.getElementById('canvas')||document).dispatchEvent(event);
    };
    const old=pressed.get(k);
    if (down) {
      // Finish any deferred release before reusing the same key.
      if (old?.up) { clearTimeout(old.timer); old.up(); }
      if (!old || old.up) pressed.set(k,{since:performance.now()});
      dispatch();
    } else if (old && !old.up) {
      // A network roundtrip may deliver both edges during the same SDL
      // poll. Give a short tap a frame, without stretching held chords.
      old.up=()=>{pressed.delete(k);dispatch();};
      const left=75-(performance.now()-old.since);
      if (left>0 && location!==1 && location!==2) old.timer=setTimeout(old.up,left);
      else old.up();
    }
  }
  // CEF input and executeJavaScript travel over separate queues. Arm first,
  // return the pre-click KAG sample, then wait for BOTH real browser edges.
  // An unrelated hover or another timer tick cannot complete the ticket.
  let pointer=null;
  function pointerStage(id,stage) {
    window.VLFS.registerOverlayFile('/wd-pointer.txt',wide(id+'\n'+stage+'\n'));
  }
  window.addEventListener('keydown',endRestoreWait,true);
  window.addEventListener('wheel',endRestoreWait,true);
  window.addEventListener('mousedown',event=>{
    if(event!==bootstrapPress) endRestoreWait();
    if(!pointer||fault||pointer.down||event.button!==pointer.button)return;
    pointer.down=true;
    window.WDStory.user(pointer.step);
  },true);
  window.addEventListener('mouseup',event=>{
    if(!pointer?.down||fault||event.button!==pointer.button)return;
    const pending=pointer;
    // Let the SDL event handler finish before publishing the release marker.
    setTimeout(()=>{
      if(pointer!==pending||fault)return;
      pointer=null;
      pointerStage(pending.id,2);
    },0);
  },true);
  // Local-only bootstrap for a pending cold load. Positions are ephemeral
  // hit tests in this instance's own canvas. No click enters the room log.
  let preparing=0, prepareStep=0;
  function prepareClick(id,fields) {
    if (!preparing || id!==preparing || id!==active || fault || pointer || fields.length!==5) return;
    const [step,x,y,w,h]=fields;
    if (!fields.every(Number.isSafeInteger) || step!==prepareStep+1 || step>2 || w<=0 || h<=0 ||
        w>16384 || h>16384 || x<0 || y<0 || x>=w || y>=h) return;
    prepareStep=step;
    setTimeout(()=>{
      if (id!==active || id!==preparing || prepareStep!==step || fault || pointer) return;
      const canvas=document.getElementById('canvas');
      if (!canvas) return;
      const box=canvas.getBoundingClientRect(), scale=Math.min(box.width/w,box.height/h);
      if (!(scale>0)) return;
      const clientX=Math.floor(box.left+box.width/2+(x-w/2)*scale);
      const clientY=Math.floor(box.top+box.height/2+(y-h/2)*scale);
      if (document.elementFromPoint(clientX,clientY)!==canvas) return;
      // This token is valid only during the local title bootstrap. Clear
      // it before waiting for Java to verify the loaded bookmark's cursor.
      if(waitLoad===id)window.VLFS.registerOverlayFile('/wd-restore-wait.txt',wide(-id+'\n'));
      for (const type of ['mousemove','mousedown','mouseup']) {
        const event=new MouseEvent(type,{clientX,clientY,button:0,
          buttons:type==='mousedown'?1:0,bubbles:true,cancelable:true,view:window});
        // Only our exact title initialization event belongs to this load.
        if(type==='mousedown')bootstrapPress=event;
        try { canvas.dispatchEvent(event); } finally { bootstrapPress=null; }
      }
      console.info('KRKR local story initialization',step);
    },0);
  }
  window.WDStory = {
    pulse(id) {
      if(action?.id===id)pulse(action,'client');
    },
    armPointer(id,step,button,x,y,width,height) {
      if(!mounted||fault||!Number.isSafeInteger(id)||id<=0||!Number.isSafeInteger(step)||step<0||
          ![0,1,2].includes(button))return;
      endRestoreWait();
      startTrace('pointer',id,step);
      pointer={id,step,button:[0,2,1][button],down:false};
      const point=[button,step,x,y,width,height];
      if (point.every(Number.isSafeInteger)&&width>0&&height>0&&x>=0&&y>=0&&x<width&&y<height)
        window.VLFS.registerOverlayFile('/wd-pointer.txt',wide([id,1,...point].join('\n')+'\n'));
      else pointerStage(id,1);
    },
    cancelPointer(id) {
      if(pointer?.id===id)pointer=null;
    },
    key:physicalKey,
    volume(percent) {
      if (!Number.isFinite(percent)) return;
      level=Math.max(0,Math.min(100,percent))/100;
      refreshVolume();
    },
    // One-shot local pulse. Only the native engine knows the final game
    // coordinates after viewport scaling and any letterboxing.
    hover(on) {
      if (!mounted || fault) return;
      window.VLFS.registerOverlayFile('/wd-hover.txt',wide((on?++hoverSerial:0)+'\n'));
    },
    user(seq) {
      if (!mounted || fault || !Number.isSafeInteger(seq) || seq<0) return;
      endRestoreWait();
      observe('input');
      const fs=window.VLFS;
      clearTimeout(inputTimer);
      fs.registerOverlayFile('/wd-last-input.txt',wide(seq+'\n'));
      fs.registerOverlayFile('/wd-user.txt',wide(seq+'\n'));
      if(seq) inputTimer=setTimeout(()=>fs.registerOverlayFile('/wd-user.txt',wide('0\n')),600);
    },
    calibrate(id,expected,jumpStep=0) {
      if(!mounted||fault||!Number.isSafeInteger(id)||id<=0||!Number.isSafeInteger(expected)||expected<0||
          !Number.isSafeInteger(jumpStep)||jumpStep<0)return;
      window.VLFS.registerOverlayFile('/wd-sync.txt',wide(id+'\n'+expected+'\n'+jumpStep+'\n'));
    },
    layout(token,page,w,h,width,height,x,y) {
      const values=[token,page,w,h,width,height,x,y];
      if (!mounted || fault || !values.every(Number.isSafeInteger) || token<=0 || page<=0 ||
          w<=0 || h<=0 || w>16384 || h>16384 || width<=0 || width>w || height<=0 || height>h/2 ||
          x<0 || y<0 || x+width>w+Math.floor(w/64) || y+height>h+Math.floor(h/64)) return;
      window.VLFS.registerOverlayFile('/wd-layout.txt',wide(values.join('\n')+'\n'));
    },
    restoreWait(id,allow) {
      if (!waitLoad || waitLoad!==id) return;
      if (!allow || fault || pointer || pressed.size) { endRestoreWait(); return; }
      if (active) return; // No permission during file transfer or title setup.
      window.VLFS.registerOverlayFile('/wd-restore-wait.txt',wide(id+'\n'));
    },
    async checkpoint(id,load,hot=false,prepare=false,watchWait=false,entry='') {
      if(!mounted||!Number.isSafeInteger(id)||id<=0)return;
      if(load)heldStop=null;
      endRestoreWait();
      if (load && !hot && watchWait && !fault && !pointer && !pressed.size) waitLoad=id;
      active=id;
      preparing=load&&!hot&&prepare?id:0;
      prepareStep=0;
      if(load) endOpening();
      try{
        const fs=window.VLFS;
        if(load){
          const r=await fetch('room-'+id,{cache:'no-store'});
          if(!r.ok)throw Error('No room bookmark');
          const bytes=expand(new Uint8Array(await r.arrayBuffer()));
          if(id!==active)return;
          if(hot||preparing){
            clearTimeout(inputTimer);
            fs.registerOverlayFile('/wd-last-input.txt',wide('0\n'));
            fs.registerOverlayFile('/wd-user.txt',wide('0\n'));
            fs.registerOverlayFile('/wd-advance.txt',wide('0\n0\n'));
            fs.registerOverlayFile('/wd-choice.txt',wide('0\n-1\n'));
          }
          fs.registerOverlayFile('/wd-room.ksd',bytes);
        }else fs.registerOverlayFile('/wd-room.ksd',new Uint8Array(0));
        const request=load?(hot?2:preparing?3:1):0;
        const prior=request===3 && waitLoad===id && /^(?:\d{1,5},){8}[A-Za-z0-9_-]{1,32}$/.test(entry)?entry+'\n':'';
        fs.registerOverlayFile('/wd-room.txt',wide(id+'\n'+request+'\n'+(waitLoad===id?'1\n':'')+prior));
      }catch(e){console.warn('KRKR checkpoint failed preparing',id,load);reply(id,new Uint8Array(0));}
    },
    finished(bytes) {
      const [id,code,...fields]=utf16.decode(bytes).trim().split(/\s+/).map(Number);
      if(!id||id!==active)return;
      if(code===3){prepareClick(id,fields);return;}
      if(preparing && waitLoad===id)window.VLFS.registerOverlayFile('/wd-restore-wait.txt',wide('0\n'));
      preparing=0;
      const fs=window.VLFS;
      try {
        if(code===1)reply(id,archive(fs._entries.get('/wd-room.ksd')?.data));
        else if(code!==2){
          console.warn('KRKR checkpoint failed at game API',id,code);
          reply(id,new Uint8Array(0));
        }
        else active=0;
      }catch(e){
        console.warn('KRKR checkpoint failed at adapter',id,fs._entries.get('/wd-room.ksd')?.data?.length,e.message);
        reply(id,new Uint8Array(0));
      }
      fs.registerOverlayFile('/wd-room.txt',wide('0\n0\n'));
      fs.registerOverlayFile('/wd-room.ksd',new Uint8Array(0));
    },

    async mount(fs) {
      if (mounted) return;
      const res=await fetch('StorySync.tjs');
      if (!res.ok) throw Error('Missing StorySync.tjs');
      let script=await res.text();
      // ScriptMgnIntf executes patch.tjs before the game. Preserve the
      // packaged patch byte for byte and run it in the same global context.
      const fd=fs.open('/patch.tjs',0);
      if (fd>=0) {
        let bytes;
        try { bytes=await fs.read(fd,fs._fds.get(fd).entry.size); }
        finally { fs.close(fd); }
        if (bytes.length) {
          fs.registerOverlayFile('/wd-original.tjs',bytes);
          script+='\nScripts.execStorage("file://./wd-original.tjs");\n';
        }
      }
      fs.registerOverlayFile('/patch.tjs',wide(script));
      fs.registerOverlayFile('/wd-choice.txt',wide('0\n-1\n'));
      fs.registerOverlayFile('/wd-user.txt',wide('0\n'));
      fs.registerOverlayFile('/wd-hover.txt',wide('0\n'));
      fs.registerOverlayFile('/wd-room.txt',wide('0\n0\n'));
      fs.registerOverlayFile('/wd-restore-wait.txt',wide('0\n'));
      fs.registerOverlayFile('/wd-sync.txt',wide('0\n0\n'));
      fs.registerOverlayFile('/wd-pointer.txt',wide('0\n0\n'));
      fs.registerOverlayFile('/wd-last-input.txt',wide('0\n'));
      fs.registerOverlayFile('/wd-advance.txt',wide('0\n0\n'));
      fs.registerOverlayFile('/wd-layout.txt',wide('0\n'));
      mounted=true;
    },
    skipMovie(line,pos,openingOnly=false) {
      if (!mounted || fault || !movie || movie.line!==line || movie.pos!==pos) return;
      // An automatic request is valid only on the stable sample that
      // authorized it. Explicit, cursor-checked player input is independent.
      if (openingOnly && (!opening || !movie.ready)) return;
      if (opening) {
        if (pointer || active || skippedOpening===movie.key) return;
        skippedOpening=movie.key;
      }
      window.wdControl(6,true);
      setTimeout(()=>window.wdControl(6,false),65);
    },
    jump(seq,scene,sample=0,compact=true) {
      if (!mounted || fault || !Number.isSafeInteger(seq) || seq<=0 || !Number.isSafeInteger(sample) || sample<0) return;
      startTrace('jump',seq,seq);
      window.VLFS.registerOverlayFile('/wd-advance.txt',wide(seq+'\n'+(scene?-2:-1)+'\n'+sample+'\n'+(compact?'':'keep\n')));
    },
    advance(seq,pages,cautious=false) {
      if(!mounted||fault||!Number.isSafeInteger(seq)||seq<=0||![1,2,5].includes(pages))return;
      if(!canAdvance) {
        window.wdControl(4,true);
        setTimeout(()=>window.wdControl(4,false),70);
        return;
      }
      window.VLFS.registerOverlayFile('/wd-advance.txt',wide(seq+'\n'+pages+'\n'+(cautious?1:0)+'\n'));
    },
    pick(index) {
      if (epoch>0 && Number.isInteger(index) && index>=0 && index<16)
        window.VLFS.registerOverlayFile('/wd-choice.txt',wide(epoch+'\n'+index+'\n'));
    },
    write(bytes) {
      if(fault)return;
      const lines=utf16.decode(bytes).replace(/\r/g,'').replace(/\n$/,'').split('\n');
      if(lines.length===4 && lines[0]==='WDWAIT'){
        if(waitLoad && Number(lines[1])===waitLoad && /^(wait|wt)$/.test(lines[2]) && lines[3]==='step')
          console.info('KRKR loaded bookmark wait',waitLoad,lines[2],lines[3]);
        return;
      }
      if (lines.length===4&&lines[0]==='WDTRACE') { mark(lines); return; }
      if (lines.length===4&&lines[0]==='WDACT') {
        const [,kind,id,event]=lines;
        if(action?.kind===kind&&String(action.id)===id&&
           /^(controls|hovered|bookload|booksave|probe|resume|page|voted|held|resumePoll|released|repoll|empty|selecting|reposted|poll8|poll32|conductorError|selectError|controlError|writeError)$/.test(event))observe(event);
        return;
      }
      if (lines.length<22) return;
      const [storage,label,line,pos,depth,mode,tag,auto,skip,dialogue,chart,branch,confirm,serial,quickId,quickMode,jumpCaps,probe,loaded,ticket,phase,jumpReceipt,...items]=lines;
      if (waitLoad && Number(loaded)===waitLoad && mode!=='RUN') endRestoreWait();
      let layout=mode==='WAIT' && items.length===1 && items[0].startsWith('@') ? items.pop().slice(1) : '';
      if(mode==='STOP' && items.length===1 && items[0].startsWith('@')){
        const hit=items.pop().slice(1);
        if(phase==='1' && /^(?:\d{1,5},){8}[A-Za-z0-9_-]{1,32}$/.test(hit))layout=hit;
      }
      const a=action;
      // Phase 1 only arms a click. A complete sample must be eligible for
      // the client receipt, even when the mouse-up hook was unavailable.
      if (a&&!a.sampled&&(a.kind==='jump'?Number(jumpReceipt)===a.id:
          Number(ticket)===a.id&&(phase==='2'||phase==='3'))) {
        a.sampled=true;
        stamp('sample');
      }
      if(a?.returned && a.kind==='pointer' && Number(ticket)===a.id) {
        if(mode==='MENU')observe(tag==='wd-dialog'?'dialog':tag==='wd-transition'?'transition':'menu');
        else if(mode==='WAIT')observe('waiting');
        else if(mode==='RUN')observe('running');
        else if(mode==='CHOICE')observe('choice');
        else if(mode==='BLOCK')observe('blocked');
      }
      if(opening && mode!=='RUN' && mode!=='INTRO') endOpening();
      const openingMark=mode==='RUN' && items.length===1 && items[0]==='@opening';
      movie=mode==='RUN' && /^(sysmovie|movie|playvideo|wm)$/i.test(tag) ? {
        line:Number(line),pos:Number(pos),key:[storage,label,line,pos,depth,tag].join('\t'),
        ready:openingMark && auto==='0' && skip==='0'
      } : null;
      if(!movie) skippedOpening='';
      if(openingMark){
        items.pop();
        if(movie) this.skipMovie(movie.line,movie.pos,true);
      }
      canAdvance=confirm==='1';
      epoch=mode==='CHOICE'?Number(branch):0;
      // Compare the rendered TJS character sequence, never canvas pixels.
      const rev=++revision;
      const submit=hash=>{
        if (rev!==revision||fault) return;
        const idle=mode==='WAIT' && dialogue!=='' && auto==='0' && skip==='0' && !items.length;
        const stop=stopTag(mode,tag,idle,idle?[storage,label,line,pos,depth,chart,hash,branch,loaded].join('\t'):'');
        queued=rev;
        latest={rev,body:[canAdvance?serial:'-1',quickId,quickMode,jumpCaps,probe,loaded,ticket,phase,jumpReceipt,layout].join(':')+'\n'+[storage,label,line,pos,depth,mode,stop,auto,skip,hash,chart,...items].join('\t')};
        deliver();
      };
      // The empty string always has the same SHA-256 digest. RUN and
      // choice receipts need no asynchronous turn to compute it.
      if(!dialogue)submit('e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855');
      else crypto.subtle.digest('SHA-256',new TextEncoder().encode(dialogue)).then(buf=>
        submit(Array.from(new Uint8Array(buf),n=>n.toString(16).padStart(2,'0')).join('')));
    }
  };
})();

// SDL's browser backend uses event.code and keyCode. Some CEF builds send an empty code for modifiers.
if(typeof window!=='undefined')window.wdControl = (index,down) => {
  const keys=[['ArrowUp',38],['ArrowLeft',37],['ArrowDown',40],['ArrowRight',39],['Enter',13],['Control',17],['Escape',27]];
  const [key,num]=keys[index], code=index===5?'ControlLeft':key;
  const target=document.getElementById('canvas')||document;
  const event=new KeyboardEvent(down?'keydown':'keyup',{key,code,location:index===5?1:0,
    keyCode:num,which:num,ctrlKey:down&&index===5,bubbles:true,cancelable:true});
  target.dispatchEvent(event);
};
