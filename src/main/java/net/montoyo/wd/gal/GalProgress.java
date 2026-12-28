package net.montoyo.wd.gal;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBossEventPacket;
import net.minecraft.world.BossEvent;

import java.util.UUID;

/** Local overlay only. No engine location or file-system data is sent to the server. */
final class GalProgress extends BossEvent {
    private int remaining;
    private static final GalProgress engine=new GalProgress();
    private static GalRuntime.Task watched,reported;
    private static GalRuntime.Progress shown;
    private static boolean observed;

    GalProgress(){
        super(UUID.randomUUID(),Component.empty(),BossBarColor.BLUE,BossBarOverlay.PROGRESS);
    }

    void show(String title,BossBarColor color,float fraction,int ticks){
        if(remaining==0)GalClient.generation++;
        remaining=ticks;
        setName(Component.literal(title));
        setColor(color);
        setProgress(Math.clamp(fraction,0f,1f));
        // The vanilla overlay is keyed by UUID. Upsert even if a world change reset it.
        Minecraft.getInstance().gui.getBossOverlay().update(ClientboundBossEventPacket.createAddPacket(this));
    }
    void hide(){
        if(remaining==0)return;
        remaining=0;
        Minecraft.getInstance().gui.getBossOverlay().update(ClientboundBossEventPacket.createRemovePacket(getId()));
        GalClient.generation++;
    }
    void tick(){
        if(remaining==1)hide();
        else if(remaining>0)remaining--;
    }
    boolean visible(){return remaining>0;}
    static int rows(){
        int count=engine.visible()?1:0;
        for(var slot:GalClient.slots.values())if(slot.calibration.visible())count++;
        return Math.min(3,count);
    }
    static void watch(GalRuntime.Task task){
        observed=true;
        if(task!=watched){
            watched=task;shown=null;
        }
    }
    static boolean reportFailure(GalRuntime.Task task){
        if(task==reported)return false;
        reported=task;return true;
    }
    static void clear(){
        engine.hide();watched=reported=null;shown=null;observed=false;
    }
    static void tickEngine(){
        engine.tick();
        if(!observed){
            if(watched!=null&&(shown==null||shown.phase()!=GalRuntime.Phase.DONE&&shown.phase()!=GalRuntime.Phase.FAILED))engine.hide();
            watched=null;shown=null;return;
        }
        observed=false;
        GalRuntime.Progress p=watched.progress;
        if(p==null)return; // verified cache hit
        if(p==shown)return;
        shown=p;
        float ratio=(float)p.bytes()/GalRuntime.SIZE;
        switch(p.phase()){
            case INSTALL -> engine.show("KRKR 引擎 · 正在解包 "+(int)(ratio*100)+"%",BossBarColor.BLUE,ratio,800);
            case VERIFY -> engine.show("KRKR 引擎 · 正在校验 SHA-256",BossBarColor.PURPLE,1,800);
            case DONE -> engine.show("KRKR 引擎 · 校验通过，安装完成",BossBarColor.GREEN,1,35);
            case FAILED -> engine.show("KRKR 引擎安装失败 · 请查看聊天栏",BossBarColor.RED,ratio,100);
        }
    }
}
