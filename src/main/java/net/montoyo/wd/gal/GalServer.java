package net.montoyo.wd.gal;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.BossEvent;
import net.montoyo.wd.compat.ScreenSpace;
import net.montoyo.wd.core.ScreenRights;
import net.montoyo.wd.entity.ScreenBlockEntity;
import net.montoyo.wd.entity.ScreenData;
import net.montoyo.wd.registry.ItemRegistry;
import net.montoyo.wd.utilities.data.BlockSide;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;

import static net.montoyo.wd.gal.GalPacket.Op.*;

@EventBusSubscriber(modid="webdisplays")
public final class GalServer {
    private GalServer(){}
    private static final org.slf4j.Logger LOG=com.mojang.logging.LogUtils.getLogger();
    private record Face(ServerLevel level, BlockPos pos, BlockSide side) {
        ScreenData get(){
            return level.hasChunkAt(pos)&&level.getBlockEntity(pos) instanceof ScreenBlockEntity be && !be.isRemoved()
                    ?be.getScreen(side):null;
        }
        boolean near(ServerPlayer player) {
            if(player.serverLevel()!=level||player.hasDisconnected())return false;
            if(ScreenSpace.near(player,pos,64))return true;
            var screen=get();
            return screen!=null && ScreenSpace.near(player,pos,
                    net.montoyo.wd.entity.ScreenRange.audience(screen.size.x,screen.size.y));
        }
    }
    private static final Map<Face,Room> rooms=new HashMap<>();
    private static final Map<UUID,Job> jobs=new HashMap<>();
    private static final Map<String,GalLibrary.Game> games=new LinkedHashMap<>();
    private static final Map<ServerPlayer,GalPacket> scans=new HashMap<>();
    private static CompletableFuture<List<GalLibrary.Game>> scanning;
    private static long nextId=System.currentTimeMillis();

    private record Job(ServerPlayer player, GalTransfer file, ServerBossEvent bar){
        void close(){bar.removeAllPlayers();file.close();}
        void tick() throws IOException {
            var result=file.tick();
            float progress=file.progress();
            bar.setProgress(progress);
            String action=file.verifying()?"校验 SHA-256":file.header.op()==UPLOAD?"上传":"下载";
            bar.setName(Component.literal(action+" · "+file.game.label()+"  "+(int)(100*progress)+"%"));
            if(result!=null){
                games.put(result.sha(),result);
                file.header.with(COMPLETE,1,result.wire()).send(player);
                closeJob(player);
            }
        }
    }
    private static void closeJob(ServerPlayer p){
        Job old=jobs.remove(p.getUUID());
        if(old!=null)old.close();
    }
    private static void error(ServerPlayer p, GalPacket packet,String text){
        packet.with(ERROR,0,text==null?"操作失败":text.substring(0,Math.min(140,text.length()))).send(p);
    }
    private static void transfer(ServerPlayer player,GalPacket msg,GalLibrary.Game game,boolean upload) throws IOException{
        if(jobs.containsKey(player.getUUID())||jobs.size()>=12){error(player,msg,"传输繁忙，请稍后重试");return;}
        if(upload&&(games.size()>=GalLibrary.MAX_GAMES||games.containsKey(game.sha()))){error(player,msg,"服务器已有此游戏或游戏库已满");return;}
        var file=new GalTransfer(msg,game,!upload,p->p.send(player));
        var bar=new ServerBossEvent(Component.literal(game.label()),upload? BossEvent.BossBarColor.PURPLE:BossEvent.BossBarColor.BLUE,BossEvent.BossBarOverlay.PROGRESS);
        bar.setProgress(0);bar.addPlayer(player);
        jobs.put(player.getUUID(),new Job(player,file,bar));
        if(upload)file.request();else msg.with(DOWNLOAD,1,game.wire()).send(player);
    }
    private static void list(ServerPlayer p,GalPacket msg){
        scans.put(p,msg);
        if(scanning==null)scanning=CompletableFuture.supplyAsync(()->{
            try{return GalLibrary.scan();}catch(IOException e){throw new CompletionException(e);}
        },GalLibrary.IO);
    }
    private static void updateList(){
        if(scanning==null||!scanning.isDone())return;
        try{
            var result=scanning.join();
            games.clear();
            for(var g:result)games.put(g.sha(),g);
            scans.forEach((player,msg)->{
                if(player.hasDisconnected())return;
                Face face=new Face(player.serverLevel(),msg.pos(),msg.face());
                var screen=face.get();
                var archive=RoomArchive.of(face.level);
                for(var game:result){
                    boolean saved=screen!=null&&archive.get(Room.saveKey(face,screen,game.sha()))!=null;
                    msg.with(ENTRY,saved?1:0,game.wire()).send(player);
                }
                msg.with(END,0,"").send(player);
            });
        }catch(CompletionException e){scans.forEach((p,m)->error(p,m,"服务器游戏目录读取失败"));}
        finally{scans.clear();scanning=null;}
    }

    public static void receive(ServerPlayer p,GalPacket msg) {
        Job job=jobs.get(p.getUUID());
        try{
            switch(msg.op()){
                case ACK,CHUNK,CANCEL,COMPLETE -> {
                    if(job==null||!job.file.matches(msg))return;
                    if(msg.op()==CANCEL||msg.op()==COMPLETE&&job.file.header.op()==DOWNLOAD)closeJob(p);
                    else job.file.accept(msg);
                    return;
                }
            }
            Face face=new Face(p.serverLevel(),msg.pos(),msg.face());
            // A larger viewing area must not extend remote control or administration reach.
            boolean control=switch(msg.op()){
                case LIST, UPLOAD, START, STOP, HISTORY, PIN, ROLLBACK, INPUT, KEY, QUICK, CHANGE_REFERENCE -> true;
                default -> false;
            };
            if(!face.near(p)||(control&&!ScreenSpace.near(p,face.pos,64))){
                if(msg.op()==START||msg.op()==LIST)error(p,msg,"请靠近屏幕后重新打开 Gal");
                return;
            }
            ScreenData data=face.get();
            if(data==null){
                if(msg.op()==START||msg.op()==LIST)error(p,msg,"屏幕已改变，请空手 Shift + 右键重新启用");
                return;
            }
            Room room=rooms.get(face);
            if(msg.op()==LIST){list(p,msg);return;}
            boolean edit=(data.rightsFor(p)&ScreenRights.CHANGE_URL)!=0;
            if(msg.op()==UPLOAD||msg.op()==START||msg.op()==STOP){
                if(!edit){error(p,msg,"需要更改屏幕网址的权限");return;}
                if(msg.op()==UPLOAD){
                    transfer(p,msg,GalLibrary.Game.parse(msg.text()),true);
                    return;
                }
                var game=games.get(msg.text());
                if(msg.op()==START&&game==null){error(p,msg,"请刷新服务器游戏列表");return;}
                RoomBookmark initial=null;
                if(msg.op()==START&&msg.value()==1){
                    initial=RoomArchive.of(face.level).get(Room.saveKey(face,data,game.sha()));
                    if(initial==null){error(p,msg,"找不到匹配的房间存档，请刷新列表");return;}
                }
                if(room!=null){room.close();rooms.remove(face);}
                if(msg.op()==START){
                    var next=new Room(face,p,game,data,initial);
                    rooms.put(face,next);
                    com.mojang.logging.LogUtils.getLogger().info("KRKR start room={} face={} size={}x{} resume={}",
                            next.packet.id(),face.side,data.size.x,data.size.y,initial!=null);
                    next.watch();
                }
                return;
            }
            if(room==null||room.packet.id()!=msg.id()||!room.members.containsKey(p))return;
            if(msg.op()==HISTORY||msg.op()==PIN||msg.op()==ROLLBACK||msg.op()==CHANGE_REFERENCE){
                if(!edit){room.info(p,"需要更改屏幕的权限");return;}
                try{room.manage(p,msg);}catch(IOException e){room.info(p,"房间存档未写入，旧进度已保留");}
                return;
            }
            if(msg.op()==DOWNLOAD){
                if(msg.text().equals(room.game.sha()))transfer(p,msg,room.game,false);
                return;
            }
            Peer peer=room.members.get(p);
            if(msg.op()==FAULT){
                if(peer.present||peer.running)room.fault(p,peer,msg.value());
                else if(msg.value()==0&&peer.failures>0&&peer.restoring==null){
                    // Explicit rejoin after exhausted retries. Select a fresh
                    // checkpoint, keeping the floor and other players intact.
                    peer.failures=0;
                    peer.waitForSave=room.tick+1;
                }
                return;
            }
            if(msg.op()==READY){
                if(msg.value()>=0&&msg.value()<=2)room.reset(p,msg.value(),DialogueLayout.CAPABILITY.equals(msg.text()));
                // A client that lost the screen during a chunk refresh may ask for
                // the face again. Never reset its room position for this request.
                else if(msg.value()==3 && room.tick>=peer.resendAt && room.data==data
                        && face.level.getBlockEntity(face.pos) instanceof ScreenBlockEntity panel){
                    peer.resendAt=room.tick+60;
                    panel.sendFaceTo(p,data);
                }
                return;
            }
            if(!peer.running)return;
            if(msg.op()==FOLLOW){
                if(peer.present&&msg.value()==peer.ack&&room.tick>=peer.cooldown){
                    peer.cooldown=room.tick+40;
                    room.follow(p,peer);
                }
                return;
            }
            if(msg.op()==ROOM_PART||msg.op()==ROOM_FAIL&&room.writer==p){room.savePart(p,msg);return;}
            if(msg.op()==ROOM_OK||msg.op()==ROOM_FAIL){room.loaded(p,peer,msg);return;}
            if(peer.restoring!=null)return;
            // Spectators without INTERACT still acknowledge the inputs they render.
            if(msg.op()==POINTER_ACK){
                room.pointerAck(p,peer,msg);
                return;
            }
            if(msg.op()==STATE){
                if(msg.data().length>8192||msg.value()<peer.ack||msg.value()>peer.sent)return;
                try{
                    var state=StoryState.parse(new String(msg.data(),java.nio.charset.StandardCharsets.UTF_8));
                    int split=peer.layouts?msg.text().indexOf(':'):-1;
                    int sample=Integer.parseInt(split<0?msg.text():msg.text().substring(0,split));
                    if(sample<peer.sample||sample>room.serial)return;
                    if(peer.pointer!=null){
                        // A heartbeat may update the operator's view for the next
                        // press, but can never acknowledge a delivery in flight.
                        if(msg.value()==peer.ack){peer.view=state;peer.heard=room.tick;}
                        return;
                    }
                    if(sample!=peer.sample){peer.sample=sample;peer.changed=room.tick;}
                    peer.report(msg.value(),state,room.tick);
                    var box=split>=0&&state.idlePage()?DialogueLayout.Sample.parse(msg.text().substring(split+1))
                            :DialogueLayout.Sample.NONE;
                    if(!box.equals(peer.box))peer.boxChanged=room.tick;
                    peer.box=box;
                }catch(IllegalArgumentException ignored){}
                return;
            }
            if((data.rightsFor(p)&ScreenRights.INTERACT)==0)return;
            if(msg.op()==QUICK){
                if(msg.text().length()==1)room.quick(p,msg.value(),msg.text().charAt(0)-'0');
            }else if(msg.op()==KEY){
                if(!p.getMainHandItem().is(ItemRegistry.GAL_REMOTE.get()))return;
                try{
                    var a=GalAction.parse(msg.text());
                    if(a.physical())room.input(p,msg.value(),a,true);
                }catch(IllegalArgumentException ignored){}
            }else if(msg.op()==INPUT){
                try{
                    var action=GalAction.parse(msg.text());
                    if(action.kind()==GalAction.Kind.CLICK){
                        room.enqueueClick(p,msg.value(),action,GalClick.Source.LASER,GalClick.view(msg));
                    }else if(!action.physical()&&action.kind()!=GalAction.Kind.PICK&&action.kind()!=GalAction.Kind.FAST&&action.kind()!=GalAction.Kind.NEXT)room.input(p,msg.value(),action,false);
                }catch(IllegalArgumentException ignored){}
            }
        }catch(IOException|IllegalArgumentException e){
            if(job!=null&&job.file.matches(msg))closeJob(p);
            error(p,msg,e.getMessage());
        }
    }

    public static boolean active(ScreenBlockEntity be,BlockSide face){
        return be.getLevel() instanceof ServerLevel level&&rooms.containsKey(new Face(level,be.getBlockPos(),face));
    }
    // Hover is transient. Do not append it to the journal, wait for a
    // dialogue boundary, trigger a save, or cancel an ongoing fast forward.
    public static void hover(ScreenBlockEntity be,BlockSide side,ServerPlayer player,
                             net.montoyo.wd.utilities.math.Vector2i pixel){
        Room room=rooms.get(new Face(player.serverLevel(),be.getBlockPos(),side));
        if(room==null||room.data!=be.getScreen(side)||!room.face.near(player)
                ||(room.data.rightsFor(player)&ScreenRights.INTERACT)==0)return;
        Peer source=room.members.get(player);
        if(source==null||!source.canHover()||source.lastHover==room.tick)return;
        source.lastHover=room.tick;
        var move=new net.montoyo.wd.controls.builtin.LaserControl(
                net.montoyo.wd.controls.builtin.LaserControl.ControlType.MOVE,pixel);
        var update=net.montoyo.wd.net.client_bound.S2CMessageScreenUpdate.fromControl(be,side,move);
        room.members.forEach((other,peer)->{
            if(other!=player&&peer.canHover()&&room.face.near(other))
                net.montoyo.wd.net.WDNetworkRegistry.sendToPlayer(other,update);
        });
    }

    public static boolean click(ScreenBlockEntity be,BlockSide face,ServerPlayer player,int x,int y){
        Room room=rooms.get(new Face(player.serverLevel(),be.getBlockPos(),face));
        if(room==null)return false;
        Peer peer=room.members.get(player);
        if(peer!=null&&room.data==be.getScreen(face))
            room.enqueueClick(player,peer.ack,GalAction.mouse(room.data,x,y,0,false),GalClick.Source.HAND,peer.view);
        return true;
    }

