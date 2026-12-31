package net.montoyo.wd.gal;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.montoyo.wd.utilities.data.BlockSide;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public record GalPacket(Op op, BlockPos pos, BlockSide face, long id, int value, String text, byte[] data)
        implements CustomPacketPayload {
    public enum Op {
        LIST, ENTRY, END, UPLOAD, DOWNLOAD, START, STOP, ERROR, INFO,
        CHUNK, ACK, CANCEL, COMPLETE, ENTER, LEAVE, READY, STATE, INPUT, APPLY, KEY, SYNC,
        CAPTURE_ROOM, LOAD_ROOM, ROOM_PART, ROOM_OK, ROOM_FAIL, CAUGHT_UP, FAULT, HISTORY, ROLLBACK, PIN, SKIP_MOVIE, QUICK,
        PROBE, ALIGN_PAGE, HOT_LOAD, REFERENCE, CHANGE_REFERENCE, FOLLOW, CALIBRATION, MENU_INPUT, RETRY_JUMP,
        POINTER, POINTER_ACK, POINTER_SKIP, DIALOGUE_LAYOUT
    }
    public static final int LIMIT=24*1024;
    public static final Type<GalPacket> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath("webdisplays","gal"));
    public static final StreamCodec<FriendlyByteBuf,GalPacket> CODEC=StreamCodec.of((b,p)->{
        b.writeEnum(p.op); b.writeBlockPos(p.pos); b.writeEnum(p.face); b.writeLong(p.id);
        b.writeInt(p.value); b.writeUtf(p.text,512); b.writeByteArray(p.data);
    },b->new GalPacket(b.readEnum(Op.class), b.readBlockPos(), b.readEnum(BlockSide.class),
            b.readLong(),b.readInt(),b.readUtf(512),b.readByteArray(LIMIT)));

    public GalPacket(Op op, BlockPos pos, BlockSide face, long id, int value, String text) {
        this(op,pos,face,id,value,text,new byte[0]);
    }
    public GalPacket with(Op next,int number,String str){return new GalPacket(next,pos,face,id,number,str);}
    public GalPacket binary(Op next,int number,byte[] bytes){return new GalPacket(next,pos,face,id,number,"",bytes);}
    public Type<GalPacket> type(){return TYPE;}
    public void send(){PacketDistributor.sendToServer(this);}
    public void send(ServerPlayer player){PacketDistributor.sendToPlayer(player,this);}
    public static void handle(GalPacket packet, IPayloadContext ctx){
        if(ctx.player() instanceof ServerPlayer player) GalServer.receive(player,packet);
        else GalClient.receive(packet);
    }
}
