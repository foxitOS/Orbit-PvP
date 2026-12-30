package orbit;

import arc.Core;
import arc.util.Log;
import mindustry.desktop.DesktopLauncher;
import mindustry.desktop.steam.SVars;
import mindustry.core.Version;
import mindustry.gen.Icon;
import mindustry.ui.dialogs.BaseDialog;
import steamworks.*;
import steamworks.SteamNetworkingSockets.*;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.*;
import static mindustry.Vars.*;

/** Use Steam's own invitation picker and a private lobby. Only the desktop
 * client speaks Steam. Sector JVMs receive ordinary Mindustry connections. */
final class SteamSession implements SteamPlay,SteamFriendsCallback,SteamMatchmakingCallback,SteamNetworkingSocketsCallback {
    static final int SERVICE=367;
    static final String KEY="orbit-pvp";
    final PlanetEditor menu;
    final SteamFriends social;
    final SteamNetworkingSockets sockets;
    final SteamMatchmaking match;
    final SteamUtils utils;
    final Map<Connection,Peer> peers=new LinkedHashMap<>();
    final ByteBuffer in=ByteBuffer.allocateDirect(SectorLink.MAX+SectorLink.HEADER);
    final SteamID self;
    final String version;
    Socket listen;
    Peer guest;
    Host owner,creating;
    SteamID lobby,requested;
    long requestedAt;
    final Map<Long,Long> arrivals=new HashMap<>();
    static final long WINDOW=30_000_000_000L;
    BaseDialog progress;
    boolean closed;

