package orbit;

import arc.Events;
import arc.util.Log;
import mindustry.core.Version;
import mindustry.game.EventType.ConnectPacketEvent;
import mindustry.net.Administration.Config;
import mindustry.net.Packets.KickReason;
import java.util.Objects;

/**
 * A sector runs the game JAR, while the parent runs the desktop launcher.
 * They can have different distribution tags even with an identical engine.
 * Apply the exception only to this planet, keeping the engine's version,
 * mod-list and assignment checks in the normal connection path.
 */
final class BuildCompatibility {
    private BuildCompatibility(){}

    static boolean acceptsTag(boolean local, int number, String tag, int engine, String engineTag,
                              int parent, String parentTag){
        if(tag==null)return false;
        // Keep the normal server policy for an unnumbered worker.
        if(engine==-1)return true;
        // Do not admit remote clients with an unknown build number.
        if(number==-1)return local && parent==-1;
        if(Objects.equals(tag,engineTag))return true;
        // Guests on the same distribution as the host can join the same numbered build.
        if(engine!=number)return false;
        // The host and the sector must agree on the build number.
        return parent==engine && Objects.equals(tag,parentTag);
    }

    static void install(){
        int parent=Integer.getInteger("orbit.clientBuild",Version.build);
        String tag=System.getProperty("orbit.clientType",Version.type);
        Log.info("Orbit builds: client @ (@), sector @ (@)",parent,tag,Version.build,Version.type);

        // ConnectPacketEvent runs before the standard kick checks in NetServer.
        Events.on(ConnectPacketEvent.class,e->{
            String ip=e.connection.address;
            boolean local="127.0.0.1".equals(ip)||"::1".equals(ip)||"0:0:0:0:0:0:0:1".equals(ip);
            int number=e.packet.version;
            String type=e.packet.versionType;
            Log.info("Orbit: received @ join request, build @",local?"local":"remote",number);
            if(Version.build!=-1 && number!=-1 && number!=Version.build){
                Log.warn("Orbit: incompatible build @, sector @",number,Version.build);
                e.connection.kick(number>Version.build?KickReason.serverOutdated:KickReason.clientOutdated);
                return;
            }
            if(!acceptsTag(local,number,type,Version.build,Version.type,parent,tag)){
                Log.warn("Orbit: incompatible distribution, build @, local @",number,local);
                e.connection.kick(number==-1?KickReason.customClient:KickReason.typeMismatch);
            }
        });
        // Keep the native type check for matching distributions, including
        // resumed sectors whose config was saved by 0.2.1. Only use the existing
        // Orbit tag policy for a known, same-build launcher/engine tag split.
        Config.allowCustomClients.set(parent > 0 && parent == Version.build
            && tag != null && !tag.isBlank() && !"unknown".equals(tag) && !tag.equals(Version.type));
    }
}
