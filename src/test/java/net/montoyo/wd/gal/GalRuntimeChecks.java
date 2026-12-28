package net.montoyo.wd.gal;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Comparator;

public final class GalRuntimeChecks {
    private static void check(boolean ok,String what) {
        if(!ok)throw new AssertionError(what);
    }

    private static void reject(Path file,byte[] bytes) throws IOException {
        try{
            GalRuntime.extract(new ByteArrayInputStream(bytes),file,null);
            throw new AssertionError("accepted invalid engine");
        }catch(IOException expected){
            check(GalRuntime.verified(file),"previous file changed");
            try(var list=Files.list(file.getParent())){
                check(list.count()==1,"partial file left behind");
            }
        }
    }

    public static void main(String[] args) throws IOException {
        Path root=Files.createTempDirectory("wd-runtime-");
        try{
            Path file=GalRuntime.install(root,null);
            check(file.equals(GalRuntime.cacheFile(root))&&GalRuntime.verified(file),"fresh install");
            Files.setLastModifiedTime(file,FileTime.fromMillis(1700000000000L));
            var before=Files.getLastModifiedTime(file);
            check(GalRuntime.install(root,null).equals(file)&&Files.getLastModifiedTime(file).equals(before),"cache hit");
            reject(file,new byte[512]);
            reject(file,new byte[GalRuntime.SIZE+1]);
            reject(file,new byte[GalRuntime.SIZE]);
            Files.writeString(file,"old version");
            check(GalRuntime.verified(GalRuntime.install(root,null)),"old engine replacement");
            Files.write(file,new byte[GalRuntime.SIZE]);
            check(GalRuntime.verified(GalRuntime.install(root,null)),"damaged engine repair");
            System.out.println("Offline engine checks passed: install, cache hit, rejection, cleanup, upgrade and repair");
        }finally{
            try(var files=Files.walk(root)){
                for(Path path:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);
            }
        }
    }
}
