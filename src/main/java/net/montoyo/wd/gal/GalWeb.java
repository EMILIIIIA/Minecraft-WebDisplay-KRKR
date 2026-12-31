package net.montoyo.wd.gal;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Chromium needs an isolated, trustworthy origin for WASM JSPI and OPFS. */
final class GalWeb implements AutoCloseable {
    private static final Map<String,GalWeb> views=new ConcurrentHashMap<>();
    private static final Set<String> assets=Set.of("index.html","index.wasm","index.js","assets.zip","jszip.min.js","vlfs.js","story-sync.js","StorySync.tjs");
    private static HttpServer server;
    private static ExecutorService workers;
    private static String authority;
    private final String key=UUID.randomUUID().toString();
    private final GalLibrary.Game game;
    private final Path engine;
    private final Consumer<String> state;
    private final SampleOrder samples=new SampleOrder();
    // Aborting a browser request cannot undo a state already queued on
    // the Minecraft thread. Order and enqueue under the same per-view lock.
    static final class SampleOrder {
        private long accepted;
        synchronized void publish(String revision,String body,Consumer<String> target){
            if(revision!=null){
                long sequence;
                try{sequence=Long.parseLong(revision);}
                catch(NumberFormatException invalid){return;}
                if(sequence<=accepted)return;
                target.accept(body);
                accepted=sequence;
            }else if(body.startsWith("WDTRACE:")||body.startsWith("WDPULSE:")||
                    body.equals("TRAP")||body.startsWith("TRAP:")){
                target.accept(body);
            }
        }
    }
    final java.util.concurrent.atomic.LongAdder reads=new java.util.concurrent.atomic.LongAdder();
    final java.util.concurrent.atomic.LongAdder bytesSent=new java.util.concurrent.atomic.LongAdder();
    private final UUID namespace;
    private final java.util.function.BiConsumer<Integer,byte[]> checkpoint;
    private volatile Download download;
    private record Download(int token,byte[] body) {}
    void stage(int token,byte[] data){download=new Download(token,data);}
    void clear(){download=null;}
    final String url;
    final int busyPort,port;
    private volatile boolean opened, readArchive;
    boolean opened(){return opened;}
    String launchStage(){return readArchive?"archive":opened?"player":"browser";}

    GalWeb(Path root,GalLibrary.Game game,Path engine,UUID namespace,int volume,Consumer<String> state,java.util.function.BiConsumer<Integer,byte[]> checkpoint) throws IOException{
        this.game=game;this.engine=engine;this.state=state;this.namespace=namespace;this.checkpoint=checkpoint;
        synchronized(GalWeb.class){
            busyPort=server==null?start(root):0;
            port=server.getAddress().getPort();
            url="http://"+authority+"/"+key+"/"+"index.html?game=game.zip&entry=data.xp3&loadMode=lazy&fps=30&wdVolume="+Math.clamp(volume,0,100);
            views.put(key,this);
        }
    }
    @FunctionalInterface
    interface Binder { HttpServer open(int port) throws IOException; }

