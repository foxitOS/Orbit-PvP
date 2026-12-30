package orbit;

import arc.Core;
import mindustry.gen.Icon;
import mindustry.ui.dialogs.BaseDialog;
import java.net.*;
import java.util.*;
import static mindustry.Vars.ui;

final class OrbitNetwork {
    record Target(String ip,int port){String text(){return ip+":"+port;}}

    static Target parse(String raw){
        String[] parts=(raw==null?"":raw.trim()).split(":",-1);
        String[] octets=parts[0].split("\\.",-1);
        if(parts.length>2||octets.length!=4)throw new IllegalArgumentException("Введите IPv4 или IPv4:порт");
        for(String o:octets)if(!o.matches("0|[1-9][0-9]{0,2}")||Integer.parseInt(o)>255)
            throw new IllegalArgumentException("Проверьте цифры IP");
        int a=Integer.parseInt(octets[0]);
        if(a==0||a>=224)throw new IllegalArgumentException("Укажите адрес хоста");
        int p=parts.length==1?6567:parts[1].matches("[0-9]{1,5}")?Integer.parseInt(parts[1]):0;
        if(p<1||p>65535)throw new IllegalArgumentException("Порт должен быть от 1 до 65535");
        return new Target(parts[0],p);
    }
    static Set<String> addresses()throws SocketException{
        Set<String> out=new TreeSet<>();
        for(NetworkInterface nic:Collections.list(NetworkInterface.getNetworkInterfaces())){
            if(!nic.isUp()||nic.isLoopback()||nic.isVirtual())continue;
            String name=(nic.getDisplayName()+" "+nic.getName()).toLowerCase(Locale.ROOT);
            if(name.matches(".*(virtual|vpn|tunnel|wintun|tap-windows|warp|hyper-v|vmware|docker|loopback|overlay|tun[0-9]).*"))continue;
            for(InetAddress addr:Collections.list(nic.getInetAddresses())){
                if(addr instanceof Inet4Address && addr.isSiteLocalAddress())out.add(addr.getHostAddress());
            }
        }
        return out;
    }
    static void show(Host h){
        var d=new BaseDialog("Orbit   /   Скопировать IP");
        int port=h.cfg.port;
        d.cont.add("[accent]"+h.cfg.name+"[]    •    Стартовый сектор   [accent]"+port).padBottom(10).row();
        d.cont.add("Выберите адрес вашей локальной сети.").padBottom(14).row();
        d.cont.pane(t->{
            try{
                var all=addresses();
                if(all.isEmpty())t.add("[lightgray]Не найден локальный адрес IPv4.").pad(16).row();
                for(String ip:all){
                    String text=new Target(ip,port).text();
                    t.table(r->{
                        r.table(info->{
                            info.add("[lightgray]Локальная сеть").left().row();
                            info.add("[accent]"+text).left().padTop(4);
                        }).width(268).left();
                        r.button("Скопировать IP",Icon.copy,()->{
                            if(!h.ready){ui.showInfoFade("Хост уже остановлен");return;}
                            Core.app.setClipboardText(text);
                            ui.showInfoFade("Адрес скопирован");
                        }).size(225,55);
                    }).padBottom(9).row();
                }
            }catch(SocketException e){t.add("Не удалось прочитать список сетей.");}
        }).width(570).maxHeight(270).row();
        var access=h.access;
        int last=port+h.cfg.count-1;
        d.cont.add("[lightgray]Для входа из другой сети нужен внешний IP или приглашение Steam.").width(585).wrap().padTop(9).row();
        d.cont.label(()->access.status).width(585).wrap().pad(9).row();
        d.cont.table(t->{
            var toggle=t.button("Открыть порты (UPnP)",()->{
                if(access.running){access.stop();return;}
                if(!h.ready||h.stopping)return;
                ui.showConfirm("Доступ из интернета",
                    "Разрешить доступ к секторам извне через TCP и UDP "+port+"–"+last+"?\n"+
                    "Любой, кому доступен адрес, сможет попытаться войти.\n"+
                    "Orbit запросит у роутера временные правила на 15 минут\n"+
                    "с продлением до отключения. Брандмауэр не меняется.",
                    ()->access.open(h));
            }).size(286,55).disabled(b->access.stopping||!h.ready).get();
            toggle.update(()->toggle.setText(access.running?"Отключить UPnP":"Открыть порты (UPnP)"));
            t.button("Копировать внешний IP",Icon.copy,()->{
                String address=access.address;
                if(address!=null&&h.ready&&!access.stopping){
                    Core.app.setClipboardText(address);
                    ui.showInfoFade("Внешний IP и порт скопированы");
                }
            }).size(302,55).padLeft(6).disabled(b->access.address==null||!h.ready||access.stopping);
        }).row();
        d.cont.add("[lightgray]Вход по IP: Orbit PvP → Войти по IP → Вставить IP.\nПорты секторов: TCP и UDP "+port+"–"+last+".").width(585).wrap().padTop(10);
        d.addCloseButton(146);
        d.buttons.button("Обновить",Icon.refresh,()->{d.hide();if(h.ready)show(h);}).size(188,60);
        d.show();
    }
}
