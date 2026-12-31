package net.montoyo.wd.gal;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Standalone library checks. The fixtures contain only synthetic file names and no game content. */
public final class GalLibraryChecks {
    private static int checks;
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
        checks++;
    }

    private static ByteBuffer bytes(int size) {
        return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
    }
    private static byte[] chunk(String type, byte[] payload) {
        return bytes(12 + payload.length).put(type.getBytes(StandardCharsets.US_ASCII))
                .putLong(payload.length).put(payload).array();
    }
    private static byte[] xp3(String name, boolean compressed, boolean continued) throws IOException {
        byte[] text = name.getBytes(StandardCharsets.UTF_16LE);
        byte[] info = bytes(22 + text.length).position(20).putShort((short)name.length()).put(text).array();
        byte[] index = chunk("File", chunk("info", info));
        var data = new ByteArrayOutputStream();
        if (compressed) {
            try (var deflater = new DeflaterOutputStream(data)) {
                deflater.write(index);
            }
        } else data.write(index);
        var out = bytes(19 + (continued ? 17 : 0) + (compressed ? 17 : 9) + data.size());
        out.put(new byte[]{88,80,51,13,10,32,10,26,(byte)139,103,1}).putLong(19);
        if (continued) out.put((byte)128).putLong(0).putLong(36);
        out.put((byte)(compressed ? 1 : 0)).putLong(data.size());
        if (compressed) out.putLong(index.length);
        return out.put(data.toByteArray()).array();
    }
    private static Path zip(Path file, Map<String,byte[]> files) throws IOException {
        try (var out = new ZipOutputStream(Files.newOutputStream(file))) {
            for (var item : files.entrySet()) {
                out.putNextEntry(new ZipEntry(item.getKey()));
                out.write(item.getValue());
                out.closeEntry();
            }
        }
        return file;
    }
    private static GalLibrary.Game one(Path root) throws IOException {
        var games = GalLibrary.scan(root);
        check(games.size()==1, "Expected one game in "+root.getFileName());
        var game = games.getFirst();
        GalLibrary.validate(game.path());
        check(game.sha().equals(GalLibrary.hash(game.path())), "wrong package hash");
        return game;
    }
    private static void assertEntry(GalLibrary.Game game, byte[] expected, int count) throws IOException {
        try (var zip = new ZipFile(game.path().toFile())) {
            check(zip.size()==count, "extra files or missing resources");
            check(zip.getEntry("data.xp3")!=null, "missing canonical entry");
            try (var stream=zip.getInputStream(zip.getEntry("data.xp3"))) {
                check(Arrays.equals(stream.readAllBytes(),expected), "wrong launch archive");
            }
        }
    }

    private static void run(Path dir) throws IOException {
        byte[] main = xp3("STARTUP.TJS",true,true);
        byte[] sound = xp3("sound.ogg",false,false);
        byte[] patch = xp3("startup.tjs",false,false);
        byte[] config = new byte[]{42};
        var root = Files.createDirectory(dir.resolve("folder"));
        var game = Files.createDirectory(root.resolve("Clover Day's"));
        var start = Files.write(game.resolve("启动游戏.xp3"),main);
        Files.write(game.resolve("voice.xp3"),sound);
        Files.write(game.resolve("patch2.xp3"),patch);
        Files.write(game.resolve("patch.tjs"),config);
        Files.write(game.resolve("private.txt"),config);
        Files.createDirectory(game.resolve("savedata"));
        var first = one(root);
        assertEntry(first,main,4);
        check(first.label().equals("Clover Day's"),"folder name lost");
        check(Files.exists(start)&&!Files.exists(game.resolve("data.xp3")), "changed original files");
        check(one(root).sha().equals(first.sha()), "cache changed");
        var renamed = Files.move(start,game.resolve("【本編】Clov'er ＆ 🎮!.XP3"));
        check(one(root).sha().equals(first.sha()), "rename changed game identity");
        Files.move(renamed,game.resolve("data.xp3"));
        check(one(root).sha().equals(first.sha()), "different hash for canonical entry");

        var single = Files.createDirectory(dir.resolve("single"));
        var sub = Files.createDirectory(single.resolve("test"));
        Files.write(sub.resolve("任意#名字.xp3"),sound);
        Files.write(sub.resolve("patch.tjs"),config);
        assertEntry(one(single),sound,2);
        var loose = Files.createDirectory(dir.resolve("loose"));
        Files.write(loose.resolve("Game's [1].xp3"),main);
        assertEntry(one(loose),main,1);

        var compressed = Files.createDirectory(dir.resolve("zip"));
        var archive = zip(compressed.resolve("游戏.zip"),Map.of("voice.xp3",sound,"[New] ★.xp3",main,
                "patch2.xp3",patch,"patch.tjs",config));
        String sha=GalLibrary.hash(archive);
        var result=one(compressed);
        assertEntry(result,main,4);
        check(result.sha().equals(first.sha()),"folder and ZIP normalization differ");
        check(sha.equals(GalLibrary.hash(archive)),"changed original ZIP");
        try {
            GalLibrary.validate(archive);
            throw new AssertionError("wire validation accepted an unnormalized ZIP");
        } catch (IOException expected) { checks++; }
        var canonical = Files.createDirectory(dir.resolve("canonical"));
        var canonicalZip = zip(canonical.resolve("standard.zip"),Map.of("data.xp3",sound,"other.xp3",main));
        check(one(canonical).path().equals(canonicalZip),"standard ZIP was repacked");
        if(Boolean.getBoolean("wdtest.checkLinks")){
            var linked=Files.createDirectory(dir.resolve("symlinks"));
            var source=canonicalZip.toRealPath();
            var link=Files.createSymbolicLink(linked.resolve("LocalGame.zip"),source);
            check(GalLibrary.scan(linked).isEmpty(),"unapproved link accepted");
            try{
                System.setProperty("wdtest.zipInput",source.toString());
                var item=one(linked);
                check(item.path().equals(source)&&item.label().equals("LocalGame"),"expected pinned source and local label");
                check(!Files.exists(linked.resolve(".cache")),"linked input was copied");
                System.setProperty("wdtest.zipInput",archive.toRealPath().toString());
                check(GalLibrary.scan(linked).isEmpty(),"cached link taken despite changed launch option");
                Files.delete(link);
                Files.createSymbolicLink(link,archive.toRealPath());
                check(GalLibrary.scan(linked).isEmpty(),"linked ZIP repacked");
                check(!Files.exists(linked.resolve(".cache")),"repack left a cache file");
                check(Files.isRegularFile(source),"link handling touched source");
                var engine=Path.of(System.getProperty("wdtest.engineSource")).toRealPath();
                Path cache=GalRuntime.cacheFile(linked);
                Files.createDirectories(cache.getParent());
                Files.createSymbolicLink(cache,engine);
                try{
                    GalRuntime.install(linked,null);
                    throw new AssertionError("unapproved engine link accepted");
                }catch(IOException expected){ check(Files.isSymbolicLink(cache),"changed engine link"); }
                System.setProperty("wdtest.wasmInput",engine.toString());
                check(GalRuntime.install(linked,null).equals(engine),"verified linked engine not used");
                System.setProperty("wdtest.wasmInput",source.toString());
                try{
                    GalRuntime.install(linked,null);
                    throw new AssertionError("wrong engine link accepted");
                }catch(IOException expected){ check(GalRuntime.verified(engine),"changed linked engine"); }
            }finally{
                System.clearProperty("wdtest.wasmInput");
                System.clearProperty("wdtest.zipInput");
            }
        }

        var ambiguous = Files.createDirectory(dir.resolve("ambiguous"));
        var folder = Files.createDirectory(ambiguous.resolve("game"));
        Files.write(folder.resolve("a.xp3"),main);
        Files.write(folder.resolve("b.xp3"),patch);
        check(GalLibrary.scan(ambiguous).isEmpty(),"guessed between two entry archives");
        var hint=Files.writeString(folder.resolve("webdisplay-entry.txt"),"\uFEFFb.xp3\n");
        assertEntry(one(ambiguous),patch,2);
        Files.writeString(hint,"a.xp3");
        assertEntry(one(ambiguous),main,2);
        var explicitZip = Files.createDirectory(dir.resolve("hintedZip"));
        zip(explicitZip.resolve("two.zip"),Map.of("a.xp3",sound,"b.xp3",sound));
        check(GalLibrary.scan(explicitZip).isEmpty(),"resource-only ZIP");
        Files.writeString(explicitZip.resolve("two.zip.entry.txt"),"b.xp3");
        assertEntry(one(explicitZip),sound,2);

        var invalid = Files.createDirectory(dir.resolve("invalid"));
        zip(invalid.resolve("nested.zip"),Map.of("inner/run.xp3",main));
        zip(invalid.resolve("script.zip"),Map.of("run.xp3",main,"other.tjs",config));
        zip(invalid.resolve("bad.zip"),Map.of("run.xp3",config));
        zip(invalid.resolve("duplicate.zip"),Map.of("run.xp3",main,"RUN.xp3",main));
        check(GalLibrary.scan(invalid).isEmpty(),"accepted invalid package");
    }
    public static void main(String[] args) throws IOException {
        var temp=Files.createTempDirectory("wd-library-checks-");
        try {
            run(temp);
            System.out.println("Game library checks passed: "+checks);
        } finally {
            try (var paths=Files.walk(temp)) {
                for (Path file:paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(file);
            }
        }
    }
}
