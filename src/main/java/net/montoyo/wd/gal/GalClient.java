package net.montoyo.wd.gal;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.montoyo.wd.compat.ScreenSpace;
import net.montoyo.wd.entity.ScreenBlockEntity;
import net.montoyo.wd.entity.ScreenData;
import net.montoyo.wd.utilities.browser.WDClientBrowser;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;

import static net.montoyo.wd.gal.GalPacket.Op.*;

@EventBusSubscriber(modid="webdisplays",value= Dist.CLIENT)
public final class GalClient {
    private GalClient(){}
    static final Set<String> resumable=new HashSet<>();
    static final Map<String,GalLibrary.Game> local=new LinkedHashMap<>(), server=new LinkedHashMap<>();
    static final Map<Long,Slot> slots=new LinkedHashMap<>();
    private static final Map<ScreenData,String> urls=new IdentityHashMap<>();
    private static final int[] KEYS={265,263,264,262,257,341};
    private static CompletableFuture<List<GalLibrary.Game>> scan;
    private static GalPacket listing;
    private static GalTransfer file;
    private static GalPacket pending;
    private static long request=System.nanoTime();
    static int generation;
    static String status="";
    private static boolean indexed,serverDone;
    private static final Minecraft MC=Minecraft.getInstance();

    public static String url(ScreenData data){return urls.get(data);}
    static boolean transferring(){return file!=null||pending!=null;}
    static boolean loading(){return scan!=null||!serverDone;}
    static void hint(String msg){
        if(MC.player!=null)MC.player.displayClientMessage(Component.literal("[WebDisplay-KRKR] "+msg),true);
    }
    static void notice(String msg){
        status=msg;
        if(MC.player!=null)MC.player.displayClientMessage(Component.literal("[WebDisplay-KRKR] "+msg),false);
    }
    // Keep local filesystem details on this client, including for non-owner viewers.
    static Component engineHelp() {
        var file=GalRuntime.cacheFile(GalLibrary.directory()).toAbsolutePath().normalize();
        var help=Component.literal("[WebDisplay-KRKR] 请手动下载 index.wasm");
        for(var source:GalRuntime.Source.values()){
            var url=source.url.toString();
            help.append("\n"+source.label+"  ").append(Component.literal(url).withStyle(style->style
                    .withColor(ChatFormatting.AQUA).withUnderlined(true)
                    .withClickEvent(new ClickEvent(ClickEvent.Action.OPEN_URL,url))));
        }
        help.append("\n保存为  ").append(Component.literal(file.toString()).withStyle(ChatFormatting.YELLOW));
        help.append(" ").append(Component.literal("[复制目录]").withStyle(style->style
                .withColor(ChatFormatting.GREEN).withUnderlined(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD,file.getParent().toString()))));
        return help.append("\n保存后打开 Gal → 恢复 → 仅重连我，重新校验。");
    }

    private static void refresh(){
        if(scan==null) scan=CompletableFuture.supplyAsync(()->{
            try{return GalLibrary.scan();}catch(IOException e){throw new CompletionException(e);}
        },GalLibrary.IO);
    }
    static void list(GalPacket target){
        listing=new GalPacket(LIST,target.pos(),target.face(),++request,0,"");
        status="";server.clear();resumable.clear();serverDone=false;generation++;
        refresh();listing.send();
    }
    static void upload(GalPacket target,GalLibrary.Game game){
        if(transferring())return;
        GalPacket msg=new GalPacket(UPLOAD,target.pos(),target.face(),++request,0,game.wire());
        try{
            file=new GalTransfer(msg,game,true,GalPacket::send);
            status="正在上传 "+game.label();generation++;
            msg.send();
        }catch(IOException e){notice("无法读取上传文件");}
    }
    static void cancel(){
        var msg=file!=null?file.header:pending;
        if(msg!=null){
            msg.with(CANCEL,0,"").send();
            var slot=slots.get(msg.id());if(slot!=null){slot.failed=true;slot.offer.with(READY,0,"").send();}
        }
        resetTransfer();
        status="已取消传输";
    }
    private static void resetTransfer(){
        if(file!=null)file.close();
        file=null;pending=null;generation++;
    }
    static Slot find(GalPacket msg){
        for(var s:slots.values())if(s.offer.pos().equals(msg.pos())&&s.offer.face()==msg.face())return s;
        return null;
    }
    public static void receive(GalPacket p){
        if(MC.level==null||MC.player==null)return;
        Slot slot=slots.get(p.id());
        try{
            switch(p.op()){
                case ENTRY,END -> {
                    if(listing==null||listing.id()!=p.id())return;
                    if(p.op()==END)serverDone=true;
                    else{var g=GalLibrary.Game.parse(p.text());server.put(g.sha(),g);if(p.value()==1)resumable.add(g.sha());}
                    generation++;
                }
                case DOWNLOAD -> {
                    if(pending==null||pending.id()!=p.id()||slot==null||!p.text().equals(slot.game.wire()))return;
                    file=new GalTransfer(p,slot.game,false,GalPacket::send);
                    pending=null;file.request();
                }
                case ACK,CHUNK -> { if(file!=null&&file.matches(p))file.accept(p); }
                case COMPLETE -> {
                    if(file==null||!file.matches(p)||file.header.op()!=UPLOAD)return;
                    var g=GalLibrary.Game.parse(p.text());
                    if(!file.game.sha().equals(g.sha()))throw new IOException("上传校验失败");
                    server.put(g.sha(),g);
                    resetTransfer();notice("上传完成，服务器 SHA-256 校验通过 · "+g.label());
                }
                case INFO -> notice(p.text());
                case HISTORY -> {
                    if(slot!=null){
                        String[] fields=p.text().split(" ",3);
                        if(fields.length==3&&fields[0].matches("[0-9]{1,19}")){
                            long time=Long.parseLong(fields[1]);
                            String date=time<=0?"旧版":java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")
                                    .withZone(java.time.ZoneId.systemDefault()).format(java.time.Instant.ofEpochMilli(time));
                            slot.history.put(fields[0],date+"  "+fields[2]);
                            generation++;
                        }
                    }
                }
                case ERROR -> {
                    if((file!=null&&file.matches(p))||(pending!=null&&pending.id()==p.id()))resetTransfer();
                    if(slot!=null)slot.failed=true;
                    if(listing!=null&&p.id()==listing.id())serverDone=true;
                    notice(p.text());
                }
                case ENTER -> {
                    var old=find(p);
                    if(old!=null){slots.remove(old.offer.id());old.close(false);}
                    var next=new Slot(p);
                    slots.put(p.id(),next);
                    if(!indexed||!local.containsKey(next.game.sha()))refresh();
                    generation++;
                }
                case LEAVE -> {
                    if(slot!=null){slots.remove(p.id());slot.close(true);}
                    if(file!=null&&file.matches(p)||pending!=null&&pending.id()==p.id())resetTransfer();
                    generation++;
                }
                default -> {if(slot!=null)slot.input(p);}
            }
        }catch(IOException|IllegalArgumentException e){
            if(file!=null||pending!=null)cancel();
            notice("传输失败 · "+e.getMessage());
        }
    }

    static final class Slot implements WDClientBrowser.GameInput {
        final GalPacket offer;
        final GalLibrary.Game game;
        ScreenData data;
        GalWeb web;
        CompletableFuture<java.nio.file.Path> engine;
        boolean engineUnavailable;
        WDClientBrowser browser;
        boolean failed;
        double distance;
        int step, heartbeat, quiet, age, incarnation;
        int missingFace, waitingView;
        String failedStage="none";
        boolean dirty,tracking,canAdvance,cautious;
        int waitForControl,controlTicks,silentTicks,stuck;
        final RecoveryBudget budget=new RecoveryBudget();
        final Map<String,String> history=new LinkedHashMap<>();
        int lastFailure=-1,lastReason;
        String lastMode="none",lastDigest="",trap="";
        void queryHistory(){history.clear();offer.with(HISTORY,0,"").send();}
        void report(){
            var text="WebDisplay-KRKR 2.5.2 / 11\ngameSha256="+game.sha()+"\nreasonCode="+lastReason+
                    "\nwasm="+trap+"\nlaunchStage="+stage()+"\nfailedStage="+failedStage+
                    "\nfailedStep="+lastFailure+"\nlastMode="+lastMode+"\nlastDialogueSha256="+lastDigest+
                    "\nstep="+step+"\nstate="+(state==null?"none":state.mode())+"\nsilentTicks="+silentTicks+"\n";
            try{
                var dir=MC.gameDirectory.toPath().resolve("logs/webdisplay-krkr");
                java.nio.file.Files.createDirectories(dir);
                var path=dir.resolve("report-"+System.currentTimeMillis()+".txt");
                java.nio.file.Files.writeString(path,text,java.nio.file.StandardOpenOption.CREATE_NEW);
                notice("诊断已保存到 logs/webdisplay-krkr/"+path.getFileName());
            }catch(IOException e){notice("诊断文件写入失败");}
        }
        private int lastShortcut;
        int jumpCaps;
        void quick(int action){
            if(browser==null||failed||incoming!=null||state==null){hint("正在加载或恢复，请稍候");return;}
            offer.with(QUICK,0,Integer.toString(action)).send();
        }
        void remote(GalAction key){
            if(browser!=null&&!failed&&incoming==null&&state!=null&&key.valid()&&key.keyboard()
                    &&(!state.voting()||key.release()))offer.with(KEY,step,key.wire()).send();
        }
        String stage(){
            if(state!=null)return "engine";
            if(web!=null)return web.launchStage();
            return missingFace>0?"screen":"library";
        }
        void recover(int reason){
            boolean manual=reason==0;
            if(manual)engineUnavailable=false;
            if(reason==1)cautious=true;
            int faultStep=incoming==null?step:incoming.seq;
            if(!manual){
                lastFailure=faultStep;lastReason=reason;failedStage=stage();
                com.mojang.logging.LogUtils.getLogger().warn("KRKR recovery room={} stage={} reason={} step={}",
                        offer.id(),failedStage,reason,faultStep);
                lastMode=state==null?"boot":state.mode().name();
                lastDigest=state==null?"":state.dialogue();
            }
            offer.with(FAULT,reason,"").send();
            close(false);
            offer.with(READY,0,"").send();
            failed=!manual&&!budget.allow(faultStep,System.nanoTime());
            generation++;
            if(failed)notice("重复异常，已停止自动重试。请打开 Gal → 恢复");
            else notice("正在重连本机，优先读取房间最新存档");
        }
        StoryState state;
        final Map<Integer,GalAction> held=new LinkedHashMap<>();

        final UUID namespace;
        Slot(GalPacket msg){
            offer=msg;game=GalLibrary.Game.parse(msg.text());
            namespace=UUID.fromString(new String(msg.data(),java.nio.charset.StandardCharsets.US_ASCII));
        }
        void tick(){
            if(failed||MC.level==null||MC.player==null)return;
            var panel=MC.level.getBlockEntity(offer.pos());
            var be=panel instanceof ScreenBlockEntity b?b:null;
            var current=be==null?null:be.getScreen(offer.face());
            distance=current==null ? MC.player.getEyePosition().distanceToSqr(ScreenSpace.blockCenter(MC.level,offer.pos()))
                    : ScreenSpace.distanceSquared(MC.level,offer.pos(),current,MC.player.getEyePosition());
            if(current==null||!be.isLoaded()||be.isRemoved()||!current.inViewRange){
                if(tracking){close(false);offer.with(READY,0,"").send();}
                if(current==null && MC.level.hasChunkAt(offer.pos())){
                    ++missingFace;
                    if(missingFace==20||missingFace==100||missingFace%400==0)
                        offer.with(READY,3,"").send();
                    if(missingFace==140)hint("等待屏幕同步，请对显示面空手 Shift + 右键");
                }else missingFace=0;
                return;
            }
            missingFace=0;
            if(web!=null&&(data!=current||browser!=null&&data.browser!=browser)){
                close(false);
                offer.with(READY,0,"").send();
            }
            if(!tracking){
                tracking=true;
                offer.with(READY,2,"").send();
            }
            if(web==null){
                if(scan!=null)return;
                var found=local.get(game.sha());
                if(found==null){
                    if(!transferring()){
                        pending=offer.with(DOWNLOAD,0,game.sha());
                        pending.send();status="正在下载 "+game.label();generation++;
                    }
                    return;
                }
                if(engine==null)engine=GalRuntime.prepare((source,attempt)->MC.execute(()->{
                    if(slots.get(offer.id())!=this||!tracking)return;
                    notice(attempt==1?"正在从固定构建下载 KRKR 引擎（约 22 MiB）":
                            "KRKR 引擎下载或校验失败，切换到"+source.label+"（"+attempt+"/"+GalRuntime.ATTEMPTS+"）");
                }));
                if(!engine.isDone())return;
                if(engine.isCompletedExceptionally()){
                    try{engine.join();}catch(CompletionException ex){
                        com.mojang.logging.LogUtils.getLogger().warn("KRKR engine unavailable",ex.getCause());
                        notice("KRKR 引擎未就绪 · "+ex.getCause().getMessage());
                    }
                    engine=null;failed=true;engineUnavailable=true;generation++;
                    offer.with(READY,0,"").send();
                    status="引擎未就绪，请在恢复页查看下载地址";
                    if(MC.player!=null)MC.player.displayClientMessage(engineHelp(),false);
                    return;
                }
                try{
                    int instance=++incarnation;
                    web=new GalWeb(found,engine.join(),namespace,net.montoyo.wd.client.audio.ScreenVolume.get(be,offer.face()),raw->MC.execute(()->{
                        if(incarnation==instance&&web!=null&&slots.get(offer.id())==this)update(raw);
                    }),(token,body)->MC.execute(()->{
                        if(incarnation==instance&&web!=null&&slots.get(offer.id())==this)saved(token,body);
                    }));
                    engine=null;engineUnavailable=false;
                    data=current;
                    com.mojang.logging.LogUtils.getLogger().info("KRKR loading room={} face={} resolution={}x{}",
                            offer.id(),offer.face(),data.resolution.x,data.resolution.y);
                    urls.put(data,web.url);
                    data.closeBrowser();
                }catch(IOException|RuntimeException e){
                    failed=true;offer.with(READY,0,"").send();notice("本机播放器启动失败 · "+e.getMessage());
                    return;
                }
            }
            if(browser==null){
                if(data.browser==null)data.createBrowser(be,false);
                if(data.browser instanceof WDClientBrowser wd){
                    browser=wd;
                    browser.useBrowserControls(false);
                    browser.gameInput=this;
                    offer.with(READY,1,"").send();generation++;
                    hint("正在载入本机游戏 · "+game.label());
                }else if(++waitingView==100){
                    com.mojang.logging.LogUtils.getLogger().warn("KRKR waiting for browser room={}",offer.id());
                    hint("等待浏览器初始化，请靠近屏幕");
                }
            }else if(browser.isReleased()){recover(5);return;}
            else if(state==null){
                ++age;
                if(age==80 && (!web.opened() || !web.url.equals(browser.getURL()))){
                    // A late navigation may win the initial CEF load. Retry only before the first game state.
                    com.mojang.logging.LogUtils.getLogger().warn("KRKR retry navigation room={} stage={}",offer.id(),stage());
                    hint("正在重新载入游戏页面");
                    browser.loadURL(web.url);
                }else if(age==200){
                    hint(switch(stage()){
                        case "browser" -> "本机游戏页面尚未打开，稍后将自动重试";
                        case "player" -> "已打开播放器，正在等待游戏包";
                        default -> "已读取游戏包，正在等待引擎启动";
                    });
                }else if(age==1200 || age==300 && !web.opened())recover(4);
            }else if(++silentTicks>140){
                // A cached WAIT is no proof that the local VM is advancing.
                // Pause reports first, then recover once long loads have had time.
                if(silentTicks>=900)recover(2);
            }else if(incoming!=null)loadTick();
            else if(waitForControl>0){
                if(++controlTicks>200)recover(3);
            }
            else if(quiet>0)quiet--;
            else if(++heartbeat>=20||dirty&&heartbeat>=2){
                offer.binary(STATE,step,state.wire()).send();
                dirty=false;heartbeat=0;
                if(step>0&&state.mode()==StoryState.Mode.RUN&&++stuck==60)notice("演出长时间未推进。如已卡死，请打开 Gal → 恢复 → 仅重连我");
            }
        }
        void update(String raw){
            try{
                if(raw.equals("TRAP")||raw.startsWith("TRAP:")){
                    trap=raw.length()<=240&&raw.matches("TRAP:(table|unreachable|other):[0-9a-fA-Fx@,]*")
                            ?raw.substring(5):"other";
                    recover(1);return;
                }
                int cut=raw.indexOf('\n');
                if(cut<1||cut>32)return;
                var header=raw.substring(0,cut).split(":",-1);
                if(header.length!=4)return;
                int done=Integer.parseInt(header[0]);
                int shortcut=Integer.parseInt(header[1]),intent=Integer.parseInt(header[2]);
                int caps=Integer.parseInt(header[3]);
                if(caps<0||caps>3)return;
                var next=StoryState.parse(raw.substring(cut+1));
                silentTicks=0;
                if(jumpCaps!=caps){jumpCaps=caps;generation++;}
                if(shortcut>lastShortcut&&shortcut<=step&&intent>=1&&intent<=3){
                    lastShortcut=shortcut;
                    if(incoming==null&&!next.voting())offer.with(QUICK,shortcut,""+intent).send();
                }
                canAdvance=done>=0;
                if(waitForControl>0&&done==waitForControl){waitForControl=0;dirty=true;}
                if(next.equals(state))return;
                if(state==null){
                    com.mojang.logging.LogUtils.getLogger().info("KRKR engine ready room={} ageTicks={} mode={}",
                            offer.id(),age,next.mode());
                    hint("引擎已连接 · "+game.label());
                    if(age>=1200)offer.with(READY,1,"").send();
                }
                state=next;dirty=true;stuck=0;
                if(browser!=null){
                    browser.storyState=state;
                    if(state.voting())releaseAll();
                }
            }catch(IllegalArgumentException bad){
                if(state!=null){
                    offer.with(READY,0,"").send();
                    state=null;age=1200;
                    notice("无法解析剧情状态，已暂停同步");
                }
            }
        }
        void close(boolean restore){
            incarnation++;
            incoming=capture=null;issued=staged=false;restoreDelay=matched=0;
            if(browser!=null){
                browser.gameInput=null;
                browser.storyState=null;
            }
            if(data!=null&&web!=null&&urls.remove(data,web.url)){
                if(data.browser==browser)data.closeBrowser();
                if(restore && MC.level!=null && MC.level.getBlockEntity(offer.pos()) instanceof ScreenBlockEntity panel
                        && panel.getScreen(offer.face())==data&&panel.isLoaded())data.createBrowser(panel,false);
            }
            if(web!=null)web.close();
            data=null;web=null;browser=null;state=null;
            missingFace=waitingView=0;
            step=heartbeat=quiet=age=waitForControl=controlTicks=silentTicks=stuck=lastShortcut=jumpCaps=0;canAdvance=false;held.clear();primaryKeys.clear();dirty=false;tracking=false;
        }
        @Override public void idleHover(boolean active){
            if(web==null||browser==null||browser.isReleased())return;
            if(active&&(failed||incoming!=null||state==null||state.voting()))return;
            browser.executeJavaScript("window.WDStory?.hover?.("+active+")",web.url,0);
        }
        public void mouse(int x,int y,int button,boolean wheel){
            submit(GalAction.mouse(data,x,y,button,wheel));
        }
        public void key(int key,boolean down,boolean typed){
            submit(typed?new GalAction(GalAction.Kind.TYPE,0,0,key):GalAction.key(key,down));
        }
        private void submit(GalAction action){
            if(incoming==null&&state!=null&&!state.voting()&&action.valid())
                offer.with(INPUT,step,action.wire()).send();
        }
        private void press(GalAction a){
            int key=a.arg();
            boolean down=!a.release();
            GalAction original=down?held.putIfAbsent(key,a):held.remove(key);
            if(down?original!=null&&!a.repeated():original==null)return;
            GalAction basis=down?a:original;
            if(basis.physical()){
                browser.executeJavaScript("window.WDStory?.key("+key+","+down+","+a.modifiers()+","+a.repeated()+")",web.url,0);
                return;
            }
            for(int i=0;i<KEYS.length;i++)if(key==KEYS[i]){
                browser.executeJavaScript("window.wdControl?.("+i+","+down+")",web.url,0);
                return;
            }
            if(down)browser.sendKeyPress(key,0,0);
            else browser.sendKeyRelease(key,0,0);
        }
        private final Set<Integer> primaryKeys=new HashSet<>();
        private void keyboard(GalAction a,int sequence){
            int k=a.arg();
            if(a.kind()==GalAction.Kind.TYPE){
                if(k!=32||!primaryKeys.contains(32))browser.sendKeyTyped((char)k,a.modifiers());
                return;
            }
            if(a.release()){
                if(!primaryKeys.remove(k))press(a);
                return;
            }
            if(primaryKeys.contains(k))return;
            // Resolve plain confirm keys at the KAG wait, including short
            // presses whose edges arrived together. Leave chords, menus and
            // text entry to SDL. Never replay a held key on a new branch.
            if((k==257||k==335||k==32)&&(a.modifiers()&15)==0&&!a.repeated()
                    &&canAdvance&&RoomBookmark.savable(state)&&!state.voting()){
                primaryKeys.add(k);
                if(waitForControl==0)advance(sequence,1,false);
                return;
            }
            press(a);
        }
        private void releaseAll(){
            primaryKeys.clear();
            browser.gameInput=null;
            try{for(int key:List.copyOf(held.keySet()))press(GalAction.key(key,false));}
            finally{browser.gameInput=this;}
        }
        private void click(int x,int y,int button){
            browser.sendMouseMove(x,y);
            browser.sendMousePress(x,y,button);
            browser.sendMouseRelease(x,y,button);
        }
        RoomBookmark.Incoming incoming,capture;
        boolean staged,issued;
        int restoreDelay,matched;
        long restoreStarted;
        void saved(int serial,byte[] body){
            if(incoming!=null&&incoming.serial==serial){
                if(body.length==0)failedRestore();
                return;
            }
            if(capture==null||capture.serial!=serial)return;
            try{
                if(step!=capture.seq||!capture.state.equals(state)){offer.with(ROOM_FAIL,serial,"").send();return;}
                var mark=new RoomBookmark(state,body);
                mark.send(offer,serial,GalPacket::send);
            }catch(IllegalArgumentException bad){
                com.mojang.logging.LogUtils.getLogger().warn("KRKR skipped room save: {}",bad.getMessage());
                offer.with(ROOM_FAIL,serial,"").send();
            }finally{capture=null;}
        }
        void failedRestore(){
            if(incoming!=null)offer.with(ROOM_FAIL,incoming.serial,"").send();
            incoming=null;staged=false;issued=false;
            if(web!=null)web.clear();
        }
        void loadTick(){
            if(!staged||state==null)return;
            if(!issued){
                if((state.mode()==StoryState.Mode.INTRO||state.mode()==StoryState.Mode.STOP)&&++restoreDelay>=6){
                    issued=true;restoreStarted=System.nanoTime();
                    browser.executeJavaScript("window.WDStory?.checkpoint("+incoming.serial+",true)",web.url,0);
                }
                return;
            }
            if(System.nanoTime()-restoreStarted>45_000_000_000L){failedRestore();return;}
            if(!incoming.state.equals(state)){matched=0;return;}
            if(++matched<4)return;
            step=incoming.seq;
            com.mojang.logging.LogUtils.getLogger().info("KRKR local restore seq={} loadMs={}",step,
                    (System.nanoTime()-restoreStarted)/1000000);
            offer.binary(ROOM_OK,incoming.serial,state.wire()).send();
            incoming=null;issued=false;staged=false;web.clear();
            dirty=true;heartbeat=2;
        }
        void checkpoint(GalPacket p){
            if(web==null||browser==null||browser.isReleased())return;
            if(p.op()==ROOM_PART){
                if(incoming==null||p.value()!=incoming.serial||staged)return;
                try{
                    var mark=incoming.add(p);
                    if(mark!=null){web.stage(p.value(),mark.body());staged=true;}
                }catch(IllegalArgumentException bad){failedRestore();}
                return;
            }
            int token;
            try{token=Integer.parseInt(p.text());}catch(NumberFormatException ignored){return;}
            if(token<=0)return;
            try{
                if(p.data().length>8192||p.value()<0)throw new IllegalArgumentException();
                StoryState target=StoryState.parse(new String(p.data(),java.nio.charset.StandardCharsets.UTF_8));
                if(!RoomBookmark.savable(target))throw new IllegalArgumentException();
                var operation=new RoomBookmark.Incoming(token,p.value(),target);
                if(p.op()==LOAD_ROOM){
                    incoming=operation;capture=null;
                    restoreDelay=matched=0;issued=false;staged=false;
                }else{
                    if(p.value()!=step||!target.equals(state)||incoming!=null)throw new IllegalArgumentException();
                    capture=operation;
                    browser.executeJavaScript("window.WDStory?.checkpoint("+token+",false)",web.url,0);
                }
            }catch(IllegalArgumentException bad){offer.with(ROOM_FAIL,token,"").send();}
        }
        void advance(int sequence,int count,boolean careful){
            waitForControl=sequence;controlTicks=0;
            browser.executeJavaScript("window.WDStory?.advance("+sequence+","+count+","+careful+")",web.url,0);
        }
        void input(GalPacket p){
            if(p.op()==SKIP_MOVIE){
                if(browser==null || browser.isReleased() || incoming!=null || p.value()!=step
                        || state==null || !state.movie() || !Arrays.equals(p.data(),state.wire()))return;
                browser.setFocus(true);
                browser.executeJavaScript("window.WDStory?.skipMovie("+state.line()+","+state.column()+")",web.url,0);
                return;
            }
            if(p.op()==CAPTURE_ROOM||p.op()==LOAD_ROOM||p.op()==ROOM_PART){checkpoint(p);return;}
            if(p.op()==CAUGHT_UP){failed=false;if(MC.player!=null)MC.player.displayClientMessage(Component.literal("已同步房间进度"),true);return;}
            if(p.op()==SYNC){
                if(web!=null)close(false);
                offer.with(READY,0,"").send();
                notice("正在重新校对房间进度 · "+game.label());
                return;
            }
            if(p.op()!=APPLY||browser==null||browser.isReleased()||state==null||p.value()<=step)return;
            if(p.value()!=step+1){offer.binary(STATE,step,state.wire()).send();return;}
            GalAction a=GalAction.parse(p.text());
            if(a.kind()==GalAction.Kind.PICK&&(!state.voting()||a.arg()>=state.choices().size()))return;
            // A new branch can appear while the previous keyboard burst is in flight.
            // Consume its sequence numbers without sending those keys into the choice UI.
            if((state.voting()||state.mode()==StoryState.Mode.BLOCK)&&a.kind()!=GalAction.Kind.PICK&&!a.release()){
                step=p.value();dirty=true;quiet=0;heartbeat=2;
                return;
            }
            browser.setFocus(true);
            browser.gameInput=null;
            try{
                int w=GalAction.width(data),h=GalAction.height(data);
                int x=GalAction.pixel(a.x(),w),y=GalAction.pixel(a.y(),h);
                if(a.kind()==GalAction.Kind.CLICK||a.kind()==GalAction.Kind.DOWN&&!a.repeated())
                    browser.executeJavaScript("window.WDStory?.user("+p.value()+")",web.url,0);
                switch(a.kind()){
                    case FAST -> {
                        if(canAdvance)advance(p.value(),a.arg()==0?5:1,a.arg()==2||a.arg()==0&&cautious);
                        else browser.executeJavaScript("window.WDStory?.advance("+p.value()+",1)",web.url,0);
                    }
                    case NEXT -> {
                        if((jumpCaps&(1<<a.arg()))==0){
                            hint("游戏未提供这个原生跳转");
                        }else{
                            waitForControl=p.value();controlTicks=0;
                            browser.executeJavaScript("window.WDStory?.user("+p.value()+");window.WDStory?.jump("
                                    +p.value()+","+(a.arg()==1)+")",web.url,0);
                        }
                    }
                    case DOWN,UP,TYPE -> keyboard(a,p.value());
                    case WHEEL -> browser.sendMouseWheel(x,y,a.arg(),0);
                    case CLICK -> click(x,y,a.arg());
                    case PICK -> {
                        browser.executeJavaScript("window.WDStory?.pick("+a.arg()+")",web.url,0);
                    }
                }
                step=p.value();dirty=true;quiet=a.physical()?0:4;heartbeat=2;
            }finally{browser.gameInput=this;}
        }
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post e){
        if(MC.player==null||MC.level==null)return;
        if(scan!=null&&scan.isDone()){
            try{local.clear();for(var g:scan.join())local.put(g.sha(),g);indexed=true;}
            catch(CompletionException ex){notice("本地游戏目录不可用");}
            scan=null;generation++;
        }
        if(file!=null)try{
            var installed=file.tick();
            if(installed!=null){
                local.put(installed.sha(),installed);
                file.header.with(COMPLETE,1,installed.sha()).send();
                resetTransfer();notice("已下载并验证 · "+installed.label());
            }
        }catch(IOException ex){cancel();notice("传输失败 · "+ex.getMessage());}
        for(Slot s:slots.values())s.tick();
        RemoteInput.tick(MC);
        RemoteModel.tick();
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e){
        RemoteInput.reset();
        RemoteModel.reset();
        slots.values().forEach(s->s.close(false));slots.clear();urls.clear();
        resetTransfer();listing=null;scan=null;local.clear();server.clear();indexed=false;
        GalWeb.shutdown();
    }
}