    private static final class Peer {
        StoryState state,lastPage,view,closedNotice,branchPage;
        GalClick pointer;
        int pointerSince,lastClickId;
        GalClick.Result lastClickResult;
        int sent,ack,changed,heard,delivered,retries,cooldown,resendAt,revision;
        boolean running,present,catching,awaitingIntro,sawIntro;
        int movieRequest=-1,lastHover=-1;
        boolean canHover(){return present&&running&&!catching&&restoring==null&&state!=null;}
        Room.Point restoring,restartAt;
        boolean hot,repairReload;
        boolean layouts,followingBox,fastLoad,slowRetry;
        DialogueLayout.Sample box=DialogueLayout.Sample.NONE;
        int boxChanged;
        final DialogueLayout.Alignment alignment=new DialogueLayout.Alignment();
        int sample,repairedSeq=-1,nudgedSeq=-1,jumpProbe,branchProbe,retriedJump=-1;
        boolean menuHint;
        int token,started,failures,from,waitForSave;
        // Do not replay an interrupted dialog confirmation or native jump
        // from an older bookmark just because the first restore failed.
        int recoveryFloor;
        final JumpWindow liveJumps=new JumpWindow();
        Step stagedScene;
        int dispatchAt;
        long enterNanos=System.nanoTime(),activeNanos,loadedNanos;
        void report(int seq,StoryState next,int now){
            if(ack!=seq||!next.equals(state)){
                revision++;changed=now;box=DialogueLayout.Sample.NONE;alignment.reset();
            }
            if(seq==0&&next.mode()==StoryState.Mode.INTRO)sawIntro=true;
            if(next.idlePage())lastPage=next;
            else if(next.voting()||next.mode()==StoryState.Mode.BLOCK)lastPage=null;
            view=state=next;ack=seq;heard=now;
        }
        boolean settled(int now){
            return running&&pointer==null&&state!=null&&state.stable()&&sent==ack&&now-changed>=4&&now-heard<65;
        }
    }
    private record Step(StoryState before,GalAction action,int clickId,GalClick.Source source,boolean witnessed){
        boolean unconfirmedClick(){return clickId>0&&!witnessed;}
    }
    private record Held(ServerPlayer by,boolean remote,int when){}

