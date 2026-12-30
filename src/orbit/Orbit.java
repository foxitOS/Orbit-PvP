package orbit;

import arc.Events;
import mindustry.Vars;
import mindustry.game.EventType.*;
import mindustry.mod.Mod;

public final class Orbit extends Mod {
    public void init(){
        if(Vars.headless){
            if(System.getProperty("orbit.index")!=null)Events.on(ServerLoadEvent.class,e->{
                try{new SectorServer().start();}catch(Throwable t){t.printStackTrace();System.exit(1);}
            });
        }else Events.on(ClientLoadEvent.class,e->new OrbitUI().init());
    }
}
