package orbit;

import arc.Core;
import arc.Events;
import arc.util.Log;
import mindustry.game.EventType.*;
import static mindustry.Vars.*;

// Keep all platform-specific types out of the IP client and worker class paths.
interface SteamPlay {
    static SteamPlay create(PlanetEditor menu){
        if(!steam)return null;
        try{
            SteamPlay s=new SteamSession(menu);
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
