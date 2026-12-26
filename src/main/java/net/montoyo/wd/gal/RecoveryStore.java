package net.montoyo.wd.gal;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Three rotating copies and separate branch, read-back, manual and undo pins.
 * Each file is self-contained. A damaged or incomplete file cannot invalidate another slot. */
final class RecoveryStore {
    private static final int MAGIC=0x57445231;
    private static final int LIMIT=RoomBookmark.MAX+12288;
    private static final List<String> SLOTS=List.of("0","1","2","branch","verified","manual","undo");
    record Entry(long id,long time,RoomBookmark mark,int result){
        Entry{
            if(id<0||id==Long.MAX_VALUE||time<0||result<0||result>mark.state().choices().size())throw new IllegalArgumentException();
        }
        String token(){return Long.toString(id);}
    }
    private final Path dir;
    private final String key;
    private final Map<String,Entry> copies=new LinkedHashMap<>();
    private Entry head;
    private boolean warning;
    RecoveryStore(Path root,String key,Entry legacy){
        this.key=key;
        dir=root.resolve(RoomBookmark.hash(key.getBytes(StandardCharsets.UTF_8)));
        head=legacy;
        if(!Files.isDirectory(dir))return;
        for(String name:SLOTS){
            Path path=dir.resolve(name+".wdr");
            if(!Files.exists(path))continue;
            try{
                if(Files.size(path)>LIMIT)throw new IOException("size");
                Entry e=read(Files.readAllBytes(path));
                copies.put(name,e);
                if(head==null||e.id()>=head.id())head=e;
            }catch(IOException|IllegalArgumentException bad){warning=true;}
        }
    }
    boolean damaged(){return warning;}
    Entry current(){return head;}
    List<Entry> history(){
        var map=new TreeMap<Long,Entry>(Comparator.reverseOrder());
        if(head!=null)map.put(head.id(),head);
        copies.values().forEach(e->map.put(e.id(),e));
        return List.copyOf(map.values());
    }
    Entry find(String id){return history().stream().filter(e->e.token().equals(id)).findFirst().orElse(null);}
    private boolean named(Entry e,String slot){Entry saved=copies.get(slot);return saved!=null&&e.id()==saved.id();}
    String labels(Entry e){
        String s=e.id()==head.id()?"最新 ":"";
        if(named(e,"manual"))s+="手动 ";
        if(named(e,"verified"))s+="已读回 ";
        if(named(e,"undo"))s+="回退前 ";
        if(e.mark().state().voting())s+=e.result()>0?"已选 "+e.result():"选项前";
        return s.isBlank()?"对白":s.trim();
    }
    void pin(String slot,Entry e)throws IOException{
        if(!SLOTS.contains(slot)||slot.length()==1||e==null)throw new IllegalArgumentException();
        if(e.equals(copies.get(slot)))return;
        write(slot,e);
    }
    void confirm(RoomBookmark mark)throws IOException{
        if(head!=null&&head.mark()==mark)pin("verified",head);
    }
    Entry save(RoomBookmark mark,int result)throws IOException{
        long id=head==null?1:Math.addExact(head.id(),1L);
        Entry e=new Entry(id,System.currentTimeMillis(),mark,result);
        if(head!=null&&head.id()==0)write("0",head); // Preserve the original 2.4.0-krkr.5 bookmark.
        if(mark.state().voting()&&result==0&&head!=null&&head.result()==0&&head.mark()==mark)return head;
        write(Long.toString(id%3),e);
        head=e;
        if(mark.state().voting()&&result==0){
            try{pin("branch",e);}catch(IOException problem){warning=true;}
        }
        return e;
    }
    void rollback(Entry target)throws IOException{
        if(head!=null&&head!=target)pin("undo",head);
        save(target.mark(),target.result());
    }
    private byte[] encode(Entry e)throws IOException{
        var data=new ByteArrayOutputStream();
        try(var out=new DataOutputStream(data)){
            out.writeInt(MAGIC);out.writeUTF(key);out.writeLong(e.id());out.writeLong(e.time());out.writeInt(e.result());
            var state=e.mark().state().wire();
            if(state.length>8192)throw new IOException("state too large");
            out.writeInt(state.length);out.write(state);out.writeInt(e.mark().body().length);out.write(e.mark().body());
            out.flush();
            out.writeUTF(RoomBookmark.hash(data.toByteArray()));
        }
        if(data.size()>LIMIT)throw new IOException("checkpoint too large");
        return data.toByteArray();
    }
    private Entry read(byte[] raw)throws IOException{
        try(var in=new DataInputStream(new ByteArrayInputStream(raw))){
            if(in.readInt()!=MAGIC||!key.equals(in.readUTF()))throw new IOException("checkpoint key");
            long id=in.readLong(),time=in.readLong();int pick=in.readInt();
            int n=in.readInt();if(n<=0||n>8192)throw new IOException("state length");
            StoryState state=StoryState.parse(new String(in.readNBytes(n),StandardCharsets.UTF_8));
            int size=in.readInt();if(size<24||size>RoomBookmark.MAX||size>in.available())throw new IOException("body length");
            byte[] body=in.readNBytes(size);
            String sum=RoomBookmark.hash(Arrays.copyOf(raw,raw.length-in.available()));
            if(!sum.equals(in.readUTF())||in.available()!=0)throw new IOException("checksum");
            return new Entry(id,time,new RoomBookmark(state,body),pick);
        }
    }
    private void write(String slot,Entry e)throws IOException{
        byte[] raw=encode(e);
        Files.createDirectories(dir);
        Path dest=dir.resolve(slot+".wdr"),stage=dir.resolve(slot+".new");
        try{
            try(var ch=FileChannel.open(stage,StandardOpenOption.CREATE,StandardOpenOption.TRUNCATE_EXISTING,StandardOpenOption.WRITE)){
                var buf=java.nio.ByteBuffer.wrap(raw);
                while(buf.hasRemaining())ch.write(buf);
                ch.force(true);
            }
            if(!Arrays.equals(raw,Files.readAllBytes(stage)))throw new IOException("checkpoint read-back");
            Files.move(stage,dest,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            copies.put(slot,e);
        }finally{Files.deleteIfExists(stage);}
    }
}
