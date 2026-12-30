package orbit;

import arc.Events;
import arc.files.Fi;
import arc.util.Log;
import mindustry.content.*;
import mindustry.core.GameState.State;
import mindustry.game.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.io.*;
import mindustry.net.Administration.Config;
import mindustry.type.Item;
import mindustry.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import static mindustry.Vars.*;
import static orbit.Planet.*;
import static java.lang.System.currentTimeMillis;

final class SectorServer {
    final Path root=Path.of(".."), roster=root.resolve("teams.properties");
    final int me=Integer.getInteger("orbit.index");
    final Team[] team=new Team[2];
    final Path save=Path.of("world.msav");
    final long parent=Long.getLong("orbit.parent",-1);
    Planet cfg;
    Cells.Planetary layout;
    Properties[] all;
    Properties published=new Properties();
    Front front;
    String line;
    float ax,ay,bx,by;
    int seen,seconds,alive;
    double left;
    float blockDamage,unitDamage;
    long nextScan,nextSave,nextReport,nextDispatch;
    boolean dirty,ending;
    final Map<String,Long> cooldown=new HashMap<>();
    final Set<Integer> launches=new HashSet<>();
    final List<Building> waiting=new ArrayList<>();

    int side(Team t){return t==team[0]?0:t==team[1]?1:-1;}
    String tag(String key){return state.rules.tags.get("orb."+key,"0");}
    long get(String key){return Long.parseLong(tag(key));}
    void put(String key,Object val){state.rules.tags.put("orb."+key,val.toString());}
    int route(int s){return (int)get("route."+s);}
    boolean locked(){return seen!=3||left>0;}
    int timer(){return seen!=3?-1:(int)Math.ceil(left/60d);}
    Path status(int i){return root.resolve(i+".status");}
    static int bits(Properties p,String key){return Integer.parseInt(p.getProperty(key,"0"));}
    boolean online(int i){return currentTimeMillis()-Long.parseLong(all[i].getProperty("time","0"))<8000;}
    int active(int i){return bits(all[i],"seen")&bits(all[i],"alive");}
    boolean has(int i,int s){return (active(i)&(1<<s))!=0;}
    int living(){return (team[0].core()==null?0:1)|(team[1].core()==null?0:2);}
    String ticket(int dest,int s){return "land."+dest+"."+s;}
    boolean paid(int dest,int s){
        if(dest==1)return true;
        for(int i=1;i<=cfg.count;i++)if(all[i].containsKey(ticket(dest,s)))return true;
        return false;
    }
    void start()throws Exception{
        cfg=new Planet(read(root.resolve("current.properties")));
        layout=Cells.layout(cfg);
        all=new Properties[cfg.count+1];
        for(int i=1;i<=cfg.count;i++){
            all[i]=new Properties();
            for(String k:cargo(cfg.cost(i)).keySet())item(k);
        }
        seconds=Integer.parseInt(cfg.get(me+".seconds"));
        line=cfg.props.getProperty(me+".border","auto").trim();
        boolean resume=Files.exists(save)||Files.exists(Path.of("world.msav-backup.msav"));
        if(resume){
            SaveIO.load(new Fi(save.toFile()));
            for(int s=0;s<2;s++)team[s]=Team.get((int)get("team"+s));
            ax=Float.parseFloat(tag("ax"));ay=Float.parseFloat(tag("ay"));
            bx=Float.parseFloat(tag("bx"));by=Float.parseFloat(tag("by"));
            seen=(int)get("seen");left=Double.parseDouble(tag("left"));
            unitDamage=Float.parseFloat(tag("unitDamage"));blockDamage=Float.parseFloat(tag("blockDamage"));
        }else{
            String source=cfg.get(me+".map");
            var map=source.startsWith("@")?maps.all().find(m->!m.custom&&m.file.nameWithoutExtension().equals(source.substring(1))):MapIO.createMap(new Fi("map.msav"),true);
            check(map!=null,"Карты нет в клиенте: "+source);
            Rules rules=map.applyRules(Gamemode.pvp);
            world.loadMap(map,rules);
            check(state.map==map&&!world.isInvalidMap(),"Ошибка чтения карты");
            state.rules=rules;
            rules.sector=null;
            rules.pvp=true;rules.waves=false;
            Events.fire(new RulesLoadEvent(rules));
            logic.play();
            int n=0;
            for(Team t:Team.all)if(t!=Team.derelict&&t.core()!=null){
                check(n<2,"Поддерживаются только карты на две стороны");
                team[n++]=t;
            }
            check(n==2,"На карте нужны ядра двух команд");
            ax=team[0].core().x/tilesize;ay=team[0].core().y/tilesize;
            bx=team[1].core().x/tilesize;by=team[1].core().y/tilesize;
            for(int s=0;s<2;s++)put("team"+s,team[s].id);
            put("ax",ax);put("ay",ay);put("bx",bx);put("by",by);
            left=seconds*60d;
            blockDamage=rules.blockDamageMultiplier;unitDamage=rules.unitDamageMultiplier;
            put("blockDamage",blockDamage);put("unitDamage",unitDamage);
        }
        front=new Front(line,world.width(),world.height(),ax,ay,bx,by);
        if(!resume)for(int s=0;s<2;s++)for(var c:team[s].cores())
            check(front.fits(s,c.tileX(),c.tileY(),c.block.size),"Линия пересекает территорию ядра "+c.tileX()+","+c.tileY()+". Измените border.");
        Rules r=state.rules;
        r.pvp=true;r.attackMode=true;r.pvpAutoPause=false;r.canGameOver=false;r.waves=false;
        r.coreCapture=false;r.cleanupDeadTeams=true;r.editor=false;r.allowEditRules=false;
        r.revealedBlocks.add(Blocks.launchPad);
        if(r.blockWhitelist)r.bannedBlocks.add(Blocks.launchPad);else r.bannedBlocks.remove(Blocks.launchPad);
        r.defaultTeam=team[0];r.waveTeam=team[1];
        r.tags.put("orbit","1");
        damageRules();
        state.set(seen==0?State.paused:State.playing);
        alive=living();
        // Keep preplaced factories on unoccupied sides idle.
        Groups.build.each(b->{int s=side(b.team);if(s>=0&&(seen&(1<<s))==0){
            String key="sleep."+b.pos();
            if(b.enabled||get(key)==1){waiting.add(b);b.enabled=false;put(key,1);}
        }});
        Config.port.set(cfg.port+me-1);
        Config.serverName.set(cfg.name+" / "+me+" "+cfg.get(me+".name"));
        Config.autoPause.set(false);
        Config.strict.set(true);
        BuildCompatibility.install();
        netServer.assigner=(p,players)->team[assign(p.uuid())];
        Events.on(ConnectPacketEvent.class,e->{
            if(me==1)return;
            try{
                scan();
                int s=Integer.parseInt(read(roster).getProperty(e.packet.uuid,"-1"));
                if(s<0||!paid(me,s)||team[s].core()==null)e.connection.kick("Войдите через стартовый сектор и выберите высадку.",0);
            }catch(Exception ex){e.connection.kick("Не удалось проверить доступ.",0);}
        });
        Events.on(PlayerJoin.class,e->arrival(e.player));
        Events.on(PlayerLeave.class,e->cooldown.remove(e.player.uuid()));
        netServer.addPacketHandler("orbit-act",this::action);
        netServer.admins.addActionFilter(a->{
            if(!locked()||a.tile==null)return true;
            int s=side(a.player.team());
            Block b=a.block==null?a.tile.block():a.block;
            return s>=0&&front.fits(s,a.tile.x,a.tile.y,b.size);
        });
        Events.run(Trigger.beforeGameUpdate,this::guard);
        Events.run(Trigger.afterGameUpdate,this::after);
        Events.run(Trigger.update,this::poll);
        net.host(cfg.port+me-1);
        scan();
        checkpoint();
        Log.info("ORBIT #@ ready, team @ vs @, seen @, time @, tick @",me,team[0],team[1],seen,timer(),state.tick);
    }
    int assign(String uuid){
        try{
            Properties p=read(roster);
            if(p.containsKey(uuid))return Integer.parseInt(p.getProperty(uuid));
            check(me==1,"Вход только через старт");
            int a=Collections.frequency(p.values(),"0"),b=p.size()-a;
            int s=a<=b?0:1;
            p.setProperty(uuid,""+s);write(roster,p);
            return s;
        }catch(IOException e){throw new UncheckedIOException(e);}
    }
    void arrival(Player p){
        int s=side(p.team());
        if(s<0)return;
        Log.info("Orbit: player joined sector @, side @",me,s);
        if((seen&(1<<s))==0){
            seen|=1<<s;
            waiting.removeIf(b->{
                if(!b.isValid())return true;
                if(b.team!=p.team())return false;
                b.enabled=true;state.rules.tags.remove("orb.sleep."+b.pos());return true;
            });
            state.set(State.playing);damageRules();
            if(p.team().core()!=null)Call.effect(Fx.launch,p.team().core().x,p.team().core().y,0,p.team().color);
            Call.sendMessage("[accent]"+cfg.get(me+".name")+"[] • "+(seen==3?"Обе стороны на месте. Подготовка: "+seconds+" с":"Ожидание соперника. Граница закрыта."));
            if(!locked())Call.setRules(state.rules);
            try{checkpoint();}catch(IOException e){throw new UncheckedIOException(e);}
        }
        report(p);
        if(p.team().core()==null)p.sendMessage("[scarlet]Ядра потеряны. Выберите другой сектор на карте планеты.");
    }
    void damageRules(){
        state.rules.unitDamageMultiplier=locked()?0:unitDamage;
        state.rules.blockDamageMultiplier=locked()?0:blockDamage;
    }
    void guard(){
        if(!locked())return;
        Groups.unit.each(u->{
            int s=side(u.team);
            if(s<0)return;
            if(u.mineTile!=null&&front.distance(s,u.mineTile.x,u.mineTile.y)<=0)u.mineTile=null;
            for(int j=u.plans.size-1;j>=0;j--){
                var p=u.plans.get(j);
                if(!front.fits(s,p.x,p.y,p.block==null?1:p.block.size))u.plans.removeIndex(j);
            }
            float x=u.x/tilesize,y=u.y/tilesize;
            float margin=Math.max(0.55f,u.hitSize/tilesize/2f);
            float d=front.distance(s,x,y);
            if(d<margin){
                float shift=(s==0?front.sign:-front.sign)*(margin-d+0.15f)*tilesize;
                if(front.alongX)u.y+=shift;else u.x+=shift;
                if(u.x<0||u.y<0||u.x>=world.unitWidth()||u.y>=world.unitHeight()){
                    if(team[s].core()!=null)u.set(team[s].core());
                }
                u.vel.setZero();
                if(u.isPlayer())Call.setPosition(u.getPlayer().con,u.x,u.y);
            }
        });
        Groups.bullet.each(b->{
            int s=side(b.team);
            if(s>=0&&front.distance(s,b.x/tilesize,b.y/tilesize)<=0)b.absorb();
        });
    }
    void after(){
        if(locked()){
            guard();
            if(seen==3&&(left-=arc.util.Time.delta)<=0){
                left=0;
                Groups.bullet.each(b->{if(side(b.team)>=0)b.absorb();});
                damageRules();Call.setRules(state.rules);
                Call.announce("[scarlet]Граница открыта");
                nextSave=0;nextReport=0;
            }
        }
        // Vanilla pad creates a short-lived LaunchPayload. Count each exactly once.
        if((state.updateId%8)==0)Groups.all.each(e->{
            if(e instanceof LaunchPayload l&&launches.add(l.id())){
                int s=side(l.team);if(s<0)return;
                for(var st:l.stacks){
                    String k="hold."+s+"."+st.item.name;
                    put(k,get(k)+st.amount);
                }
                dirty=true;
            }
        });
        if(launches.size()>1024){
            launches.clear();Groups.all.each(e->{if(e instanceof LaunchPayload l)launches.add(l.id());});
        }
    }
    Item item(String key){
        Item i=content.item(key);check(i!=null&&i.name.equals(key),"Неизвестный предмет: "+key);return i;
    }
    void scan()throws IOException{
        for(int i=1;i<=cfg.count;i++){
            Properties prev=all[i],now=read(status(i));
            if(!prev.isEmpty()&&!now.isEmpty()){
                if(bits(prev,"seen")!=3&&bits(now,"seen")==3)Call.sendMessage("[orange]"+cfg.get(i+".name")+"[] • Обе стороны высадились.");
                if(bits(prev,"alive")!=bits(now,"alive"))Call.sendMessage("[accent]"+cfg.get(i+".name")+"[] • Изменился контроль над сектором.");
            }
            all[i]=now;
        }
    }
    void action(Player p,String data){
        if(p==null||!p.isAdded()||data==null||data.length()>850)return;
        long now=currentTimeMillis();
        if(now-cooldown.getOrDefault(p.uuid(),0L)<600)return;
        cooldown.put(p.uuid(),now);
        try{
            String[] a=data.split(";",-1);
            check(a.length==3,"Формат команды");
            int dst=Integer.parseInt(a[1]),s=side(p.team());
            check(s>=0&&dst>=0&&dst<=cfg.count&&dst!=me,"Сектор недоступен");
            if(a[0].equals("pad")&&dst==0){put("route."+s,0);checkpoint();report(p);return;}
            check(dst>0,"Неверный сектор");
            scan();check(online(dst),"Сектор не в сети");
            if(a[0].equals("pad")){
                check(has(dst,s)&&team[s].core()!=null,"Нужна своя база");
                put("route."+s,dst);checkpoint();report(p);
                p.sendMessage("[accent]Цель пусковых площадок: "+cfg.get(dst+".name"));return;
            }
            check(a[0].equals("go"),"Неизвестная команда");
            check((bits(all[dst],"alive")&(1<<s))!=0,"Сектор потерян");
            if(!paid(dst,s)){
                Planet.locked(root,()->{
                    scan();check(!paid(dst,s),"Высадка уже оплачена. Обновите карту.");
                    check(Arrays.asList(cfg.from(dst).split(",")).contains(""+me),"Нет маршрута из этого сектора");
                    check(team[s].core()!=null,"Ядро потеряно");
                    Map<String,Integer> extra=cargo(a[2]),bill=cargo(cfg.cost(dst));
                    extra.forEach((key,n)->bill.merge(key,n,Integer::sum));
                    bill.forEach((key,n)->check(team[s].items().has(item(key),n),"Недостаточно: "+key));
                    bill.forEach((key,n)->team[s].items().remove(item(key),n));
                    extra.forEach((key,n)->send(dst,s,key,n));
                    put(ticket(dst,s),1);
                    checkpoint();
                    Call.effect(Fx.launchPod,team[s].core().x,team[s].core().y,0,team[s].color);
                });
            }
            Call.clientPacketReliable(p.con,"orbit-hop",""+(cfg.port+dst-1));
        }catch(IllegalArgumentException ex){p.sendMessage("[scarlet]Orbit • "+ex.getMessage());report(p);}
        catch(IOException ex){Log.err(ex);p.sendMessage("[scarlet]Ошибка записи. Проверьте лог сервера.");}
    }
    void send(int dst,int s,String name,long n){
        String k="out."+dst+"."+s+"."+name;put(k,get(k)+n);
    }
    // Cumulative counters are committed with the world. The receiver acknowledges
    // only what fit into its core. Unclaimed items remain in orbit.
    void freight(){
        for(int s=0;s<2;s++){
            var c=team[s].core();
            if(c==null)continue;
            int dst=route(s);
            if(dst>0&&online(dst)&&has(dst,s)){
                for(Item i:content.items()){
                    String k="hold."+s+"."+i.name;
                    if(get(k)>0){send(dst,s,i.name,get(k));put(k,0);dirty=true;}
                }
            }
            if((seen&(1<<s))==0)continue;
            boolean received=false;
            for(int j=1;j<=cfg.count;j++)if(j!=me){
                String prefix="out."+me+"."+s+".";
                for(String key:all[j].stringPropertyNames())if(key.startsWith(prefix)){
                    String name=key.substring(prefix.length()),k="in."+j+"."+s+"."+name;
                    Item i=item(name);
                    long waiting=Long.parseLong(all[j].getProperty(key))-get(k);
                    int n=(int)Math.min(waiting,c.storageCapacity-c.items.get(i));
                    if(n>0){c.items.add(i,n);put(k,get(k)+n);received=true;}
                }
            }
            if(received)Call.effect(Fx.launch,c.x,c.y,0,c.team.color);
        }
    }
    void checkpoint()throws IOException{
        put("seen",seen);put("left",left);
        SaveIO.save(new Fi(save.toFile()));
        published.clear();
        for(var e:state.rules.tags)if(e.key.startsWith("orb.out.")||e.key.startsWith("orb.land."))
            published.setProperty(e.key.substring(4),e.value);
        dirty=false;nextSave=currentTimeMillis()+60000;nextDispatch=currentTimeMillis()+10000;
        publish();
    }
    void publish()throws IOException{
        Properties p=new Properties();p.putAll(published);
        p.setProperty("size",world.width()+"x"+world.height());
        p.setProperty("time",""+currentTimeMillis());p.setProperty("seen",""+seen);
        p.setProperty("alive",""+living());p.setProperty("timer",""+timer());
        p.setProperty("tick",""+(long)state.tick);
        write(status(me),p);all[me]=p;
    }
    void poll(){
        if(ending)return;
        long now=currentTimeMillis();
        try{
            if(now>=nextScan){
                nextScan=now+700;
                if(Files.exists(root.resolve("stop"))||(parent>0&&ProcessHandle.of(parent).isEmpty())){
                    ending=true;checkpoint();net.closeServer();Log.info("Orbit saved.");System.exit(0);
                }
                scan();freight();
                if(living()!=alive){alive=living();nextSave=0;}
                if(now>=nextSave||dirty&&now>=nextDispatch)checkpoint();else publish();
            }
            if(now>=nextReport){nextReport=now+1000;Groups.player.each(this::report);}
        }catch(IOException e){Log.err(e);if(ending)System.exit(1);}
    }
    void report(Player p){
        int s=side(p.team());if(s<0)return;
        StringBuilder out=new StringBuilder();
        out.append(cfg.name).append('|').append(me).append('|').append(s).append('|').append(route(s)).append('|')
           .append(ax).append('|').append(ay).append('|').append(bx).append('|').append(by).append('|').append(line).append('|').append(cfg.port).append('|').append(layout.skin());
        for(int i=1;i<=cfg.count;i++){
            Properties q=all[i];
            out.append('\n').append(cfg.get(i+".name")).append('|').append(online(i)?1:0).append('|')
               .append(bits(q,"seen")).append('|').append(bits(q,"alive")).append('|').append(paid(i,s)?1:0)
               .append('|').append(q.getProperty("timer","-1")).append('|').append(cfg.get(i+".seconds")).append('|')
               .append(cfg.from(i)).append('|').append(cfg.cost(i)).append('|').append(q.getProperty("size","…")).append('|').append(layout.ids()[i]);
        }
        Call.clientPacketReliable(p.con,"orbit-view",out.toString());
    }
}

