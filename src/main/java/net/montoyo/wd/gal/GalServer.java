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
                case LIST, UPLOAD, START, STOP, HISTORY, PIN, ROLLBACK, INPUT, KEY, QUICK -> true;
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
            if(msg.op()==HISTORY||msg.op()==PIN||msg.op()==ROLLBACK){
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
                return;
            }
            if(msg.op()==READY){
                if(msg.value()>=0&&msg.value()<=2)room.reset(p,msg.value());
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
            if(msg.op()==ROOM_PART||msg.op()==ROOM_FAIL&&room.writer==p){room.savePart(p,msg);return;}
            if(msg.op()==ROOM_OK||msg.op()==ROOM_FAIL){room.loaded(p,peer,msg);return;}
            if(peer.restoring!=null)return;
            if(msg.op()==STATE){
                if(msg.data().length>8192||msg.value()<peer.ack||msg.value()>peer.sent)return;
                try{
                    var state=StoryState.parse(new String(msg.data(),java.nio.charset.StandardCharsets.UTF_8));
                    peer.report(msg.value(),state,room.tick);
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
                    if(!action.physical()&&action.kind()!=GalAction.Kind.PICK&&action.kind()!=GalAction.Kind.FAST&&action.kind()!=GalAction.Kind.NEXT)room.input(p,msg.value(),action,false);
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
        if(peer!=null&&room.face.near(player)&&(room.data.rightsFor(player)&ScreenRights.INTERACT)!=0)
            room.input(player,peer.ack,GalAction.mouse(room.data,x,y,0,false),false);
        return true;
    }

    private static final class Peer {
        StoryState state;
        int sent,ack,changed,heard,delivered,retries,cooldown,resendAt;
        boolean running,present,catching,awaitingIntro;
        int movieRequest=-1,lastHover=-1;
        boolean canHover(){return present&&running&&!catching&&restoring==null&&state!=null;}
        Room.Point restoring;
        int token,started,failures,from,waitForSave;
        long enterNanos=System.nanoTime(),activeNanos,loadedNanos;
        void report(int seq,StoryState next,int now){
            if(ack!=seq||!next.equals(state))changed=now;
            state=next;ack=seq;heard=now;
        }
        boolean settled(int now){
            return running&&state!=null&&state.stable()&&sent==ack&&now-changed>=4&&now-heard<65;
        }
    }
    private record Step(StoryState before,GalAction action){}
    private record Held(ServerPlayer by,boolean remote,int when){}

    private static final class Room {
        final Face face;
        final UUID owner;
        final GalLibrary.Game game;
        final GalPacket packet;
        final ScreenData data;
        final String url;
        final Map<ServerPlayer,Peer> members=new LinkedHashMap<>();
        final List<Step> journal=new ArrayList<>();
        final Map<Integer,Held> held=new HashMap<>();
        int tick,empty,warning,changedAt,failStreak,correctedAt=-1;
        Held fast;
        boolean toChoice,autoPlay,cautious;
        private int nextPage,shortcutSeq,shortcutUntil;
        private ServerPlayer shortcutOwner;
        private record PendingClick(ServerPlayer by,StoryState scene,GalAction action,int expires){}
        private PendingClick pendingClick;
        void cancelFast(){fast=null;toChoice=false;autoPlay=false;}
        void startFast(ServerPlayer p,boolean remote,int mode){
            pendingClick=null;
            fast=new Held(p,remote,tick);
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
                if(p!=shortcutOwner||source!=shortcutSeq||tick>shortcutUntil||(mode!=1&&mode!=3))return;
                shortcutOwner=null;
            }
            if(fast!=null){cancelFast();info(p,"已停止快进或自动播放");return;}
            if(holding()||peer.state==null){info(p,"正在同步房间进度，请稍候");return;}
            if(ballot!=null||peer.state.voting()||peer.state.mode()==StoryState.Mode.BLOCK){
                info(p,"当前为分支，请先完成聊天投票");return;
            }
            if(mode==2||mode==4){
                // A jump is one journal step, only from an agreed idle page.
                // No periodic FAST commands or fallback clicks.
                var common=agreed();
                if(common==null||common.mode()!=StoryState.Mode.WAIT||!RoomBookmark.savable(common)){
                    info(p,"请等所有玩家到达同一段对白后再跳转");return;
                }
                commit(common,new GalAction(GalAction.Kind.NEXT,0,0,mode==4?1:0));
                return;
            }
            startFast(p,false,mode);
        }
        Ballot ballot;
        StoryState picked;
        private static String saveKey(Face face,ScreenData screen,String sha){
            return face.level.dimension().location()+"/"+face.pos.asLong()+"/"+face.side.name()+"/"+
                    (screen.owner==null?"-":screen.owner.uuid)+"/"+sha;
        }
        private record Point(int seq,RoomBookmark mark){}
        final RoomArchive archive;
        final String key;
        final boolean resumed;
        Point last,previous;
        int serial,requestedAt,capturedAt,tryAgain;
        int resumePick,graceUntil,saveWarning,nextGrace;
        final RecoveryStore shelf;
        final Map<UUID,Integer> recovering=new HashMap<>();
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
                    String desc=shelf.labels(entry)+" · "+s.dialogue().substring(0,8);
                    packet.with(HISTORY,0,entry.token()+" "+entry.time()+" "+desc).send(p);
                }
                return;
            }
            lastManage.put(p.getUUID(),tick);
            if(msg.op()==PIN){
                StoryState state=agreed();
                if(state==null||last==null||last.seq!=journal.size()||!last.mark.state().equals(state)
                        ||shelf.current()==null||shelf.current().mark()!=last.mark){
                    if(state!=null&&RoomBookmark.savable(state)){needFresh=true;requestSave(state);}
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
            if(reason==1)cautious=true;
            cancelFast();release(p);
            if(writer==p){writer=null;upload=null;}
            peer.present=peer.running=false;
            peer.catching=true;
            peer.waitForSave=tick+1;
            if(recovering.isEmpty()&&tick>=nextGrace){graceUntil=tick+200;nextGrace=tick+300;}
            recovering.put(p.getUUID(),graceUntil);
            needFresh=true;
            // With nobody left to confirm an in-flight input, return to the
            // last checkpoint rather than replay a crashing click on a loop.
            if(reason!=0&&last!=null&&last.seq<journal.size()&&members.values().stream().noneMatch(other->other.running)
                    &&journal.subList(last.seq,journal.size()).stream().noneMatch(x->x.action.kind()==GalAction.Kind.PICK)){
                journal.subList(last.seq,journal.size()).clear();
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
            face=f;owner=p.getUUID();game=g;data=d;url=d.url;
            archive=RoomArchive.of(f.level);key=saveKey(f,d,g.sha());
            shelf=archive.store(key);
            resumed=initial!=null;
            if(resumed&&shelf.current()!=null&&shelf.current().mark()==initial)resumePick=shelf.current().result();
            if(resumed)last=new Point(0,initial);
            var scope=archive.namespace(key).toString().getBytes(java.nio.charset.StandardCharsets.US_ASCII);
            packet=new GalPacket(ENTER,f.pos,f.side,++nextId,0,g.wire(),scope);
        }
        void requestSave(StoryState state){
            if(upload!=null||tick<tryAgain||!RoomBookmark.savable(state))return;
            if(last!=null&&last.seq==journal.size()&&last.mark.state().equals(state))return;
            // Keep checkpoints fresh at a pause, not on every transient page.
            if(last!=null&&!needFresh&&!state.voting()&&!afterPick&&tick-capturedAt<300
                    &&(fast!=null||tick-changedAt<30))return;
            ServerPlayer candidate=null;
            for(var p:participants()){
                if((data.rightsFor(p)&ScreenRights.INTERACT)==0)continue;
                if(p.getUUID().equals(owner)){candidate=p;break;}
                if(candidate==null)candidate=p;
            }
            if(candidate==null)return;
            writer=candidate;requestedAt=tick;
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
                if(upload.seq!=journal.size()||!mark.state().equals(agreed())){upload=null;writer=null;return;}
                shelf.save(mark,0);
                archive.published(key);
                needFresh=false;tryAgain=failStreak=0;
                previous=last;last=new Point(upload.seq,mark);capturedAt=tick;

                com.mojang.logging.LogUtils.getLogger().info("KRKR saved room={} seq={} kind={} bytes={}",
                        packet.id(),upload.seq,mark.state().mode(),mark.body().length);
                if(!mark.state().voting()&&last.seq==journal.size())afterPick=false;
                upload=null;writer=null;
            }catch(IOException|IllegalArgumentException bad){saveError();cancelSave();}
        }
        void restore(ServerPlayer p,Peer peer,Point point){
            peer.from=point.seq;peer.restoring=point;peer.token=++serial;peer.started=tick;
            new GalPacket(LOAD_ROOM,face.pos,face.side,packet.id(),point.seq,""+peer.token,point.mark.state().wire()).send(p);
            point.mark.send(packet,peer.token,m->m.send(p));
        }
        void failed(ServerPlayer p,Peer peer){
            peer.restoring=null;peer.running=false;
            if(++peer.failures>1||(resumed&&previous==null)){
                peer.present=false;
                packet.with(INFO,0,"无法恢复房间存档，已暂停本机同步。请重新进入屏幕范围").send(p);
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
            peer.loadedNanos=System.nanoTime();
            peer.restoring=null;peer.sent=point.seq;
            peer.report(point.seq,point.mark.state(),tick);
        }
        void reset(ServerPlayer p,int phase){
            if(phase==0&&ballot!=null)ballot.suspend(p);
            release(p);
            if(writer==p)cancelSave();
            var old=members.get(p);
            var peer=new Peer();
            peer.present=phase!=0;peer.running=phase==1;peer.changed=tick;peer.retries=old.retries;
            peer.failures=old.failures;
            peer.waitForSave=old.waitForSave;
            peer.enterNanos=phase==0?0:old.enterNanos==0?System.nanoTime():old.enterNanos;
            peer.activeNanos=phase==2||old.activeNanos==0?System.nanoTime():old.activeNanos;
            members.put(p,peer);
            if(!peer.running){peer.catching=peer.present&&(last!=null||!journal.isEmpty());return;}
            if(peer.waitForSave>0&&peer.failures==0){
                peer.catching=true;peer.waitForSave=tick+1;return;
            }
            var point=peer.failures==0?last:previous;
            peer.catching=point!=null||!journal.isEmpty();
            if(point!=null)restore(p,peer,point);
        }
        void arrive(ServerPlayer p,Peer peer){
            if(peer.restoring!=null||!peer.settled(tick)||peer.ack!=journal.size())return;
            for(var other:members.values()){
                if(other==peer||!other.present||other.catching)continue;
                if(!other.settled(tick)||other.ack!=peer.ack||!peer.state.equals(other.state))return;
            }
            peer.catching=false;peer.failures=0;peer.retries=0;
            recovering.remove(p.getUUID());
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
        void send(ServerPlayer p,Peer peer,int seq){
            var step=journal.get(seq-1);
            peer.sent=seq;peer.delivered=tick;
            packet.with(APPLY,seq,step.action.wire()).send(p);
        }
        void commit(StoryState before,GalAction action){
            if(action.kind()==GalAction.Kind.PICK)afterPick=true;
            pendingClick=null;
            journal.add(new Step(before,action));
            changedAt=tick;
            if(failStreak>0){tryAgain=0;failStreak=0;}
            members.forEach((p,peer)->{
                if(peer.running&&!peer.catching&&peer.sent==journal.size()-1)send(p,peer,journal.size());
            });
        }
        void release(ServerPlayer p){
            if(fast!=null&&fast.by==p)cancelFast();
            if(shortcutOwner==p)shortcutOwner=null;
            if(pendingClick!=null&&pendingClick.by==p)pendingClick=null;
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
            var at=origin.state;
            if(at==null||at.voting()||at.mode()==StoryState.Mode.BLOCK)return false;
            for(Peer peer:members.values()){
                if(!peer.present||peer.catching)continue;
                var s=peer.state;
                if(!peer.running||s==null||peer.restoring!=null||s.voting()||s.mode()==StoryState.Mode.BLOCK
                        ||tick-peer.heard>=65||peer.sent!=journal.size())return false;
                if(!keys && peer.ack!=peer.sent)return false;
                if(!at.storage().equals(s.storage())||!at.label().equals(s.label())
                        ||at.depth()!=s.depth()||!at.chart().equals(s.chart()))return false;
                if(at.stable()&&s.stable()&&!at.equals(s)&&at.skip()==0&&s.skip()==0
                        &&at.auto()==0&&s.auto()==0)return false;
                if(at.mode()==StoryState.Mode.STOP ^ s.mode()==StoryState.Mode.STOP)return false;
            }
            return true;
        }
        // Keep one click across the short acknowledgement interval. Discard it
        // if another input wins, the view changes, or the player loses access.
        void flushClick(){
            PendingClick click=pendingClick;
            if(click==null)return;
            var peer=members.get(click.by);
            if(peer==null||!peer.running||peer.catching||!peer.present||peer.restoring!=null
                    ||tick>click.expires||!face.near(click.by)||(data.rightsFor(click.by)&ScreenRights.INTERACT)==0
                    ||holding()||ballot!=null||!click.scene.equals(peer.state)){
                pendingClick=null;return;
            }
            if(!canInteract(peer,false))return;
            pendingClick=null;
            input(click.by,journal.size(),click.action,false);
        }
        void input(ServerPlayer p,int seq,GalAction a,boolean remote){
            Peer member=members.get(p);
            if(member==null||!member.running||member.catching||!member.present||member.restoring!=null||!a.valid())return;
            if(a.release()){
                if(fast!=null&&!toChoice&&fast.by==p&&(a.arg()==341||a.arg()==345))cancelFast();
                var h=held.get(a.arg());
                if(h!=null&&h.by==p){held.remove(a.arg());commit(null,a);}
                return;
            }
            if(fast!=null){
                if(a.kind()==GalAction.Kind.CLICK){cancelFast();return;}
                if(!a.keyboard())return;
                if(!a.repeated())cancelFast();
            }
            if(holding()||ballot!=null||seq<0||seq>journal.size())return;
            if(member.state!=null && member.state.movie() && member.sent==seq && member.ack==seq
                    && tick-member.heard<65 && (a.kind()==GalAction.Kind.CLICK && a.arg()==0
                    || a.kind()==GalAction.Kind.DOWN && (a.arg()==257||a.arg()==335||a.arg()==32)&&(a.modifiers()&15)==0)){
                requestMovieSkip(member.state);
                return;
            }
            if(!remote&&a.kind()==GalAction.Kind.DOWN&&(a.arg()==341||a.arg()==345)){
                if(member.state!=null&&!member.state.voting())startFast(p,false,0);
                return;
            }
            boolean keyboard=a.keyboard();
            // Key down, characters, repeats, chords and key up form a stream;
            // they cannot wait for an engine heartbeat between individual keys.
            if(a.kind()==GalAction.Kind.CLICK&&member.state!=null&&member.sent==journal.size()
                    &&seq>=member.ack&&journal.size()-seq<=1&&canInteract(member,true)&&!canInteract(member,false)){
                if(pendingClick==null)pendingClick=new PendingClick(p,member.state,a,tick+12);
                return;
            }
            if((!keyboard&&seq!=journal.size())||(keyboard&&journal.size()-seq>128))return;
            StoryState anchor=agreed();
            if(anchor!=null&&anchor.voting())return;
            if(anchor==null&&!canInteract(member,keyboard)){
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
            if(a.kind()==GalAction.Kind.CLICK||a.kind()==GalAction.Kind.DOWN&&!a.repeated()){
                shortcutOwner=p;shortcutUntil=tick+40;shortcutSeq=journal.size();
            }
        }
        void watch(){
            for(ServerPlayer player:face.level.players()){
                if(face.near(player)&&!members.containsKey(player)){
                    var peer=new Peer();peer.changed=tick;
                    members.put(player,peer);
                    if(face.level.getBlockEntity(face.pos) instanceof ScreenBlockEntity panel)
                        panel.sendFaceTo(player,data);
                    packet.send(player);
                }
            }
            for(var player:List.copyOf(members.keySet()))if(!face.near(player)){
                leave(player);members.remove(player);
            }
            if(fast!=null&&(!ScreenSpace.near(fast.by,face.pos,64)||(fast.remote&&!fast.by.getMainHandItem().is(ItemRegistry.GAL_REMOTE.get()))
                    ||!face.near(fast.by)||(data.rightsFor(fast.by)&ScreenRights.INTERACT)==0
                    ||(!toChoice&&tick-fast.when>20*300)))cancelFast();
            for(int key:List.copyOf(held.keySet())){
                Held h=held.get(key);
                if(!ScreenSpace.near(h.by,face.pos,64)||(h.remote&&!h.by.getMainHandItem().is(ItemRegistry.GAL_REMOTE.get()))
                        ||(data.rightsFor(h.by)&ScreenRights.INTERACT)==0||tick-h.when>20*180)up(key);
            }
        }
        void leave(ServerPlayer p){
            if(ballot!=null)ballot.suspend(p);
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
            if(peer.waitForSave>0){
                // Defer choosing the checkpoint until the recovering VM is ready.
                // Allow the other player to finish the in-flight page and save meanwhile.
                int elapsed=tick-peer.waitForSave;
                boolean ready=peer.state!=null&&(peer.state.mode()==StoryState.Mode.INTRO||peer.state.mode()==StoryState.Mode.STOP);
                boolean stale=last==null||last.seq!=journal.size();
                if(elapsed<200&&(!ready||(stale&&!participants().isEmpty()&&elapsed<120)))return;
                peer.waitForSave=0;
                if(last!=null){restore(p,peer,last);return;}
                if(journal.isEmpty()){peer.catching=false;recovering.remove(p.getUUID());}
            }
            if(peer.restoring!=null){
                if(tick-peer.started>2400)failed(p,peer);
                return;
            }
            if(peer.state==null)return;
            admitFromIntro(peer);
            if(peer.awaitingIntro){
                if(last!=null){peer.awaitingIntro=false;restore(p,peer,last);return;}
                if(peer.state.mode()==StoryState.Mode.INTRO)return;
                peer.awaitingIntro=false;
            }
            if(peer.catching&&peer.ack==journal.size()){
                arrive(p,peer);
                if(peer.catching&&tick-peer.changed==300)warn(p,peer);
                return;
            }
            if(peer.ack<peer.sent){
                if(tick-peer.delivered>=60){
                    int missing=peer.ack+1;
                    packet.with(APPLY,missing,journal.get(missing-1).action.wire()).send(p);
                    peer.delivered=tick;
                }
                return;
            }
            if(peer.ack>=journal.size())return;
            Step next=journal.get(peer.ack);
            if(next.before==null||peer.settled(tick)&&next.before.equals(peer.state)){
                send(p,peer,peer.ack+1);
                return;
            }
            if(peer.settled(tick)&&tick-peer.changed==300)warn(p,peer);
        }
        void warn(ServerPlayer p,Peer peer){
            packet.with(INFO,0,"剧情不同步，暂停推进 · "+peer.state.position()+" · 步骤 "+peer.ack).send(p);
        }
        void onMismatch(){
            if(tick<warning||members.isEmpty()||journal.isEmpty())return;
            var active=participants();
            if(active.isEmpty())return;
            for(Peer peer:active.stream().map(members::get).toList())
                if(!peer.settled(tick)||peer.ack!=journal.size()||tick-peer.changed<140)return;
            warning=tick+600;
            active.forEach(p->warn(p,members.get(p)));
            cancelFast();
            // A two-way split does not identify the broken VM. Preserve both
            // unless an exact checkpoint confirms the healthy side.
            if(correctedAt==journal.size())return;
            correctedAt=journal.size();
            boolean trusted=last!=null&&last.seq==journal.size()&&active.stream()
                    .anyMatch(p->members.get(p).state.equals(last.mark.state()));
            if(!trusted){broadcast("进度不一致，已暂停。请在 Gal → 恢复中选择重连或回退");return;}
            for(var player:active){
                Peer target=members.get(player);
                if(!target.state.equals(last.mark.state())){
                    target.running=false;
                    packet.with(SYNC,0,"").send(player);
                }
            }
        }
        boolean tick(int now){
            tick++;
            recovering.entrySet().removeIf(e->e.getValue()<=tick);
            if(face.get()!=data||!Objects.equals(url,data.url)){
                com.mojang.logging.LogUtils.getLogger().info("KRKR stop room={} reason={}",packet.id(),
                        face.get()!=data?"face_changed":"url_changed");
                close();return false;
            }
            if(now%5==0)watch();
            if(members.isEmpty())return ++empty<1200;
            empty=0;
            if(upload!=null&&tick-requestedAt>100)cancelSave();
            if(movie!=null){
                if(tick>=movieUntil || movieSeq!=journal.size())movie=null;
                else members.forEach(this::tryMovieSkip);
            }
            members.forEach(this::advance);
            flushClick();
            if(fast!=null&&tick-Math.max(changedAt,fast.when)>600){
                info(fast.by,"长时间未到达可推进的对白，已停止快进或自动播放");
                cancelFast();
            }
            StoryState common=agreed();
            if(common==null){onMismatch();return true;}
            requestSave(common);
            if(holding())return true;
            if(fast!=null){
                if(common.voting())cancelFast();
                else if(!RoomBookmark.savable(common)){
                    if(common.mode()==StoryState.Mode.STOP||common.mode()==StoryState.Mode.PAUSE){
                        info(fast.by,"已到达菜单或脚本停顿，请点击游戏界面继续");
                        cancelFast();
                    }
                }else if(upload==null&&tick>=nextPage){
                    Step recent=journal.isEmpty()?null:journal.getLast();
                    if(recent!=null&&recent.action.kind()==GalAction.Kind.FAST&&common.equals(recent.before)){
                        packet.with(INFO,0,"游戏未推进，已停止快进").send(fast.by);
                        cancelFast();
                    }else{
                        // A WASM trap switches the entire room to single-page confirmations.
                        int pace=autoPlay?1:(cautious?2:0);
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
        final Map<UUID,Integer> choices=new LinkedHashMap<>();
        final Set<ServerPlayer> invited=new HashSet<>();
        int left=600,holdUntil;
        final Set<UUID> suspended=new HashSet<>();
        void suspend(ServerPlayer p){
            if(invited.remove(p)){holdUntil=Math.max(holdUntil,room.tick+200);suspended.add(p.getUUID());}
        }
        Ballot(Room r,StoryState s,int n){room=r;state=s;count=s.choices().size();round=n;}
        void invite(ServerPlayer p){
            var line=Component.literal("【"+room.game.label()+"】"+(round==0?"点击投票":"平票，请重新投票")+" · "+((left+19)/20)+" 秒\n").withStyle(ChatFormatting.GOLD);
            for(int i=0;i<count;i++){
                var click=new ClickEvent(ClickEvent.Action.RUN_COMMAND,"/wdvote "+id+" "+(i+1));
                line.append(Component.literal(" ["+(i+1)+" "+state.choices().get(i).text()+"] ")
                        .withStyle(s->s.withColor(ChatFormatting.AQUA).withUnderlined(true).withClickEvent(click)));
            }
            p.sendSystemMessage(line);
        }
        int cast(ServerPlayer p,long key,int option){
            if(id!=key||option<1||option>count||!invited.contains(p)||!room.members.containsKey(p)||!room.members.get(p).present||room.members.get(p).catching||!room.face.near(p))return 0;
            choices.put(p.getUUID(),option);
            p.sendSystemMessage(Component.literal("已投 "+state.choices().get(option-1).text()+"，结算前可改票"));
            return 1;
        }
        void tick(){
            var players=room.participants();
            invited.retainAll(players);
            for(var p:players)if(invited.add(p))invite(p);
            var voters=players.stream().filter(room.face::near).map(ServerPlayer::getUUID).toList();
            suspended.removeAll(voters);
            if(!suspended.isEmpty()&&room.tick<holdUntil)return;
            choices.keySet().retainAll(voters);
            if(--left>0&&(!suspended.isEmpty()||choices.size()<voters.size()))return;
            suspended.clear();
            if(choices.isEmpty()){left=600;invited.clear();return;}
            int[] scores=new int[count+1];
            choices.values().forEach(i->scores[i]++);
            int best=Arrays.stream(scores).max().orElseThrow();
            if(round==0&&Arrays.stream(scores).filter(v->v==best).count()>1){
                room.ballot=new Ballot(room,state,1);
                return;
            }
            int ownerChoice=choices.getOrDefault(room.owner,0);
            int result=scores[ownerChoice]==best?ownerChoice:choices.values().stream().filter(i->scores[i]==best).findFirst().orElseThrow();
            if(room.last==null||room.last.seq!=room.journal.size()||!room.last.mark.state().equals(state)){
                room.needFresh=true;room.saveError();left=40;return;
            }
            try{
                room.shelf.save(room.last.mark,result);
                room.archive.published(room.key);
            }catch(IOException problem){room.saveError();left=40;return;}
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