    SteamSession(PlanetEditor menu){
        this.menu=menu;
        if(SVars.user==null||SVars.net==null)throw new IllegalStateException("Нет Steam");
        self=SVars.user.user.getSteamID();
        version=mods.getMod(Orbit.class).meta.version;
        social=new SteamFriends(this);
        match=new SteamMatchmaking(this);
        utils=new SteamUtils(()->{});
        sockets=new SteamNetworkingSockets(this);
        if(platform instanceof DesktopLauncher desktop){
            String[] args=desktop.args;
            if(args!=null&&args.length>=2&&"+connect_lobby".equals(args[0])){
                try{remember(SteamID.createFromNativeHandle(Long.parseLong(args[1])));}
                catch(NumberFormatException ignored){}
            }
        }
        Log.info("Orbit: Steam overlay support ready");
    }
    boolean friend(SteamID id){
        return id!=null&&id.isValid()&&social.getFriendRelationship(id)==SteamFriends.FriendRelationship.Friend;
    }
    boolean mine(SteamID room){return self.equals(match.getLobbyOwner(room));}
    boolean member(SteamID room,SteamID who){
        for(int i=0,n=match.getNumLobbyMembers(room);i<n;i++)
            if(who.equals(match.getLobbyMemberByIndex(room,i)))return true;
        return false;
    }
    void remember(SteamID room){
        if(closed||room==null||!room.isValid()||guest!=null||menu.host!=null)return;
        requested=new SteamID(room);
        requestedAt=System.nanoTime();
    }
    public void onGameLobbyJoinRequested(SteamID room,SteamID inviter){
        // Mindustry joins the lobby. Observe the same public Steam event
        // without issuing a second join or reading internal SNet fields.
        remember(room);
    }
    public void onLobbyChatUpdate(SteamID room,SteamID who,SteamID actor,SteamMatchmaking.ChatMemberStateChange change){
        if(closed||lobby==null||!lobby.equals(room)||who==null||self.equals(who))return;
        // Mindustry leaves the lobby when its default socket is disconnected.
        // Keep a single short-lived admission for the same authenticated friend.
        long id=who.handle(),now=System.nanoTime();
        arrivals.values().removeIf(t->now-t>=WINDOW);
        if(change==SteamMatchmaking.ChatMemberStateChange.Entered&&friend(who)){
            arrivals.put(id,now);
        }else if(change!=SteamMatchmaking.ChatMemberStateChange.Left)arrivals.remove(id);
    }
    boolean admitted(SteamID who){
        if(lobby==null||!mine(lobby)||!friend(who))return false;
        Long entered=arrivals.remove(who.handle());
        return (entered!=null&&System.nanoTime()-entered<WINDOW)||member(lobby,who);
    }
    public void invite(){
        if(closed||!menu.canShowIp()||guest!=null||net.server())return;
        if(!utils.isOverlayEnabled()){
            ui.showInfo("Включите оверлей Steam для Mindustry и перезапустите игру.");return;
        }
        if(owner!=menu.host)stopHost();
        if(lobby!=null&&mine(lobby)){social.activateGameOverlayInviteDialog(lobby);return;}
        if(creating!=null){ui.showInfoFade("Создаётся лобби Steam…");return;}
        creating=menu.host;
        SteamAPICall request=match.createLobby(SteamMatchmaking.LobbyType.Private,25);
        if(request==null||!request.isValid()){
            creating=null;ui.showErrorMessage("Не удалось создать лобби Steam.");
        }else ui.showInfoFade("Создаётся лобби Steam…");
    }
    public void onLobbyCreated(SteamResult result,SteamID room){
        if(creating==null||closed)return;
        Host h=creating;creating=null;
        if(result!=SteamResult.OK||room==null||!room.isValid()){
            ui.showErrorMessage("Steam: "+result);return;
        }
        if(!mine(room)){ui.showErrorMessage("Не удалось подтвердить владельца лобби Steam.");return;}
        if(!menu.canShowIp()||menu.host!=h||net.server()){match.leaveLobby(room);return;}
        owner=h;lobby=new SteamID(room);
        listen=sockets.createListenSocketP2P(SERVICE);
        if(listen==null||!listen.isValid()||
           !match.setLobbyData(room,"version",Integer.toString(Version.build))||
           !match.setLobbyData(room,"versionType",Version.type)||
           !match.setLobbyData(room,KEY,version)){
            stopHost();ui.showErrorMessage("Не удалось запустить лобби Orbit.");return;
        }
        match.setLobbyData(room,"gamemode","pvp");
        match.setLobbyData(room,"name","Orbit PvP");
        match.setLobbyData(room,"mapname",h.cfg.name);
        social.activateGameOverlayInviteDialog(lobby);
    }
    void acceptInvite(){
        SteamID room=requested;
        if(room==null)return;
        if(System.nanoTime()-requestedAt>=WINDOW||net.server()||guest!=null||menu.host!=null){
            requested=null;return;
        }
        if(!SVars.net.isSteamClient()||!member(room,self))return;
        String tag=match.getLobbyData(room,KEY);
        if(tag==null||tag.isBlank())return;
        SteamID remote=match.getLobbyOwner(room);
        if(remote==null||!remote.isValid()||self.equals(remote))return;
        requested=null;
        boolean allowed=friend(remote);
        netClient.disconnectQuietly();
        ui.loadfrag.hide();
        if(!allowed||!version.equals(tag)){
            ui.showInfo(!version.equals(tag)?"Обновите Orbit: у вас и у хоста разные версии.":
                "Нужно приглашение от друга в Steam.");return;
        }
        if(menu.editor!=null&&menu.editor.isShown())menu.editor.hide();
        Connection c=sockets.connectP2P(remote,SERVICE);
        if(c==null||!c.isValid()){ui.showErrorMessage("Не удалось открыть канал Steam.");return;}
        guest=new Peer(c,remote,true);
        peers.put(c,guest);
        showProgress("Вход в стартовый сектор…");
    }
    void showProgress(String text){
        hideProgress();
        progress=new BaseDialog("Orbit   /   Steam");
        progress.cont.add(text).pad(20);
        progress.buttons.button("Отмена",Icon.cancel,()->{if(guest!=null)drop(guest,null);}).size(182,56);
        progress.closeOnBack(()->{if(guest!=null)drop(guest,null);});
        progress.show();
    }
    void hideProgress(){
        if(progress!=null){var p=progress;progress=null;p.hide();}
    }
    public void onConnectionStatusChanged(Connection c,SteamID remote,ConnectionState now,ConnectionState before){
        SteamID who=remote==null?null:new SteamID(remote);
        Core.app.post(()->{if(!closed)changed(c,who,now);});
    }
    void changed(Connection c,SteamID who,ConnectionState now){
        Peer p=peers.get(c);
        if(p==null){
            // Steam delivers callbacks for the base game too. Never take its connections.
            if(now!=ConnectionState.Connecting||listen==null||owner==null||!menu.canShowIp()
                ||owner!=menu.host||net.server()||SVars.net.isSteamClient()||who==null)return;
            long key=SteamNativeHandle.getNativeHandle(who);
            if(!admitted(who)||peers.size()>=24||
                peers.values().stream().anyMatch(x->x.id==key)){
                sockets.closeConnection(c,0,false);return;
            }
            if(sockets.acceptConnection(c)!=SteamResult.OK){sockets.closeConnection(c,0,false);return;}
            peers.put(c,new Peer(c,who,false));return;
        }
        if(now==ConnectionState.ClosedByPeer||now==ConnectionState.ProblemDetectedLocally){
            drop(p,"Нет связи с хостом Steam. Попросите новое приглашение.");return;
        }
        if(now!=ConnectionState.Connected||p.connected)return;
        if(who==null||p.id!=SteamNativeHandle.getNativeHandle(who)||!friend(who)){
            drop(p,"Не удалось подтвердить друга в Steam.");return;
        }
        sockets.setConnectionConfigValue(c,9,4*1024*1024); // SteamNetworkingConfig SendBufferSize
        p.connected=true;
        if(p==guest)try{p.link.request(1);}catch(Exception e){failure(p,e);}
    }
    int resolve(int index){
        Host h=owner;
        if(h==null||menu.host!=h||!h.ready||h.stopping||index<1||index>h.cfg.count
            ||!h.children.get(index-1).isAlive())return -1;
        return h.cfg.port+index-1;
    }
    final class Peer{
        final Connection connection;
        final long id;
        final SectorLink link;
        boolean connected;
        int entered;
        Peer(Connection c,SteamID who,boolean client){
            connection=c;id=SteamNativeHandle.getNativeHandle(who);
            link=new SectorLink((data,reliable)->{
                SteamResult result=sockets.sendMessageToConnection(c,data,reliable?SendFlags.ReliableNoNagle:SendFlags.UnreliableNoNagle);
                if(result!=SteamResult.OK&&reliable)throw new IOException("Steam: "+result);
            },client?null:SteamSession.this::resolve);
        }
        void update()throws Exception{
            if(connected){
                for(int i=0;i<96;i++){
                    int n=sockets.receiveMessageOnConnection(connection,in.clear());
                    if(n==0)break;
                    link.receive(in.position(0).limit(n));
                    if(link.ended)break;
                }
                if(this==guest&&link.ready&&entered!=link.epoch&&!link.ended){
                    if(state.isGame()||net.active()||menu.host!=null){drop(this,null);return;}
                    entered=link.epoch;
                    hideProgress();
                    ui.join.connect("127.0.0.1",link.port);
                }
            }
            link.pump();
            if(link.ended)drop(this,null);
        }
    }
    public void connecting(String ip,int port){
        if(guest!=null&&(!"127.0.0.1".equals(ip)||port!=guest.link.port))drop(guest,null);
    }
    public boolean hop(int dest){
        Peer p=guest;
        if(p==null)return false;
        try{
            netClient.disconnectQuietly();logic.reset();
            p.link.request(dest);
            showProgress("Перелёт в сектор "+dest+"…");
        }catch(Exception e){failure(p,e);}
        return true;
    }
    public void pump(){
        if(closed)return;
        acceptInvite();
        if(owner!=null&&(owner!=menu.host||!menu.canShowIp()||net.server()))stopHost();
        if(lobby!=null&&!mine(lobby))stopHost();
        if(peers.isEmpty())return;
        for(Peer p:new ArrayList<>(peers.values()))try{p.update();}catch(Exception e){failure(p,e);}
    }
    void failure(Peer p,Exception e){
        Log.err("Orbit Steam: @",e.toString());
        drop(p,"Не удалось связаться с сектором. Проверьте приглашение и версию Orbit у обоих игроков.");
    }
    void drop(Peer p,String error){
        if(peers.remove(p.connection)==null)return;
        p.link.close();
        sockets.closeConnection(p.connection,0,error==null);
        if(p==guest){
            guest=null;hideProgress();
            if(error!=null&&!closed)ui.showErrorMessage(error);
        }
    }
    public void stopHost(){
        for(Peer p:new ArrayList<>(peers.values()))if(p!=guest)drop(p,null);
        if(listen!=null&&listen.isValid())sockets.closeListenSocket(listen);
        listen=null;
        if(lobby!=null){match.leaveLobby(lobby);lobby=null;}
        arrivals.clear();owner=null;
    }
    public void close(){
        if(closed)return;
        closed=true;stopHost();
        if(guest!=null)drop(guest,null);
        requested=null;social.dispose();match.dispose();utils.dispose();sockets.dispose();
    }
}

