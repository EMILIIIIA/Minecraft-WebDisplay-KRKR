package net.montoyo.wd.gal;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.nio.file.Path;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

/** World data only. Neither personal save paths nor client filesystem names are accepted. */
final class RoomArchive extends SavedData {
    private UUID world=UUID.randomUUID();
    private Path root;
    private final Map<String,RecoveryStore.Entry> latest=new HashMap<>();
    private final Map<String,RecoveryStore> open=new HashMap<>();
    static RoomArchive of(ServerLevel level){
        var archive=level.getDataStorage().computeIfAbsent(new Factory<>(RoomArchive::new,RoomArchive::read),"webdisplay_krkr_rooms");
        archive.root=level.getServer().getWorldPath(LevelResource.ROOT).resolve("data/webdisplay-krkr");
        return archive;
    }
    RoomArchive(){setDirty();}
    UUID namespace(String key){
        return UUID.nameUUIDFromBytes((world+":"+key).getBytes(StandardCharsets.UTF_8));
    }
    RecoveryStore store(String key){
        return open.computeIfAbsent(key,k->{
            var disk=new RecoveryStore(root,k,latest.get(k));
            if(disk.current()!=null&&disk.current()!=latest.get(k)){latest.put(k,disk.current());setDirty();}
            if(disk.damaged())com.mojang.logging.LogUtils.getLogger().warn("KRKR ignored a damaged recovery slot");
            return disk;
        });
    }
    RoomBookmark get(String key){
        var e=store(key).current();return e==null?null:e.mark();
    }
    void published(String key){
        latest.put(key,store(key).current());setDirty();
    }
    @Override public CompoundTag save(CompoundTag nbt,HolderLookup.Provider lookup){
        nbt.putUUID("World",world);
        ListTag entries=new ListTag();
        latest.forEach((key,entry)->{
            RoomBookmark mark=entry.mark();
            CompoundTag data=new CompoundTag();
            data.putString("Key",key);
            data.putLong("Generation",entry.id());
            data.putLong("SavedAt",entry.time());
            data.putInt("Pick",entry.result());
            data.putByteArray("State",mark.state().wire());
            data.putByteArray("Bookmark",mark.body());
            data.putString("Hash",RoomBookmark.hash(mark.body()));
            entries.add(data);
        });
        nbt.put("Rooms",entries);
        return nbt;
    }
    private static RoomArchive read(CompoundTag root,HolderLookup.Provider lookup){
        RoomArchive archive=new RoomArchive();
        if(root.hasUUID("World"))archive.world=root.getUUID("World");
        for(Tag entry:root.getList("Rooms",Tag.TAG_COMPOUND)){
            CompoundTag data=(CompoundTag)entry;
            byte[] body=data.getByteArray("Bookmark"),state=data.getByteArray("State");
            if(body.length>RoomBookmark.MAX||state.length>8192||!RoomBookmark.hash(body).equals(data.getString("Hash")))continue;
            try{
                var mark=new RoomBookmark(StoryState.parse(new String(state,StandardCharsets.UTF_8)),body);
                archive.latest.put(data.getString("Key"),new RecoveryStore.Entry(data.getLong("Generation"),data.getLong("SavedAt"),mark,data.getInt("Pick")));
            }catch(IllegalArgumentException ignored){/* ignore just the damaged entry */}
        }
        archive.setDirty(false);
        return archive;
    }
}
