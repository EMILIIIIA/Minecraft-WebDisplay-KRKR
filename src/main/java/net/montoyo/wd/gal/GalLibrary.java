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
    private static Path cache(Path dir) throws IOException {
        Path path=dir.resolve(".cache");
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
    // A test launcher can pin one absolute input for a symbolic link. Never
    // follow a library entry chosen by the game, a peer or a saved world.
    static Path pinnedInput(Path link,String property) throws IOException {
        String configured=System.getProperty(property,"");
        if(configured.isBlank() || !Files.isSymbolicLink(link))
            throw new IOException("缺少本次测试指定的符号链接");
        Path input=Path.of(configured);
        if(!input.isAbsolute() || !input.equals(input.normalize()) || !file(input)
                || !input.equals(input.toRealPath()) || !input.equals(link.toRealPath()))
            throw new IOException("符号链接与本次指定的本地文件不一致");
        return input;
    }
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
    @FunctionalInterface
    private interface Open { InputStream get() throws IOException; }
    private record Part(String name, long size, long crc, Open source) {
        boolean xp3() {return name.toLowerCase(Locale.ROOT).endsWith(".xp3");}
        boolean data() {return name.equalsIgnoreCase("data.xp3");}
    }

    // An arbitrary local launch name is never sent to another player. The wire format stays strict.
    private static boolean localXp3(String n) {
        return n.toLowerCase(Locale.ROOT).endsWith(".xp3") && !n.startsWith(".")
                && n.indexOf('/')<0 && n.indexOf('\\')<0 && n.indexOf(':')<0
                && n.chars().noneMatch(Character::isISOControl);
    }
    private static List<Part> zipParts(ZipFile z, boolean local) throws IOException {
        if(z.size()>512)throw new IOException("文件过多");
        var parts=new ArrayList<Part>();
        for(var it=z.entries();it.hasMoreElements();){
            var e=it.nextElement();
            if((!allowed(e.getName()) && !(local && localXp3(e.getName())))
                    ||(e.getMethod()!=ZipEntry.STORED && e.getMethod()!=ZipEntry.DEFLATED))
                throw new IOException("仅支持根目录内 XP3 和 patch.tjs");
            parts.add(new Part(e.getName(),e.getSize(),e.getCrc(),()->z.getInputStream(e)));
        }
        return parts;
    }
    private static long checkParts(List<Part> parts) throws IOException {
        if(parts.size()>512)throw new IOException("文件过多");
        var names=new HashSet<String>();
        long total=0;
        for(var part:parts){
            if(!names.add(part.name.toLowerCase(Locale.ROOT)))throw new IOException("重复文件名");
            if(part.size<0 || part.size>MAX || (total+=part.size)>MAX)throw new IOException("游戏超过 8 GiB");
            if(part.xp3()) checkXp3(part.source.get());
            else if(part.size>4*1024*1024)throw new IOException("patch.tjs 过大");
        }
        return total;
    }
    // Never apply local launch-name inference to a network transfer.
    static void validate(Path p) throws IOException {
        if(!file(p)||Files.size(p)>MAX) throw new IOException("文件大小超限");
        try(ZipFile z=new ZipFile(p.toFile())){
            var parts=zipParts(z,false);
            checkParts(parts);
            if(parts.stream().noneMatch(Part::data))throw new IOException("缺少 data.xp3");
        }
    }

    private static Part entry(List<Part> parts, String hint) throws IOException {
        var archives=parts.stream().filter(Part::xp3).toList();
        for(Part part:archives)if(part.data())return part;
        if(!hint.isEmpty()){
            for(Part part:archives)if(part.name.equalsIgnoreCase(hint))return part;
            throw new IOException("指定的启动包不存在");
        }
        if(archives.size()==1)return archives.getFirst();
        // Updates may ship their own startup.tjs. Prefer the unique base game in that case.
        var launchers=new ArrayList<Part>();
        for(Part part:archives){
            if(Xp3Index.hasStartup(part.source.get(),part.size))launchers.add(part);
        }
        if(launchers.size()==1)return launchers.getFirst();
        var main=launchers.stream().filter(p->!p.name.matches("(?i)patch(?:[0-9]+|[-_ .].*)?\\.xp3")).toList();
        if(main.size()==1)return main.getFirst();
        throw new IOException("无法确定 XP3 入口，请指定启动文件名");
    }
    private static String entryHint(Path hint)throws IOException {
        if(!file(hint))return "";
        try(var in=Files.newInputStream(hint,NOFOLLOW_LINKS)){
            byte[] bytes=in.readNBytes(1025);
            if(bytes.length>1024)throw new IOException("入口提示文件过大");
            return new String(bytes,java.nio.charset.StandardCharsets.UTF_8).replaceFirst("^\uFEFF","").strip();
        }
    }
    private static boolean standardZip(Path path)throws IOException{
        if(Files.size(path)>MAX)throw new IOException("文件大小超限");
        try(var zip=new ZipFile(path.toFile())){
            if(zip.size()>512)throw new IOException("文件过多");
            return zip.stream().anyMatch(e->e.getName().equalsIgnoreCase("data.xp3"));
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
    private static Path packaged(Path dir,Path source,List<Path> files,String stamp,boolean zip,String hintName)throws IOException {
        Path cache=cache(dir);
        // The source fingerprint is a cache hint only. Rehash the stored archive on cold start.
        String key=HexFormat.of().formatHex(digest().digest(source.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        String mark=HexFormat.of().formatHex(digest().digest(stamp.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        Path hint=cache.resolve(key+".index");
        if(file(hint)&&Files.size(hint)==128){
            String prev=Files.readString(hint);
            if(prev.startsWith(mark)&&prev.substring(64).matches("[a-f0-9]{64}")){
                Path archive=cache.resolve(prev.substring(64)+".zip");
                if(file(archive)&&Files.size(archive)<=MAX&&hash(archive).equals(prev.substring(64)))return archive;
            }
        }
        Path result;
        if(zip){
            try(var z=new ZipFile(source.toFile())){
                result=pack(cache,zipParts(z,true),hintName);
            }
        }else{
            var parts=new ArrayList<Part>();
            for(Path f:files)parts.add(new Part(base(f),Files.size(f),-1,()->Files.newInputStream(f,NOFOLLOW_LINKS)));
            result=pack(cache,parts,hintName);
        }
        Files.writeString(hint,mark+base(result).substring(0,64),StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING,StandardOpenOption.WRITE,NOFOLLOW_LINKS);
        return result;
    }
    public static List<Game> scan() throws IOException {
        return scan(root());
    }
    static synchronized List<Game> scan(Path dir) throws IOException {
        var out=new LinkedHashMap<String,Game>();
        var entries=new ArrayList<>(list(dir));
        boolean loose=entries.stream().anyMatch(p->base(p).equalsIgnoreCase("data.xp3")&&file(p));
        if(loose) entries.addFirst(dir);
        for(Path p:entries){
            if(out.size()>=MAX_GAMES)break;
            try {
                String key=base(p).toLowerCase(Locale.ROOT);
                boolean linked=key.endsWith(".zip") && Files.isSymbolicLink(p);
                Path input=linked?pinnedInput(p,"wdtest.zipInput"):p;
                boolean zip=key.endsWith(".zip") && file(input);
                List<Path> files;
                String hint="";
                if(Files.isDirectory(p,NOFOLLOW_LINKS)){
                    var children=list(p);
                    boolean hasData=children.stream().anyMatch(f->base(f).equalsIgnoreCase("data.xp3")&&file(f));
                    files=children.stream().filter(f->file(f)&&(allowed(base(f))||(!hasData&&localXp3(base(f))))).toList();
                    if(files.stream().noneMatch(f->localXp3(base(f))))continue;
                    if(!hasData)hint=entryHint(p.resolve("webdisplay-entry.txt"));
                }else if(zip||(!loose && key.endsWith(".xp3") && file(p))){
                    files=List.of(input);
                    if(zip)hint=entryHint(p.resolveSibling(base(p)+".entry.txt"));
                }else continue;
                String stamp=stamp(files)+(hint.isEmpty()?"":"entry="+hint);
                Cached prev=KNOWN.get(p);
                Game g;
                if(prev!=null&&prev.stamp.equals(stamp)&&file(prev.game.path)&&Files.size(prev.game.path)==prev.game.size) g=prev.game;
                else {
                    String label=name(p.equals(dir)?"data":base(p).replaceFirst("(?i)(?:-[a-f0-9]{12})?\\.(zip|xp3)$",""));
                    boolean direct=zip&&standardZip(input);
                    if(linked && !direct)continue; // A linked input must never be repacked.
                    Path pkg=direct?input:packaged(dir,p,files,stamp,zip,hint);
                    validate(pkg);
                    String sha=direct?hash(pkg):base(pkg).substring(0,64);
                    g=new Game(label,sha,Files.size(pkg),pkg);
                    KNOWN.put(p,new Cached(stamp,g));
                }
                out.putIfAbsent(g.sha,g);
            }catch(IOException|IllegalArgumentException ignored){ /* Skip non-KRKR folders and incomplete games. */ }
        }
        KNOWN.keySet().retainAll(entries);
        return List.copyOf(out.values());
    }
    private static Path pack(Path cache, List<Part> parts, String hint) throws IOException {
        long size=checkParts(parts);
        Part primary=entry(parts,hint);
        if(!primary.data()){
            // Put the alias in its normal position so changing just the launch filename keeps the same SHA.
            parts.sort(Comparator.comparing(p->p==primary?"data.xp3":p.name));
        }
        for(Part part:parts)if(part!=primary&&!allowed(part.name))throw new IOException("不支持的资源包文件名");
        if(Files.getFileStore(cache).getUsableSpace()<size+(128L<<20))throw new IOException("打包空间不足");
        var md=digest();
        var temp=Files.createTempFile(cache,"pack-", ".part");
        try{
            try(var zip=new ZipOutputStream(new BufferedOutputStream(new DigestOutputStream(Files.newOutputStream(temp),md),1<<20))){
                byte[] buf=new byte[1<<20];
                for(Part part:parts){
                    String n=part==primary?"data.xp3":part.name.toLowerCase(Locale.ROOT);
                    long checksum=part.crc;
                    if(checksum<0){
                        CRC32 crc=new CRC32();
                        try(var stream=part.source.get()){
                            int len;
                            while((len=stream.read(buf))>=0)crc.update(buf,0,len);
                        }
                        checksum=crc.getValue();
                    }
                    var e=new ZipEntry(n);
                    e.setTimeLocal(java.time.LocalDateTime.of(2000,1,1,0,0));
                    e.setMethod(ZipEntry.STORED);e.setSize(part.size);e.setCrc(checksum);
                    zip.putNextEntry(e);
                    try(var stream=part.source.get()){stream.transferTo(zip);}
                    zip.closeEntry();
                }
            }
            Path dest=cache.resolve(HexFormat.of().formatHex(md.digest())+".zip");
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