    private static final class Room {
        final Face face;
        final UUID owner;
        UUID reference;
        final GalLibrary.Game game;
        final GalPacket packet;
        final ScreenData data;
        final String url;
        final Map<ServerPlayer,Peer> members=new LinkedHashMap<>();
        final List<Step> journal=new ArrayList<>();
        final Map<Integer,Held> held=new HashMap<>();
        int tick,empty,warning,changedAt,failStreak;
        Held fast;
        boolean toChoice,autoPlay,cautious;
        private int nextPage,shortcutSeq,shortcutUntil;
        private ServerPlayer shortcutOwner;
        private record Press(int id,ServerPlayer by,int seq,StoryState scene,GalAction action,
                             GalClick.Source source,boolean local,int expires,ServerPlayer waitFor,
                             NoticePress confirmation){}
        private record NoticePress(ChoiceSearch request,int queuedAt){}
        private static final int MAX_CLICKS=16, CLICK_TTL=80, TICKS_PER_CLICK=8;
        private final Deque<Press> clicks=new ArrayDeque<>();
        private int clickId;
        int fastStreak,safeUntil,lastFastAck=-1,splitSince=-1;
        boolean saveBeforeFast,waitingMenu;
        private record PendingJump(ServerPlayer by,int mode,StoryState before,int seq,int expires,int sample,boolean resumed){}
        PendingJump jump;
        private record Refresh(PendingJump request,ServerPlayer player,Set<ServerPlayer> group){}
        Refresh refresh;
        int checkedDialogProbe;
        private record ChoiceSearch(ServerPlayer by,int step,int expires,Set<ServerPlayer> group){}
        ChoiceSearch search;
        void cancelFast(){fast=null;toChoice=false;autoPlay=false;saveBeforeFast=false;fastStreak=0;}
        void startFast(ServerPlayer p,boolean remote,int mode){
            if(repair!=null||jump!=null||holding())return;
            discardClicks("fast");
            fast=new Held(p,remote,tick);
            fastStreak=0;saveBeforeFast=true;
            toChoice=mode!=0;
            autoPlay=mode==3;
            nextPage=autoPlay?tick+50:tick;
            if(toChoice)info(p,(autoPlay?"自动播放":"连续快进")+"已开启，点击屏幕可停止");
        }
        void quick(ServerPlayer p,int source,int mode){
            var peer=members.get(p);
            if(mode<1||mode>4||peer==null||!peer.running||!peer.present||peer.catching||peer.restoring!=null
                    ||!face.near(p)||(data.rightsFor(p)&ScreenRights.INTERACT)==0)return;
            // Every VM sees the same native click. Only the player who sent
            // that click may convert it to one shared shortcut.
            if(source!=0){
                if(p!=shortcutOwner||source!=shortcutSeq||tick>shortcutUntil)return;
                shortcutOwner=null;
            }
            if(fast!=null){cancelFast();info(p,"已停止快进或自动播放");return;}
            if(jump!=null)return;
            if(repair!=null){
                if(source==0&&(mode==2||mode==4)&&!repair.deferJump(p,peer,mode))
                    info(p,"正在校准，请等房间进度一致后再跳转");
                return;
            }
            if(holding()||peer.state==null){info(p,"正在同步房间进度，请稍候");return;}
            if(ballot!=null||peer.state.voting()||peer.state.mode()==StoryState.Mode.BLOCK){
                info(p,"当前为分支，请先完成聊天投票");return;
            }
            if(mode==2||mode==4){
                // A jump is one journal step, only from an agreed idle page.
                // No periodic FAST commands or fallback clicks.
                var common=agreed();
                // The native menu request can precede the click acknowledgement.
                // Wait for all peers before capturing or executing it.
                if(common==null)common=peer.state;
                if(common!=null&&common.menu())common=peer.lastPage;
                if(common==null||common.mode()!=StoryState.Mode.WAIT||!RoomBookmark.savable(common)){
                    info(p,"请等所有玩家到达同一段对白后再跳转");return;
                }
                beginJump(p,mode,common,tick+JumpWindow.REQUEST_TICKS);
                return;
            }
            startFast(p,false,mode);
        }
        void beginJump(ServerPlayer p,int mode,StoryState common,int expires){
            discardClicks("jump");
            jump=new PendingJump(p,mode,common,journal.size(),expires,++serial,false);
            needFresh=true;
            if(!pointerBusy())jumpReady();
        }
        Ballot ballot;
        StoryState picked;
        private static String saveKey(Face face,ScreenData screen,String sha){
            return face.level.dimension().location()+"/"+face.pos.asLong()+"/"+face.side.name()+"/"+
                    (screen.owner==null?"-":screen.owner.uuid)+"/"+sha;
        }
        private record Point(int seq,RoomBookmark mark){}
        // Additional page snapshots are bounded, session-local and never replace a disk pin.
        final Deque<Point> memory=new ArrayDeque<>();
        int memoryAt;
        boolean volatileSave;
        Point provisional;
        void remember(Point point){
            memory.removeIf(x->x.seq==point.seq);
            memory.addFirst(point);
            while(memory.size()>5)memory.removeLast();
            memoryAt=tick;
        }
        Point newest(){return memory.isEmpty()?last:memory.getFirst();}
        Point fallback(int failures){
            if(failures==0)return newest();
            return memory.stream().skip(failures).findFirst().orElse(null);
        }
        final RoomArchive archive;
        final String key;
        final boolean resumed;
        Point last;
        int serial,requestedAt,capturedAt,tryAgain;
        long sharedSave=-1;
        int resumePick,graceUntil,saveWarning,nextGrace;
        final RecoveryStore shelf;
        final Map<UUID,Integer> recovering=new HashMap<>();
        final Map<UUID,Integer> interrupted=new HashMap<>();
        final Map<UUID,Integer> lastManage=new HashMap<>();
        boolean needFresh;
        void info(ServerPlayer p,String text){packet.with(INFO,0,text).send(p);}
        void broadcast(String text){for(var p:members.keySet())if(face.near(p))info(p,text);}
        void manage(ServerPlayer p,GalPacket msg)throws IOException{
            if(lastManage.getOrDefault(p.getUUID(),-100)>tick-3&&msg.op()!=HISTORY)return;
            if(msg.op()==HISTORY){
                if(shelf.current()==null){info(p,"尚无可恢复的房间存档");return;}
                for(var entry:shelf.history()){
                    StoryState s=entry.mark().state();
                    String desc=(entry.id()==sharedSave?"共同确认 · ":"")+shelf.labels(entry)+" · "+s.dialogue().substring(0,8);
                    packet.with(HISTORY,0,entry.token()+" "+entry.time()+" "+desc).send(p);
                }
                return;
            }
            lastManage.put(p.getUUID(),tick);
            if(msg.op()==CHANGE_REFERENCE){changeReference(p);return;}
            if(msg.op()==PIN){
                StoryState state=agreed();
                if(state==null||last==null||last.seq!=journal.size()||!last.mark.state().equals(state)
                        ||shelf.current()==null||shelf.current().mark()!=last.mark){
                    if(state!=null&&RoomBookmark.savable(state)){needFresh=true;requestSave(state,true);}
                    info(p,"请等当前对白保存完成后再固定");return;
                }
                shelf.pin("manual",shelf.current());
                info(p,"已固定当前检查点，手动档将保留到下次固定");return;
            }
            var entry=shelf.find(msg.text());
            if(entry==null){info(p,"检查点已变化，请重新选择");return;}
            if(upload!=null){info(p,"存档写入中，请稍后再试");return;}
            shelf.rollback(entry);
            archive.published(key);
            broadcast("管理者已恢复房间存档，正在重新加载");
            close();
            var next=new Room(face,p,game,data,entry.mark());
            rooms.put(face,next);
            next.watch();
        }
        void fault(ServerPlayer p,Peer peer,int reason){
            if(recovering.containsKey(p.getUUID())&&peer.waitForSave>0)return;
            if(reason!=0&&peer.sent>0&&peer.sent<=journal.size()&&peer.restoring==null){
                Step sent=journal.get(peer.sent-1);
                // The first witness may arrive after FAULT, so a confirmation
                // already sent to this client must be protected immediately.
                if(RestoreCheck.protect(sent.action.kind(),sent.before)){
                    peer.recoveryFloor=peer.sent;
                    interrupted.put(p.getUUID(),peer.sent);
                }
            }
            if(reason==1)cautious=true;
            jump=null;
            discardClicks("recovery");
            Point failedHot=reason!=0&&peer.hot?peer.restoring:null;
            peer.restartAt=failedHot;peer.repairReload=failedHot!=null;peer.hot=false;
            peer.restoring=null;peer.failures=0;
            cancelFast();release(p);
            if(writer==p){writer=null;upload=null;}
            peer.present=peer.running=false;
            peer.catching=true;
            peer.waitForSave=failedHot==null?tick+1:0;
            if(recovering.isEmpty()&&tick>=nextGrace){graceUntil=tick+200;nextGrace=tick+300;}
            recovering.put(p.getUUID(),graceUntil);
            needFresh=true;
            // With nobody left to confirm an in-flight input, return to the
            // last checkpoint rather than replay a crashing click on a loop.
            Point safe=newest();
            if(reason!=0&&failedHot==null&&safe!=null&&safe.seq<journal.size()&&members.values().stream().noneMatch(other->
                    other.running&&!(other.catching&&other.waitForSave>0&&other.restoring==null&&other.sent==0))
                    &&journal.subList(safe.seq,journal.size()).stream().noneMatch(x->x.action.kind()==GalAction.Kind.PICK)){
                LOG.info("KRKR rollback unconfirmed steps={} to={}",journal.size(),safe.seq);
                journal.subList(safe.seq,journal.size()).clear();
                for(var other:members.values())if(other.recoveryFloor>safe.seq)other.recoveryFloor=0;
                interrupted.values().removeIf(seq->seq>safe.seq);
                trail.clear();provisional=null;
                held.clear();changedAt=tick;
                broadcast("没有可确认的新进度，已停在最近的安全存档");
            }
            tryAgain=failStreak=0;
            if(ballot!=null)ballot.suspend(p);
            com.mojang.logging.LogUtils.getLogger().warn("KRKR local recovery room={} step={} reason={}",packet.id(),journal.size(),reason);
            for(var other:participants())info(other,"有玩家正在重连，已停快进。最多等候 10 秒");
        }
        boolean holding(){return !recovering.isEmpty()&&tick<graceUntil;}
        void saveError(){
            if(tick>=saveWarning){broadcast("房间检查点写入失败，已保留上次存档");saveWarning=tick+300;}
        }
        ServerPlayer writer;
        RoomBookmark.Incoming upload;
        boolean afterPick;
        Room(Face f,ServerPlayer p,GalLibrary.Game g,ScreenData d,RoomBookmark initial){
            face=f;reference=owner=p.getUUID();game=g;data=d;url=d.url;
            archive=RoomArchive.of(f.level);key=saveKey(f,d,g.sha());
            shelf=archive.store(key);
            resumed=initial!=null;
            if(resumed&&shelf.current()!=null&&shelf.current().mark()==initial)resumePick=shelf.current().result();
            if(resumed){last=new Point(0,initial);remember(last);}
            var scope=archive.namespace(key).toString().getBytes(java.nio.charset.StandardCharsets.US_ASCII);
            packet=new GalPacket(ENTER,f.pos,f.side,++nextId,0,g.wire(),scope);
        }
        boolean dialogSettling(StoryState state,boolean protectedLoad){
            if(journal.isEmpty())return false;
            Step recent=journal.getLast();
            if(recent.clickId==0||!recent.witnessed)return false;
            int quiet=RestoreCheck.quietTicks(recent.before,state,protectedLoad);
            if(quiet>0)for(Peer peer:members.values()){
                if(peer.present&&!peer.catching&&tick-peer.changed<quiet)return true;
            }
            return false;
        }
        void requestSave(StoryState state,boolean manualPin){
            if(upload!=null||repair!=null||tick<tryAgain||!RoomBookmark.savable(state))return;
            if(provisional!=null&&provisional.seq==journal.size())return;
            if(last!=null&&last.seq==journal.size()&&last.mark.state().equals(state)){needFresh=false;return;}
            // A fault requests a fresh save too. Do not capture an intermediate
            // WAIT for a recovering peer before the other clients settle.
            if(!manualPin&&search!=null&&journal.size()==search.step+1&&dialogSettling(state,false))return;
            if(!manualPin&&!afterPick){
                boolean protectedLoad=members.values().stream().anyMatch(peer->peer.recoveryFloor>0&&peer.waitForSave>0);
                if((!needFresh||protectedLoad)&&dialogSettling(state,protectedLoad))return;
            }
            boolean temporary=last!=null&&!needFresh&&!state.voting()&&!afterPick&&tick-capturedAt<300
                    &&(fast!=null||tick-changedAt<30);
            if(temporary&&(tick-memoryAt<80||newest().seq==journal.size()))return;
            ServerPlayer candidate=null;
            for(var p:participants()){
                if((data.rightsFor(p)&ScreenRights.INTERACT)==0)continue;
                if(p.getUUID().equals(reference)){candidate=p;break;}
                if(candidate==null)candidate=p;
            }
            if(candidate==null)return;
            capture(candidate,state,temporary);
        }
        void capture(ServerPlayer candidate,StoryState state,boolean temporary){
            volatileSave=temporary;writer=candidate;requestedAt=tick;
            upload=new RoomBookmark.Incoming(++serial,journal.size(),state);
            new GalPacket(CAPTURE_ROOM,face.pos,face.side,packet.id(),upload.seq,""+upload.serial,state.wire()).send(writer);
        }
        void cancelSave(){
            upload=null;writer=null;tryAgain=tick+Math.min(600,20<<Math.min(5,failStreak++));
        }
        void savePart(ServerPlayer p,GalPacket msg){
            if(p!=writer||upload==null||upload.serial!=msg.value())return;
            if(msg.op()==ROOM_FAIL||(data.rightsFor(p)&ScreenRights.INTERACT)==0){cancelSave();return;}
            try{
                var mark=upload.add(msg);
                if(mark==null)return;
                if(repair!=null&&repair.captureToken==upload.serial){
                    upload=null;writer=null;
                    repair.accept(p,mark);
                    return;
                }
                if(upload.seq!=journal.size()||!mark.state().equals(agreed())){upload=null;writer=null;return;}
                if(volatileSave){
                    remember(new Point(upload.seq,mark));
                    upload=null;writer=null;tryAgain=failStreak=0;return;
                }
                var saved=shelf.save(mark,0);
                if(participants().size()>=2)sharedSave=saved.id();
                archive.published(key);
                needFresh=false;tryAgain=failStreak=0;
                last=new Point(upload.seq,mark);remember(last);capturedAt=tick;

                com.mojang.logging.LogUtils.getLogger().info("KRKR saved room={} seq={} kind={} bytes={} noText={}",
                        packet.id(),upload.seq,mark.state().mode(),mark.body().length,RoomBookmark.unreportedText(mark.state()));
                if(!mark.state().voting()&&last.seq==journal.size())afterPick=false;
                upload=null;writer=null;
            }catch(IOException|IllegalArgumentException bad){saveError();cancelSave();}
        }
        // Never derive a layout from an old save or a different line. A
        // participant using remote geometry cannot become a layout source.
        DialogueLayout sourceBox(Peer target,int step,StoryState page){
            if(!page.idlePage()||step!=journal.size())return null;
            DialogueLayout seen=null;
            for(var entry:members.entrySet()){
                Peer other=entry.getValue();
                if(other==target||other.followingBox||!other.layouts||other.ack!=step||tick-other.boxChanged<4||
                        other.box.box()==null||!page.equals(other.state)||!other.settled(tick)||!eligible(entry.getKey()))continue;
                if(seen!=null&&!seen.equals(other.box.box()))return null;
                seen=other.box.box();
            }
            return seen;
        }
        void alignBoxes(){
            for(var entry:members.entrySet()){
                Peer dst=entry.getValue();
                if(!dst.followingBox||dst.restoring!=null||dst.box.id()<=0||
                        !dst.settled(tick)||!dst.state.idlePage())continue;
                var box=sourceBox(dst,dst.ack,dst.state);
                if(!dst.alignment.request(dst.box,box,tick,dst.heard))continue;
                new GalPacket(DIALOGUE_LAYOUT,face.pos,face.side,packet.id(),dst.ack,
                        dst.box.id()+":"+box.wire(),dst.state.wire()).send(entry.getKey());
            }
        }
        void restore(ServerPlayer p,Peer peer,Point point){
            restore(p,peer,point,false);
        }
        void restore(ServerPlayer p,Peer peer,Point point,boolean hot){
            // Loading after the title script takes ownership can leave its
            // menu callbacks in place despite a matching dialogue. If this VM
            // passed a usable intro before the bookmark arrived, start with
            // the bookmark already queued. READY creates a new peer with no
            // previous intro, so the handoff cannot repeat for this request.
            if(!hot&&peer.catching&&peer.sent==0&&peer.sawIntro&&peer.state!=null
                    &&peer.state.mode()!=StoryState.Mode.INTRO){
                peer.waitForSave=0;
                peer.running=false;
                peer.restartAt=point;
                LOG.info("KRKR missed intro room={} peer={} step={} mode={}",packet.id(),p.getId(),point.seq,peer.state.mode());
                packet.with(SYNC,0,"").send(p);
                return;
            }
            peer.hot=hot;
            peer.from=point.seq;peer.restoring=point;peer.token=++serial;peer.started=tick;
            var layout=peer.layouts&&!hot&&!peer.slowRetry?sourceBox(peer,point.seq,point.mark.state()):null;
            if(layout!=null&&RestoreCheck.needsTitleSetup(point.mark.state(),
                    journal.stream().limit(point.seq).map(Step::before)))layout=null;
            peer.fastLoad=layout!=null;
            if(!hot)peer.followingBox=peer.fastLoad;
            String header=layout==null?""+peer.token:peer.token+":"+layout.wire();
            new GalPacket(hot?HOT_LOAD:LOAD_ROOM,face.pos,face.side,packet.id(),point.seq,header,point.mark.state().wire()).send(p);
            point.mark.send(packet,peer.token,m->m.send(p));
        }
        void failed(ServerPlayer p,Peer peer){
            Point target=peer.restoring;
            peer.restoring=null;peer.running=false;
            if(peer.fastLoad){
                // Never fall back to an older story just because the box was incompatible.
                peer.fastLoad=false;peer.slowRetry=true;peer.restartAt=target;
                packet.with(SYNC,0,"").send(p);
                return;
            }
            if(peer.hot){
                // Retry this exact point once, in a clean VM. Never rewind the healthy clients.
                peer.hot=false;peer.restartAt=target;peer.repairReload=true;
                packet.with(SYNC,0,"").send(p);
                return;
            }
            if(peer.repairReload||++peer.failures>1||peer.recoveryFloor==0&&fallback(peer.failures)==null){
                if(refresh!=null&&refresh.player==p&&refresh.request==jump){
                    LOG.warn("KRKR refresh canceled step={} reason=load",jump.seq);
                    info(jump.by,"播放器重载失败，本次跳转已取消");
                    jump=null;refresh=null;
                }
                peer.present=false;
                peer.restartAt=null;peer.repairReload=false;
                recovering.remove(p.getUUID());
                progress(p,-1,"恢复失败 · 已停止自动重试");
                info(p,"无法恢复本机进度，已停止自动重试。请打开 Gal → 恢复");
                return;
            }
            packet.with(SYNC,0,"").send(p);
        }
        void loaded(ServerPlayer p,Peer peer,GalPacket msg){
            Point point=peer.restoring;
            if(point==null||msg.value()!=peer.token)return;
            if(msg.op()==ROOM_FAIL||!Arrays.equals(point.mark.state().wire(),msg.data())){
                failed(p,peer);return;
            }
            try{shelf.confirm(point.mark);}catch(IOException ignored){saveError();}
            if(point==provisional){
                provisional=null;
                if(point.seq==journal.size()){
                    remember(point);needFresh=true;
                }
            }
            peer.followingBox=DialogueLayout.followingAfterLoad(peer.followingBox,peer.hot,peer.fastLoad,msg.text());
            peer.hot=false;peer.repairReload=false;
            peer.fastLoad=peer.slowRetry=false;
            peer.loadedNanos=System.nanoTime();
            peer.restoring=null;peer.sent=point.seq;
            peer.report(point.seq,point.mark.state(),tick);
        }
        void reset(ServerPlayer p,int phase,boolean layouts){
            if(phase==0&&ballot!=null)ballot.suspend(p);
            release(p);
            if(writer==p)cancelSave();
            var old=members.get(p);
            var peer=new Peer();
            peer.layouts=layouts&&phase==1;
            if(peer.layouts)packet.with(DIALOGUE_LAYOUT,-1,DialogueLayout.CAPABILITY).send(p);
            peer.slowRetry=old.slowRetry;
            peer.present=phase!=0;peer.running=phase==1;peer.changed=tick;peer.retries=old.retries;
            peer.failures=old.failures;
            peer.restartAt=old.restartAt;peer.repairReload=old.repairReload;peer.repairedSeq=old.repairedSeq;
            peer.nudgedSeq=old.nudgedSeq;peer.retriedJump=old.retriedJump;
            peer.waitForSave=old.waitForSave;
            peer.recoveryFloor=old.recoveryFloor;
            peer.enterNanos=phase==0?0:old.enterNanos==0?System.nanoTime():old.enterNanos;
            peer.activeNanos=phase==2||old.activeNanos==0?System.nanoTime():old.activeNanos;
            members.put(p,peer);
            if(!peer.running){peer.catching=peer.present&&(newest()!=null||!journal.isEmpty()||peer.restartAt!=null);return;}
            if(peer.restartAt!=null){
                var target=peer.restartAt;peer.restartAt=null;peer.catching=true;
                progress(p,85,"正在重载本机播放器 · 其他玩家的进度已保留");
                restore(p,peer,target);return;
            }
            if(peer.recoveryFloor>0||peer.waitForSave>0&&peer.failures==0){
                peer.catching=true;peer.waitForSave=tick+1;return;
            }
            var point=fallback(peer.failures);
            peer.catching=point!=null||!journal.isEmpty();
            if(point!=null)restore(p,peer,point);
        }
        void arrive(ServerPlayer p,Peer peer){
            if(repair!=null||peer.restoring!=null||!peer.settled(tick)||peer.ack!=journal.size())return;
            for(var other:members.values()){
                if(other==peer||!other.present||other.catching)continue;
                if(!other.settled(tick)||other.ack!=peer.ack||!peer.state.equals(other.state))return;
            }
            peer.catching=false;peer.failures=0;peer.retries=0;peer.recoveryFloor=0;
            interrupted.remove(p.getUUID());
            if(recovering.remove(p.getUUID())!=null&&recovering.isEmpty())
                for(var other:participants())if(other!=p)progress(other,100,"同伴已追上房间进度");
            long now=System.nanoTime();
            var log=com.mojang.logging.LogUtils.getLogger();
            log.info("KRKR sync room={} via={} from={} to={} trackingMs={} activeMs={} restoreAckMs={}",
                    packet.id(),peer.loadedNanos==0?"replay":"checkpoint",peer.from,peer.ack,
                    (now-peer.enterNanos)/1000000,(now-peer.activeNanos)/1000000,
                    peer.loadedNanos==0?-1:(peer.loadedNanos-peer.activeNanos)/1000000);
            packet.with(CAUGHT_UP,peer.ack,"").send(p);
        }
        Set<ServerPlayer> participants(){
            Set<ServerPlayer> result=new LinkedHashSet<>();
            members.forEach((p,peer)->{if(peer.present&&!peer.catching&&face.near(p))result.add(p);});
            return result;
        }
        StoryState agreed(){
            StoryState common=null;
            for(Peer peer:members.values()){
                if(!peer.present||peer.catching)continue;
                if(!peer.settled(tick)||peer.ack!=journal.size())return null;
                if(common==null)common=peer.state;
                else if(!common.equals(peer.state))return null;
            }
            // KAGEnv reports a chart marker independent of the outer envplay
            // cursor. Even unanimous clients must enter the voted route.
            if(common!=null&&!journal.isEmpty()){
                Step last=journal.getLast();
                if(last.action.kind()==GalAction.Kind.PICK){
                    var expected=last.before.choices().get(last.action.arg()).target();
                    if(common.equals(last.before)||last.before.chart().contains("*")&&expected.startsWith("*")
                            &&!common.chart().endsWith(expected))return null;
                }
            }
            return common;
        }
        GalPacket ordered(Step step,Peer peer,int seq){
            if(step.action.kind()==GalAction.Kind.NEXT&&!peer.catching){
                // The active group must still be on its exact pre-jump probe.
                // Historical catch-up instead checks the saved Step.before.
                return new GalPacket(APPLY,face.pos,face.side,packet.id(),seq,step.action.wire(),
                        java.nio.ByteBuffer.allocate(4).putInt(peer.jumpProbe).array());
            }
            return packet.with(APPLY,seq,step.action.wire());
        }
        void send(ServerPlayer p,Peer peer,int seq){
            var step=journal.get(seq-1);
            if(peer.pointer!=null)return;
            if(peer.stagedScene==step&&!peer.catching&&tick-peer.dispatchAt<0)return;
            peer.stagedScene=null;
            peer.sent=seq;peer.delivered=tick;
            if(ROTATE_PLAYERS&&!peer.catching&&step.action.kind()==GalAction.Kind.NEXT)peer.liveJumps.sent(tick);
            if(step.action.kind()==GalAction.Kind.CLICK){
                deliver(p,peer,new GalClick(step.clickId,++serial,seq,step.source,false,step.action,step.before));
            }else ordered(step,peer,seq).send(p);
        }
        void commit(StoryState before,GalAction action){
            commit(before,action,null);
        }
        void commit(StoryState before,GalAction action,Press press){
            if(search!=null&&(journal.size()!=search.step||press==null||press.local||action.arg()!=0
                    ||before==null||!before.notice()))search=null;
            if(action.kind()==GalAction.Kind.PICK)afterPick=true;
            provisional=null;
            if(press==null)discardClicks("intervening_"+action.kind());
            journal.add(new Step(before,action,press==null?0:press.id,press==null?null:press.source,false));
            changedAt=tick;
            if(failStreak>0){tryAgain=0;failStreak=0;}
            // Stage only the initial live scene dispatch. advance() will
            // revisit unsent peers and require their exact page. Bind to
            // the Step object so reuse of a rolled-back number is harmless.
            if(action.kind()==GalAction.Kind.NEXT&&action.arg()==1){
                int ordinal=0;
                for(var peer:members.values()){
                    if(!peer.running||peer.catching||peer.sent!=journal.size()-1)continue;
                    peer.stagedScene=journal.getLast();
                    peer.dispatchAt=tick+JumpWindow.delay(ordinal++);
                }
            }
            members.forEach((p,peer)->{
                peer.closedNotice=peer.branchPage=null;
                peer.branchProbe=0;
                if(peer.running&&!peer.catching&&peer.sent==journal.size()-1)send(p,peer,journal.size());
            });
        }
        void release(ServerPlayer p){
            if(repair!=null&&repair.group.contains(p))repair.cancelJump();
            if(search!=null&&search.group.contains(p))search=null;
            if(fast!=null&&fast.by==p)cancelFast();
            if(shortcutOwner==p)shortcutOwner=null;
            clicks.removeIf(press->{
                if(press.by!=p)return false;
                trace(press,"operator_left");return true;
            });
            var peer=members.get(p);
            if(peer!=null&&peer.pointer!=null){
                logDelivery(p,peer.pointer,"cancelled",peer.state);
                peer.pointer=null;
            }
            for(int key:List.copyOf(held.keySet()))if(held.get(key).by==p)up(key);
        }
        void up(int key){
            var h=held.remove(key);
            if(h!=null)commit(null,h.remote?GalAction.physical(GalAction.Kind.UP,key,0,0,false):GalAction.key(key,false));
        }
        // A native movie skip is transient. Replaying it as a story click would hit
        // the title menu on clients that already finished the movie.
        StoryState movie;
        int movieRequest, movieSeq, movieUntil;
        void requestMovieSkip(StoryState at){
            if(movie!=null && movie.sameMovie(at) && movieSeq==journal.size() && tick<movieRequest+20)return;
            movie=at; movieRequest=tick; movieUntil=tick+300; movieSeq=journal.size();
            members.forEach(this::tryMovieSkip);
        }
        void tryMovieSkip(ServerPlayer player,Peer peer){
            if(movie==null || peer.movieRequest==movieRequest || !peer.running || !peer.present ||
                    peer.catching || peer.restoring!=null || peer.ack!=movieSeq || peer.sent!=movieSeq ||
                    !movie.sameMovie(peer.state) || !face.near(player))return;
            peer.movieRequest=movieRequest;
            packet.binary(SKIP_MOVIE,movieSeq,peer.state.wire()).send(player);
        }
        // Clicks and key chords can arrive during text rendering, an animation
        // or the four-tick settle interval. Require the same scene and ordered
        // stream, but reserve the stricter bookmark check for automatic pages.
        boolean canInteract(Peer origin,boolean keys){
            if(repair!=null||jump!=null)return false;
            var at=origin.state;
            if(at==null||at.voting()||at.mode()==StoryState.Mode.BLOCK)return false;
            for(Peer peer:members.values()){
                if(!peer.present||peer.catching)continue;
                var s=peer.state;
                if(!peer.running||s==null||peer.restoring!=null||peer.pointer!=null||s.voting()||s.mode()==StoryState.Mode.BLOCK
                        ||tick-peer.heard>=65||peer.sent!=journal.size())return false;
                if(!keys && peer.ack!=peer.sent)return false;
                if(!at.sameRoute(s))return false;
                if(at.stable()&&s.stable()&&!at.equals(s))return false;
                if((at.mode()==StoryState.Mode.STOP)!=(s.mode()==StoryState.Mode.STOP))return false;
                if(!keys&&((at.mode()==StoryState.Mode.WAIT)!=(s.mode()==StoryState.Mode.WAIT)))return false;
            }
            return true;
        }
        void trace(Press press,String result){
            LOG.info("KRKR click room={} id={} from={} source={} seq={} view={} queue={} result={}",
                    packet.id(),press.id,press.by.getId(),press.source,press.seq,
                    press.scene==null?"none":press.scene.mode(),clicks.size(),result);
        }
        void logDelivery(ServerPlayer p,GalClick click,String result,StoryState state){
            LOG.info("KRKR pointer room={} id={} ticket={} peer={} step={} local={} before={} after={} result={}",
                    packet.id(),click.id(),click.ticket(),p.getId(),click.step(),click.local(),
                    click.before().mode(),state==null?"none":state.mode(),result);
        }
        void discardClicks(String reason){
            while(!clicks.isEmpty())trace(clicks.removeFirst(),reason);
        }
        boolean pointerBusy(){
            return members.values().stream().anyMatch(peer->peer.pointer!=null&&!peer.catching);
        }
        void deliver(ServerPlayer p,Peer peer,GalClick click){
            peer.pointer=click;
            peer.pointerSince=peer.delivered=tick;
            logDelivery(p,click,"dispatch",peer.state);
            click.dispatch(packet).send(p);
        }
        void pointerAck(ServerPlayer p,Peer peer,GalPacket msg){
            var click=peer.pointer;
            if(click==null)return;
            try{
                var result=click.result(msg);
                var seen=GalClick.view(msg);
                if(click.step()!=peer.sent||click.local()&&peer.ack!=click.step())return;
                peer.pointer=null;
                if(!click.local()){
                    peer.lastClickId=click.id();
                    peer.lastClickResult=result;
                    Step entry=journal.get(click.step()-1);
                    if(entry.unconfirmedClick()&&entry.clickId==click.id()&&result!=GalClick.Result.GUARDED){
                        journal.set(click.step()-1,new Step(entry.before,entry.action,entry.clickId,entry.source,true));
                    }
                }else if(search!=null&&search.step==click.step()&&search.group.contains(p)
                        &&click.before().notice()&&click.action().arg()==0&&result!=GalClick.Result.GUARDED){
                    peer.closedNotice=click.before();
                }
                peer.report(click.step(),seen,tick);
                peer.changed=tick;
                logDelivery(p,click,result.name(),seen);
                // A guarded step consumes its sequence but never proves a successful action.
                // Invalidate old coordinates on any boundary, including private returns.
                if(result==GalClick.Result.GUARDED||!seen.acceptsClickFrom(click.before())){
                    clicks.removeIf(next->{
                        if(next.by!=p||result!=GalClick.Result.GUARDED&&seen.acceptsClickFrom(next.scene))return false;
                        trace(next,"view_changed");return true;
                    });
                }
                if(result==GalClick.Result.GUARDED&&tick>=peer.cooldown){
                    peer.cooldown=tick+40;
                    info(p,"点击前界面已变化，已拦截旧操作");
                }
            }catch(IllegalArgumentException ignored){
                LOG.debug("KRKR stale pointer receipt room={} peer={} step={}",packet.id(),p.getId(),msg.value());
            }
        }
        boolean settlingNotice(Peer peer,StoryState scene){
            return GalClick.settlingNotice(scene,tick-peer.changed,search!=null&&search.step==journal.size());
        }
        // A delayed report must not turn a common OK button into a
        // private gesture. Bind the click to the exact live NEXT and its
        // original players. This never extends the press or search deadline.
        private GalClick.NoticeScope noticeScope(Press press){
            var pending=press.confirmation;
            var before=journal.getLast().before;
            boolean split=false;
            for(var p:pending.request.group){
                var other=members.get(p);
                boolean fresh=other.heard>pending.queuedAt&&other.ack==press.seq&&other.settled(tick);
                var scope=GalClick.noticeScope(press.scene,other.state,before,tick-pending.queuedAt,fresh);
                if(scope==GalClick.NoticeScope.PENDING)return scope;
                if(scope==GalClick.NoticeScope.LOCAL)split=true;
            }
            return split?GalClick.NoticeScope.LOCAL:GalClick.NoticeScope.SHARED;
        }
        boolean privateMenu(Peer peer,StoryState scene){
            if(scene==null||!scene.overlay())return false;
            if(peer.catching||jump!=null||ballot!=null||repair!=null)return true;
            // Wait through the native fade before assigning a lone notice to
            // this player. A shared press stays queued until all views match.
            if(settlingNotice(peer,scene))return false;
            return !pointerBusy()&&participants().stream().anyMatch(p->!scene.equals(members.get(p).state));
        }
        boolean operator(ServerPlayer p,Peer peer){
            return peer!=null&&peer.running&&peer.present&&peer.restoring==null&&peer.state!=null
                    &&tick-peer.heard<65&&face.near(p)&&ScreenSpace.near(p,face.pos,64)
                    &&(data.rightsFor(p)&ScreenRights.INTERACT)!=0;
        }
        void enqueueClick(ServerPlayer p,int seq,GalAction action,GalClick.Source source,StoryState scene){
            Peer peer=members.get(p);
            NoticePress confirmation=peer!=null&&!peer.catching&&scene!=null&&scene.notice()&&action.arg()==0
                    &&search!=null&&search.step==seq&&seq==journal.size()&&search.group.contains(p)
                    &&jump==null&&ballot==null&&repair==null?new NoticePress(search,tick):null;
            boolean local=confirmation==null&&peer!=null&&privateMenu(peer,scene);
            // On a stable page the last click of a full burst may wait for
            // fifteen rounds of KAG polls and peer receipts. Never renew its
            // deadline on retry or extend a transient / private gesture.
            int ttl=scene!=null&&scene.stable()&&!local
                    ?Math.max(CLICK_TTL,(clicks.size()+1)*TICKS_PER_CLICK):CLICK_TTL;
            Press press=new Press(++clickId,p,seq,scene,action,source,local,tick+ttl,null,confirmation);
            if(!operator(p,peer)||!action.valid()||scene==null||!scene.clickable()
                    ||seq<peer.ack||seq>peer.sent||peer.catching&&!local){
                trace(press,"unavailable");return;
            }
            if(fast!=null){cancelFast();discardClicks("fast");trace(press,"cancel_fast");return;}
            if(!local&&(repair!=null||jump!=null||holding()||ballot!=null)){
                trace(press,"room_busy");return;
            }
            if(scene.movie()&&action.arg()==0){
                if(peer.pointer==null&&peer.ack==peer.sent&&scene.sameMovie(peer.state)){
                    requestMovieSkip(peer.state);trace(press,"movie_skip");
                }else trace(press,"movie_changed");
                return;
            }
            if(clicks.size()>=MAX_CLICKS){
                trace(press,"full");
                if(tick>=peer.cooldown){peer.cooldown=tick+40;info(p,"点击队列已满，请稍候");}
                return;
            }
            clicks.addLast(press);
            trace(press,"queued");
        }
        // A cold reload can exceed the normal click TTL. Keep only the first
        // shared press made on the verified dialogue, bounded by this reload.
        void holdReturnClick(ServerPlayer late,StoryState page){
            Press keep=null;
            while(!clicks.isEmpty()){
                Press next=clicks.removeFirst();
                if(keep==null&&next.by!=late&&!next.local&&next.waitFor==null
                        &&page.equals(next.scene)&&operator(next.by,members.get(next.by))){
                    keep=new Press(next.id,next.by,journal.size(),page,next.action,next.source,false,graceUntil,late,null);
                    trace(keep,"await_return");
                }else trace(next,"menu_recovery");
            }
            if(keep!=null)clicks.addFirst(keep);
        }
        // Dispatch at most one gesture per tick. Never send a return intended
        // for a private settings overlay to the rest of the room.
        void flushClicks(){
            // The probe and bookmark capture each have their own deadline.
            if(repair!=null&&repair.menuReturn())return;
            while(!clicks.isEmpty()){
                Press press=clicks.getFirst();
                Peer peer=members.get(press.by);
                if(tick>=press.expires||!operator(press.by,peer)){
                    clicks.removeFirst();trace(press,tick>=press.expires?"expired":"operator_lost");continue;
                }
                if(peer.pointer!=null||!press.local&&pointerBusy())return;
                if(peer.ack!=peer.sent)return;
                if(holding())return;
                if(press.waitFor!=null){
                    Peer back=members.get(press.waitFor);
                    if(back==null||!back.present||back.catching||press.seq!=journal.size()
                            ||!press.scene.equals(agreed())){
                        clicks.removeFirst();trace(press,"return_not_confirmed");continue;
                    }
                }
                if(!peer.state.acceptsClickFrom(press.scene)){
                    clicks.removeFirst();trace(press,"view_changed");continue;
                }
                boolean local;
                if(press.confirmation!=null){
                    var request=press.confirmation.request;
                    if(request!=search||tick>=request.expires||press.seq!=journal.size()||peer.ack!=press.seq
                            ||peer.catching||repair!=null||ballot!=null||jump!=null||fast!=null
                            ||!request.group.equals(participants())||!operator(request.by,members.get(request.by))){
                        clicks.removeFirst();trace(press,"notice_changed");continue;
                    }
                    var scope=noticeScope(press);
                    if(scope==GalClick.NoticeScope.PENDING)return;
                    local=scope==GalClick.NoticeScope.LOCAL;
                }else local=privateMenu(peer,peer.state);
                if(press.local&&!local||peer.catching&&!local||fast!=null||
                        !local&&(repair!=null||jump!=null||ballot!=null)){
                    clicks.removeFirst();trace(press,"scope_changed");continue;
                }
                if(local){
                    clicks.removeFirst();trace(press,"local");
                    deliver(press.by,peer,new GalClick(press.id,++serial,peer.ack,press.source,true,press.action,peer.state));
                    return;
                }
                if(peer.ack!=journal.size()||!canInteract(peer,false))return;
                for(var other:members.values()){
                    if(other.present&&!other.catching&&!other.state.acceptsClickFrom(press.scene))return;
                }
                clicks.removeFirst();trace(press,"shared");
                commit(peer.state,press.action,press);
                shortcutOwner=press.by;shortcutUntil=tick+60;shortcutSeq=journal.size();
                return;
            }
        }
        void input(ServerPlayer p,int seq,GalAction a,boolean remote){
            Peer member=members.get(p);
            if(member==null||!member.running||!member.present||member.restoring!=null||!a.valid()
                    ||a.kind()==GalAction.Kind.CLICK)return;
            // A return click in a private overlay must never reach another
            // player's dialogue or selection buttons.
            if(member.state!=null&&member.state.menu()&&!a.release()&&(member.catching||jump!=null||ballot!=null
                    ||repair!=null||participants().stream().anyMatch(other->!member.state.equals(members.get(other).state)))){
                if(member.pointer==null&&(repair==null||!repair.menuReturn())&&seq==member.ack&&tick-member.heard<65&&(a.kind()==GalAction.Kind.WHEEL||
                        a.kind()==GalAction.Kind.DOWN&&a.arg()==256))
                    new GalPacket(MENU_INPUT,face.pos,face.side,packet.id(),seq,a.wire(),member.state.wire()).send(p);
                return;
            }
            if(member.catching)return;
            if(a.release()){
                if(fast!=null&&!toChoice&&fast.by==p&&(a.arg()==341||a.arg()==345))cancelFast();
                var h=held.get(a.arg());
                if(h!=null&&h.by==p){held.remove(a.arg());commit(null,a);}
                return;
            }
            if(repair!=null||jump!=null)return;
            if(fast!=null){
                if(!a.keyboard())return;
                if(!a.repeated())cancelFast();
            }
            if(holding()||ballot!=null||seq<0||seq>journal.size())return;
            if(member.state!=null && member.state.movie() && member.sent==seq && member.ack==seq
                    && tick-member.heard<65 && a.kind()==GalAction.Kind.DOWN
                    && (a.arg()==257||a.arg()==335||a.arg()==32)&&(a.modifiers()&15)==0){
                requestMovieSkip(member.state);
                return;
            }
            if(!remote&&a.kind()==GalAction.Kind.DOWN&&(a.arg()==341||a.arg()==345)){
                if(member.state!=null&&!member.state.voting())startFast(p,false,0);
                return;
            }
            boolean keyboard=a.keyboard();
            if(keyboard&&member.state!=null&&(a.modifiers()&15)==0
                    &&(a.arg()==257||a.arg()==335||a.arg()==32)
                    &&a.kind()!=GalAction.Kind.UP){
                boolean waiting=member.state.mode()==StoryState.Mode.WAIT;
                for(Peer other:members.values())if(other.present&&!other.catching&&other.state!=null
                        &&waiting!=(other.state.mode()==StoryState.Mode.WAIT))return;
            }
            // Key down, characters, repeats, chords and key up form a stream;
            // they cannot wait for an engine heartbeat between individual keys.
            if((!keyboard&&seq!=journal.size())||(keyboard&&journal.size()-seq>128))return;
            StoryState anchor=agreed();
            if(anchor!=null&&anchor.voting())return;
            if(anchor==null&&!canInteract(member,keyboard)){
                if(member.state!=null&&member.state.idlePage())return;
                if(tick>=member.cooldown){
                    member.cooldown=tick+40;
                    info(p,"正在同步不同的剧情位置，分支请用聊天投票");
                }
                return;
            }
            if(a.kind()==GalAction.Kind.DOWN){
                var other=held.putIfAbsent(a.arg(),new Held(p,remote,tick));
                if(other!=null&&(other.by!=p||!a.repeated()))return;
            }
            commit(anchor,a);
            if(a.kind()==GalAction.Kind.DOWN&&!a.repeated()){
                shortcutOwner=p;shortcutUntil=tick+40;shortcutSeq=journal.size();
            }
        }
        void watch(){
            for(ServerPlayer player:face.level.players()){
                if(face.near(player)&&!members.containsKey(player)){
                    var peer=new Peer();peer.changed=tick;
                    peer.recoveryFloor=interrupted.getOrDefault(player.getUUID(),0);
                    members.put(player,peer);
                    if(face.level.getBlockEntity(face.pos) instanceof ScreenBlockEntity panel)
                        panel.sendFaceTo(player,data);
                    packet.send(player);
                    if(player.getUUID().equals(reference))members.keySet().forEach(this::announceReference);
                    else announceReference(player);
                }
            }
            for(var player:List.copyOf(members.keySet()))if(!face.near(player)){
                leave(player);members.remove(player);
            }
            checkHeartbeats();
            electReference();
            alignBoxes();
            if(fast!=null&&(!ScreenSpace.near(fast.by,face.pos,64)||(fast.remote&&!fast.by.getMainHandItem().is(ItemRegistry.GAL_REMOTE.get()))
                    ||!face.near(fast.by)||(data.rightsFor(fast.by)&ScreenRights.INTERACT)==0
                    ||(!toChoice&&tick-fast.when>20*300)))cancelFast();
            for(int key:List.copyOf(held.keySet())){
                Held h=held.get(key);
                if(!ScreenSpace.near(h.by,face.pos,64)||(h.remote&&!h.by.getMainHandItem().is(ItemRegistry.GAL_REMOTE.get()))
                        ||(data.rightsFor(h.by)&ScreenRights.INTERACT)==0||tick-h.when>20*180)up(key);
            }
        }
        // A single player may renew their browser between rapid jumps. Keep
        // the other VMs on the verified page. Never restart the whole room.
        static final boolean ROTATE_PLAYERS=Boolean.getBoolean("webdisplays.krkr.rotatePlayers");
        boolean refreshBeforeJump(StoryState page){
            if(!ROTATE_PLAYERS)return false;
            if(refresh!=null||jump.resumed||!page.idlePage()||ballot!=null||repair!=null||afterPick||
                    !held.isEmpty()||!clicks.isEmpty()||!recovering.isEmpty()||last==null||
                    last.seq!=journal.size()||!page.equals(last.mark.state())||pointAt(page)!=last)return false;
            var group=participants();
            if(group.size()<2||group.size()!=members.size())return false;
            ServerPlayer next=null;
            for(var p:group){
                var peer=members.get(p);
                if(!peer.settled(tick)||peer.restoring!=null||peer.menuHint||peer.catching)return false;
                if(peer.liveJumps.due(tick)&&(next==null||next==jump.by))next=p;
            }
            if(next==null)return false;
            // A new probe token invalidates pre-restart samples on every VM.
            jump=new PendingJump(jump.by,jump.mode,page,jump.seq,tick+500,++serial,false);
            refresh=new Refresh(jump,next,Set.copyOf(group));
            Peer target=members.get(next);
            target.restartAt=last;target.repairReload=true;
            target.running=false;target.catching=true;
            LOG.info("KRKR refresh begin step={} peer={}",jump.seq,next.getId());
            for(var p:group)info(p,p==next?"连续跳转 · 正在重载本机播放器并核对存档":"连续跳转 · 等待同伴重新载入存档");
            packet.with(SYNC,0,"").send(next);
            return true;
        }
        boolean waitingForRefresh(){
            if(refresh==null)return false;
            if(jump!=refresh.request){refresh=null;return false;}
            Peer target=members.get(refresh.player);
            boolean valid=tick<jump.expires&&journal.size()==jump.seq&&repair==null&&ballot==null&&
                    members.keySet().equals(refresh.group)&&face.near(jump.by)&&ScreenSpace.near(jump.by,face.pos,64)&&
                    (data.rightsFor(jump.by)&ScreenRights.INTERACT)!=0;
            if(valid)for(var p:refresh.group){
                if(!face.near(p)){valid=false;break;}
                if(p==refresh.player)continue;
                Peer other=members.get(p);
                if(!other.running||!other.present||other.catching||other.ack!=jump.seq||
                        !jump.before.equals(other.state)){valid=false;break;}
            }
            if(valid&&(target.catching||!target.running))return true;
            if(valid&&target.present&&target.loadedNanos>0&&target.sent==jump.seq&&target.ack==jump.seq&&
                    jump.before.equals(target.state))return false;
            LOG.warn("KRKR refresh canceled step={}",jump.seq);
            info(jump.by,"播放器未能在原页面重新同步，本次跳转已取消");
            jump=null;refresh=null;
            return false;
        }
        // A matching WAIT from before the settings panel opened is not a
        // valid acknowledgement. Require an engine poll after this request.
        boolean jumpReady(){
            if(pointerBusy()||holding())return false;
            // A rapid-load confirmation can expose the right text under an
            // intermediate tag. Do this before sending the first probe; its
            // reply also updates peer.changed. Never retarget a different page.
            if(refresh==null&&jump.sample!=checkedDialogProbe&&!jump.resumed&&!journal.isEmpty()&&
                    RoomBookmark.dialogQuietTicks(journal.getLast().before,jump.before)>0){
                // Even without a renderer restart, probe only after the
                // confirmation has settled on every active participant.
                boolean rotating=ROTATE_PLAYERS&&members.size()>1&&
                        members.values().stream().anyMatch(x->x.liveJumps.due(tick));
                StoryState settled=agreed();
                if(settled==null||dialogSettling(settled,rotating))return false;
                if(!jump.before.equals(settled)){
                    if(!JumpWindow.sameTextPage(jump.before,settled))return false;
                    jump=new PendingJump(jump.by,jump.mode,settled,jump.seq,jump.expires,++serial,false);
                }
                checkedDialogProbe=jump.sample;
            }
            // After a vote, a WAIT may be visible while the branch is still
            // entering its first scene. Probe only after the page settles.
            if(jump.mode==4&&!journal.isEmpty()&&journal.getLast().action.kind()==GalAction.Kind.PICK){
                for(var p:participants()){
                    var peer=members.get(p);
                    if(peer.jumpProbe!=jump.sample&&tick-peer.changed<40)return false;
                }
            }
            boolean ready=true;
            for(var p:participants()){
                Peer peer=members.get(p);
                if(peer.jumpProbe!=jump.sample){
                    peer.jumpProbe=jump.sample;
                    packet.with(PROBE,jump.sample,"").send(p);
                }
                if(peer.sample!=jump.sample||!peer.settled(tick)||peer.ack!=jump.seq||
                        !jump.before.equals(peer.state))ready=false;
            }
            return ready;
        }
        // A NEXT may pause on a single-OK notification. Only the players can
        // dismiss it. Continue once, after their ordered click, fresh consensus
        // on a new page, and the usual probe and bookmark checks.
        void checkChoiceSearch(){
            var request=search;
            if(request==null)return;
            if(tick>=request.expires||jump!=null||fast!=null||repair!=null||holding()
                    ||!held.isEmpty()||!request.group.equals(participants())
                    ||!operator(request.by,members.get(request.by))){
                search=null;return;
            }
            // The conductor pauses before the panel fades in, then stays
            // paused during its fade-out. Only commit() accepts the click,
            // and only when the one-button panel was actually interactive.
            var page=agreed();
            if(page==null||page.mode()==StoryState.Mode.PAUSE)return;
            if(journal.size()==request.step&&page.equals(journal.getLast().before))return;
            // A unanimous WAIT can be a brief blank during a notice fade.
            // Preserve the original single-use intent while it settles. Do
            // not pin or probe that page, or reset the group's deadline.
            if(journal.size()==request.step+1&&dialogSettling(page,false))return;
            search=null;
            if(ballot!=null||journal.size()!=request.step+1||!page.idlePage()||!clicks.isEmpty())return;
            Step start=journal.get(request.step-1),close=journal.getLast();
            if(close.unconfirmedClick()||!page.sameRoute(start.before)||page.equals(start.before)
                    ||!page.sameRoute(close.before))return;
            for(var p:request.group){
                var peer=members.get(p);
                if(peer.lastClickId!=close.clickId||peer.lastClickResult==GalClick.Result.GUARDED)return;
            }
            jump=new PendingJump(request.by,2,page,journal.size(),tick+JumpWindow.REQUEST_TICKS,++serial,true);
            needFresh=true;
            LOG.info("KRKR choice resume room={} step={} after={}",packet.id(),journal.size(),request.step);
        }
        // A unanimous return to the very same pre-menu dialogue, with one
        // unchanged overlay, is strong evidence of a missed close. Never
        // guess which pixel closes a modal or press Escape on a live game.
        boolean missedReturn(ServerPlayer late,StoryState page,Set<ServerPlayer> group){
            if(page==null||!page.idlePage()||group.size()<2||!group.contains(late)||journal.isEmpty()
                    ||ballot!=null||afterPick||resumePick!=0||!held.isEmpty())return false;
            Step close=journal.getLast();
            if(close.clickId==0||!close.before.menu()||close.before.tag().equals("wd-dialog"))return false;
            for(var p:group){
                Peer peer=members.get(p);
                if(peer==null||!peer.settled(tick)||peer.ack!=journal.size()||peer.lastClickId!=close.clickId)return false;
                if(p==late){
                    if(!page.equals(peer.lastPage)||!close.before.equals(peer.state)
                            ||peer.lastClickResult==GalClick.Result.SHORTCUT)return false;
                }else if(!page.equals(peer.state)||peer.lastClickResult==GalClick.Result.GUARDED)return false;
            }
            return true;
        }
        void repairMenuReturn(Set<ServerPlayer> active){
            if(repair!=null||upload!=null||holding()||pointerBusy())return;
            for(var p:active){
                Peer peer=members.get(p);
                if(peer.state==null||!peer.state.menu()||peer.repairedSeq==journal.size()
                        ||tick-peer.changed<20||!missedReturn(p,peer.lastPage,active))continue;
                peer.repairedSeq=journal.size();
                LOG.info("KRKR menu return room={} id={} step={} peer={} result=probe",
                        packet.id(),peer.lastClickId,journal.size(),p.getId());
                repair=new Repair(p,peer.lastPage);
                repair.probe();
                return;
            }
        }
        // A settings overlay can outlive its close click on a slower VM. Keep
        // voting separate from executing PICK. No timer runs during this wait.
        boolean waitForMenus(){
            boolean menu=false,choice=false;
            for(var entry:members.entrySet()){
                var peer=entry.getValue();
                if(!peer.present||!peer.running||peer.state==null)continue;
                if(peer.state.overlay())menu=true;
                else{
                    if(peer.menuHint&&peer.restoring==null)progress(entry.getKey(),0,"");
                    peer.menuHint=false;
                    if(!peer.catching&&peer.state.voting())choice=true;
                }
            }
            if(!menu&&!choice&&splitSince<0)return false;
            var active=participants();
            boolean splitMenu=menu&&active.stream().anyMatch(p->members.get(p).state!=null&&members.get(p).state.overlay())
                    &&active.stream().anyMatch(p->members.get(p).state!=null&&!members.get(p).state.overlay());
            // Staggered reports during the same transition are normal. Block
            // advancement immediately, but don't mislabel a shared UI as private.
            if(!splitMenu){
                splitSince=-1;
                if(waitingMenu){
                    waitingMenu=false;
                    for(var p:active){
                        members.get(p).menuHint=false;
                        progress(p,0,"");
                    }
                }
            }else if(splitSince<0)splitSince=tick;
            boolean hint=splitMenu&&tick-splitSince>=10;
            if(menu){
                cancelFast();
                if(repair!=null)repair.end(false);
                if(splitMenu)repairMenuReturn(active);
                if(repair!=null)return true;
                if(hint&&!waitingMenu){
                    waitingMenu=true;
                    for(var p:active)progress(p,20,"正在等待同伴关闭 Gal 窗口");
                }
                for(var p:members.keySet()){
                    Peer peer=members.get(p);
                    if(!peer.present||!peer.running||peer.state==null||!peer.state.overlay()||peer.menuHint)continue;
                    if(!peer.state.clickable()||tick-peer.changed<10||settlingNotice(peer,peer.state))continue;
                    if(peer.state.notice()&&clicks.stream().anyMatch(click->click.confirmation!=null
                            &&click.confirmation.request==search&&click.scene.equals(peer.state)))continue;
                    if(hint||!splitMenu&&(jump!=null||ballot!=null)){
                        peer.menuHint=true;
                        if(peer.state.notice()){
                            info(p,"请确认本机的 Gal 提示。点击只作用于本机，投票会保留");
                            progress(p,20,"请确认 Gal 提示，返回剧情");
                        }else if(peer.state.tag().equals("wd-dialog")){
                            info(p,"请处理本机的 Gal 确认框。点击只作用于本机，投票会保留");
                            progress(p,20,"请处理 Gal 确认框");
                        }else{
                            info(p,"本机仍在 Gal 设置中，请关闭设置。返回点击只作用于本机，投票会保留");
                            progress(p,20,"请关闭 Gal 设置，返回剧情");
                        }
                    }
                }
            }
            if(!choice||resumePick>0||afterPick)return menu&&(splitMenu||ballot!=null||jump!=null);
            Step action=journal.isEmpty()?null:journal.getLast();
            boolean next=action!=null&&action.action.kind()==GalAction.Kind.NEXT&&action.action.arg()==0;
            StoryState branch=null;
            var delayed=new LinkedHashSet<ServerPlayer>();
            int matches=0;
            for(var p:active){
                Peer peer=members.get(p);
                // A menu can swallow NEXT before it acknowledges the input.
                // Such a VM may receive the invitation but cannot attest to the branch.
                if(peer.state!=null&&(peer.state.overlay()||next&&peer.ack>=journal.size()-1
                        &&(peer.state.equals(action.before)||returningFromNotice(peer,action)))){
                    delayed.add(p);continue;
                }
                if(peer.state==null||!peer.settled(tick)||peer.ack!=journal.size())return menu;
                if(peer.state.voting()){
                    if(branch!=null&&!branch.equals(peer.state))return false;
                    branch=peer.state;matches++;
                }else return false;
            }
            if(branch==null)return menu;
            for(var p:members.keySet()){
                Peer peer=members.get(p);
                if(peer.catching&&peer.present&&peer.running&&peer.state!=null&&face.near(p)
                        &&(peer.state.overlay()||ballot!=null&&ballot.pendingMenu.contains(p)))delayed.add(p);
            }
            if(delayed.isEmpty())return false;
            boolean established=ballot!=null&&ballot.state.equals(branch);
            if(ballot!=null&&!established)return false;
            boolean preview=established||matches>=2||pointAt(branch)!=null;
            if(preview){
                if(repair!=null)repair.end(false);
                if(ballot==null)ballot=new Ballot(this,branch,0);
                cancelFast();discardClicks("vote");
                ballot.preview(active,delayed);
            }
            // A personal first-run notice can interrupt NEXT for just one VM.
            // Only its own acknowledged close authorizes a new page probe.
            boolean returning=false;
            for(var p:delayed){
                Peer peer=members.get(p);
                if(!next||peer.catching)continue;
                boolean notice=returningFromNotice(peer,action);
                returning|=notice;
                if(!peer.state.idlePage()||!notice&&(!preview||!peer.state.equals(action.before))||tick-peer.changed<10
                        ||peer.ack!=journal.size()||!peer.settled(tick))continue;
                if(peer.retriedJump==journal.size()){
                    if(tick-peer.changed==160)info(p,"仍未到达分支，票已保留。请打开 Gal → 恢复 → 仅重连我");
                    continue;
                }
                if(peer.branchProbe==0){
                    peer.branchPage=peer.state;
                    peer.branchProbe=++serial;
                    packet.with(PROBE,peer.branchProbe,"").send(p);
                }else if(peer.sample==peer.branchProbe&&peer.state.equals(peer.branchPage)){
                    peer.retriedJump=journal.size();peer.branchProbe=0;
                    LOG.info("KRKR choice retry room={} step={} peer={} notice={}",packet.id(),journal.size(),p.getId(),notice);
                    progress(p,50,"正在追赶同一组选项");
                    new GalPacket(RETRY_JUMP,face.pos,face.side,packet.id(),++serial,
                            Integer.toString(peer.sample),peer.branchPage.wire()).send(p);
                }
            }
            return preview||returning||menu;
        }
        boolean returningFromNotice(Peer peer,Step action){
            if(search==null||search.step!=journal.size()||peer.closedNotice==null||peer.state.voting())return false;
            if(!peer.state.stable()||peer.state.mode()==StoryState.Mode.PAUSE)return true;
            return peer.state.idlePage()&&peer.state.sameRoute(action.before)&&peer.state.sameRoute(peer.closedNotice);
        }
        void leave(ServerPlayer p){
            if(ballot!=null)ballot.suspend(p);
            recovering.remove(p.getUUID());
            lastManage.remove(p.getUUID());
            if(writer==p)cancelSave();
            release(p);
            Job job=jobs.get(p.getUUID());
            if(job!=null&&job.file.matches(packet))closeJob(p);
            if(!p.hasDisconnected())packet.with(LEAVE,0,"").send(p);
        }
        void close(){held.clear();members.keySet().forEach(this::leave);}
        // A new or reloaded engine only consumes an action when it reaches the
        // exact script cursor, waiting state, dialogue digest and ordered choices.
        // If only a startup audio label is hanging, let the clients already
        // at the title start the room. Admit the late peer from the first
        // validated bookmark. Never skip a script label on their behalf.
        void admitFromIntro(Peer peer){
            if(peer.catching||!peer.running||peer.state==null||!journal.isEmpty()||
                    peer.state.mode()!=StoryState.Mode.INTRO||!peer.state.tag().equals("wbl")||
                    tick-peer.changed<140)return;
            for(Peer other:members.values()){
                if(other==peer||other.catching||!other.present||!other.settled(tick))continue;
                if(other.state.mode()==StoryState.Mode.STOP){
                    peer.awaitingIntro=peer.catching=true;
                    break;
                }
            }
        }
        void advance(ServerPlayer p,Peer peer){
            if(!peer.running)return;
            if(peer.pointer!=null){
                if(tick-peer.pointerSince>=180){
                    logDelivery(p,peer.pointer,"timeout",peer.state);
                    fault(p,peer,3);
                    packet.with(SYNC,0,"").send(p);
                }else if(tick-peer.delivered>=40){
                    // Same delivery ticket: only a missing receipt may be resent.
                    peer.delivered=tick;
                    logDelivery(p,peer.pointer,"resend",peer.state);
                    peer.pointer.dispatch(packet).send(p);
                }
                return;
            }
            if(peer.waitForSave>0){
                // A new VM may be ready before its peers finish the opening.
                // Wait for the first confirmed page rather than replaying the
                // title clicks while they are still producing that bookmark.
                int elapsed=tick-peer.waitForSave;
                boolean ready=peer.state!=null&&(peer.state.mode()==StoryState.Mode.INTRO||peer.state.mode()==StoryState.Mode.STOP);
                var point=newest();
                if(peer.recoveryFloor>0){
                    // The journal number can remain constant across multiple
                    // WAITs. Match the current page of the responsive peers.
                    StoryState common=agreed();
                    if(!participants().isEmpty()){
                        point=common==null||dialogSettling(common,true)?null:pointAt(common);
                    }
                    if(point==null||point.seq<peer.recoveryFloor){
                        if(elapsed<200)return;
                        LOG.warn("KRKR recovery paused step={} no confirmed checkpoint",peer.recoveryFloor);
                        peer.waitForSave=0;peer.running=peer.present=false;
                        recovering.remove(p.getUUID());
                        progress(p,-1,"恢复暂停 · 没有已确认的新存档");
                        boolean writer=participants().stream().anyMatch(other->(data.rightsFor(other)&ScreenRights.INTERACT)!=0);
                        info(p,writer?"未自动重放上次操作。请等同伴到达正文或选项，再使用仅重连我"
                                :"未自动重放上次操作。需要有交互权限的同伴提供新存档，或由管理员恢复房间存档");
                        return;
                    }
                    LOG.info("KRKR recovery checkpoint step={} target={} retry={}",peer.recoveryFloor,point.seq,peer.failures);
                }
                boolean stale=point==null||point.seq!=journal.size();
                if(stale&&elapsed<200&&(!ready||!participants().isEmpty()&&elapsed<120))return;
                if(point==null&&!journal.isEmpty()&&elapsed<400&&!participants().isEmpty())return;
                peer.waitForSave=0;
                if(point!=null){restore(p,peer,point);return;}
                if(journal.isEmpty()){peer.catching=false;recovering.remove(p.getUUID());}
            }
            if(peer.restoring!=null){
                if(tick-peer.started>(peer.hot?180:2400))failed(p,peer);
                return;
            }
            if(peer.state==null||peer.catching&&tick-peer.heard>=65)return;
            // A long prologue can outlive the bounded wait. A fresh player
            // still at the opening can use a bookmark published afterwards.
            if(peer.catching&&!peer.awaitingIntro&&peer.ack==0&&peer.sent==0&&repair==null&&
                    (peer.state.movie()||peer.state.mode()==StoryState.Mode.INTRO||peer.state.mode()==StoryState.Mode.STOP)){
                var point=newest();
                if(point!=null&&point.seq>0){restore(p,peer,point);return;}
            }
            if(peer.catching&&peer.state.overlay()&&(peer.ack>=journal.size()
                    ||!journal.get(peer.ack).unconfirmedClick()&&!peer.state.equals(journal.get(peer.ack).before)))return;
            admitFromIntro(peer);
            if(peer.awaitingIntro){
                if(newest()!=null){peer.awaitingIntro=false;restore(p,peer,newest());return;}
                if(peer.state.mode()==StoryState.Mode.INTRO)return;
                peer.awaitingIntro=false;
            }
            if(peer.catching&&repair==null&&peer.settled(tick)&&tick-peer.changed>=40
                    &&peer.repairedSeq!=journal.size()&&peer.state.idlePage()&&ballot==null&&!afterPick){
                StoryState current=agreed();
                if(current!=null&&current.idlePage()&&peer.state.sameRoute(current)
                        &&(peer.ack!=journal.size()||!peer.state.equals(current))){
                    Point target=pointAt(current);
                    if(target!=null&&safeToCatch(peer.ack)){recoverAt(p,peer,target);return;}
                    needFresh=true;
                }
            }
            if(peer.catching&&peer.ack==journal.size()){
                arrive(p,peer);
                if(peer.catching&&tick-peer.changed==300)warn(p,peer);
                return;
            }
            if(peer.ack<peer.sent){
                if(tick-peer.delivered>=60){
                    int missing=peer.ack+1;
                    var step=journal.get(missing-1);
                    if(step.unconfirmedClick())packet.with(POINTER_SKIP,missing,"").send(p);
                    else if(step.clickId==0)ordered(step,peer,missing).send(p);
                    peer.delivered=tick;
                }
                return;
            }
            if(peer.ack>=journal.size())return;
            Step next=journal.get(peer.ack);
            // A live page can move during its dispatch slot. Never aim the
            // old probe at another page or wait forever for an unsent step.
            if(peer.stagedScene==next&&!peer.catching&&peer.settled(tick)&&
                    (!next.before.equals(peer.state)||peer.sample!=peer.jumpProbe)){
                if(tick-peer.dispatchAt>=60){
                    peer.stagedScene=null;
                    LOG.warn("KRKR staged scene canceled step={} reason=page_changed",peer.ack+1);
                    fault(p,peer,3);
                    packet.with(SYNC,0,"").send(p);
                }
                return;
            }
            // A rejected or interrupted click must not become a real press
            // for the first time when someone joins later. Keep step numbers.
            if(next.unconfirmedClick()){
                if(pointerBusy())return;
                peer.sent=peer.ack+1;peer.delivered=tick;
                packet.with(POINTER_SKIP,peer.sent,"").send(p);
                LOG.info("KRKR pointer room={} id={} peer={} step={} result=skip_unconfirmed",
                        packet.id(),next.clickId,p.getId(),peer.sent);
                return;
            }
            if(next.before==null||peer.settled(tick)&&next.before.equals(peer.state)
                    ||next.clickId>0&&!next.before.stable()&&peer.state.acceptsClickFrom(next.before)){
                send(p,peer,peer.ack+1);
                return;
            }
            if(peer.settled(tick)&&tick-peer.changed==300)warn(p,peer);
        }
        void progress(ServerPlayer p,int percent,String message){
            packet.with(CALIBRATION,percent,message).send(p);
        }
        void checkHeartbeats(){
            if(ballot!=null||afterPick||members.size()<2)return;
            // An idle WAIT still produces heartbeats. Only detach a silent VM
            // when a responsive player can preserve a same-route checkpoint.
            for(var entry:members.entrySet()){
                Peer late=entry.getValue();
                if(!late.present||!late.running||late.catching||late.state==null||!late.state.idlePage()
                        ||tick-late.heard<200||late.restoring!=null)continue;
                boolean healthy=members.entrySet().stream().anyMatch(other->{
                    Peer peer=other.getValue();
                    return peer!=late&&eligible(other.getKey())&&peer.settled(tick)&&peer.ack==journal.size()
                            &&peer.state.idlePage()&&peer.state.sameRoute(late.state);
                });
                if(!healthy)continue;
                ServerPlayer p=entry.getKey();
                late.catching=true;cancelFast();release(p);
                if(writer==p)cancelSave();
                needFresh=true;
                progress(p,25,"等待本机引擎回应 · 恢复后自动追赶");
                for(var other:participants())info(other,"有玩家暂时没有回应，可继续推进对白");
            }
        }
        boolean eligible(ServerPlayer p){
            Peer peer=members.get(p);
            return peer!=null&&peer.present&&peer.running&&!peer.catching&&peer.restoring==null
                    &&peer.state!=null&&tick-peer.heard<65&&face.near(p)
                    &&(data.rightsFor(p)&ScreenRights.INTERACT)!=0;
        }
        ServerPlayer referencePlayer(){
            for(var p:members.keySet())if(p.getUUID().equals(reference))return p;
            return null;
        }
        void announceReference(ServerPlayer p){
            ServerPlayer current=referencePlayer();
            packet.with(REFERENCE,0,current==null?"":current.getGameProfile().getName()).send(p);
        }
        void setReference(ServerPlayer next){
            UUID id=next==null?null:next.getUUID();
            if(Objects.equals(reference,id))return;
            reference=id;
            members.keySet().forEach(this::announceReference);
        }
        void electReference(){
            ServerPlayer current=referencePlayer();
            if(refresh!=null&&refresh.request==jump&&refresh.player==current)return;
            if(current!=null&&eligible(current))return;
            // Never elect a winner merely because the other VM is still loading
            // or because a split happened to leave one player reachable.
            if(repair!=null||agreed()==null)return;
            for(var p:members.keySet())if(p.getUUID().equals(owner)&&eligible(p)){setReference(p);return;}
            setReference(members.keySet().stream().filter(this::eligible).findFirst().orElse(null));
        }
        void changeReference(ServerPlayer manager){
            if(repair!=null&&!repair.blocked){info(manager,"正在校准，请稍候");return;}
            var candidates=members.keySet().stream().filter(this::eligible).toList();
            if(candidates.isEmpty()){info(manager,"暂无可用的基准玩家");return;}
            int index=candidates.indexOf(referencePlayer());
            ServerPlayer next=candidates.get((index+1)%candidates.size());
            setReference(next);
            broadcast("剧情基准玩家 · "+next.getGameProfile().getName());
        }

