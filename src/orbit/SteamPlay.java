package orbit;

import arc.Events;
import arc.util.Log;
import mindustry.game.EventType.*;
import static mindustry.Vars.*;

// Keep all platform-specific types out of the IP client and worker class paths.
interface SteamPlay {
    static SteamPlay create(PlanetEditor menu){
        if(!steam)return null;
        try{
            SteamPlay s=new OptionalSteam(new SteamSession(menu));
            Events.run(Trigger.update,s::pump);
            Events.on(DisposeEvent.class,e->s.close());
            Events.on(ClientServerConnectEvent.class,e->s.connecting(e.ip,e.port));
            return s;
        }catch(LinkageError|RuntimeException ex){
            Log.warn("Orbit: Steam P2P unavailable: @",ex.toString());
            return null;
        }
    }
    void invite();
    void pump();
    void connecting(String ip,int port);
    boolean hop(int sector);
    void stopHost();
    void close();
}

/** Some desktop distributions expose different Steam APIs. A missing
 * symbol at first use must not take down the game update loop. */
final class OptionalSteam implements SteamPlay {
    private SteamPlay active;
    OptionalSteam(SteamPlay active){this.active=active;}
    private void run(java.util.function.Consumer<SteamPlay> action){
        if(active==null)return;
        try{action.accept(active);}
        catch(LinkageError incompatible){
            Log.warn("Orbit: incompatible Steam API, keeping IP mode: @",incompatible.toString());
            close();
        }
    }
    public void pump(){run(SteamPlay::pump);}
    public void invite(){
        run(SteamPlay::invite);
        if(active==null)ui.showInfo("В этой сборке приглашения Steam недоступны. Используйте вход по IP.");
    }
    public void connecting(String ip,int port){run(s->s.connecting(ip,port));}
    public void stopHost(){run(SteamPlay::stopHost);}
    public boolean hop(int sector){
        if(active==null)return false;
        try{return active.hop(sector);}
        catch(LinkageError incompatible){
            Log.warn("Orbit: Steam sector transfer unavailable: @",incompatible.toString());
            close();
            ui.showInfo("Перелёт через Steam недоступен. Переподключитесь по IP.");
            return true;
        }
    }
    public void close(){
        SteamPlay previous=active;active=null;
        if(previous!=null)try{previous.close();}
        catch(LinkageError|RuntimeException ex){Log.warn("Orbit: Steam shutdown: @",ex.toString());}
    }
}
