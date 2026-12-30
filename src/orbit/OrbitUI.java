package orbit;

import arc.*;
import arc.graphics.Color;
import arc.graphics.g2d.*;
import arc.input.KeyCode;
import arc.scene.event.Touchable;
import arc.scene.ui.TextField;
import arc.scene.ui.layout.*;
import arc.util.*;
import mindustry.core.NetClient;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.graphics.*;
import mindustry.type.Item;
import mindustry.ui.*;
import mindustry.ui.dialogs.BaseDialog;
import java.util.*;
import static mindustry.Vars.*;

final class OrbitUI {
    PlanetEditor planets;
    String host,planetName,surface;
    static final Color openColor=Color.valueOf("55cfb8");
    int me,side,pad,selected,port,expected;
    Region[] regions;
    Front line;
    BaseDialog map,cargo;
    Globe globe;
    Table detail;
    String lastKey="";
    java.util.function.IntConsumer picker;
    boolean live(){return picker!=null||net.client()&&state.isGame()&&regions!=null&&"1".equals(state.rules.tags.get("orbit"));}
    void init(){
        planets=new PlanetEditor();
        planets.register();
        Events.on(ClientServerConnectEvent.class,e->{host=e.ip;clear();});
        Events.on(ResetEvent.class,e->clear());
        netClient.addPacketHandler("orbit-view",this::read);
        netClient.addPacketHandler("orbit-hop",data->{
            if(!live()||host==null||expected==0||!data.equals(""+expected))return;
            int dest=expected;expected=0;
            Core.app.post(()->{
                if(!live())return;
                if(planets.invites!=null&&planets.invites.hop(dest-port+1))return;
                NetClient.connect(host,dest);
            });
        });
        Table hud=new Table();
        hud.setFillParent(true);hud.top().left().marginTop(102).marginLeft(6);hud.touchable=Touchable.childrenOnly;
        hud.visible(()->live()&&ui.hudfrag.shown);
        hud.table(Styles.black6,t->{
            t.button("Карта планеты",Icon.planet,Styles.cleart,this::open).height(42).width(212);
            t.row();t.label(()->live()?regions[me].phase():"").padBottom(5);
        });
        ui.hudGroup.addChild(hud);
        Events.run(Trigger.draw,this::draw);
        Events.run(Trigger.afterGameUpdate,()->{
            if(!live()||line==null||regions[me].timer==0||player.dead())return;
            Unit u=player.unit();
            float gap=Math.max(.55f,u.hitSize/tilesize/2f)-line.distance(side,u.x/tilesize,u.y/tilesize);
            if(gap>0&&gap<5){
                float shift=(side==0?line.sign:-line.sign)*gap*tilesize;
                if(line.alongX){u.y+=shift;u.vel.y=0;}else{u.x+=shift;u.vel.x=0;}
            }
            if(u.mineTile!=null&&line.distance(side,u.mineTile.x,u.mineTile.y)<=0)u.mineTile=null;
        });
        Events.run(Trigger.update,()->{
            if(live()&&!Core.scene.hasDialog()&&!Core.scene.hasKeyboard()&&!ui.chatfrag.shown()&&Core.input.keyTap(KeyCode.f6))open();
        });
    }
    void clear(){
        if(cargo!=null&&cargo.isShown())cargo.hide();
        if(map!=null&&map.isShown())map.hide();
        line=null;regions=null;expected=0;map=null;cargo=null;globe=null;
    }
    static String clock(int n){return n/60+":"+(n%60<10?"0":"")+n%60;}
    final class Region {
        final String name,price,from,size;
        final boolean online,paid,own,lost,enemy;
        final int index,seen,alive,timer,seconds,cell;
        Region(int i,String raw,int s){
            String[] f=raw.split("\\|",-1);
            index=i;name=f[0];online=f[1].equals("1");seen=Integer.parseInt(f[2]);alive=Integer.parseInt(f[3]);
            paid=f[4].equals("1");timer=Integer.parseInt(f[5]);seconds=Integer.parseInt(f[6]);from=f[7];price=f[8];size=f[9];cell=Integer.parseInt(f[10]);
            own=(seen&alive&(1<<s))!=0;enemy=(seen&alive&(1<<(1-s)))!=0;
            lost=(alive&(1<<s))==0;
        }
        boolean can(){return online&&!lost&&index!=me&&(paid||regions[me].own&&Arrays.asList(from.split(",")).contains(""+me));}
        String phase(){
            if(!online)return "[gray]Нет связи";
            if(lost)return "[scarlet]Сектор потерян";
            if(own&&enemy)return timer>0?"[accent]Подготовка  "+clock(timer):"[scarlet]Идёт бой";
            if(own)return seen==3?"[green]Захвачен":"[sky]Граница закрыта";
            if(enemy)return "[scarlet]База противника";
            return paid?"[green]Высадка оплачена":can()?"[white]Доступен":"[gray]Нет маршрута";
        }
        Color tone(){return !online?Color.gray:own&&enemy?Pal.accent:own?Color.sky:enemy||lost?Color.salmon:openColor;}
        String key(){return index+":"+online+":"+paid+":"+seen+":"+alive+":"+pad+":"+regions[me].alive;}
    }
    void read(String data){
        if(!net.client()||data==null||data.length()>24000||!"1".equals(state.rules.tags.get("orbit")))return;
        try{
            String[] rows=data.split("\n"),h=rows[0].split("\\|",-1);
            if(rows.length<3||rows.length>33)return;
            int s=Integer.parseInt(h[2]),n=Integer.parseInt(h[1]);
            if(n<1||n>=rows.length||s<0||s>1)return;
            Region[] next=new Region[rows.length];
            for(int i=1;i<rows.length;i++)next[i]=new Region(i,rows[i],s);
            if(regions!=null&&regions.length!=next.length)clear();
            if(line==null)line=new Front(h[8],world.width(),world.height(),Float.parseFloat(h[4]),Float.parseFloat(h[5]),Float.parseFloat(h[6]),Float.parseFloat(h[7]));
            surface=h[10];
            for(int i=1;i<next.length;i++)if(next[i].cell<0||next[i].cell>=(surface.equals("erekir")?92:272))return;
            planetName=h[0];me=n;side=s;pad=Integer.parseInt(h[3]);port=Integer.parseInt(h[9]);
            if(pad<0||pad>=next.length)pad=0;
            regions=next;
            if(map!=null&&map.isShown()&&!lastKey.equals(regions[selected].key()))details();
        }catch(RuntimeException invalid){Log.warn("Orbit: invalid sector data");}
    }
    void draw(){
        if(!live()||line==null||regions[me].timer==0)return;
        float z=Draw.z();Draw.z(Layer.fogOfWar+1);
        boolean x=line.alongX;
        float edge=(line.sign*(side==0?1:-1)>0?-1:(x?world.height():world.width())+1)*tilesize;
        for(int i=1;i<line.u.length;i++){
            float a=line.u[i-1]*tilesize,b=line.u[i]*tilesize,c=line.v[i-1]*tilesize,d=line.v[i]*tilesize;
            Draw.color(0.03f,0.06f,0.12f,regions[me].timer<0?0.86f:0.33f);
            if(x)Fill.quad(a,c,b,d,b,edge,a,edge);else Fill.quad(c,a,d,b,edge,b,edge,a);
            float x1=x?a:c,y1=x?c:a,x2=x?b:d,y2=x?d:b;
            Draw.color(Pal.accent);Draw.alpha(0.17f);Lines.stroke(7f);Lines.line(x1,y1,x2,y2);
            Draw.color(Pal.accent);Lines.stroke(1.7f);Lines.line(x1,y1,x2,y2);
            Draw.color(Color.white);Lines.stroke(0.65f);Lines.dashLine(x1,y1,x2,y2,Math.max(2,(int)(Math.hypot(x2-x1,y2-y1)/10)*2));
            if(i>1)Fill.poly(x1,y1,4,3);
        }
        Draw.reset();Draw.z(z);
    }
    void initGlobe(){
        globe=new Globe(this);
        Globe instance=globe;
        arc.scene.Element sky=new arc.scene.Element(){public void draw(){instance.background();}};
        sky.touchable=Touchable.disabled;sky.setFillParent(true);map.addChildAt(0,sky);
        globe.focus(selected);
    }
    void open(){
        if(!live())return;
        selected=me;
        map=new BaseDialog("[accent]"+planetName+"[]   /   Карта планеты");
        initGlobe();
        Globe sceneGlobe=globe;
        detail=new Table();detail.top().left();
        map.cont.table(t->{
            t.add(globe).grow().minSize(190);
            t.row();t.label(sceneGlobe::hint).style(Styles.outlineLabel).pad(8);
        }).grow().pad(8);
        map.cont.table(Styles.black6,t->{
            t.margin(14);
            t.add("[accent]СЕКТОРЫ[]   /   "+(regions.length-1)).left().padBottom(8).row();
            t.pane(list->{
                list.top();
                for(int i=1;i<regions.length;i++){
                    int j=i;
                    var btn=list.button("",Styles.flatTogglet,()->select(j)).checked(b->selected==j).width(320).height(51).padBottom(2).get();
                    btn.clearChildren();
                    btn.add((i==me?"[accent]●  ":"")+i+"   "+regions[i].name).ellipsis(true).left().growX().padLeft(6);
                    btn.label(()->live()?regions[j].phase():"").right().padRight(6);list.row();
                }
            }).growY().width(344).minHeight(92).row();
            t.image().color(Pal.accent).growX().height(2).padTop(10).padBottom(10).row();
            t.add(detail).growX().minHeight(202).row();
            t.label(()->!live()?"":pad==0?"[lightgray]Площадки • груз на орбите":"[sky]Площадки → "+regions[pad].name).left().padTop(4);
        }).width(382).growY().padRight(14).padTop(8).padBottom(8);
        map.addCloseButton(172);
        if(planets!=null&&planets.canShowIp()&&"127.0.0.1".equals(host)&&port==planets.host.cfg.port){
            map.buttons.button("Скопировать IP",Icon.copy,planets::showIp).size(226,64);
            if(planets.invites!=null)map.buttons.button("Пригласить в Steam",Icon.players,planets.invites::invite).size(270,64);
        }
        map.buttons.button("Остановить поставки",()->act("pad",0,"")).size(250,64).disabled(b->pad==0);
        select(me);
        map.show();
    }
    void select(int i){selected=i;globe.focus(i);details();}
    void details(){
        Region r=regions[selected];lastKey=r.key();detail.clearChildren();
        detail.add("[accent]"+r.index+"  /  "+r.name+"[]   [gray]"+r.size+"   #"+r.cell).width(340).ellipsis(true).left().row();
        detail.label(()->live()?regions[selected].phase():"").left().padTop(4).row();
        detail.add("[lightgray]Подготовка  []"+clock(r.seconds)+(r.index==1?"     Старт":"     [lightgray]Из секторов  []"+r.from)).left().padTop(5).row();
        if(!r.paid)detail.add("Цена   "+price(r)).width(338).wrap().left().padTop(6).row();
        detail.add().growY().row();
        if(r.index==me)detail.add("[accent]Вы здесь").pad(12);
        else{
            detail.button(r.paid?"Перейти":"Высадиться",Icon.right,()->{if(r.paid)act("go",r.index,"");else loadout(r);}).disabled(!r.can()).height(48).growX().row();
            if(r.own)detail.button("Направить пусковые площадки",()->act("pad",r.index,"")).height(44).growX().padTop(4).disabled(!r.online||!regions[me].own||pad==r.index);
        }
    }
    String price(Region r){
        StringJoiner str=new StringJoiner("   ");
        Planet.cargo(r.price).forEach((key,n)->{
            Item i=content.item(key);
            if(i!=null)str.add(i.emoji()+" "+(player.team().items().has(i,n)?"[white]":"[scarlet]")+n+"[]");
        });
        return r.price.isEmpty()?"Бесплатно":str.toString();
    }
    void act(String mode,int target,String extra){
        if(!live())return;
        if(mode.equals("go")){expected=port+target-1;map.hide();}
        Call.serverPacketReliable("orbit-act",mode+";"+target+";"+extra);
    }
    void loadout(Region r){
        cargo=new BaseDialog("Высадка   /   "+r.name);
        Map<String,Integer> fee=Planet.cargo(r.price),extra=new LinkedHashMap<>();
        cargo.cont.add("Стоимость высадки    "+price(r)).pad(8).row();
        cargo.cont.add("[lightgray]Дополнительный груз из ядра • остаток указан после оплаты").padBottom(12).row();
        cargo.cont.pane(t->{
            for(Item i:content.items()){
                int total=player.team().items().get(i),free=total-fee.getOrDefault(i.name,0);
                if(total==0&&!fee.containsKey(i.name))continue;
                t.add(i.emoji()+" "+i.localizedName).width(200).left();
                t.add((free<0?"[scarlet]":"[sky]")+free).width(98);
                t.field("0",TextField.TextFieldFilter.digitsOnly,s->extra.put(i.name,Math.max(0,Strings.parseInt(s,0)))).width(130).pad(4).get().setMaxLength(6);
                t.row();
            }
        }).growY().width(510);
        cargo.addCloseButton(170);
        cargo.buttons.button("Запустить",Icon.upOpen,()->{
            StringJoiner out=new StringJoiner(",");
            for(Item i:content.items()){
                int n=extra.getOrDefault(i.name,0);
                if(n+fee.getOrDefault(i.name,0)>player.team().items().get(i)){
                    ui.showInfo("Не хватает ресурсов: "+i.localizedName);return;
                }
                if(n>0)out.add(i.name+":"+n);
            }
            cargo.hide();act("go",r.index,out.toString());
        }).size(210,64);
        cargo.show();
    }
}
