package net.montoyo.wd.gal;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.montoyo.wd.core.ScreenRights;
import net.montoyo.wd.entity.ScreenBlockEntity;
import net.montoyo.wd.utilities.data.BlockSide;

import java.util.ArrayList;
import java.util.Locale;

import static net.montoyo.wd.gal.GalPacket.Op.*;

public final class GalMenu extends Screen {
    private final Screen parent;
    private final ScreenBlockEntity be;
    private final GalPacket target;
    private boolean upload,recovery;
    private String selected,confirm;
    private int recoverPage;
    private long sourceRoom;
    private void recovery(GalClient.Slot slot){
        recovery=true;selected=confirm=null;recoverPage=0;sourceRoom=slot.offer.id();
        if(canEdit())slot.queryHistory();
        rebuild();
    }
    private void recoverButtons(GalClient.Slot slot){
        add("返回",w-55,8,46,()->{recovery=false;rebuild();});
        if(slot.engineUnavailable){
            add("引擎安装说明",w-151,8,92,()->{
                minecraft.setScreen(null);
                if(minecraft.player!=null)minecraft.player.displayClientMessage(GalClient.engineHelp(),false);
            });
        }
        add("仅重连我",10,32,68,()->{slot.recover(0);minecraft.setScreen(null);});
        add("导出诊断",82,32,68,slot::report);
        int panel=Math.min(130,w/2-12);
        add("跟随基准玩家",10,54,panel,()->{slot.offer.with(FOLLOW,slot.step,"").send();minecraft.setScreen(null);});
        if(!canEdit())return;
        add(font.plainSubstrByWidth("切换基准 · "+slot.reference+" ›",w-panel-34),
                14+panel,54,w-panel-24,()->slot.offer.with(CHANGE_REFERENCE,0,"").send());
        add("固定当前档",154,32,74,()->{slot.offer.with(PIN,0,"").send();slot.queryHistory();});
        add("刷新",w-55,32,46,()->recovery(slot));
        int count=Math.max(1,(h-132)/21);
        var entries=new ArrayList<>(slot.history.entrySet());
        int pages=Math.max(1,(entries.size()+count-1)/count);
        recoverPage=Math.min(pages-1,recoverPage);
        for(int i=0;i<count&&recoverPage*count+i<entries.size();i++){
            var entry=entries.get(recoverPage*count+i);
            String key=entry.getKey();
            String label=(key.equals(selected)?"▶ ":"")+"#"+key+"   "+entry.getValue();
            add(font.plainSubstrByWidth(label,w-30),10,77+21*i,w-20,()->{selected=key;confirm=null;rebuild();});
        }
        int y=h-28;
        add("上一页",10,y,46,()->{recoverPage--;selected=confirm=null;rebuild();}).active=recoverPage>0;
        add("下一页",60,y,46,()->{recoverPage++;selected=confirm=null;rebuild();}).active=recoverPage+1<pages;
        add(confirm==null?"恢复全房…":"再次点击确认恢复",w-138,y,128,()->{
            if(selected==null)return;
            if(!selected.equals(confirm)){confirm=selected;rebuild();return;}
            slot.offer.with(ROLLBACK,0,selected).send();
            minecraft.setScreen(null);
        }).active=selected!=null;
    }
    private int left,top,w,h,rows,first,version;
    private final ArrayList<GalLibrary.Game> show=new ArrayList<>();
    public GalMenu(Screen parent,ScreenBlockEntity be,BlockSide side){
        super(Component.literal("Gal 游戏库"));
        this.parent=parent;this.be=be;
        target=new GalPacket(LIST,be.getBlockPos(),side,0,0,"");
    }
    private Button add(String text,int x,int y,int size,Runnable action){
        return addRenderableWidget(Button.builder(Component.literal(text),b->action.run()).bounds(left+x,top+y,size,18).build());
    }
    @Override protected void init(){
        GalClient.list(target);
        rebuild();
    }
    @Override public boolean isPauseScreen(){return false;}
    @Override public void onClose(){minecraft.setScreen(be.isRemoved()?null:parent);}
    private void tab(boolean local){upload=local;first=0;rebuild();}
    private void page(int delta){first+=delta*rows;rebuild();}
    private boolean canEdit(){
        var data=be.getScreen(target.face());
        return data!=null&&minecraft.player!=null&&(data.rightsFor(minecraft.player)&ScreenRights.CHANGE_URL)!=0;
    }
    private void choice(GalLibrary.Game game,boolean resume){
        if(!canEdit())return;
        if(upload)GalClient.upload(target,game);
        else{
            GalClient.hint((resume?"正在恢复房间 · ":"正在启动 · ")+game.label());
            target.with(START,resume?1:0,game.sha()).send();
            minecraft.setScreen(null);
        }
    }
    private void rebuild(){
        clearWidgets();version=GalClient.generation;
        int boss=Math.min(3,GalProgress.rows()+(GalClient.transferring()?1:0))*24;
        boss=Math.min(boss,Math.max(0,height-168));
        w=Math.min(404,width-12);h=Math.min(300,height-boss-8);
        rows=Math.max(1,(h-124)/24);
        left=(width-w)/2;top=(height-h+boss)/2;
        var live=GalClient.find(target);
        if(recovery&&live!=null&&sourceRoom==live.offer.id()){recoverButtons(live);return;}
        recovery=false;
        show.clear();show.addAll((upload?GalClient.local:GalClient.server).values());
        first=Math.max(0,Math.min(first,show.isEmpty()?0:((show.size()-1)/rows)*rows));
        add("服务器游戏",9,26,76,()->tab(false)).active=upload;
        add("本机上传",89,26,Math.min(70,w-241),()->tab(true)).active=!upload;
        if(live!=null&&!GalClient.transferring())add("恢复",w-149,26,42,()->recovery(live));
        add("刷新",w-103,26,44,()->GalClient.list(target)).active=!GalClient.loading();
        add("返回",w-55,26,46,this::onClose);
        for(int i=0;i<rows&&first+i<show.size();i++){
            var game=show.get(first+i);
            boolean local=GalClient.local.containsKey(game.sha());
            boolean exists=GalClient.server.containsKey(game.sha());
            String label=upload?(exists?"已上传":"上传"):(local?"启动":"下载并启动");
            boolean enabled=canEdit()&&!(upload&&exists)&&!GalClient.transferring()&&!GalClient.loading();
            boolean resume=!upload&&GalClient.resumable.contains(game.sha());
            if(resume)add("继续",w-131,52+24*i,43,()->choice(game,true)).active=enabled;
            add(resume&&local?"新开局":label,w-85,52+24*i,74,()->choice(game,false)).active=enabled;
        }
        int y=h-29;
        add("上一页",9,y,50,()->page(-1)).active=first>0;
        add("下一页",63,y,50,()->page(1)).active=first+rows<show.size();
        if(GalClient.transferring())add("取消传输",w-86,y,76,GalClient::cancel);
        else if(GalClient.find(target)!=null){
            var slot=GalClient.find(target);
            var screen=be.getScreen(target.face());
            boolean interact=screen!=null&&minecraft.player!=null&&(screen.rightsFor(minecraft.player)&ScreenRights.INTERACT)!=0;
            int bar=h-71,cell=(w-30)/4;
            add("快进 / 停止",9,bar,cell,()->{slot.quick(1);minecraft.setScreen(null);}).active=interact;
            add("下一场景",13+cell,bar,cell,()->{slot.quick(4);minecraft.setScreen(null);}).active=interact&&(slot.jumpCaps&2)!=0;
            add("下一选项",17+2*cell,bar,cell,()->{slot.quick(2);minecraft.setScreen(null);}).active=interact&&(slot.jumpCaps&1)!=0;
            add("自动 / 停止",21+3*cell,bar,cell,()->{slot.quick(3);minecraft.setScreen(null);}).active=interact;
            add("停止游戏",w-86,y,76,()->target.with(STOP,0,"").send()).active=canEdit();
        }
    }
    @Override public void tick(){
        if(be.isRemoved()||be.getLevel()!=minecraft.level||be.getScreen(target.face())==null){minecraft.setScreen(null);return;}
        if(version!=GalClient.generation)rebuild();
    }
    @Override public boolean mouseScrolled(double x,double y,double dx,double dy){
        if(!recovery&&dy!=0)page(dy<0?1:-1);
        return true;
    }
    private void text(GuiGraphics gui,String str,int x,int y,int max,int color){
        gui.drawString(font,font.plainSubstrByWidth(str,max),left+x,top+y,color,false);
    }
    @Override public void render(GuiGraphics gui,int mouseX,int mouseY,float dt){
        renderBackground(gui,mouseX,mouseY,dt);
        if(GalClient.transferring()||GalProgress.rows()>0)minecraft.gui.getBossOverlay().render(gui);
        gui.fill(left,top,left+w,top+h,0xf0121926);
        gui.fill(left,top,left+w,top+2,0xff55d7ba);
        if(recovery){
            text(gui,"房间恢复",10,13,w-70,0xffa2f5de);
            if(!canEdit()){
                var live=GalClient.find(target);
                if(live!=null)text(gui,"基准 · "+live.reference,18+Math.min(130,w/2-12),59,w/2-16,0xffbdd1de);
            }
            String hint=confirm==null?"仅重连我不会回退其他玩家":"全房将回到 #"+confirm+"，未保存进度将丢失";
            text(gui,hint,10,h-43,w-20,confirm==null?0xffb7cfe3:0xffffb970);
            for(var widget:renderables)widget.render(gui,mouseX,mouseY,dt);
            return;
        }
        text(gui,"Gal 游戏库",10,10,82,0xffffffff);
        var running=GalClient.find(target);
        text(gui,running==null?"KRKR  /  config/webdisplay-krkr":"播放中 · "+running.game.label(),91,10,w-100,0xff90decf);
        if(show.isEmpty()){
            String empty=GalClient.loading()?"正在读取游戏并计算 SHA-256…":upload?"将含 data.xp3 的目录或 ZIP 放入游戏目录":"服务器暂无游戏，切换到本机上传";
            text(gui,empty,13,61,w-25,0xffbdd1de);
        }
        for(int i=0;i<rows&&first+i<show.size();i++){
            var g=show.get(first+i);
            int y=50+i*24;
            gui.fill(left+8,top+y,left+w-8,top+y+22,0xff202e40);
            int right=(!upload&&GalClient.resumable.contains(g.sha()))?46:0;
            text(gui,g.label(),14,y+7,w-176-right,0xfff1f6ff);
            text(gui,String.format(Locale.ROOT,"%.1f MiB",g.size()/1048576d),w-160-right,y+7,72,0xffa0b4cc);
        }
        String hint=!canEdit()?"需要更改网址权限":GalClient.status;
        if(hint.isBlank())hint=upload?"仅上传游戏资源，个人存档不上传":"继续读房间存档，新开局会更新房间进度";
        text(gui,hint,10,h-46,w-18,0xffb7cfe3);
        int countWidth=Math.min(64,w-210);
        if(countWidth>=24)text(gui,(first/rows+1)+" / "+Math.max(1,(show.size()+rows-1)/rows),119,h-24,countWidth,0xffacc1d8);
        for(var widget:renderables)widget.render(gui,mouseX,mouseY,dt);
    }
}
