package net.montoyo.wd.gal;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.BossEvent.BossBarColor;
import net.montoyo.wd.compat.ScreenSpace;
import net.montoyo.wd.entity.ScreenBlockEntity;
import net.montoyo.wd.entity.ScreenData;
import net.montoyo.wd.net.WDNetworkRegistry;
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
        var help=Component.literal("[WebDisplay-KRKR] 内置引擎安装失败，请检查模组文件、磁盘空间和目录写入权限。");
        help.append("\n缓存文件  ").append(Component.literal(file.toString()).withStyle(ChatFormatting.YELLOW));
        help.append(" ").append(Component.literal("[复制目录]").withStyle(style->style
                .withColor(ChatFormatting.GREEN).withUnderlined(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD,file.getParent().toString()))));
        return help.append("\n修复后打开 Gal → 恢复 → 仅重连我，重新校验。");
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
        GalRuntime.Task engine;
        final GalProgress calibration=new GalProgress();
        String reference="等待就绪";
        int probe,loadedToken;
        GalClick pointer,previousPress;
        GalPacket lastReceipt;
        int lastTicket,pointerTicks;
        boolean injected;
        boolean engineUnavailable;
        WDClientBrowser browser;
        boolean failed;
        double distance;
        int step, heartbeat, quiet, age, incarnation;
        int missingFace, waitingView;
        String failedStage="none";
        boolean dirty,tracking,canAdvance,cautious;
        int waitForControl,controlTicks,silentTicks,stuck;
        boolean waitingJump;
        int sceneRequest,sceneRun,sceneStep,rolledScene,loadedStep=-1;
        private static final boolean COMPACT_BEFORE_JUMP=Boolean.getBoolean("webdisplays.krkr.compactBeforeJump");
        final RecoveryBudget budget=new RecoveryBudget();
        final Map<String,String> history=new LinkedHashMap<>();
        int lastFailure=-1,lastReason;
        String lastMode="none",lastDigest="";
        WasmTrap trap;
        void queryHistory(){history.clear();offer.with(HISTORY,0,"").send();}
        void report(){
            var text="WebDisplay-KRKR 2.6.6 / "+WDNetworkRegistry.NETWORK_VERSION+"\ngameSha256="+game.sha()+"\nreasonCode="+lastReason+
                    "\nwasm="+(trap==null?"":trap.kind()+":"+trap.frames())+
                    "\nwasmThread="+(trap==null?"":trap.thread())+"\nlaunchStage="+stage()+"\nfailedStage="+failedStage+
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
            if(!manual)rolledScene=sceneStep==faultStep?sceneStep:0;
            if(!manual){
                if(reason!=1)trap=null;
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
            if(pointer!=null&&++pointerTicks>=120){
                com.mojang.logging.LogUtils.getLogger().warn(
                        "KRKR pointer timeout room={} id={} ticket={} step={} injected={}",
                        offer.id(),pointer.id(),pointer.ticket(),pointer.step(),injected);
                // No raw retry after an uncertain release. Recovery is local
                // and uses the existing per-position retry budget.
                recover(3);return;
            }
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
            if(restoreRejected)return;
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
                if(engine==null)engine=GalRuntime.prepare();
                GalProgress.watch(engine);
                if(!engine.future.isDone())return;
                if(engine.future.isCompletedExceptionally()){
                    boolean firstFailure=GalProgress.reportFailure(engine);
                    try{engine.future.join();}catch(CompletionException ex){
                        com.mojang.logging.LogUtils.getLogger().warn("KRKR engine unavailable",ex.getCause());
                        if(firstFailure)notice("KRKR 引擎未就绪 · "+ex.getCause().getMessage());
                    }
                    engine=null;failed=true;engineUnavailable=true;generation++;
                    offer.with(READY,0,"").send();
                    status="引擎未就绪，请在恢复页查看安装说明";
                    if(firstFailure&&MC.player!=null)MC.player.displayClientMessage(engineHelp(),false);
                    return;
                }
                try{
                    int instance=++incarnation;
                    web=new GalWeb(GalLibrary.root(),found,engine.future.join(),namespace,net.montoyo.wd.client.audio.ScreenVolume.get(be,offer.face()),raw->MC.execute(()->{
                        if(incarnation==instance&&web!=null&&slots.get(offer.id())==this)update(raw);
                    }),(token,body)->MC.execute(()->{
                        if(incarnation==instance&&web!=null&&slots.get(offer.id())==this)saved(token,body);
                    }));
                    engine=null;engineUnavailable=false;
                    if(web.busyPort!=0)
                        notice("端口 "+web.busyPort+" 被占用，已临时改用 "+web.port+"。本机存档将分开保存，房间书签仍可使用。");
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
                    offer.with(READY,1,DialogueLayout.CAPABILITY).send();generation++;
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
            }else if(incoming!=null&&issued&&RestoreCheck.expired(hot,preparing||waitPermitSent,
                    System.nanoTime()-restoreStarted,silentTicks+1)){
                // Complete this restore once, even if browser heartbeats stop.
                // A generic FAULT here would reset the server's fallback budget.
                com.mojang.logging.LogUtils.getLogger().warn("KRKR restore timeout step={} hot={} silentTicks={}",
                        incoming.seq,hot,silentTicks+1);
                failedRestore();
            }else if(++silentTicks>140){
                // A cached WAIT is no proof that the local VM is advancing.
                // Pause reports first, then recover once long loads have had time.
                if(sceneRun>0&&(silentTicks==141||silentTicks==260||silentTicks==360)&&
                        browser!=null&&!browser.isReleased()&&web!=null){
                    com.mojang.logging.LogUtils.getLogger().info("KRKR ping step={} ms={} ticks={} reads={} bytes={}",
                            sceneRun,System.currentTimeMillis(),silentTicks,web.reads.sum(),web.bytesSent.sum());
                    browser.executeJavaScript("window.WDStory?.pulse("+sceneRun+")",web.url,0);
                }
                if(silentTicks==141&&sceneRun>0)
                    com.mojang.logging.LogUtils.getLogger().warn("KRKR scene silent step={} ticks={}",sceneRun,silentTicks);
                boolean missing=sceneRequest>0&&sceneRequest==step&&waitingJump;
                if(RecoveryBudget.stalled(silentTicks,sceneRun>0&&sceneRun==step&&incoming==null,state)
                        ||RecoveryBudget.noReceipt(silentTicks,missing&&incoming==null,state))recover(2);
            }else if(incoming!=null)loadTick();
            else if(waitForControl>0){
                if(++controlTicks>200)recover(3);
            }
            else if(quiet>0)quiet--;
            else if(++heartbeat>=20||dirty&&heartbeat>=2){
                sendState();
                dirty=false;heartbeat=0;
                // A movie can keep the same tag throughout playback. The
                // independent silentTicks watchdog still covers a stopped VM.
                if(step>0&&state.mode()==StoryState.Mode.RUN&&!state.movie()&&++stuck==60)
                    notice("演出长时间未推进。如已卡死，请打开 Gal → 恢复 → 仅重连我");
            }
        }
        void issueJump(int seq,boolean scene,int expected){
            if(browser==null||browser.isReleased()||web==null)return;
            browser.executeJavaScript("window.WDStory?.user("+seq+");window.WDStory?.jump("
                    +seq+","+scene+","+expected+","+COMPACT_BEFORE_JUMP+")",web.url,0);
        }
        boolean layouts;
        DialogueLayout.Sample box=DialogueLayout.Sample.NONE;
        DialogueLayout direct;
        int adjustTicks;
        void setBox(DialogueLayout bounds){
            if(web==null||browser==null||browser.isReleased()||box.id()<=0||loadedToken<=0)return;
            com.mojang.logging.LogUtils.getLogger().info("KRKR layout sent load={} page={} step={}",loadedToken,box.id(),step);
            browser.executeJavaScript("window.WDStory?.layout("+loadedToken+","+box.id()+","+bounds.wire()+")",web.url,0);
        }
        void sendState(){
            String header=Integer.toString(probe);
            if(layouts&&state.idlePage()&&box.id()>0)
                header+=":"+box.id()+(box.box()==null?"":","+box.box().wire());
            new GalPacket(STATE,offer.pos(),offer.face(),offer.id(),step,header,state.wire()).send();
        }
        // Per-playback adapter diagnostics. Never parse a marker as game
        // progress or let it reset the real state timeout.
        private static final java.util.regex.Pattern PULSE=java.util.regex.Pattern.compile(
                "WDPULSE:[1-9][0-9]{0,9}:(start|timer[012]|client):[0-9]{13}(:[0-9]{1,16}){7}");
        private static final java.util.regex.Pattern PHASE=java.util.regex.Pattern.compile(
                "WDTRACE:(jump|pointer):([1-9][0-9]{0,9}):([0-9]{1,10}):(request|call|return|threw|poll|sample|trap|compact|noCompact|compactError|"
                +"resumePoll|released|repoll|empty|selecting|reposted|poll8|poll32|"
                +"conductorError|selectError|controlError|writeError|"
                +"controls|hovered|bookload|booksave|probe|resume|page|voted|held|dialog|menu|running|waiting|choice|blocked|transition|input):([0-9]{1,10}):([0-9]{13})");
        private void received(String kind,int id,int seq,StoryState next){
            com.mojang.logging.LogUtils.getLogger().debug(
                    "KRKR stage vm={} kind={} id={} step={} phase=receive order=0 ms={} mode={}",
                    incarnation,kind,id,seq,System.currentTimeMillis(),next.mode());
        }
        void update(String raw){
            if(restoreRejected)return;
            if(raw.startsWith("WDPULSE:")){
                if(web!=null&&PULSE.matcher(raw).matches())com.mojang.logging.LogUtils.getLogger().debug(
                        "KRKR pulse vm={} ms={} reads={} bytes={} {}",incarnation,System.currentTimeMillis(),
                        web.reads.sum(),web.bytesSent.sum(),raw);
                return;
            }
            if(raw.startsWith("WDTRACE:")){
                var m=PHASE.matcher(raw);
                if(m.matches())com.mojang.logging.LogUtils.getLogger().debug(
                        "KRKR stage vm={} kind={} id={} step={} phase={} order={} ms={}",
                        incarnation,m.group(1),m.group(2),m.group(3),m.group(4),m.group(5),m.group(6));
                return;
            }
            try{
                if(raw.equals("TRAP")||raw.startsWith("TRAP:")){
                    trap=WasmTrap.parse(raw);
                    com.mojang.logging.LogUtils.getLogger().info("KRKR stage fault vm={} step={} category={} ms={}",
                            incarnation,incoming==null?step:incoming.seq,trap.kind(),System.currentTimeMillis());
                    com.mojang.logging.LogUtils.getLogger().warn("KRKR WASM trap room={} step={} kind={} thread={} frames={}",
                            offer.id(),incoming==null?step:incoming.seq,trap.kind(),trap.thread(),trap.frames());
                    recover(1);return;
                }
                int cut=raw.indexOf('\n');
                if(cut<1||cut>159)return;
                var header=raw.substring(0,cut).split(":",-1);
                if(header.length!=9&&header.length!=10)return;
                int done=Integer.parseInt(header[0]);
                int shortcut=Integer.parseInt(header[1]),intent=Integer.parseInt(header[2]);
                int caps=Integer.parseInt(header[3]);
                int sample=Integer.parseInt(header[4]),loaded=Integer.parseInt(header[5]);
                int ticket=Integer.parseInt(header[6]),phase=Integer.parseInt(header[7]);
                int jumpReceipt=Integer.parseInt(header[8]);
                if(ticket<0||phase<0||phase>5)return;
                if(sample<probe||loaded<loadedToken){
                    if(sceneRun>0)com.mojang.logging.LogUtils.getLogger().info(
                            "KRKR stale step={} olderProbe={} olderLoad={}",sceneRun,sample<probe,loaded<loadedToken);
                    return;
                }
                if(caps<0||caps>3)return;
                var next=StoryState.parse(raw.substring(cut+1));
                if(sceneRun>0){
                    com.mojang.logging.LogUtils.getLogger().info("KRKR scene heartbeat step={} ticks={} mode={}",sceneRun,silentTicks,next.mode());
                    sceneRun=0;
                }
                silentTicks=0;
                if(probe!=sample){probe=sample;dirty=true;heartbeat=2;}
                loadedToken=loaded;
                if(issued&&incoming!=null)
                    restoreCheck.observe(loaded==incoming.serial&&incoming.state.equals(next));
                if(jumpCaps!=caps){jumpCaps=caps;generation++;}
                if(pointer!=null&&ticket==pointer.ticket()){
                    if(phase==1&&!injected)titleHit=header.length==10?header[9]:"";
                    pointerSample(phase,next,shortcut);
                }
                if(incoming==null&&pointer==null)entry.observe(step,next);
                if(shortcut>lastShortcut&&shortcut<=step&&intent>=1&&intent<=4){
                    lastShortcut=shortcut;
                    if(incoming==null&&!next.voting())offer.with(QUICK,shortcut,""+intent).send();
                }
                canAdvance=done>=0;
                if(waitingJump&&waitForControl>0&&Math.abs(jumpReceipt)==waitForControl){
                    com.mojang.logging.LogUtils.getLogger().info("KRKR jump room={} step={} result={} mode={}",
                            offer.id(),waitForControl,jumpReceipt>0?"native_called":"guarded",next.mode());
                    if(jumpReceipt>0)received("jump",jumpReceipt,waitForControl,next);
                    if(jumpReceipt>0&&jumpReceipt==sceneRequest&&next.mode()==StoryState.Mode.RUN&&!next.movie())
                        sceneRun=jumpReceipt;
                    sceneRequest=0;
                    if(jumpReceipt<0)hint("本机界面已变化，正在核对跳转位置");
                    waitingJump=false;waitForControl=0;dirty=true;
                }else if(!waitingJump&&waitForControl>0&&done==waitForControl){waitForControl=0;dirty=true;}
                // A corrected frame changes independently of the story. Accept
                // that observation even when every script field stayed equal.
                var layout=next.idlePage()&&header.length==10?DialogueLayout.Sample.parse(header[9]):DialogueLayout.Sample.NONE;
                if(!layout.equals(box)){box=layout;dirty=true;}
                if(next.equals(state))return;
                if(state==null){
                    com.mojang.logging.LogUtils.getLogger().info("KRKR engine ready room={} ageTicks={} mode={}",
                            offer.id(),age,next.mode());
                    hint("引擎已连接 · "+game.label());
                    if(age>=1200)offer.with(READY,1,DialogueLayout.CAPABILITY).send();
                }
                if(next.mode()==StoryState.Mode.INTRO)sawIntro=true;
                state=next;dirty=true;stuck=0;
                // Empty-hand input is raycast on the server. Publish the
                // operator's new surface even while its acknowledgement waits.
                if(pointer!=null&&injected)sendState();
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
            layouts=false;sawIntro=false;direct=null;box=DialogueLayout.Sample.NONE;
            probe=loadedToken=0;hot=false;engine=null;
            sceneRun=sceneRequest=sceneStep=0;loadedStep=-1;
            pointer=null;previousPress=null;lastReceipt=null;pointerTicks=0;injected=false;waitingJump=false;
            calibration.hide();
            incoming=capture=null;issued=staged=restoreRejected=false;restoreDelay=0;restoreCheck.reset();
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
            var action=GalAction.mouse(data,x,y,button,wheel);
            if(wheel){submit(action);return;}
            if(incoming!=null||state==null||!state.clickable()||!action.valid())return;
            new GalPacket(INPUT,offer.pos(),offer.face(),offer.id(),step,action.wire(),state.wire()).send();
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
        private void beginPointer(GalPacket msg){
            if(browser==null||browser.isReleased()||incoming!=null||state==null)return;
            GalClick click=GalClick.read(msg);
            if(click.ticket()==lastTicket){
                if(lastReceipt!=null)lastReceipt.send();
                return;
            }
            if(click.ticket()<lastTicket||pointer!=null||click.step()!=step+(click.local()?0:1))return;
            pointer=click;
            titleHit="";
            lastTicket=click.ticket();lastReceipt=null;injected=false;pointerTicks=0;
            int width=GalAction.width(data),height=GalAction.height(data);
            var a=click.action();
            browser.executeJavaScript("window.WDStory?.armPointer("+lastTicket+","
                    +(click.local()?0:click.step())+","+a.arg()+","+GalAction.pixel(a.x(),width)+","
                    +GalAction.pixel(a.y(),height)+","+width+","+height+")",web.url,0);
        }
        private void pointerSample(int phase,StoryState next,int shortcut){
            GalClick click=pointer;
            if((phase==1||phase==4||phase==5)&&!injected){
                // Local phase 5 can only repeat the previous left-button
                // opener. The adapter cannot supply a new click location.
                GalClick previous=previousPress;
                previousPress=null;
                boolean dismiss=phase==5 && click.canDismissAfter(previous);
                if(phase==4||(phase==5&&!dismiss)||!next.acceptsClickFrom(click.before())||waitForControl!=0){
                    browser.executeJavaScript("window.WDStory?.cancelPointer("+click.ticket()+")",web.url,0);
                    finishPointer(GalClick.Result.GUARDED,next);
                    return;
                }
                var action=dismiss?previous.action():click.action();
                if(!dismiss && click.menuPress())previousPress=click;
                int x=GalAction.pixel(action.x(),GalAction.width(data));
                int y=GalAction.pixel(action.y(),GalAction.height(data));
                injected=true;
                browser.setFocus(true);
                browser.gameInput=null;
                try{
                    browser.sendMouseMove(x,y);
                    browser.sendMousePress(x,y,action.arg());
                    browser.sendMouseRelease(x,y,action.arg());
                }finally{browser.gameInput=this;}
                return;
            }
            if((phase==2||phase==3)&&injected){
                received("pointer",click.ticket(),click.local()?0:click.step(),next);
                var result=!click.local()&&shortcut==click.step()?GalClick.Result.SHORTCUT
                        :!next.equals(click.before())?GalClick.Result.CHANGED
                        :phase==3?GalClick.Result.HANDLED:GalClick.Result.UNCHANGED;
                finishPointer(result,next);
            }
        }
        private void finishPointer(GalClick.Result result,StoryState next){
            var click=pointer;
            if(!click.local())entry.arm(click,result==GalClick.Result.CHANGED?titleHit:"");
            titleHit="";
            if(!click.local())step=click.step();
            pointer=null;
            lastReceipt=click.receipt(offer,result,next);
            lastReceipt.send();
            com.mojang.logging.LogUtils.getLogger().info(
                    "KRKR pointer room={} id={} ticket={} source={} step={} before={} after={} result={} ticks={}",
                    offer.id(),click.id(),click.ticket(),click.source(),step,click.before().mode(),
                    next.mode(),result,pointerTicks);
            dirty=true;heartbeat=2;quiet=0;
        }
        RoomBookmark.Incoming incoming,capture;
        boolean staged,issued,hot;
        int restoreDelay;
        boolean preparing,skipPreparation,waitPermitSent,sawIntro;
        final RestoreCheck restoreCheck=new RestoreCheck();
        final RestoreCheck.Entry entry=new RestoreCheck.Entry();
        String titleHit="";
        boolean restoreRejected;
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
            if(incoming==null)return;
            if(issued&&!hot&&web!=null&&browser!=null&&!browser.isReleased())
                browser.executeJavaScript("window.WDStory?.restoreWait("+incoming.serial+",false)",web.url,0);
            if(issued&&preparing)skipPreparation=true;
            restoreRejected=true;
            offer.with(ROOM_FAIL,incoming.serial,"").send();
            incoming=null;staged=false;issued=false;hot=false;
            if(web!=null)web.clear();
        }
        void loadTick(){
            if(!staged||state==null)return;
            if(!issued){
                if(hot&&(!state.idlePage()||waitForControl!=0)){failedRestore();return;}
                // The local KAG opening gate waits for a stationary movie.
                // A first RUN receipt can precede video input readiness. Do
                // not spend the opening action here, even with a cold load.
                if(hot||(state.mode()==StoryState.Mode.INTRO||state.mode()==StoryState.Mode.STOP)&&++restoreDelay>=6){
                    // The first dialogue after a vote may be the first time the
                    // reader uses its multiline layer. Do not load over a splash
                    // simply because a peer supplied its current box.
                    if(RestoreCheck.deferIntro(incoming.state,state,hot,skipPreparation,restoreDelay))return;
                    issued=true;restoreStarted=System.nanoTime();
                    boolean initialize=RestoreCheck.initializeWindows(incoming.state,sawIntro,hot,skipPreparation);
                    if(initialize||hot||state.mode()!=StoryState.Mode.STOP||!incoming.state.idlePage())direct=null;
                    preparing=direct==null&&!skipPreparation&&!hot&&state.mode()==StoryState.Mode.STOP
                            &&(incoming.state.idlePage()||initialize);
                    waitPermitSent=false;
                    // A vote may authorize title setup only. timedWait below
                    // never grants the positive post-load permit for a choice.
                    boolean watchWait=preparing?(initialize||RoomBookmark.textPage(incoming.state)):
                            !hot&&incoming.state.idlePage();
                    String hit=preparing?entry.match(incoming.seq,incoming.state,state):"";
                    browser.executeJavaScript("window.WDStory?.checkpoint("+incoming.serial+",true,"+hot+","+preparing+","+watchWait+",'"+hit+"')",web.url,0);
                }
                return;
            }
            if(loadedToken!=incoming.serial)return;
            // A cold load can replay timed effects at the saved dialogue's
            // cursor. Authorize only that cursor, never a preceding scene or a vote.
            var target=incoming.state;
            if(!waitPermitSent&&RestoreCheck.timedWait(hot,target,state)){
                waitPermitSent=true;
                com.mojang.logging.LogUtils.getLogger().info("KRKR timed restore step={} direct={} prepared={} tag={}",
                        incoming.seq,direct!=null,preparing,state.tag());
                browser.executeJavaScript("window.WDStory?.restoreWait("+incoming.serial+",true)",web.url,0);
            }
            boolean noText=RoomBookmark.unreportedText(target);
            if(!target.equals(state)||!restoreCheck.ready(!hot&&noText))return;
            if(direct!=null&&!direct.equals(box.box())){
                if(++adjustTicks==1||adjustTicks==14)setBox(direct);
                if(adjustTicks>30)failedRestore();
                return;
            }
            if(direct!=null)com.mojang.logging.LogUtils.getLogger().info("KRKR layout verified step={} adjusted={}",incoming.seq,adjustTicks>0);
            step=incoming.seq;
            loadedStep=step;
            skipPreparation=false;
            com.mojang.logging.LogUtils.getLogger().info("KRKR local restore seq={} loadMs={} noText={} hot={}",step,
                    (System.nanoTime()-restoreStarted)/1000000,noText,hot);
            new GalPacket(ROOM_OK,offer.pos(),offer.face(),offer.id(),incoming.serial,
                    direct==null?"":DialogueLayout.CAPABILITY,state.wire()).send();
            incoming=null;issued=false;staged=false;hot=false;web.clear();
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
            int sep=layouts&&p.op()==LOAD_ROOM?p.text().indexOf(':'):-1;
            try{token=Integer.parseInt(sep<0?p.text():p.text().substring(0,sep));}catch(NumberFormatException ignored){return;}
            if(token<=0)return;
            try{
                if(p.data().length>8192||p.value()<0)throw new IllegalArgumentException();
                StoryState target=StoryState.parse(new String(p.data(),java.nio.charset.StandardCharsets.UTF_8));
                if(!RoomBookmark.savable(target))throw new IllegalArgumentException();
                var operation=new RoomBookmark.Incoming(token,p.value(),target);
                if(p.op()==LOAD_ROOM||p.op()==HOT_LOAD){
                    if(incoming!=null)throw new IllegalArgumentException();
                    hot=p.op()==HOT_LOAD;
                    if(hot){
                        if(state==null||!state.idlePage()||!target.idlePage()||waitForControl!=0||
                                !state.sameRoute(target)||step>p.value()){
                            hot=false;throw new IllegalArgumentException();
                        }
                        releaseAll();
                    }
                    direct=sep<0?null:DialogueLayout.parse(p.text().substring(sep+1));
                    adjustTicks=0;
                    previousPress=null;
                    incoming=operation;capture=null;
                    restoreDelay=0;restoreCheck.reset();issued=false;staged=false;restoreRejected=false;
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
            if(p.op()==DIALOGUE_LAYOUT){
                if(p.value()==-1&&DialogueLayout.CAPABILITY.equals(p.text())){
                    layouts=true;
                    return;
                }
                if(!layouts||incoming!=null||loadedToken<=0||p.value()!=step||state==null||!state.idlePage()
                        ||box.id()<=0||!java.util.Arrays.equals(state.wire(),p.data()))return;
                int sep=p.text().indexOf(':');
                if(sep<0||!p.text().substring(0,sep).equals(""+box.id()))return;
                var bounds=DialogueLayout.parse(p.text().substring(sep+1));
                if(bounds!=null)setBox(bounds);
                return;
            }
            if(p.op()==REFERENCE){
                reference=p.text().isEmpty()?"等待就绪":p.text();generation++;return;
            }
            if(p.op()==CALIBRATION){
                if(p.value()==0)calibration.hide();
                else calibration.show(p.text(),p.value()<0?BossBarColor.RED:p.value()==100?
                        BossBarColor.GREEN:BossBarColor.YELLOW,Math.max(0,p.value())/100f,
                        p.value()==100?28:p.value()<0?80:220);
                return;
            }
            if(p.op()==POINTER){beginPointer(p);return;}
            if(p.op()==POINTER_SKIP){
                if(state==null||incoming!=null||pointer!=null||p.value()>step+1)return;
                if(p.value()==step+1)step=p.value();
                sendState();
                return;
            }
            if(p.op()==MENU_INPUT){
                if(browser==null||browser.isReleased()||incoming!=null||state==null||!state.menu()||
                        pointer!=null||p.value()!=step||!Arrays.equals(state.wire(),p.data()))return;
                var action=GalAction.parse(p.text());
                if(!action.valid())return;
                int x=GalAction.pixel(action.x(),GalAction.width(data)),y=GalAction.pixel(action.y(),GalAction.height(data));
                browser.setFocus(true);
                browser.gameInput=null;
                try{
                    if(action.kind()==GalAction.Kind.WHEEL)browser.sendMouseWheel(x,y,action.arg(),0);
                    else if(action.kind()==GalAction.Kind.DOWN&&action.arg()==256&&!action.repeated())
                        browser.executeJavaScript("window.WDStory?.key(256,true,0,false);window.WDStory?.key(256,false,0,false)",web.url,0);
                }finally{browser.gameInput=this;}
                return;
            }
            if(p.op()==PROBE||p.op()==ALIGN_PAGE||p.op()==RETRY_JUMP){
                if(browser==null||browser.isReleased()||incoming!=null||state==null||waitForControl>0||pointer!=null||
                        p.value()<=probe)return;
                int previous=0;
                if(p.op()!=PROBE){
                    if(probe<=0||!p.text().equals(Integer.toString(probe))||
                            !state.idlePage()||!Arrays.equals(state.wire(),p.data()))return;
                    if(p.op()==RETRY_JUMP){
                        if((jumpCaps&1)==0||step<=0)return;
                    }else if(!canAdvance)return;
                    previous=probe;
                }
                releaseAll();
                int retry=p.op()==RETRY_JUMP?step:0;
                browser.executeJavaScript("window.WDStory?.calibrate("+p.value()+","+previous+","+retry+")",web.url,0);
                return;
            }
            if(p.op()==SKIP_MOVIE){
                if(browser==null || browser.isReleased() || incoming!=null || p.value()!=step
                        || state==null || !state.movie() || !Arrays.equals(p.data(),state.wire()))return;
                browser.setFocus(true);
                browser.executeJavaScript("window.WDStory?.skipMovie("+state.line()+","+state.column()+")",web.url,0);
                return;
            }
            if(p.op()==CAPTURE_ROOM||p.op()==LOAD_ROOM||p.op()==HOT_LOAD||p.op()==ROOM_PART){checkpoint(p);return;}
            if(p.op()==CAUGHT_UP){
                budget.caughtUp(rolledScene,loadedStep,step,p.value());
                rolledScene=0;loadedStep=-1;
                failed=false;calibration.hide();
                if(MC.player!=null)MC.player.displayClientMessage(Component.literal("已同步房间进度"),true);
                return;
            }
            if(p.op()==SYNC){
                if(web!=null)close(false);
                offer.with(READY,0,"").send();
                notice("正在重新校对房间进度 · "+game.label());
                return;
            }
            if(p.op()!=APPLY||browser==null||browser.isReleased()||state==null||pointer!=null||p.value()<=step)return;
            if(p.value()!=step+1){sendState();return;}
            GalAction a=GalAction.parse(p.text());
            if(a.kind()==GalAction.Kind.CLICK)return; // only ticketed POINTER may inject a click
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
                if(a.kind()==GalAction.Kind.DOWN&&!a.repeated())
                    browser.executeJavaScript("window.WDStory?.user("+p.value()+")",web.url,0);
                switch(a.kind()){
                    case FAST -> {
                        if(canAdvance)advance(p.value(),a.arg()==0?5:a.arg()==3?2:1,a.arg()==2||a.arg()!=1&&cautious);
                        else browser.executeJavaScript("window.WDStory?.advance("+p.value()+",1)",web.url,0);
                    }
                    case NEXT -> {
                        int expected=p.data().length==4?java.nio.ByteBuffer.wrap(p.data()).getInt():0;
                        if((jumpCaps&(1<<a.arg()))==0){
                            hint("游戏未提供这个原生跳转");
                        }else{
                            waitForControl=p.value();controlTicks=0;waitingJump=true;
                            sceneStep=sceneRequest=a.arg()==1?p.value():0;
                            issueJump(p.value(),a.arg()==1,expected);
                        }
                    }
                    case DOWN,UP,TYPE -> keyboard(a,p.value());
                    case WHEEL -> browser.sendMouseWheel(x,y,a.arg(),0);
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
        for(Slot s:slots.values()){s.calibration.tick();s.tick();}
        GalProgress.tickEngine();
        RemoteInput.tick(MC);
        RemoteModel.tick();
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e){
        RemoteInput.reset();
        RemoteModel.reset();
        slots.values().forEach(s->s.close(false));slots.clear();urls.clear();
        GalProgress.clear();
        resetTransfer();listing=null;scan=null;local.clear();server.clear();indexed=false;
        GalWeb.shutdown();
    }
}