    static HttpServer bind(int preferred,Binder binder) throws IOException{
        try{return binder.open(preferred);}
        catch(BindException conflict){
            if(preferred==0)throw conflict;
            // Bind directly, never probe and release a port before using it.
            try{return binder.open(0);}
            catch(IOException failure){
                if(failure!=conflict)failure.addSuppressed(conflict);
                throw failure;
            }
        }
    }
    private static int start(Path root) throws IOException{
        Path portFile=root.resolve(".port");
        int port=0;
        if(Files.isRegularFile(portFile,LinkOption.NOFOLLOW_LINKS)&&Files.size(portFile)<7)
            try{port=Integer.parseInt(Files.readString(portFile).strip());}catch(NumberFormatException ignored){}
        if(port<1024||port>65535)port=0;
        var srv=bind(port,p->HttpServer.create(new InetSocketAddress("127.0.0.1",p),32));
        try{
            int actual=srv.getAddress().getPort();
            // IndexedDB and OPFS belong to the original origin. Never replace
            // a valid preference with a temporary port after a collision.
            if(port==0){
                Path tmp=Files.createTempFile(root,".port-",".tmp");
                try{
                    Files.writeString(tmp,Integer.toString(actual));
                    Files.move(tmp,portFile,StandardCopyOption.REPLACE_EXISTING);
                }finally{Files.deleteIfExists(tmp);}
            }
            authority="127.0.0.1:"+actual;
            workers=Executors.newFixedThreadPool(6,r->{Thread t=new Thread(r,"WebDisplay-KRKR local");t.setDaemon(true);return t;});
            srv.setExecutor(workers);
            srv.createContext("/",GalWeb::serve);
            srv.start();server=srv;
            return port==actual?0:port;
        }catch(IOException|RuntimeException ex){
            srv.stop(0);
            if(workers!=null){workers.shutdownNow();workers=null;}
            throw ex;
        }
    }
    private static void serve(HttpExchange exchange) throws IOException{
        try(exchange){
            String[] path=exchange.getRequestURI().getRawPath().split("/",-1);
            var req=exchange.getRequestHeaders();
            String site=req.getFirst("Sec-Fetch-Site");
            GalWeb view=path.length==3?views.get(path[1]):null;
            if(view==null||!authority.equals(req.getFirst("Host"))||("cross-site".equals(site)||"same-site".equals(site))){
                exchange.sendResponseHeaders(404,-1);return;
            }
            String file=path[2], method=exchange.getRequestMethod();
            var res=exchange.getResponseHeaders();
            res.set("Cross-Origin-Opener-Policy","same-origin");
            res.set("Cross-Origin-Embedder-Policy","require-corp");
            res.set("Cross-Origin-Resource-Policy","same-origin");
            res.set("Referrer-Policy","no-referrer");
            res.set("Cache-Control","no-store");
            res.set("X-Frame-Options","DENY");
            res.set("X-Content-Type-Options","nosniff");
            if(file.startsWith("room-")){
                int token;
                try{token=Integer.parseInt(file.substring(5));}
                catch(NumberFormatException e){exchange.sendResponseHeaders(400,-1);return;}
                if(method.equals("POST")&&("http://"+authority).equals(req.getFirst("Origin"))){
                    var body=exchange.getRequestBody().readNBytes(RoomBookmark.MAX+1);
                    if(body.length<=RoomBookmark.MAX)view.checkpoint.accept(token,body);
                    exchange.sendResponseHeaders(204,-1);return;
                }
                var load=view.download;
                if(method.equals("GET")&&load!=null&&load.token==token){
                    res.set("Content-Type","application/octet-stream");
                    exchange.sendResponseHeaders(200,load.body.length);
                    exchange.getResponseBody().write(load.body);return;
                }
                exchange.sendResponseHeaders(404,-1);return;
            }
            if(file.equals("state")&&method.equals("POST")&&("http://"+authority).equals(req.getFirst("Origin"))){
                byte[] data=exchange.getRequestBody().readNBytes(8353);
                if(data.length>0&&data.length<=8352)view.samples.publish(req.getFirst("X-WD-Revision"),
                        new String(data,StandardCharsets.UTF_8),view.state);
                exchange.sendResponseHeaders(204,-1);return;
            }
            if(!method.equals("GET")&&!method.equals("HEAD")){exchange.sendResponseHeaders(405,-1);return;}
            if(file.equals("game.zip")){
                if(method.equals("GET"))view.readArchive=true;
                view.range(exchange);return;
            }
            if(!assets.contains(file)){exchange.sendResponseHeaders(404,-1);return;}
            String mime=file.endsWith("html")?"text/html; charset=utf-8":file.endsWith("wasm")?"application/wasm":
                    file.endsWith(".tjs")?"text/plain; charset=utf-8":file.endsWith(".zip")?"application/zip":"text/javascript; charset=utf-8";
            res.set("Content-Type",mime);
            try(InputStream in=file.equals("index.wasm")?Files.newInputStream(view.engine,LinkOption.NOFOLLOW_LINKS)
                    :GalWeb.class.getResourceAsStream("/krkr/"+file)){
                if(in==null){exchange.sendResponseHeaders(404,-1);return;}
                if(method.equals("HEAD")){exchange.sendResponseHeaders(200,-1);return;}
                exchange.sendResponseHeaders(200,0);
                if(file.equals("index.html")){
                    view.opened=true;
                    String html=new String(in.readAllBytes(),StandardCharsets.UTF_8).replace("@GAME@",view.game.sha()).replace("@ROOM@",view.namespace.toString());
                    exchange.getResponseBody().write(html.getBytes(StandardCharsets.UTF_8));
                }else in.transferTo(exchange.getResponseBody());
            }
        }
    }
    private void range(HttpExchange ex) throws IOException {
        long size=game.size(),start=0,end=size-1;
        var res=ex.getResponseHeaders();
        res.set("Accept-Ranges","bytes");res.set("Content-Type","application/zip");
        res.set("ETag","\""+game.sha()+"\"");
        String range=ex.getRequestHeaders().getFirst("Range");
        if(range!=null){
            try{
                if(!range.matches("bytes=[0-9]*-[0-9]*"))throw new NumberFormatException();
                var pair=range.substring(6).split("-",-1);
                if(pair[0].isEmpty())start=Math.max(0,size-Long.parseLong(pair[1]));
                else{
                    start=Long.parseLong(pair[0]);
                    if(!pair[1].isEmpty())end=Math.min(end,Long.parseLong(pair[1]));
                }
                if(start>end)throw new NumberFormatException();
            }catch(NumberFormatException bad){res.set("Content-Range","bytes */"+size);ex.sendResponseHeaders(416,-1);return;}
            res.set("Content-Range","bytes "+start+"-"+end+"/"+size);
        }
        long left=end-start+1;
        res.set("Content-Length",Long.toString(left));
        boolean head=ex.getRequestMethod().equals("HEAD");
        ex.sendResponseHeaders(range==null?200:206,head?-1:left);
        if(head)return;
        reads.increment();
        try(var in=Files.newInputStream(game.path(),LinkOption.NOFOLLOW_LINKS)){
            in.skipNBytes(start);
            byte[] buf=new byte[64*1024];
            while(left>0&&views.get(key)==this){
                int n=in.read(buf,0,(int)Math.min(left,buf.length));
                if(n<0)break;
                ex.getResponseBody().write(buf,0,n);left-=n;
                bytesSent.add(n);
            }
        }
    }
    @Override public void close(){views.remove(key);}
    static synchronized void shutdown(){
        views.clear();
        if(server!=null){server.stop(0);server=null;workers.shutdownNow();workers=null;}
    }
}