        private record Page(int seq,StoryState state){}
        final Deque<Page> trail=new ArrayDeque<>();
        void observe(StoryState state){
            if(!state.idlePage()){trail.clear();return;}
            Page page=trail.peekLast();
            if(page!=null){
                if(!page.state.sameRoute(state)||page.seq>journal.size())trail.clear();
                else if(page.state.equals(state))return;
                else if(page.seq==journal.size())trail.clear();
            }
            trail.addLast(new Page(journal.size(),state));
            while(trail.size()>4)trail.removeFirst();
        }
        // No path through menus, arbitrary keystrokes, native jumps or votes.
        // One confirmation key can have a matching TYPE and UP in the journal.
        boolean pageStep(Page from,int end,boolean single){
            if(from==null||end<=from.seq||end-from.seq>6)return false;
            boolean advance=false;
            for(int i=from.seq;i<end;i++){
                Step s=journal.get(i);
                GalAction a=s.action;
                if(s.before!=null&&!s.before.equals(from.state))return false;
                if(a.kind()==GalAction.Kind.UP||a.kind()==GalAction.Kind.TYPE&&a.arg()==32)continue;
                if(advance)return false;
                advance=switch(a.kind()){
                    case CLICK -> s.witnessed&&a.arg()==0;
                    case DOWN -> (a.arg()==32||a.arg()==257||a.arg()==335)&&!a.repeated()&&(a.modifiers()&15)==0;
                    case FAST -> !single||a.arg()==1||a.arg()==2;
                    default -> false;
                };
                if(!advance)return false;
            }
            return advance;
        }
        StoryState nextPageOnPath(StoryState at,StoryState target){
            List<Page> pages=new ArrayList<>(trail);
            if(pages.isEmpty()||!at.sameRoute(target))return null;
            if(!pages.getLast().state.equals(target))pages.add(new Page(journal.size(),target));
            int start=-1;
            for(int i=0;i<pages.size()-1;i++){
                if(!pages.get(i).state.equals(at))continue;
                if(start>=0)return null; // repeated identical dialogue is ambiguous
                start=i;
            }
            if(start<0||pages.size()-1-start>3)return null;
            for(int i=start;i<pages.size()-1;i++)
                if(!pageStep(pages.get(i),pages.get(i+1).seq,true))return null;
            return pages.get(start+1).state;
        }
        Point pointAt(StoryState state){
            for(Point point:memory)if(point.seq==journal.size()&&point.mark.state().equals(state))return point;
            return null;
        }
        boolean safeToCatch(int from){
            if(from<0||from>journal.size()||journal.size()-from>128)return false;
            for(int i=from;i<journal.size();i++){
                var kind=journal.get(i).action.kind();
                if(kind==GalAction.Kind.PICK||kind==GalAction.Kind.NEXT)return false;
            }
            return true;
        }
        void recoverAt(ServerPlayer p,Peer peer,Point target){
            peer.repairedSeq=journal.size();peer.catching=true;peer.failures=0;
            if(recovering.isEmpty()){graceUntil=tick+200;nextGrace=tick+300;}
            recovering.put(p.getUUID(),graceUntil);
            progress(p,65,"正在原地读取房间存档 · 仅恢复本机");
            restore(p,peer,target,true);
        }
        void follow(ServerPlayer p,Peer peer){
            var lead=referencePlayer();
            if(lead==null||!eligible(lead)||lead==p){info(p,"没有其他可跟随的基准玩家");return;}
            if(ballot!=null||afterPick||peer.restoring!=null||!peer.settled(tick)
                    ||!peer.state.idlePage()||!members.get(lead).settled(tick)
                    ||!members.get(lead).state.idlePage()||!peer.state.sameRoute(members.get(lead).state)){
                info(p,"只能在相同路线的稳定对白跟随，分支冲突请由管理者处理");return;
            }
            if(peer.catching){
                if(!safeToCatch(peer.ack)){info(p,"追赶路径跨越分支或跳转，请使用仅重连我");return;}
                Point target=pointAt(members.get(lead).state);
                if(target==null||!target.mark.state().equals(agreed())){needFresh=true;info(p,"请等待当前房间检查点保存完成");return;}
                recoverAt(p,peer,target);return;
            }
            if(peer.state.equals(members.get(lead).state)){info(p,"当前已与基准玩家一致");return;}
            if(repair!=null&&!repair.blocked||!held.isEmpty()||upload!=null){
                info(p,"正在处理上一项操作，请稍候");return;
            }
            startRepair(p);
        }
        void warn(ServerPlayer p,Peer peer){
            progress(p,-1,"尚未对齐 · Gal → 恢复");
            info(p,"仍未对齐房间进度，请在 Gal → 恢复中跟随基准玩家或仅重连我");
        }
        Repair repair;
        void startRepair(ServerPlayer follower){
            cancelFast();jump=null;discardClicks("repair");shortcutOwner=null;
            safeUntil=tick+600;
            if(!held.isEmpty()){
                for(int key:List.copyOf(held.keySet()))up(key);
                return;
            }
            if(upload!=null){writer=null;upload=null;}
            repair=new Repair(follower,null);
            repair.probe();
        }
        void onMismatch(){
            if(tick<warning||journal.isEmpty()&&!resumed||repair!=null)return;
            var active=participants();
            if(active.isEmpty())return;
            for(var p:active){
                var peer=members.get(p);
                if(!peer.settled(tick)||peer.ack!=journal.size()||tick-peer.changed<12)return;
            }
            if(active.size()==1){
                warning=tick+600;cancelFast();
                broadcast("投票后的路线尚未确认，已暂停自动推进");return;
            }
            startRepair(null);
        }
        // One bounded round per split. Fresh samples are emitted by the KAG
        // timer, not by replaying a cached Java heartbeat.
        final class Repair {
            final int seq=journal.size();
            // A click can race the last reply to an automatic read-only
            // calibration. Keep one direct menu request on that probe only.
            private record Deferred(ServerPlayer by,JumpWindow.Intent intent){}
            private Deferred deferred;
            private boolean observing(ServerPlayer p,Peer peer){
                return repair==this&&follower==null&&!menuReturn()&&!blocked&&target==null&&rounds==0
                        &&captureToken==0&&tick<=deadline&&seq==journal.size()&&group.contains(p)
                        &&group.equals(participants())&&operator(p,peer)&&!peer.catching
                        &&peer.ack==seq&&peer.sent==seq&&jump==null&&fast==null&&search==null
                        &&ballot==null&&!afterPick&&resumePick==0&&!holding()&&held.isEmpty()
                        &&clicks.isEmpty()&&!pointerBusy();
            }
            boolean deferJump(ServerPlayer p,Peer peer,int mode){
                if(deferred!=null||!observing(p,peer))return false;
                var intent=JumpWindow.Intent.create(mode,peer.state,peer.revision,tick);
                if(intent==null)return false;
                deferred=new Deferred(p,intent);
                LOG.info("KRKR calibration jump step={} outcome=waiting",seq);
                return true;
            }
            void cancelJump(){
                if(deferred==null)return;
                var p=deferred.by;
                deferred=null;
                LOG.info("KRKR calibration jump step={} outcome=cancelled",seq);
                if(members.containsKey(p)&&face.near(p))info(p,"校准状态已改变，已取消本次跳转");
            }
            private void aligned(StoryState common){
                var pending=deferred;
                if(pending!=null){
                    var peer=members.get(pending.by);
                    if(observing(pending.by,peer)&&pending.intent.matches(common,peer.revision,tick)){
                        deferred=null;
                        end(true);
                        // New group probe and original deadline. Calibration
                        // samples cannot authorize an engine jump by themselves.
                        LOG.info("KRKR calibration jump step={} outcome=recheck",seq);
                        beginJump(pending.by,pending.intent.mode(),common,pending.intent.expires());
                        return;
                    }
                }
                end(true);
            }
            final Set<ServerPlayer> group=participants();
            final ServerPlayer follower;
            final StoryState menuPage;
            final Map<ServerPlayer,Integer> samples=new HashMap<>();
            final Map<ServerPlayer,StoryState> expected=new HashMap<>();
            int deadline,rounds,captureToken;
            boolean blocked;
            StoryState target;
            ServerPlayer source;
            Repair(ServerPlayer follower,StoryState menuPage){this.follower=follower;this.menuPage=menuPage;}
            boolean menuReturn(){return menuPage!=null;}
            void probe(){
                samples.clear();expected.clear();deadline=tick+55;
                for(var p:group){
                    int id=++serial;samples.put(p,id);
                    progress(p,15,"剧情校准 · 重新读取引擎状态");
                    packet.with(PROBE,id,"").send(p);
                }
            }
            void end(boolean success){
                cancelJump();
                if(upload!=null&&upload.serial==captureToken){upload=null;writer=null;}
                for(var p:group)if(members.containsKey(p)&&face.near(p))
                    progress(p,success?100:0,success?"剧情进度已对齐":"");
                // These fresh probes supersede a pending jump's older samples.
                if(menuReturn()&&jump!=null)
                    jump=new PendingJump(jump.by,jump.mode,jump.before,jump.seq,jump.expires,++serial,jump.resumed);
                repair=null;
            }
            void pause(String reason){
                cancelJump();
                if(blocked)return;
                if(menuReturn()){
                    end(false);
                    if(members.containsKey(follower)){
                        info(follower,"未能确认设置返回位置，请手动关闭 Gal 设置");
                        LOG.info("KRKR menu return room={} step={} peer={} result=manual reason={}",
                                packet.id(),seq,follower.getId(),reason);
                    }
                    return;
                }
                blocked=true;
                if(upload!=null&&upload.serial==captureToken){upload=null;writer=null;}
                for(var p:group){
                    Peer peer=members.get(p);
                    if(peer==null)continue;
                    progress(p,-1,"校准已暂停 · "+reason);
                    info(p,reason+"。请打开 Gal → 恢复，可跟随基准玩家、仅重连我或由管理者回退");
                    if(peer.state!=null)com.mojang.logging.LogUtils.getLogger().warn(
                            "KRKR mismatch room={} step={} reference={} mode={} line={} col={} dialogue={} options={} reason={}",
                            packet.id(),seq,p.getUUID().equals(reference),peer.state.mode(),peer.state.line(),
                            peer.state.column(),peer.state.dialogue().substring(0,12),peer.state.choices().size(),reason);
                }
            }
            boolean ready(){
                for(var p:group){
                    Peer peer=members.get(p);
                    if(peer==null||!peer.settled(tick)||peer.ack!=seq||peer.sample!=samples.get(p))return false;
                }
                return true;
            }
            boolean compatible(){
                if(menuReturn())return missedReturn(follower,menuPage,group);
                if(ballot!=null||afterPick||resumePick>0)return false;
                StoryState first=members.get(group.iterator().next()).state;
                for(var p:group){
                    var state=members.get(p).state;
                    if(!state.idlePage()||!state.sameRoute(first))return false;
                }
                return true;
            }
            StoryState choose(){
                var lead=referencePlayer();
                if(follower!=null)return lead!=null&&group.contains(lead)&&eligible(lead)?members.get(lead).state:null;
                var counts=new LinkedHashMap<StoryState,Integer>();
                for(var p:group){
                    StoryState state=members.get(p).state;
                    if(pointAt(state)!=null)return state;
                    counts.merge(state,1,Integer::sum);
                }
                Page before=trail.peekLast();
                // When the last agreed page is still shown on one side and
                // exactly one new result exists, even a slow leader may catch up.
                if(before!=null&&counts.size()==2&&counts.containsKey(before.state)&&pageStep(before,seq,true))
                    for(var s:counts.keySet())if(!s.equals(before.state))return s;
                for(var entry:counts.entrySet())if(entry.getValue()>group.size()/2)return entry.getKey();
                if(lead==null||!eligible(lead)||!group.contains(lead))return null;
                return members.get(lead).state;
            }
            boolean canCopy(){
                if(!compatible()||target==null)return false;
                if(menuReturn())return target.equals(menuPage);
                if(pointAt(target)!=null)return true;
                Page before=trail.peekLast();
                if(before==null||!before.state.sameRoute(target))return false;
                // Never cross a jump, vote or unknown script operation even when
                // every client reports the same outer envplay cursor.
                return pageStep(before,seq,false)||follower!=null&&safeToCatch(before.seq);
            }
            boolean needsRepair(ServerPlayer p){
                return (follower==null||p==follower)&&!target.equals(members.get(p).state);
            }
            void step(){
                if(seq!=journal.size()||!group.equals(participants())){end(false);return;}
                if(blocked){if(ready()&&agreed()!=null)end(true);return;}
                if(tick>deadline){pause(captureToken!=0?"校准书签写入超时":"引擎未确认校准请求");return;}
                if(!ready())return;
                var common=agreed();
                if(common!=null){aligned(common);return;}
                // Never carry input across a real correction or a reload.
                cancelJump();
                if(!compatible()){pause("路线、选项或等待状态不同，已保护当前进度");return;}
                if(captureToken!=0){
                    if(upload==null||writer!=source)pause("无法取得基准书签");
                    return;
                }
                if(menuReturn()){
                    target=menuPage;
                    snapshot();
                    return;
                }
                if(target==null)target=choose();
                if(target==null||group.stream().noneMatch(p->target.equals(members.get(p).state))){
                    pause("缺少可确认的剧情目标");return;
                }
                if(!expected.isEmpty()){
                    for(var result:expected.entrySet()){
                        if(!result.getValue().equals(members.get(result.getKey()).state)){
                            // A different native result must never trigger a second blind click.
                            snapshot();return;
                        }
                    }
                    probe();return;
                }
                if(rounds<3&&follower==null){
                    for(var p:group)if(needsRepair(p)){
                        Peer peer=members.get(p);
                        if(peer.repairedSeq==seq||rounds==0&&peer.nudgedSeq==seq)continue;
                        StoryState next=nextPageOnPath(peer.state,target);
                        if(next==null)continue;
                        peer.nudgedSeq=seq;
                        int token=++serial;
                        samples.put(p,token);expected.put(p,next);
                        progress(p,30+rounds*10,"正在追赶已确认的对白 · 第 "+(rounds+1)+" 步");
                        new GalPacket(ALIGN_PAGE,face.pos,face.side,packet.id(),token,
                                Integer.toString(peer.sample),peer.state.wire()).send(p);
                    }
                    if(!expected.isEmpty()){rounds++;deadline=tick+70;return;}
                }
                snapshot();
            }
            void snapshot(){
                if(!canCopy()){pause("没有同路线的安全恢复依据");return;}
                Point point=pointAt(target);
                if(point!=null){apply(point);return;}
                source=group.stream().filter(p->eligible(p)&&members.get(p).state.equals(target))
                        .min(Comparator.comparing(p->!p.getUUID().equals(reference))).orElse(null);
                if(source==null){pause("缺少有权限的书签提供者");return;}
                capture(source,target,true);
                captureToken=upload.serial;deadline=tick+100;
                for(var p:group)progress(p,55,"剧情校准 · 正在获取房间书签");
            }
            void accept(ServerPlayer p,RoomBookmark mark){
                if(blocked||p!=source||!eligible(p)||!group.equals(participants())||seq!=journal.size()
                        ||!ready()||!target.equals(mark.state())||!target.equals(members.get(p).state)||!canCopy()){
                    pause("校准期间剧情已变化");return;
                }
                apply(new Point(seq,mark));
            }
            void apply(Point point){
                var targets=group.stream().filter(this::needsRepair).toList();
                if(targets.isEmpty()){end(true);return;}
                if(follower==null&&targets.stream().anyMatch(p->members.get(p).repairedSeq==seq)){
                    pause("同一位置再次出现分歧，已停止自动重试");return;
                }
                if(pointAt(target)==null)provisional=point;
                end(false);
                for(var p:targets){
                    Peer peer=members.get(p);
                    if(menuReturn()){
                        // KAG bookmark loading is unsafe inside a modal. Only
                        // restart this VM, then verify the selected bookmark.
                        peer.restartAt=point;peer.repairReload=true;
                        peer.running=false;peer.catching=true;
                        graceUntil=tick+200;nextGrace=tick+300;
                        recovering.put(p.getUUID(),graceUntil);
                        holdReturnClick(p,target);
                        LOG.info("KRKR menu return room={} id={} step={} peer={} result=restore",
                                packet.id(),peer.lastClickId,seq,p.getId());
                        info(p,"本机未退出设置，正在恢复同伴已确认的原对白");
                        packet.with(SYNC,0,"").send(p);
                    }else recoverAt(p,peer,point);
                }
                for(var p:group)if(!targets.contains(p))progress(p,65,"正在等待同伴恢复 · 最多 10 秒");
            }
        }
        boolean tick(int now){
            tick++;
            boolean graceExpired=!recovering.isEmpty()&&tick==graceUntil;
            recovering.entrySet().removeIf(e->e.getValue()<=tick);
            if(graceExpired)
                for(var p:participants())progress(p,100,"可继续推进 · 同伴将在下个检查点加入");
            if(face.get()!=data||!Objects.equals(url,data.url)){
                com.mojang.logging.LogUtils.getLogger().info("KRKR stop room={} reason={}",packet.id(),
                        face.get()!=data?"face_changed":"url_changed");
                close();return false;
            }
            if(now%5==0)watch();
            if(members.isEmpty())return ++empty<1200;
            empty=0;
            if(provisional!=null&&members.values().stream().noneMatch(peer->
                    peer.restoring==provisional||peer.restartAt==provisional))provisional=null;
            if(upload!=null&&tick-requestedAt>100)cancelSave();
            if(movie!=null){
                if(tick>=movieUntil || movieSeq!=journal.size())movie=null;
                else members.forEach(this::tryMovieSkip);
            }
            members.forEach(this::advance);
            if(waitingForRefresh())return true;
            if(jump!=null&&(tick>=jump.expires||!eligible(jump.by)||!ScreenSpace.near(jump.by,face.pos,64)
                    ||jump.seq!=journal.size())){
                info(jump.by,"跳转已取消，请确认房间进度和存档状态");jump=null;
            }
            flushClicks();
            if(pointerBusy())return true;
            checkChoiceSearch();
            if(repair!=null&&repair.menuReturn()){repair.step();return true;}
            if(waitForMenus())return true;
            if(repair!=null){repair.step();return true;}
            if(jump!=null&&!jumpReady())return true;
            if(fast!=null&&tick-Math.max(changedAt,fast.when)>600){
                info(fast.by,"长时间未到达可推进的对白，已停止快进或自动播放");
                cancelFast();
            }
            StoryState common=agreed();
            if(common==null){onMismatch();return true;}
            observe(common);
            if(saveBeforeFast&&common.idlePage())needFresh=true;
            requestSave(common,false);
            if(holding())return true;
            if(jump!=null){
                if(!common.equals(jump.before)){jump=null;return true;}
                if(upload!=null||pointAt(common)==null)return true;
                if(refreshBeforeJump(common))return true;
                if(refresh!=null){
                    LOG.info("KRKR refresh verified step={} peer={}",jump.seq,refresh.player.getId());
                    refresh=null;
                }
                var request=jump;jump=null;
                commit(common,new GalAction(GalAction.Kind.NEXT,0,0,request.mode==4?1:0));
                if(request.mode==2&&!request.resumed)
                    search=new ChoiceSearch(request.by,journal.size(),tick+1200,participants());
                return true;
            }
            if(fast!=null){
                if(common.voting())cancelFast();
                else if(!RoomBookmark.savable(common)){
                    if(common.mode()==StoryState.Mode.STOP||common.mode()==StoryState.Mode.PAUSE){
                        info(fast.by,"已到达菜单或脚本停顿，请点击游戏界面继续");
                        cancelFast();
                    }
                }else if(upload==null&&tick>=nextPage){
                    if(saveBeforeFast&&pointAt(common)==null)return true;
                    saveBeforeFast=false;
                    Step recent=journal.isEmpty()?null:journal.getLast();
                    if(recent!=null&&recent.action.kind()==GalAction.Kind.FAST&&common.equals(recent.before)){
                        packet.with(INFO,0,"游戏未推进，已停止快进").send(fast.by);
                        cancelFast();
                    }else{
                        // Grow only after several fast, unanimous acknowledgements.
                        if(lastFastAck!=journal.size()&&recent!=null&&recent.action.kind()==GalAction.Kind.FAST){
                            lastFastAck=journal.size();
                            fastStreak=tick-changedAt<=45?Math.min(8,fastStreak+1):0;
                        }
                        boolean single=cautious||tick<safeUntil||!recovering.isEmpty()||fastStreak<3;
                        int pace=autoPlay?1:single?2:fastStreak<8?3:0;
                        commit(common,new GalAction(GalAction.Kind.FAST,0,0,pace));
                        nextPage=tick+(autoPlay?50:1);
                    }
                }
            }
            if(!common.voting()){picked=null;ballot=null;return true;}
            if(upload!=null||last==null||last.seq!=journal.size()||!last.mark.state().equals(common))return true;
            held.clear(); // each VM already released its keys on seeing the branch
            if(common.equals(picked))return true;
            if(resumePick>0&&last!=null&&last.mark.state().equals(common)){
                int choice=resumePick;resumePick=0;picked=common;ballot=null;
                commit(common,GalAction.pick(choice-1));
                broadcast("已恢复上次投票结果，无需重复投票");
                return true;
            }
            if(ballot==null||!ballot.state.equals(common))ballot=new Ballot(this,common,0);
            ballot.tick();
            return true;
        }
    }

