package net.montoyo.wd.gal;

import java.io.IOException;
import java.net.BindException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** No game or Minecraft instance. Optional HTTP checks use only a temporary loopback fixture. */
public final class GalWebPortChecks {
    private static int checks;
    private static void check(boolean condition){
        if(!condition)throw new AssertionError("port check "+(checks+1));
        checks++;
    }
    private static void failures() throws IOException{
        var attempts=new ArrayList<Integer>();
        var conflict=new BindException("synthetic conflict");
        var other=new IOException("synthetic failure");
        try{
            GalWeb.bind(0,p->{attempts.add(p);throw conflict;});
            throw new AssertionError();
        }catch(BindException ex){check(ex==conflict&&attempts.equals(List.of(0)));}
        attempts.clear();
        try{
            GalWeb.bind(40000,p->{attempts.add(p);throw other;});
            throw new AssertionError();
        }catch(IOException ex){check(ex==other&&attempts.equals(List.of(40000)));}
        attempts.clear();
        try{
            GalWeb.bind(40000,p->{attempts.add(p);if(p!=0)throw conflict;throw other;});
            throw new AssertionError();
        }catch(IOException ex){
            check(ex==other&&attempts.equals(List.of(40000,0)));
            check(ex.getSuppressed().length==1&&ex.getSuppressed()[0]==conflict);
        }
    }
    private static GalWeb view(Path root,List<String> events) throws IOException{
        var game=new GalLibrary.Game("fixture","0".repeat(64),1,root.resolve("unused.zip"));
        return new GalWeb(root,game,root.resolve("unused.wasm"),UUID.randomUUID(),0,events::add,(n,b)->{});
    }
    private static void loopback() throws Exception{
        Path root=Files.createTempDirectory("wd-port-"),file=root.resolve(".port");
        var events=new java.util.concurrent.CopyOnWriteArrayList<String>();
        try{
            int original;
            try(var first=view(root,events)){
                original=first.port;
                check(original>=1024&&first.busyPort==0);
                check(Files.readString(file).equals(Integer.toString(original)));
            }finally{GalWeb.shutdown();}
            try(var taken=new ServerSocket()){
                taken.setReuseAddress(false);
                taken.bind(new InetSocketAddress("127.0.0.1",original));
                try(var a=view(root,events);var b=view(root,events);
                    var client=HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY)
                            .connectTimeout(Duration.ofSeconds(3)).build()){
                    check(a.busyPort==original&&a.port>0&&a.port!=original);
                    check(b.busyPort==0&&a.port==b.port&&!a.url.equals(b.url));
                    check(Files.readString(file).equals(Integer.toString(original)));
                    URI page=URI.create(a.url);
                    check("127.0.0.1".equals(page.getHost())&&page.getPort()==a.port);
                    var get=HttpRequest.newBuilder(page).timeout(Duration.ofSeconds(5)).build();
                    var html=client.send(get,HttpResponse.BodyHandlers.ofString());
                    check(html.statusCode()==200&&html.body().contains("wdkrkr-room-"));
                    var update=HttpRequest.newBuilder(page.resolve("state")).timeout(Duration.ofSeconds(5))
                            .header("Origin","http://"+page.getAuthority()).header("X-WD-Revision","1")
                            .POST(HttpRequest.BodyPublishers.ofString("fixture")).build();
                    check(client.send(update,HttpResponse.BodyHandlers.discarding()).statusCode()==204);
                    check(events.equals(List.of("fixture")));
                }finally{GalWeb.shutdown();}
            }
            try(var next=view(root,events)){
                check(next.busyPort==0&&next.port==original);
            }finally{GalWeb.shutdown();}
            Files.writeString(file,"99999");
            try(var reset=view(root,events)){
                check(reset.busyPort==0&&reset.port>=1024&&Integer.parseInt(Files.readString(file))==reset.port);
            }finally{GalWeb.shutdown();}
        }finally{
            Files.deleteIfExists(file);
            Files.deleteIfExists(root);
        }
    }
    public static void main(String[] args)throws Exception{
        failures();
        if(List.of(args).contains("--loopback"))loopback();
        System.out.println("Gal port checks passed: "+checks);
    }
}
