package net.montoyo.wd.gal;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.*;

/** Use only the engine built for this JAR's JS glue. No third-party download at game startup. */
final class GalRuntime {
    static final int SIZE = 22_697_815;
    static final String SHA = "77e83e545b9a639bef7fc28ab7c431c72f321f639e33627600f547b7e57227ca";
    enum Phase { INSTALL, VERIFY, DONE, FAILED }
    record Progress(Phase phase, int bytes) {}
    static final class Task {
        volatile Progress progress;
        final CompletableFuture<Path> future=CompletableFuture.supplyAsync(this::run,GalLibrary.IO);
        private Path run(){
            try{
                Path file=install(GalLibrary.root(),this);
                if(progress!=null)progress=new Progress(Phase.DONE,SIZE);
                return file;
            }catch(IOException|RuntimeException e){
                progress=new Progress(Phase.FAILED,0);
                throw new CompletionException(e);
            }
        }
    }
    private static Task current;
    private GalRuntime() {}

    static synchronized Task prepare() {
        if (current==null || current.future.isDone()) current=new Task();
        return current;
    }

    static boolean verified(Path file) throws IOException {
        return Files.isRegularFile(file, NOFOLLOW_LINKS) && Files.size(file)==SIZE
                && SHA.equals(GalLibrary.hash(file));
    }

    static Path cacheFile(Path library) {
        return library.resolve(".runtime").resolve("index.wasm");
    }

    static Path install(Path library,Task task) throws IOException {
        Path engine=cacheFile(library), dir=engine.getParent();
        Files.createDirectories(dir);
        if (!Files.isDirectory(dir, NOFOLLOW_LINKS)) throw new IOException("KRKR 缓存目录不可用");
        if (!System.getProperty("wdtest.wasmInput","").isBlank()) {
            Path input=GalLibrary.pinnedInput(engine,"wdtest.wasmInput");
            if(!verified(input))throw new IOException("链接的引擎与模组不匹配");
            return input;
        }
        if (verified(engine)) return engine;
        if (Files.exists(engine,NOFOLLOW_LINKS) && !Files.isRegularFile(engine,NOFOLLOW_LINKS))
            throw new IOException("引擎缓存路径不是常规文件");
        try(InputStream in=GalRuntime.class.getResourceAsStream("/krkr/index.wasm")){
            if(in==null)throw new IOException("模组缺少配套的 index.wasm");
            extract(in,engine,task);
        }
        return engine;
    }

    static void extract(InputStream in,Path engine,Task task) throws IOException {
        Path tmp=Files.createTempFile(engine.getParent(),"index-",".part");
        try{
            try(var out=Files.newOutputStream(tmp,NOFOLLOW_LINKS)){
                byte[] block=new byte[64*1024];
                int received=0;
                for(int n;(n=in.read(block))!=-1;){
                    if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("KRKR 安装中断");
                    received+=n;
                    if(received>SIZE)throw new IOException("KRKR 文件超出预期长度");
                    out.write(block,0,n);
                    if(task!=null)task.progress=new Progress(Phase.INSTALL,received);
                }
            }
            if(task!=null)task.progress=new Progress(Phase.VERIFY,SIZE);
            if(!verified(tmp))throw new IOException("KRKR 引擎校验失败");
            try{
                Files.move(tmp,engine,ATOMIC_MOVE,REPLACE_EXISTING);
            }catch(java.nio.file.AtomicMoveNotSupportedException unsupported){
                Files.move(tmp,engine,REPLACE_EXISTING);
            }
        }finally{
            Files.deleteIfExists(tmp);
        }
    }
}
