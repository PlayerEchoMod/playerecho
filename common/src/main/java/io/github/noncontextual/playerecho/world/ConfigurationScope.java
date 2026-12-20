package io.github.noncontextual.playerecho.world;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * One instance per loaded world; the shared document belongs to the game/server instance.
 * An instance that never chose a mode (no file, or no "shared" key) is shared (owner 11-18: configuration shared by default);
 * an explicit "shared":false stays isolated. GameTests pin isolated with -Dplayerecho.configScopeDefault=isolated.
 */
public final class ConfigurationScope {
    public static final boolean DEFAULT_SHARED=!"isolated".equals(SwitchRegistry.property("playerecho.configScopeDefault"));
    private static final Gson GSON=new GsonBuilder().setPrettyPrinting().serializeNulls().create();
    private static final Gson WORLD_GSON=new GsonBuilder().setPrettyPrinting().create();
    private final Path path;
    private JsonObject document, isolated;
    private boolean shared;

    public ConfigurationScope(Path path,JsonObject world) throws IOException {
        this.path=path;
        isolated=world.deepCopy();
        try {
            try {document=GSON.fromJson(Files.readString(path),JsonObject.class);}
            catch(java.nio.file.NoSuchFileException missing){document=new JsonObject();document.addProperty("format",SaveSchema.VERSION);document.addProperty(Migration.KEY,Migration.CURRENT);}
            SaveSchema.requireVersion(document, "format");
            if(document.has("settings") && !(document.get("settings") instanceof JsonObject))throw new IOException("invalid shared settings");
            if(document.has("shared") && (!(document.get("shared") instanceof com.google.gson.JsonPrimitive p) || !p.isBoolean()))
                throw new IOException("invalid configuration mode");
            boolean chosen=document.has("shared");
            shared=chosen ? document.get("shared").getAsBoolean() : DEFAULT_SHARED;
            // Default-shared with no profile yet: this world's settings become the profile on its first save
            if(shared && !chosen && !document.has("settings"))return;
            if(shared) {
                if(!(document.get("settings") instanceof JsonObject settings))throw new IOException("missing shared settings");
                validate(settings);
                JsonObject overlay=world.deepCopy();
                ConfigProjection.apply(settings,overlay);
                ConfigProjection.restore(overlay,world);
            }
        } catch(RuntimeException invalid) { throw new IOException("invalid shared configuration",invalid); }
    }

    public boolean shared() { return shared; }

    JsonObject local(JsonObject live) {
        if(!shared)return live;
        JsonObject local=live.deepCopy();
        ConfigProjection.restore(isolated,local);
        return local;
    }

    public void save(JsonObject live) throws IOException {
        if(!shared)return;
        JsonObject settings=ConfigProjection.extract(live);
        if(settings.equals(document.get("settings")))return;
        JsonObject next=document.deepCopy();next.add("settings",settings);
        write(next);document=next;
    }

    /** 共享设置当场存；世界文档在这里复制一份，返回的那段（还原隔离设置、转文字）可以在别的线程跑 */
    java.util.function.Supplier<String> deferred(JsonObject live) throws IOException {
        save(live);
        JsonObject copy=live.deepCopy(), own=shared ? isolated : null;
        return () -> {
            if(own!=null)ConfigProjection.restore(own,copy);
            return WORLD_GSON.toJson(copy);
        };
    }

    public void persist(JsonObject live,Path worldFile) throws IOException {
        JsonObject previous=document.deepCopy();
        save(live);
        try { JsonFiles.writeAtomic(worldFile,WORLD_GSON.toJson(local(live))); }
        catch(IOException failure) {
            if(!document.equals(previous))try {write(previous);document=previous;}catch(IOException rollback){failure.addSuppressed(rollback);}
            throw failure;
        }
    }

    /** Commit the mode and world snapshot before changing any live settings. */
    public JsonObject toggle(JsonObject live,Path worldFile) throws IOException {
        JsonObject next=document.deepCopy(), result=live.deepCopy();
        JsonObject nextIsolated=isolated;
        if(shared) {
            next.add("settings",ConfigProjection.extract(live));
            ConfigProjection.restore(isolated,result);
        } else {
            nextIsolated=live.deepCopy();
            if(!(next.get("settings") instanceof JsonObject))next.add("settings",ConfigProjection.extract(live));
            validate(next.getAsJsonObject("settings"));
            try {ConfigProjection.apply(next.getAsJsonObject("settings"),result);}
            catch(RuntimeException invalid){throw new IOException("invalid shared configuration",invalid);}
        }
        next.addProperty("shared",!shared);
        write(next);
        try {
            JsonObject local=result.deepCopy();
            if(!shared)ConfigProjection.restore(nextIsolated,local);
            JsonFiles.writeAtomic(worldFile,WORLD_GSON.toJson(local));
        } catch(IOException failure) {
            try { write(document); } catch(IOException rollback) { failure.addSuppressed(rollback); }
            throw failure;
        }
        document=next;isolated=nextIsolated;shared=!shared;
        return result;
    }

    private void write(JsonObject value) throws IOException {
        Files.createDirectories(path.toAbsolutePath().getParent());
        JsonFiles.writeAtomic(path,GSON.toJson(value));
    }

    /** 类型按 SaveSchema 的 shape 查；没登记的键不拦（AG1128 R9 S-T5） */
    private static void validate(JsonObject settings) throws IOException {
        var shapes=SaveSchema.shareableShapes();
        for(var entry:settings.entrySet()) {
            var value=entry.getValue();if(value.isJsonNull())continue;
            var shape=shapes.get(entry.getKey());
            if(shape!=null && !SaveSchema.fits(shape,value))throw new IOException("invalid shared setting: "+entry.getKey());
        }
    }
}