    private static final class Ballot {
        final long id=++nextId;
        final Room room;
        final StoryState state;
        final int count,round;
        final VoteRound votes=new VoteRound();
        final Set<ServerPlayer> invited=new HashSet<>();
        final Set<ServerPlayer> pendingMenu=new HashSet<>();
        void suspend(ServerPlayer p){
            pendingMenu.remove(p);
            if(invited.remove(p))votes.suspend(p.getUUID(),room.tick);
        }
        Ballot(Room r,StoryState s,int n){room=r;state=s;count=s.choices().size();round=n;}
        void preview(Set<ServerPlayer> active,Set<ServerPlayer> delayed){
            pendingMenu.addAll(delayed);
            for(var p:active)if(invited.add(p))invite(p,true);
            for(var p:delayed)if(invited.add(p))invite(p,true);
        }
        void invite(ServerPlayer p,boolean paused){
            String timer=paused?"等待同伴返回，倒计时暂停":votes.seconds()+" 秒";
            var line=Component.literal("【"+room.game.label()+"】"+(round==0?"点击投票":"平票，请重新投票")+" · "+timer+"\n").withStyle(ChatFormatting.GOLD);
            for(int i=0;i<count;i++){
                var click=new ClickEvent(ClickEvent.Action.RUN_COMMAND,"/wdvote "+id+" "+(i+1));
                line.append(Component.literal(" ["+(i+1)+" "+state.choices().get(i).text()+"] ")
                        .withStyle(s->s.withColor(ChatFormatting.AQUA).withUnderlined(true).withClickEvent(click)));
            }
            p.sendSystemMessage(line);
        }
        int cast(ServerPlayer p,long key,int option){
            Peer peer=room.members.get(p);
            if(id!=key||option<1||option>count||!invited.contains(p)||peer==null||!peer.present||!peer.running
                    ||!room.face.near(p)||peer.state==null||peer.state.voting()&&!state.equals(peer.state)
                    ||(!state.equals(peer.state)||peer.catching)&&!pendingMenu.contains(p))return 0;
            votes.cast(p.getUUID(),option);
            p.sendSystemMessage(Component.literal("已投 "+state.choices().get(option-1).text()+"，结算前可改票"));
            return 1;
        }
        void tick(){
            var players=room.participants();
            // participants() sees departures before the next five-tick membership scan.
            for(var p:List.copyOf(invited))if(!players.contains(p))suspend(p);
            for(var p:players){
                boolean returned=pendingMenu.remove(p);
                if(returned)room.progress(p,100,"已对齐选项 · 恢复投票");
                if(invited.add(p)||returned&&!votes.hasVote(p.getUUID()))invite(p,false);
            }
            var voters=players.stream().map(ServerPlayer::getUUID).toList();
            switch(votes.tick(room.tick,voters)){
                case WAIT -> {return;}
                case REMIND -> {invited.clear();return;}
                case TALLY -> {}
            }
            var winner=votes.tally(count,room.owner,round!=0);
            if(winner.isEmpty()){
                room.ballot=new Ballot(room,state,1);
                return;
            }
            int result=winner.get().option(),best=winner.get().votes();
            if(room.last==null||room.last.seq!=room.journal.size()||!room.last.mark.state().equals(state)){
                room.needFresh=true;room.saveError();votes.saveFailed(room.tick);return;
            }
            try{
                var saved=room.shelf.save(room.last.mark,result);
                if(players.size()>=2)room.sharedSave=saved.id();
                room.archive.published(room.key);
            }catch(IOException problem){room.saveError();votes.saveFailed(room.tick);return;}
            for(var p:players)p.sendSystemMessage(Component.literal("投票结束 · "+state.choices().get(result-1).text()+" 获得 "+best+" 票"));
            room.picked=state;room.ballot=null;
            room.commit(state,GalAction.pick(result-1));
        }
    }
    @SubscribeEvent public static void commands(RegisterCommandsEvent e){
        e.getDispatcher().register(Commands.literal("wdvote").then(Commands.argument("id",LongArgumentType.longArg(1))
                .then(Commands.argument("option",IntegerArgumentType.integer(1,16)).executes(ctx->{
                    var p=ctx.getSource().getPlayerOrException();
                    for(var room:rooms.values())if(room.ballot!=null&&room.ballot.cast(p,LongArgumentType.getLong(ctx,"id"),IntegerArgumentType.getInteger(ctx,"option"))==1)return 1;
                    p.sendSystemMessage(Component.literal("投票已结束，或你不在屏幕范围内"));return 0;
                }))));
    }
    @SubscribeEvent public static void tick(ServerTickEvent.Post e){
        updateList();
        rooms.values().removeIf(r->!r.tick(e.getServer().getTickCount()));
        for(Job job:List.copyOf(jobs.values())){
            try{job.tick();}
            catch(IOException ex){error(job.player,job.file.header,ex.getMessage());closeJob(job.player);}
        }
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e){
        if(e.getEntity() instanceof ServerPlayer p){scans.remove(p);closeJob(p);}
    }
    @SubscribeEvent public static void stop(ServerStoppedEvent e){
        rooms.clear();jobs.values().forEach(Job::close);jobs.clear();scans.clear();games.clear();scanning=null;
    }
}
