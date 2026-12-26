package net.montoyo.wd.gal;

import net.neoforged.fml.loading.FMLPaths;

import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.DigestOutputStream;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Game packages are data, never extracted or executed by the JVM. */
public final class GalLibrary {
    private GalLibrary() {}
    public static final long MAX = 8L << 30;
    public static final int MAX_GAMES = 128;
    public static final ExecutorService IO = Executors.newFixedThreadPool(2,r -> {
        Thread t=new Thread(r,"WebDisplay-KRKR library"); t.setDaemon(true); return t;
    });
    public record Game(String label,String sha,long size,Path path) {
        public String wire() { return sha+"\t"+size+"\t"+label; }
        public static Game parse(String line) {
            String[] s=line.split("\\t",3);
            if (s.length!=3 || !s[0].matches("[a-f0-9]{64}")) throw new IllegalArgumentException();
            long size=Long.parseLong(s[1]);
            if (size<1 || size>MAX) throw new IllegalArgumentException();
            return new Game(name(s[2]),s[0],size,null);
        }
    }
    // Resolving the path must also work when directory creation fails.
    static Path directory() {
        return FMLPaths.CONFIGDIR.get().resolve("webdisplay-krkr");
    }
    public static Path root() throws IOException {
        Path root=directory();
        Files.createDirectories(root);
        if (!Files.isDirectory(root,NOFOLLOW_LINKS)) throw new IOException("游戏目录不可用");
        return root;
    }
    private static Path cache() throws IOException {
        Path path=root().resolve(".cache");
        Files.createDirectories(path);
        if (!Files.isDirectory(path,NOFOLLOW_LINKS)) throw new IOException("缓存目录不可用");
        return path;
    }
    static String name(String label) {
        String n=label.replaceAll("[\\p{Cntrl}\\p{Cf}<>:\"/\\\\|?*§]","_").strip().replaceFirst("^[. ]+","").replaceFirst("[. ]+$","");
        if(n.isBlank()) n="KRKR";
        return n.substring(0,Math.min(64,n.length()));
    }
    private static boolean allowed(String f) {
        return f.matches("(?iu)(?:[\\p{L}\\p{N} _().+-]{1,120}\\.xp3|patch\\.tjs)") && !f.startsWith(".");
    }
    private static boolean file(Path p) {return Files.isRegularFile(p,NOFOLLOW_LINKS);}
    private static String base(Path p) {return p.getFileName().toString();}
    private static MessageDigest digest() {
        try{return MessageDigest.getInstance("SHA-256");}catch(Exception e){throw new IllegalStateException(e);}
    }
    static String hash(Path p) throws IOException {
        var d=digest();
        try(var in=Files.newInputStream(p,NOFOLLOW_LINKS)){
            in.transferTo(new DigestOutputStream(OutputStream.nullOutputStream(),d));
        }
        return HexFormat.of().formatHex(d.digest());
    }
    private static final byte[] HEADER={88,80,51,13,10,32,10,26,(byte)139,103,1};
    private static void checkXp3(InputStream in) throws IOException {
        try(in){if(!Arrays.equals(in.readNBytes(HEADER.length),HEADER))throw new IOException("无效的 XP3 文件头");}
    }
    // Flat packages only. In particular, savedata, arbitrary scripts, DLLs and symlinks stay local.
    static void validate(Path p) throws IOException {
        if(!file(p)||Files.size(p)>MAX) throw new IOException("文件大小超限");
        try(ZipFile z=new ZipFile(p.toFile())){
            if(z.size()>512)throw new IOException("文件过多");
            var names=new HashSet<String>();
            long total=0;
            for(var it=z.entries();it.hasMoreElements();){
                var e=it.nextElement();
                String key=e.getName().toLowerCase(Locale.ROOT);
                if(!allowed(key)||!names.add(key)||e.getSize()<0||e.getSize()>MAX||(total+=e.getSize())>MAX
                        ||(e.getMethod()!=0&&e.getMethod()!=8))throw new IOException("仅支持根目录内 XP3 和 patch.tjs");
                if(key.endsWith(".xp3")) checkXp3(z.getInputStream(e));
                else if (e.getSize()>4*1024*1024) throw new IOException("patch.tjs 过大");
            }
            if(!names.contains("data.xp3"))throw new IOException("缺少 data.xp3");
        }
    }
    private static final Map<Path,Cached> KNOWN=new HashMap<>();
    private record Cached(String stamp,Game game) {}
    private static String stamp(List<Path> files) throws IOException {
        StringBuilder s=new StringBuilder();
        for(Path p:files)s.append(p).append(':').append(Files.size(p)).append(':').append(Files.getLastModifiedTime(p,NOFOLLOW_LINKS)).append('|');
        return s.toString();
    }
    private static List<Path> list(Path dir) throws IOException {
        try(var stream=Files.list(dir)){
            return stream.filter(p->!base(p).startsWith(".")).sorted(Comparator.comparing(GalLibrary::base)).limit(1024).toList();
        }
    }
    private static Path packaged(Path source,List<Path> files,String stamp)throws IOException {
        // The source fingerprint is a cache hint only. Rehash the stored archive on cold start.
        String key=HexFormat.of().formatHex(digest().digest(source.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        String mark=HexFormat.of().formatHex(digest().digest(stamp.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        Path hint=cache().resolve(key+".index");
        if(file(hint)&&Files.size(hint)==128){
            String prev=Files.readString(hint);
            if(prev.startsWith(mark)&&prev.substring(64).matches("[a-f0-9]{64}")){
                Path archive=cache().resolve(prev.substring(64)+".zip");
                if(file(archive)&&Files.size(archive)<=MAX&&hash(archive).equals(prev.substring(64)))return archive;
            }
        }
        Path result=pack(files);
        Files.writeString(hint,mark+base(result).substring(0,64),StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING,StandardOpenOption.WRITE,NOFOLLOW_LINKS);
        return result;
    }
    public static synchronized List<Game> scan() throws IOException {
        var out=new LinkedHashMap<String,Game>();
        var dir=root();
        var entries=new ArrayList<>(list(dir));
        boolean loose=entries.stream().anyMatch(p->base(p).equalsIgnoreCase("data.xp3")&&file(p));
        if(loose) entries.addFirst(dir);
        for(Path p:entries){
            if(out.size()>=MAX_GAMES)break;
            try {
                String key=base(p).toLowerCase(Locale.ROOT);
                boolean zip=key.endsWith(".zip") && file(p);
                List<Path> files;
                if(Files.isDirectory(p,NOFOLLOW_LINKS)){
                    files=list(p).stream().filter(f->file(f)&&allowed(base(f))).toList();
                    if(files.stream().noneMatch(f->base(f).equalsIgnoreCase("data.xp3")))continue;
                }else if(zip||(!loose && key.endsWith(".xp3") && file(p))) files=List.of(p);
                else continue;
                String stamp=stamp(files);
                Cached prev=KNOWN.get(p);
                Game g;
                if(prev!=null&&prev.stamp.equals(stamp)&&file(prev.game.path)&&Files.size(prev.game.path)==prev.game.size) g=prev.game;
                else {
                    String label=name(p.equals(dir)?"data":base(p).replaceFirst("(?i)(?:-[a-f0-9]{12})?\\.(zip|xp3)$",""));
                    Path pkg=zip?p:packaged(p,files,stamp);
                    validate(pkg);
                    String sha=zip?hash(pkg):base(pkg).substring(0,64);
                    g=new Game(label,sha,Files.size(pkg),pkg);
                    KNOWN.put(p,new Cached(stamp,g));
                }
                out.putIfAbsent(g.sha,g);
            }catch(IOException|IllegalArgumentException ignored){ /* Skip non-KRKR folders and incomplete games. */ }
        }
        KNOWN.keySet().retainAll(entries);
        return List.copyOf(out.values());
    }
    private static Path pack(List<Path> files) throws IOException {
        long size=0;
        if(files.size()>512)throw new IOException("文件过多");
        for(Path f:files){
            if(Files.size(f)>MAX || (size+=Files.size(f))>MAX) throw new IOException("游戏超过 8 GiB");
            if(base(f).toLowerCase(Locale.ROOT).endsWith(".xp3"))checkXp3(Files.newInputStream(f,NOFOLLOW_LINKS));
        }
        if(Files.getFileStore(root()).getUsableSpace()<size+(128L<<20))throw new IOException("打包空间不足");
        var md=digest();
        var temp=Files.createTempFile(cache(),"pack-", ".part");
        try{
            try(var zip=new ZipOutputStream(new BufferedOutputStream(new DigestOutputStream(Files.newOutputStream(temp),md),1<<20))){
                byte[] buf=new byte[1<<20];
                for(Path f:files){
                    String n=files.size()==1?"data.xp3":base(f).toLowerCase(Locale.ROOT);
                    CRC32 crc=new CRC32();
                    try(var stream=Files.newInputStream(f,NOFOLLOW_LINKS)){
                        int len;
                        while((len=stream.read(buf))>=0)crc.update(buf,0,len);
                    }
                    var e=new ZipEntry(n);
                    e.setTimeLocal(java.time.LocalDateTime.of(2000,1,1,0,0));
                    e.setMethod(ZipEntry.STORED);e.setSize(Files.size(f));e.setCrc(crc.getValue());
                    zip.putNextEntry(e);
                    try(var stream=Files.newInputStream(f,NOFOLLOW_LINKS)){stream.transferTo(zip);}
                    zip.closeEntry();
                }
            }
            Path dest=cache().resolve(HexFormat.of().formatHex(md.digest())+".zip");
            Files.move(temp,dest,StandardCopyOption.REPLACE_EXISTING);
            return dest;
        }finally{Files.deleteIfExists(temp);}
    }
    public static Path incoming(long size) throws IOException {
        if(size<1||size>MAX||Files.getFileStore(root()).getUsableSpace()<size+(128L<<20))throw new IOException("磁盘空间不足或游戏过大");
        return Files.createTempFile(root(),".transfer-", ".part");
    }
    static Game install(Game game,Path tmp) throws IOException {
        try{
            if(Files.size(tmp)!=game.size || !hash(tmp).equals(game.sha))throw new IOException("SHA-256 校验失败");
            validate(tmp);
            Path dest=root().resolve(name(game.label)+"-"+game.sha.substring(0,12)+".zip");
            if(Files.exists(dest,NOFOLLOW_LINKS)){
                if(!file(dest)||!hash(dest).equals(game.sha))throw new IOException("同名文件已存在");
            }else Files.move(tmp,dest);
            return new Game(game.label,game.sha,game.size,dest);
        }finally{Files.deleteIfExists(tmp);}
    }
}
