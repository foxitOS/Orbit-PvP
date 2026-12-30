package orbit;

import arc.*;
import arc.mock.*;
import arc.files.Fi;
import arc.struct.Seq;
import arc.util.TaskQueue;
import mindustry.mod.Mods;
import java.util.concurrent.locks.LockSupport;
import mindustry.Vars;
import mindustry.core.*;
import mindustry.game.EventType.ServerLoadEvent;
import mindustry.mod.Mod;
import mindustry.net.Net;
import mindustry.ui.Fonts;
import static mindustry.Vars.*;

/** Drive Mindustry's logic without a window or a separate server distribution. */
public final class Worker implements ApplicationListener {
    public static void main(String[] args){
        headless=true;
        loadLocales=false;
        platform=new Platform(){};
        net=new Net(platform.getNet());
        try{
            Worker worker=new Worker();
            TaskQueue queue=new TaskQueue();
            Thread owner=Thread.currentThread();
            Seq<ApplicationListener> listeners=new Seq<>();
            MockGraphics clock=new MockGraphics();
            Core.app=new MockApplication(){
                public Thread getMainThread(){return owner;}
                public Seq<ApplicationListener> getListeners(){return listeners;}
                public void post(Runnable action){queue.post(action);}
                public void exit(){System.exit(0);}
            };
            Core.files=new MockFiles();
            Core.settings=new Settings();
            Core.graphics=clock;Core.audio=new MockAudio();Core.input=new MockInput();
            Core.gl=Core.gl20=new MockGL20();
            Core.app.addListener(worker);
            for(int i=0;i<listeners.size;i++)listeners.get(i).init();
            clock.updateTime();
            long next=System.nanoTime();
            int warmup=3;
            for(;;){
                next+=1_000_000_000L/60;
                clock.updateTime();clock.incrementFrameId();
                queue.run();Core.app.defaultUpdate();
                for(int i=0;i<listeners.size;i++)listeners.get(i).update();
                if(warmup>0 && --warmup==0){
                    if(!net.server())throw new IllegalStateException("Нет локального сервера");
                    java.nio.file.Files.writeString(java.nio.file.Path.of("ready"),"ready");
                }
                long sleep=next-System.nanoTime();
                if(sleep>0)LockSupport.parkNanos(sleep);
                else if(sleep< -100_000_000)next=System.nanoTime();
            }
        }catch(Throwable failure){failure.printStackTrace();System.exit(1);}
    }
    public void init(){
        Core.settings.setDataDirectory(Core.files.local("config"));
        Vars.loadSettings();
        // DesktopLauncher reads the engine's own version.properties. This worker
        // skips that launcher. Load settings first to keep sector data in config/.
        Version.init();
        if(Version.build == 0 || Version.type == null || Version.type.isBlank() || "unknown".equals(Version.type)){
            throw new IllegalStateException("Не удалось определить сборку Mindustry для сектора: "
                + Version.build + " (" + Version.type + ")");
        }
        // Load only the same installed Orbit archive, without scanning other client mods.
        mods=new Mods(){
            @Override public void load(){
                Fi original=modDirectory;
                Fi archive=new Fi(System.getProperty("orbit.mod"));
                modDirectory=new Fi(original.file()){
                    @Override public Fi[] list(){return new Fi[]{archive};}
                };
                try{super.load();}finally{modDirectory=original;}
            }
        };
        Vars.init();
        if(mods.getMod("orbit-pvp")==null)throw new IllegalStateException("Orbit not loaded");
        UI.loadColors();
        Fonts.loadContentIconsHeadless();
        content.createBaseContent();
        mods.loadScripts();
        content.createModContent();
        content.init();
        mods.loadModPatches();
        if(mods.hasContentErrors())throw new IllegalStateException("Ошибка загрузки мода");
        bases.load();
        logic=new Logic();
        // Foo's Client registers packet handlers on first chat use, including
        // the connection notice emitted by NetServer before PlayerJoin.
        // Initialize the registry only. This process stays a headless server.
        if(netClient==null)netClient=new NetClient();
        netServer=new NetServer();
        Core.app.addListener(logic);
        Core.app.addListener(netServer);
        Core.app.addListener(new ApplicationListener(){public void update(){asyncCore.end();}});
        mods.eachClass(Mod::init);
        Events.fire(new ServerLoadEvent());
        // Foo's Client calls PowerInfo.update from Logic even on a headless JVM.
        // Provide a cursorless input only after world and host events. Do not
        // add a local player to Groups or tick the desktop control listener.
        if(Worker.class.getResource("/mindustry/client/antigrief/PowerInfo.class")!=null){
            // Control constructs a native filter. Keep MockAudio (no sound device).
            arc.util.ArcNativesLoader.load();
            if(player==null){
                player=mindustry.gen.Player.create();
                player.team(mindustry.game.Team.derelict);
            }
            if(control==null)control=new Control();
            if(control.input==null)control.input=new mindustry.input.InputHandler(){
                @Override public mindustry.world.Tile cursorTile(){return null;}
                @Override public void useSchematic(mindustry.game.Schematic s,boolean flip){}
            };
        }
    }
    public void update(){asyncCore.begin();}
}
