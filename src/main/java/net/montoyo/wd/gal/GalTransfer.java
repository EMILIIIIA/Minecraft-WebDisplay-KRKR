package net.montoyo.wd.gal;

import java.io.*;
import java.nio.file.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

import static net.montoyo.wd.gal.GalPacket.*;
import static net.montoyo.wd.gal.GalPacket.Op.*;

/** Credit-based transfer. A receiver acknowledges contiguous chunks after writing them. */
final class GalTransfer implements AutoCloseable {
    private static final int WINDOW=48;
    final GalPacket header;
    final GalLibrary.Game game;
    private final Consumer<GalPacket> send;
    private InputStream in;
    private OutputStream out;
    private Path tmp;
    private CompletableFuture<GalLibrary.Game> verified;
    private int seq,credit;
    private long offset,activity=System.nanoTime();
    private boolean closed;

    GalTransfer(GalPacket packet,GalLibrary.Game g,boolean sender,Consumer<GalPacket> send) throws IOException {
        this.header=packet;
        this.game=g;
        this.send=send;
        if(sender) in=new BufferedInputStream(Files.newInputStream(g.path(),LinkOption.NOFOLLOW_LINKS),256*1024);
        else{
            tmp=GalLibrary.incoming(g.size());
            try{out=new BufferedOutputStream(Files.newOutputStream(tmp),256*1024);}
            catch(IOException e){Files.deleteIfExists(tmp);throw e;}
        }
    }
    void request(){send.accept(header.with(ACK,0,""));}
    float progress(){return (float)((double)offset/game.size());}
    boolean verifying(){return verified!=null||offset==game.size();}
    boolean matches(GalPacket p){return p.id()==header.id()&&p.pos().equals(header.pos())&&p.face()==header.face();}
    void accept(GalPacket p) throws IOException {
        if(!matches(p)||closed)return;
        if(p.op()==ACK&&in!=null){
            if(p.value()<0||p.value()>seq)return;
            credit=Math.max(credit,p.value()+WINDOW);
        }else if(p.op()==CHUNK&&out!=null){
            if(p.value()!=seq||p.data().length!=Math.min(LIMIT,game.size()-offset))throw new IOException("分块序号或长度不符");
            out.write(p.data());
            offset+=p.data().length;
            seq++;
            if(offset==game.size()){
                out.close(); out=null;
                Path path=tmp;
                verified=CompletableFuture.supplyAsync(()->{
                    try{return GalLibrary.install(game,path);}catch(IOException e){throw new CompletionException(e);}
                },GalLibrary.IO);
                tmp=null;
            }else if(seq%(WINDOW/2)==0)send.accept(header.with(ACK,seq,""));
        }else return;
        activity=System.nanoTime();
    }
    GalLibrary.Game tick() throws IOException {
        if(closed)return null;
        if(verified!=null&&verified.isDone()){
            try{return verified.join();}catch(CompletionException e){throw new IOException(e.getCause().getMessage());}
        }
        if(System.nanoTime()-activity>180_000_000_000L)throw new IOException("传输超时");
        for(int i=0;in!=null&&i<24&&seq<credit&&offset<game.size();i++){
            int len=(int)Math.min(LIMIT,game.size()-offset);
            byte[] data=in.readNBytes(len);
            if(data.length!=len)throw new IOException("源文件已变化");
            send.accept(header.binary(CHUNK,seq++,data));
            offset+=len;activity=System.nanoTime();
        }
        return null;
    }
    public void close() {
        closed=true;
        try{if(in!=null)in.close();}catch(IOException ignored){}
        try{if(out!=null)out.close();}catch(IOException ignored){}
        try{if(tmp!=null)Files.deleteIfExists(tmp);}catch(IOException ignored){}
    }
}
