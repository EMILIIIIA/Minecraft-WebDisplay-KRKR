package krkrcraft.test;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.montoyo.wd.block.ScreenBlock;
import net.montoyo.wd.config.CommonConfig;
import net.montoyo.wd.entity.ScreenBlockEntity;
import net.montoyo.wd.registry.BlockRegistry;
import net.montoyo.wd.utilities.data.BlockSide;
import net.montoyo.wd.utilities.math.Vector2i;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import java.nio.file.*;

@Mod(value="wdtest",dist=Dist.DEDICATED_SERVER)
public final class ServerFixture {
    static final Path dir=Path.of(System.getProperty("wdtest.signals"));
    static final String phase=System.getProperty("wdtest.round");
    long boot,watchdogMillis=3_300_000L;
    boolean away;
    boolean placed,guestReady,stopping,rebuild;
    final boolean trio=Boolean.getBoolean("wdtest.trio");
    boolean thirdReady;
    void equip(net.minecraft.server.level.ServerPlayer p){
        var inv=p.getInventory();
        inv.selected=0;
        inv.setItem(0,net.minecraft.world.item.ItemStack.EMPTY);
        inv.setItem(1,new net.minecraft.world.item.ItemStack(net.montoyo.wd.registry.ItemRegistry.LASER_POINTER.get()));
        p.inventoryMenu.broadcastChanges();
    }
    BlockPos wall;
    public ServerFixture(){
        NeoForge.EVENT_BUS.addListener(this::started);
        NeoForge.EVENT_BUS.addListener(this::tick);
    }
    static void mark(String name,Object data)throws Exception{
        System.out.println("WD_TEST "+System.currentTimeMillis()+" "+name+" "+data);
        Files.writeString(dir.resolve(name),data.toString());
    }
    void started(ServerStartedEvent e) {
        var s=e.getServer();
        boot=System.currentTimeMillis();
        try {
            if(net.neoforged.fml.ModList.get().isLoaded("mcef"))
                throw new IllegalStateException("Dedicated regression must run without MCEF");
            if(!s.isDedicatedServer() || !"127.0.0.1".equals(s.getLocalIp())) throw new IllegalStateException("Need loopback dedicated server");
            if(trio&&Files.isRegularFile(dir.resolve("duration-minutes"))){
                int n=Integer.parseInt(Files.readString(dir.resolve("duration-minutes")).trim());
                if(n<52||n>240)throw new IllegalArgumentException("invalid soak duration");
                watchdogMillis=(n+3)*60_000L;
            }
            CommonConfig.Browser.homepage="about:blank";
            if(!phase.equals("1")){
                wall=BlockPos.of(Long.parseLong(Files.readString(dir.resolve("wall"))));
                var level=s.overworld();
                level.getChunkAt(wall);
                if(!(level.getBlockEntity(wall) instanceof ScreenBlockEntity panel)||panel.getScreen(BlockSide.SOUTH)==null)
                    {if(phase.equals("2"))throw new IllegalStateException("Screen not restored");rebuild=true;mark("lost-wall-"+phase,level.getBlockState(wall));}
                mark(phase.equals("2")?"existing":"existing-"+phase,wall);
            }
            mark("boot-"+phase,ProcessHandle.current().pid()+" "+s.getLocalIp()+" "+s.getPort());
        } catch (Exception ex){fail(s,ex);}
    }
    void fail(MinecraftServer s,Exception t){
        t.printStackTrace();
        try{mark("error-server-"+phase,t);}catch(Exception ignored){}
        stopping=true;s.halt(false);
    }
    void tick(ServerTickEvent.Post e){
        if(boot==0||stopping)return;
        var s=e.getServer();
        try{
            if(phase.equals("3")&&Files.exists(dir.resolve("online-host"))&&Files.exists(dir.resolve("online-guest"))){
                int count=s.getPlayerList().getPlayerCount();
                if(count!=2)throw new IllegalStateException("Both players must be online at halt");
                mark("online-at-stop",count);
                mark("halt-"+phase,"clean");stopping=true;s.halt(false);return;
            }
            if(Files.exists(dir.resolve("stop-"+phase)) || System.currentTimeMillis()-boot>watchdogMillis){
                mark("halt-"+phase,"clean");stopping=true;s.halt(false);return;
            }
            var host=s.getPlayerList().getPlayerByName("WDHost");
            var guest=s.getPlayerList().getPlayerByName("WDGuest");
            if(host==null||host.tickCount<30)return;
            var level=s.overworld();
            if(!placed){
                host.setGameMode(net.minecraft.world.level.GameType.ADVENTURE);
                {
                    host.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,
                        new net.minecraft.world.item.ItemStack(net.montoyo.wd.registry.ItemRegistry.GAL_REMOTE.get()));
                }
                if(phase.equals("1")||rebuild){
                    wall=rebuild?wall.offset(7,0,0):host.blockPosition().offset(-2,0,-4);
                    var block=BlockRegistry.SCREEN_BLOCk.get();
                    for(int x=0;x<4;x++)for(int y=0;y<3;y++)
                        level.setBlock(wall.offset(x,y,0),block.defaultBlockState().setValue(ScreenBlock.hasTE,x==0&&y==0),3);
                    var panel=(ScreenBlockEntity)level.getBlockEntity(wall);
                    panel.addScreen(BlockSide.SOUTH,new Vector2i(4,3),new Vector2i(640,360),host,true);
                    panel.setChanged();
                    mark("wall",wall.asLong());
                }
                host.teleportTo(wall.getX()+1.,wall.getY(),wall.getZ()+4.);
                if(trio)equip(host);
                placed=true;mark("wall-"+phase,wall);
            }
            if(guest!=null && guest.tickCount>=20&&!guestReady){
                {
                    guest.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,
                        new net.minecraft.world.item.ItemStack(net.montoyo.wd.registry.ItemRegistry.GAL_REMOTE.get()));
                }
                guest.setGameMode(net.minecraft.world.level.GameType.ADVENTURE);
                guest.teleportTo(wall.getX()+3.,wall.getY(),wall.getZ()+4.);
                if(trio)equip(guest);
                guestReady=true;mark("guest-"+phase,guest.getUUID());
            }
            if(trio&&!thirdReady){
                var third=s.getPlayerList().getPlayerByName("WDThird");
                if(third!=null&&third.tickCount>=20){
                    third.setGameMode(net.minecraft.world.level.GameType.ADVENTURE);
                    third.teleportTo(wall.getX()+2.,wall.getY(),wall.getZ()+5.);
                    equip(third);thirdReady=true;mark("third-"+phase,third.getUUID());
                }
            }
            if(Files.exists(dir.resolve("check-remote-"+phase)) && !Files.exists(dir.resolve("protected-"+phase))){
                host.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
                try{
                    var target=wall.offset(1,1,0);
                    var hand=host.getMainHandItem();
                    if(!hand.is(net.montoyo.wd.registry.ItemRegistry.GAL_REMOTE.get())
                            ||!hand.getItem().canAttackBlock(net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(),level,target,host)
                            ||!(level.getBlockState(target).getBlock() instanceof ScreenBlock)
                            ||host.gameMode.destroyBlock(target)
                            ||!(level.getBlockState(target).getBlock() instanceof ScreenBlock)
                            ||!(level.getBlockEntity(wall) instanceof ScreenBlockEntity panel)
                            ||panel.getScreen(BlockSide.SOUTH)==null)
                        throw new IllegalStateException("Creative remote protection failed");
                    mark("protected-"+phase,"creative, tile intact, screen intact, stone allowed");
                }finally{host.setGameMode(net.minecraft.world.level.GameType.ADVENTURE);}
            }
            if(guestReady&&guest!=null){
                boolean move=Files.exists(dir.resolve("away-"+phase));
                if(move!=away){
                    away=move;
                    guest.teleportTo(wall.getX()+3.,wall.getY(),wall.getZ()+(away?56.:4.));
                    mark((away?"outside-":"returned-")+phase,guest.position());
                }
            }
        }catch(Exception ex){fail(s,ex);}
    }
}
