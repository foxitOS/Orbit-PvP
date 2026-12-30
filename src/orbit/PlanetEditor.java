package orbit;

import arc.Core;
import arc.files.Fi;
import arc.scene.ui.*;
import arc.scene.ui.layout.Table;
import arc.util.*;
import mindustry.maps.Map;
import mindustry.gen.Icon;
import mindustry.ui.*;
import mindustry.ui.dialogs.BaseDialog;
import java.io.*;
import java.util.*;
import java.util.zip.*;
import java.nio.file.*;
import arc.Events;
import mindustry.io.MapIO;
import mindustry.game.EventType.DisposeEvent;
import static mindustry.Vars.*;
import static orbit.Planet.check;

final class PlanetEditor {
    static final class Slot {
        Map map;
        String source;
        String title,price="copper:100",from="1",seconds="180",border="auto",cell="auto";
        Slot(Map m){set(m);}
        void set(Map m){
            map=m;source=m.file.name();title=m.plainName().replaceAll("[|\\r\\n]"," ").trim();
            if(title.length()>19)title=title.substring(0,19);
            border="auto";
        }
    }
    final ArrayList<Slot> slots=new ArrayList<>();
    String name="Атлас",id="atlas-"+System.currentTimeMillis()/1000,port="6567";
    boolean hot,initialized;
    final Path root=dataDirectory.file().toPath().toAbsolutePath().resolve("orbit-pvp");
    final Path games=root.resolve("games"),draft=root.resolve("draft.properties");
    volatile Host host;
    SteamPlay invites;
    BaseDialog panel;
    String nickname;
    String fresh(){return "orbit-"+System.currentTimeMillis();}
    Path folder(){return games.resolve(id);}
    BaseDialog editor;
    Table list;
    void register(){
        invites=SteamPlay.create(this);
        ui.menufrag.addButton("Orbit PvP",Icon.planet,this::open);
        ui.settings.addCategory("Orbit PvP",Icon.planet,t->{
            t.button("Управление планетой",Icon.planet,()->{ui.settings.hide();open();}).size(367,62).disabled(b->state.isGame()).row();
            t.add("Откройте Orbit PvP в главном меню, чтобы запустить планету или остановить сервер.").color(arc.graphics.Color.lightGray).width(370).wrap().padTop(14);
        });
        Events.on(DisposeEvent.class,e->{if(host!=null)host.shutdown();});
        Runtime.getRuntime().addShutdownHook(new Thread(()->{Host h=host;if(h!=null&&h.thread.isAlive())h.shutdown();},"Orbit shutdown"));
    }
    void open(){
        if(host!=null){showHost();return;}
        if(!initialized){
            initialized=true;
            try{
                if(Files.exists(draft))restore(Planet.read(draft));
                else if(Files.exists(games.resolve("atlas/planet.properties")))restore(Planet.read(games.resolve("atlas/planet.properties")));
                else defaults();
            }catch(Exception e){defaults();ui.showInfo("Не удалось восстановить набор карт: "+e.getMessage());}
        }
        nickname=Core.settings.getString("name",player.name);
        editor=new BaseDialog("Orbit PvP   /   Планета");
        editor.cont.table(top->{
            top.add("Планета").padRight(8);top.field(name,s->name=s).width(205).get().setMaxLength(23);
            top.add("Игрок").padLeft(16).padRight(8);top.field(nickname,s->nickname=s).width(179).get().setMaxLength(maxNameLength);
            top.add("Порт").padLeft(16).padRight(8);top.field(port,TextField.TextFieldFilter.digitsOnly,s->port=s).width(85);
        }).pad(10).row();
        editor.cont.table(t->{
            t.button("Серпуло  •  272",Styles.flatTogglet,()->surface(false)).checked(b->!hot).size(186,47);
            t.button("Эрекир  •  92",Styles.flatTogglet,()->surface(true)).checked(b->hot).size(180,47);
            t.button("Партии",Icon.folder,this::history).size(157,47).padLeft(14);
            t.button("Очистить",Icon.trash,()->ui.showConfirm("Очистить планету?","Все секторы будут убраны из набора. Файлы карт и уже начатые партии сохранятся.",()->{slots.clear();id=fresh();refresh();})).size(168,47).padLeft(6).disabled(b->slots.isEmpty());
            t.button(Icon.export,this::export).size(46).padLeft(5).tooltip("Экспорт .orbit").disabled(b->slots.size()<2);
        }).padBottom(10).row();
        list=new Table();list.top();
        editor.cont.pane(list).width(810).growY().row();
        editor.cont.label(()->slots.size()<2?"[accent]Добавьте минимум две карты. Первая станет стартовой.":"[lightgray]Сектор 1 — старт. Корзина убирает карту только из этой планеты.").pad(9).row();
        editor.addCloseButton(116);
        editor.buttons.button("Карта",Icon.add,()->choose(null)).size(132,60).disabled(b->slots.size()>=32);
        editor.buttons.button("Файл .msav",Icon.download,()->importMap(null,null)).size(163,60).disabled(b->slots.size()>=32);
        editor.buttons.button("Войти по IP",Icon.link,this::joinByIp).size(178,60);
        editor.buttons.button("Запустить",Icon.host,this::launch).size(179,60).disabled(b->slots.size()<2);
        editor.hidden(this::saveDraft);
        refresh();editor.show();
    }
    void defaults(){
        slots.clear();name="Атлас";port="6567";hot=false;id=fresh();
        for(String key:new String[]{"glacier","passage","veins"}){
            Map m=maps.all().find(it->!it.custom&&it.file.nameWithoutExtension().equals(key));
            if(m==null)continue;
            Slot slot=new Slot(m);slots.add(slot);
            if(key.equals("glacier")){slot.title="Ледник";slot.seconds="300";slot.border="x:0,117 54,117 86,139 150,139";}
            if(key.equals("passage"))slot.title="Перевал";
            if(key.equals("veins")){slot.title="Жилы";slot.seconds="240";slot.price="copper:200,lead:50";slot.from="1,2";}
        }
    }
    boolean builtin(Map m){
        return !m.custom&&!m.workshop&&m.mod==null;
    }
    void saveDraft(){
        try{
            Files.createDirectories(root);
            Planet.write(draft,properties());
        }catch(Exception e){Log.err(e);ui.showInfoFade("Не удалось сохранить черновик");}
    }
    void restore(Properties p)throws Exception{
        String key=p.getProperty("id","");
        check(key.matches("[a-zA-Z0-9_-]{1,40}"),"ID партии");
        ArrayList<Slot> loaded=new ArrayList<>();
        int count=Integer.parseInt(p.getProperty("count"));
        check(count>=0&&count<=32,"Количество карт");
        for(int i=1;i<=count;i++){
            String k=i+".",file=p.getProperty(k+"map"),origin=p.getProperty(k+"source","");
            Map m=maps.all().find(a->file.startsWith("@")?builtin(a)&&a.file.nameWithoutExtension().equals(file.substring(1)):
                !builtin(a)&&a.file.name().equals(origin));
            if(m==null){
                Path cached=games.resolve(key).resolve("s"+i+"/map.msav");
                check(Files.isRegularFile(cached),"Не найдена карта "+origin);
                m=MapIO.createMap(new Fi(cached.toFile()),true);
            }
            Slot s=new Slot(m);s.title=p.getProperty(k+"name");s.seconds=p.getProperty(k+"seconds","180");
            s.cell=p.getProperty(k+"cell","auto");s.border=p.getProperty(k+"border","auto");
            s.price=p.getProperty(k+"cost","copper:100");s.from=p.getProperty(k+"from","1");
            s.source=origin;loaded.add(s);
        }
        slots.clear();slots.addAll(loaded);id=key;hot=p.getProperty("surface","serpulo").equals("erekir");
        name=p.getProperty("name");port=p.getProperty("port");
    }
    void history(){
        BaseDialog d=new BaseDialog("Orbit   /   Партии");
        d.cont.pane(t->{
            File[] files=games.toFile().listFiles(f->new File(f,"planet.properties").isFile());
            if(files==null||files.length==0)t.add("[lightgray]Здесь появятся запущенные планеты.");
            else{
                Arrays.sort(files,Comparator.comparingLong(File::lastModified).reversed());
                for(File file:files)try{
                    Properties p=Planet.read(file.toPath().resolve("planet.properties"));
                    String title=p.getProperty("name")+"    •    "+p.getProperty("count")+" сект.     [gray]"+file.getName();
                    t.button(title,Styles.flatt,()->{
                        try{restore(p);d.hide();editor.hide();open();}catch(Exception e){ui.showInfo(e.getMessage());}
                    }).size(640,57).padBottom(3).row();
                }catch(IOException ex){Log.err(ex);}
            }
        }).growY().row();
        d.cont.add("[lightgray]Выберите сохранение и нажмите «Запустить».").pad(14);
        d.addCloseButton(125);
        d.buttons.button("С начала",Icon.refresh,()->{id=fresh();d.hide();refresh();ui.showInfoFade("Новая партия с текущими картами");}).size(188,58);
        d.buttons.button("Демо",Icon.planet,()->{defaults();d.hide();editor.hide();open();}).size(156,58);
        d.show();
    }
    void launch(){
        if(host!=null)return;
        try{
            check(!nickname.isBlank(),"Укажите имя игрока.");
            Planet cfg=config();Cells.layout(cfg);
            Path current=folder().resolve("current.properties");
            Path conf=folder().resolve("planet.properties");
            if(Files.exists(conf))current=conf;
            if(Files.exists(current)&&!Planet.read(current).equals(cfg.props)){
                ui.showConfirm("Начать новую партию?","Состав планеты или правила изменились. Старое сохранение останется в разделе «Партии».",()->{id=fresh();launch();});
                return;
            }
            List<Path> paths=new ArrayList<>();
            for(Slot slot:slots)paths.add(builtin(slot.map)?null:slot.map.file.file().toPath().toAbsolutePath());
            Host next=new Host(folder(),cfg,paths,this::join,this::stopped);
            player.name=nickname.trim();Core.settings.put("name",player.name);
            host=next;editor.hide();showHost();next.thread.start();
        }catch(Exception e){ui.showInfo("Проверьте параметры: "+e.getMessage());}
    }
    void joinByIp(){
        BaseDialog dialog=new BaseDialog("Orbit PvP   /   Войти по IP");
        dialog.cont.add("Имя игрока").left().padBottom(5).row();
        TextField who=dialog.cont.field(nickname,x->{}).width(456).height(48).get();
        who.setMaxLength(maxNameLength);
        dialog.cont.row();
        dialog.cont.add("Адрес стартового сектора").left().padTop(18).padBottom(5).row();
        TextField address=dialog.cont.field("",x->{}).width(456).height(48).get();
        address.setMaxLength(32);
        address.setMessageText("IPv4 или IPv4:порт");
        dialog.cont.row();
        dialog.cont.button("Вставить IP",Icon.paste,()->{
            try{
                var target=OrbitNetwork.parse(Core.app.getClipboardText());
                address.setText(target.text());
            }catch(RuntimeException invalid){
                ui.showInfoFade("Скопируйте адрес вида 192.168.1.5:6567");
            }
        }).size(216,48).padTop(12).row();
        dialog.cont.add("[lightgray]Без порта используется 6567. Версия Orbit должна\nсовпадать с версией хоста.").padTop(14);
        dialog.addCloseButton(152);
        dialog.buttons.button("Войти по IP",Icon.play,()->{
            if(state.isGame()||net.active())return;
            if(who.getText().isBlank()){ui.showInfoFade("Укажите имя игрока");return;}
            OrbitNetwork.Target target;
            try{target=OrbitNetwork.parse(address.getText());}
            catch(IllegalArgumentException ex){ui.showInfoFade(ex.getMessage());return;}
            nickname=who.getText().trim();
            player.name=nickname;Core.settings.put("name",nickname);
            dialog.hide();editor.hide();
            ui.join.connect(target.ip(),target.port());
        }).size(230,62);
        dialog.show();
    }
    boolean canShowIp(){
        Host h=host;
        return h!=null&&h.ready&&!h.stopping;
    }
    void showIp(){
        Host h=host;
        if(h==null||!h.ready||h.stopping)return;
        OrbitNetwork.show(h);
    }
    void showHost(){
        Host h=host;
        panel=new BaseDialog("Orbit   /   "+h.cfg.name);
        panel.cont.image(Icon.planet).size(62).pad(14).row();
        panel.cont.label(()->"[accent]"+h.progress).pad(10).row();
        panel.cont.add("[lightgray]Стартовый порт   [white]"+h.cfg.port+"   [gray] /   "+h.cfg.count+" сект.").padBottom(8).row();
        panel.cont.add("[lightgray]После выхода в меню секторы продолжают работать.").padBottom(20).row();
        panel.cont.button("Подключиться",Icon.play,()->join(h)).disabled(b->!h.ready).size(330,56).row();
        if(invites!=null)panel.cont.button("Пригласить в Steam",Icon.players,invites::invite)
            .disabled(b->!h.ready).size(330,56).padTop(5).row();
        panel.cont.button("Скопировать IP",Icon.copy,this::showIp).disabled(b->!h.ready).size(330,56).padTop(5).row();
        panel.cont.button("Сохранить и остановить",Icon.save,h::stop).disabled(b->h.stopping).size(330,56).padTop(5);
        panel.addCloseButton();panel.show();
    }
    void join(Host h){
        if(!h.ready||h!=host||!panel.isShown()||state.isGame())return;
        panel.hide();ui.join.connect("127.0.0.1",h.cfg.port);
    }
    void stopped(String error){
        if(invites!=null)invites.stopHost();
        host=null;
        if(panel!=null&&panel.isShown())panel.hide();
        if(error!=null)ui.showErrorMessage("Orbit • "+error);
        else ui.showInfoFade("Планета сохранена. Сервер остановлен.");
    }
    void surface(boolean value){
        if(hot==value)return;
        hot=value;for(Slot slot:slots)slot.cell="auto";refresh();
    }
    void refresh(){
        list.clearChildren();
        if(slots.isEmpty()){
            list.add("[accent]На планете пока нет карт").padTop(68).row();
            list.add("«Добавить карту» — выбрать из библиотеки Mindustry.\n«Файл .msav» — импортировать с компьютера.").pad(20);
        }
        for(int i=0;i<slots.size();i++){
            int pos=i;Slot slot=slots.get(i);
            list.table(Styles.black6,t->{
                t.add("[accent]"+(pos+1)).width(37);
                t.add(new Image(slot.map.safeTexture()).setScaling(Scaling.fit)).size(74).pad(5);
                t.table(info->{
                    info.add(slot.title).width(212).left().ellipsis(true).row();
                    info.add("[lightgray]"+slot.map.width+"×"+slot.map.height+"   /   "+slot.seconds+" с").left().row();
                    info.add(pos==0?"[accent]Старт":slot.price.isBlank()?"[green]Бесплатно":"[sky]"+slot.price).left().width(212).ellipsis(true);
                }).width(214).padLeft(8).left();
                t.button("Заменить",()->choose(slot)).size(137,50);
                t.button(slot.cell.equals("auto")?"Авто":"#"+slot.cell,Icon.planet,()->pickCell(pos)).size(125,50).padLeft(5).disabled(b->slots.size()<2);
                t.button(Icon.edit,()->edit(slot,pos)).size(50).padLeft(5).tooltip("Условия высадки и граница");
                t.button(Icon.up,()->promote(pos)).size(47,50).padLeft(4).disabled(b->pos==0).tooltip("Сделать стартовой");
                t.button(Icon.trash,()->remove(pos)).size(47,50).padLeft(4).tooltip("Убрать из планеты");
            }).padBottom(4).width(776).row();
        }
        saveDraft();
    }
    void remove(int pos){
        ui.showConfirm("Убрать «"+slots.get(pos).title+"»?","Уберётся только сектор. Файл карты останется в библиотеке. Номера маршрутов обновятся.",()->{
            ArrayList<Slot> before=new ArrayList<>(slots);
            slots.remove(pos);remap(before);
        });
    }
    void promote(int pos){
        if(pos<=0)return;
        ArrayList<Slot> before=new ArrayList<>(slots);
        slots.add(0,slots.remove(pos));remap(before);
    }
    void remap(List<Slot> old){
        Set<Slot> reachable=new HashSet<>();
        if(!slots.isEmpty())reachable.add(slots.get(0));
        for(int i=0;i<slots.size();i++){
            Slot s=slots.get(i);
            LinkedHashSet<String> refs=new LinkedHashSet<>();
            if(i!=0&&s!=old.get(0))for(String a:s.from.split(",")){
                int k=Strings.parseInt(a.trim(),0);
                if(k>=1&&k<=old.size()){
                    int idx=slots.indexOf(old.get(k-1));
                    if(idx>=0&&idx!=i)refs.add(""+(idx+1));
                }
            }
            s.from=refs.isEmpty()?"1":String.join(",",refs);
        }
        for(int j=0;j<slots.size();j++)for(Slot s:slots)for(String ref:s.from.split(","))
            if(reachable.contains(slots.get(Integer.parseInt(ref)-1)))reachable.add(s);
        for(Slot s:slots)if(!reachable.contains(s))s.from="1";
        refresh();
    }
    boolean twoSides(Map m){return m.teams.size-(m.teams.contains(0)?1:0)==2;}
    void apply(Slot current,Map m,BaseDialog dialog){
        if(current==null)slots.add(new Slot(m));else current.set(m);
        if(dialog!=null)dialog.hide();
        refresh();
    }
    void importMap(Slot current,BaseDialog dialog){
        FileChooser.open("msav").submit(file->Core.app.post(()->{
            try{
                Map match=maps.all().find(m->!builtin(m)&&m.file.file().getAbsoluteFile().equals(file.file().getAbsoluteFile()));
                if(match==null){
                    Map preview=MapIO.createMap(file,true);
                    var pixmap=MapIO.generatePreview(preview);pixmap.dispose();
                    check(twoSides(preview),"Для PvP нужны ядра двух разных команд.");
                    match=maps.importMap(file);
                }
                check(twoSides(match),"Карта не подходит для двух команд.");
                apply(current,match,dialog);
            }catch(Exception e){ui.showErrorMessage("Не удалось добавить карту: "+e.getMessage());}
        }));
    }
    void choose(Slot current){
        BaseDialog dialog=new BaseDialog(current==null?"Добавить PvP-карту":"Заменить карту   /   "+current.title);
        Table choices=new Table();choices.top();
        String[] query={""};boolean[] custom={false};
        Runnable reload=()->{
            choices.clearChildren();int n=0;
            for(Map m:maps.all()){
                if(!twoSides(m)||custom[0]&&builtin(m))continue;
                if(!m.plainName().toLowerCase(Locale.ROOT).contains(query[0]))continue;
                choices.button(b->{
                    b.add(new Image(m.safeTexture()).setScaling(Scaling.fit)).size(108).row();
                    b.add(m.plainName()).width(168).ellipsis(true).row();
                    b.add((builtin(m)?"[gray]Игра":"[sky]Своя")+"   "+m.width+"×"+m.height);
                },Styles.flatt,()->apply(current,m,dialog)).size(190,178).pad(3);
                if(++n%4==0)choices.row();
            }
            if(n==0)choices.add("Подходящих карт нет. Используйте «Файл .msav»").padTop(40);
        };
        dialog.cont.table(top->{
            top.image(Icon.zoom).size(27).padRight(6);
            top.field("",s->{query[0]=s.trim().toLowerCase(Locale.ROOT);reload.run();}).width(390);
            top.check("Только свои",false,v->{custom[0]=v;reload.run();}).padLeft(18);
        }).pad(10).row();
        dialog.cont.pane(choices).width(824).growY().row();
        dialog.addCloseButton(172);
        dialog.buttons.button("Файл .msav",Icon.download,()->importMap(current,dialog)).size(209,62);
        reload.run();dialog.show();
    }
    void edit(Slot s,int pos){
        BaseDialog d=new BaseDialog("Сектор "+(pos+1)+"   /   "+s.map.plainName());
        d.cont.pane(t->{
            t.defaults().left().pad(7);
            t.add("Название");t.field(s.title,v->s.title=v).width(410).get().setMaxLength(19);t.row();
            t.add("Подготовка, с");t.field(s.seconds,TextField.TextFieldFilter.digitsOnly,v->s.seconds=v).width(145).row();
            if(pos!=0){
                t.add("Из секторов");t.field(s.from,v->s.from=v).width(410).row();
                t.add("Цена");t.field(s.price,v->s.price=v).width(410).row();
                t.add("");t.add("[lightgray]Например, copper:150,lead:50\nПустое поле — бесплатная высадка.").row();
            }
            t.add("Граница");t.field(s.border,v->s.border=v).width(410).row();
            t.add("");t.add("[lightgray]auto или ломаная по клеткам. Для карты\n"+s.map.width+"×"+s.map.height+" пример по оси X\nx:0,"+s.map.height/2+" "+s.map.width+","+s.map.height/2).row();
        }).growY();
        d.addCloseButton();d.hidden(this::refresh);d.show();
    }
    Properties properties(){
        Properties p=new Properties();
        p.setProperty("count",""+slots.size());p.setProperty("id",id.trim());p.setProperty("name",name.trim());
        p.setProperty("port",port.trim());p.setProperty("surface",hot?"erekir":"serpulo");
        for(int i=0;i<slots.size();i++){
            Slot s=slots.get(i);String k=(i+1)+".";
            p.setProperty(k+"map",!builtin(s.map)?(i+1)+".msav":"@"+s.map.file.nameWithoutExtension());p.setProperty(k+"name",s.title.trim());
            p.setProperty(k+"seconds",s.seconds.trim());p.setProperty(k+"border",s.border.trim());if(!s.cell.equals("auto"))p.setProperty(k+"cell",s.cell);
            if(!builtin(s.map))p.setProperty(k+"source",s.source);
            if(i!=0){
                p.setProperty(k+"from",s.from.trim());p.setProperty(k+"cost",s.price.trim());
                
            }
        }
        return p;
    }
    Planet config(){
        check(slots.size()>=2,"Нужны хотя бы две карты.");
        check(slots.size()<=32,"Не более 32 карт.");
        Planet p=new Planet(properties());
        for(int i=2;i<=slots.size();i++)for(String item:Planet.cargo(p.cost(i)).keySet())
            check(content.item(item)!=null,"Нет предмета "+item);
        return p;
    }
    void pickCell(int pos){
        try{
            Planet cfg=config();
            var layout=Cells.layout(cfg);
            OrbitUI display=new OrbitUI();
            display.surface=layout.skin();
            display.me=display.selected=pos+1;
            display.regions=new OrbitUI.Region[slots.size()+1];
            for(int i=1;i<=slots.size();i++)display.regions[i]=display.new Region(i,slots.get(i-1).title+"|1|0|3|1|-1|0|||—|"+layout.ids()[i],0);
            BaseDialog d=display.map=new BaseDialog("Нажмите на ячейку   /   "+slots.get(pos).title);
            display.picker=cell->{
                for(int i=0;i<slots.size();i++)if(i!=pos&&slots.get(i).cell.equals(""+cell)){ui.showInfo("Ячейка занята");return;}
                slots.get(pos).cell=""+cell;d.hide();refresh();
            };
            display.initGlobe();
            d.cont.add(display.globe).grow().row();d.cont.label(display.globe::hint).style(Styles.outlineLabel).pad(8);
            d.addCloseButton(145);d.buttons.button("Автовыбор",()->{slots.get(pos).cell="auto";d.hide();refresh();}).size(204,64);
            d.show();
        }catch(Exception e){ui.showInfo("Проверьте параметры: "+e.getMessage());}
    }
    void export(){
        try{
            Planet cfg=config();Cells.layout(cfg);
            FileChooser.export(cfg.id,"orbit",out->pack(cfg,out));
        }catch(Exception e){ui.showInfo("Проверьте параметры: "+e.getMessage());}
    }
    void pack(Planet cfg,Fi out)throws IOException{
        try(ZipOutputStream zip=new ZipOutputStream(out.write(false))){
            zip.putNextEntry(new ZipEntry("planet.properties"));
            StringWriter writer=new StringWriter();cfg.props.store(writer,null);
            zip.write(writer.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));zip.closeEntry();
            for(int i=0;i<slots.size();i++){
                if(builtin(slots.get(i).map))continue;
                zip.putNextEntry(new ZipEntry("maps/"+(i+1)+".msav"));
                try(InputStream in=slots.get(i).map.file.read()){in.transferTo(zip);}zip.closeEntry();
            }
        }
    }
}
