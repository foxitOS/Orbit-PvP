package orbit;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.TimeUnit;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.*;

/** Opt-in UPnP IGD access for one active planet. Never request a permanent rule. */
final class PortAccess implements AutoCloseable {
    volatile String address, status="Для друзей вне локальной сети можно запросить внешний IPv4.";
    volatile boolean running, stopping;
    private boolean closed;
    private final String label="Orbit-"+UUID.randomUUID().toString().substring(0,12);
    static final int LEASE=900;
    record Rule(int port,String protocol){
        String key(){
            return "<NewRemoteHost></NewRemoteHost><NewExternalPort>"+port+
                "</NewExternalPort><NewProtocol>"+protocol+"</NewProtocol>";
        }
    }
    synchronized void open(Host h){
        if(closed||running||!h.ready||h.stopping)return;
        running=true;stopping=false;status="Поиск роутера с UPnP…";
        Thread task=new Thread(()->run(h.cfg.port,h.cfg.count),"Orbit UPnP");
        task.setDaemon(true);
        task.start();
    }
    synchronized void stop(){
        if(running){stopping=true;address=null;status="Закрытие портов…";notifyAll();}
    }
    public synchronized void close(){closed=true;stop();}

    void run(int first,int count){
        String end="Доступ через UPnP выключен.";
        try{
            for(String local:OrbitNetwork.addresses()){
                if(stopping)return;
                Gateway router=discover(local);
                if(router==null)continue;
                serve(router,first,count);
                return;
            }
            end="Роутер с UPnP не найден. Попробуйте приглашение Steam.";
        }catch(Problem ex){end=ex.getMessage();}
        catch(Exception ex){end="Ошибка UPnP. Проверьте роутер или пригласите друга в Steam.";}
        finally{
            synchronized(this){address=null;status=end;running=false;stopping=false;}
        }
    }
    static class Problem extends IOException {Problem(String message){super(message);}}
    static boolean publicIP(String ip){
        if(ip==null||ip.contains(":"))return false;
        try{OrbitNetwork.parse(ip);}catch(IllegalArgumentException ex){return false;}
        String[] parts=ip.split("\\.");
        int a=Integer.parseInt(parts[0]),b=Integer.parseInt(parts[1]),c=Integer.parseInt(parts[2]);
        return !(a==10||a==127||(a==100&&b>=64&&b<=127)||(a==169&&b==254)
            ||(a==172&&b>=16&&b<=31)||(a==192&&(b==168||b==0||b==88&&c==99))
            ||(a==198&&(b==18||b==19||b==51&&c==100))||(a==203&&b==0&&c==113));
    }
    void serve(Gateway router,int first,int count)throws Exception{
        List<Rule> owned=new ArrayList<>();
        try{
            while(!stopping){
                String ip=value(router.call("GetExternalIPAddress",""),"NewExternalIPAddress");
                if(!publicIP(ip))throw new Problem("У роутера нет публичного IPv4. Возможен CG-NAT. Выберите Steam.");
                if(owned.isEmpty())status="Настройка TCP и UDP…";
                for(int port=first;port<first+count;port++)for(String protocol:List.of("TCP","UDP")){
                    if(stopping)return;
                    Rule rule=new Rule(port,protocol);
                    Document current=router.find(rule);
                    if(current!=null&&(!owned.contains(rule)||!router.ours(current,rule,label)))
                        throw new Problem("Порт "+port+" "+protocol+" уже занят. Чужие правила не изменены.");
                    if(stopping)return;
                    if(!owned.contains(rule))owned.add(rule);
                    router.call("AddPortMapping",rule.key()+"<NewInternalPort>"+port+"</NewInternalPort>"+
                        "<NewInternalClient>"+router.local+"</NewInternalClient><NewEnabled>1</NewEnabled>"+
                        "<NewPortMappingDescription>"+label+"</NewPortMappingDescription>"+
                        "<NewLeaseDuration>"+LEASE+"</NewLeaseDuration>");
                    Document check=router.find(rule);
                    if(!router.ours(check,rule,label)||!Set.of("true","1").contains(value(check,"NewEnabled"))
                        ||Integer.parseInt(value(check,"NewLeaseDuration"))<=0)
                        throw new Problem("Роутер не подтвердил временное правило UPnP.");
                }
                synchronized(this){
                    if(stopping)return;
                    address=ip+":"+first;
                    status="Порты настроены. Доступ извне не проверен.";
                    wait(TimeUnit.SECONDS.toMillis(LEASE/2));
                }
            }
        }finally{
            address=null;
            boolean incomplete=false;
            for(Rule rule:owned)try{
                Document entry=router.find(rule);
                if(router.ours(entry,rule,label))router.call("DeletePortMapping",rule.key());
            }catch(Exception e){incomplete=true;}
            if(incomplete)throw new Problem("Не удалось подтвердить закрытие портов. Проверьте UPnP на роутере.");
        }
    }

    static String value(Node node,String key){
        NodeList list=node instanceof Document d?d.getElementsByTagNameNS("*",key):
            ((Element)node).getElementsByTagNameNS("*",key);
        return list.getLength()==0?"":list.item(0).getTextContent().trim();
    }
    static Document parse(InputStream input)throws Exception{
        DocumentBuilderFactory f=DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING,true);
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);
        f.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD,"");
        f.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA,"");
        byte[] xml=input.readNBytes(262145);
        if(xml.length>262144)throw new IOException();
        return f.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
    }
    static URI endpoint(URI uri,String peer)throws IOException{
        if(!"http".equalsIgnoreCase(uri.getScheme())||!peer.equals(uri.getHost())
            ||uri.getUserInfo()!=null||uri.getFragment()!=null)throw new IOException();
        return uri;
    }
    static Document request(URI url,String service,String action,String args)throws Exception{
        HttpURLConnection conn=(HttpURLConnection)url.toURL().openConnection(Proxy.NO_PROXY);
        conn.setInstanceFollowRedirects(false);
        conn.setConnectTimeout(1600);conn.setReadTimeout(2200);
        try{
            if(action!=null){
                conn.setRequestMethod("POST");conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type","text/xml; charset=utf-8");
                conn.setRequestProperty("SOAPAction","\""+service+"#"+action+"\"");
                String body="<?xml version=\"1.0\"?>"+
                    "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\""+
                    " s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>"+
                    "<u:"+action+" xmlns:u=\""+service+"\">"+args+"</u:"+action+"></s:Body></s:Envelope>";
                try(var os=conn.getOutputStream()){os.write(body.getBytes(StandardCharsets.UTF_8));}
            }
            int code=conn.getResponseCode();
            if(code!=200&&code!=500)throw new IOException();
            try(var in=code==200?conn.getInputStream():conn.getErrorStream()){
                if(in==null)throw new IOException();
                Document doc=parse(in);
                if(code==500||doc.getElementsByTagNameNS("*","Fault").getLength()!=0){
                    if("GetSpecificPortMappingEntry".equals(action)&&"714".equals(value(doc,"errorCode")))return null;
                    throw new IOException("UPnP request failed");
                }
                if(action!=null&&doc.getElementsByTagNameNS("*",action+"Response").getLength()==0)throw new IOException();
                return doc;
            }
        }finally{conn.disconnect();}
    }
    static class Gateway {
        final URI url;
        final String service,local;
        Gateway(URI url,String service,String local){this.url=url;this.service=service;this.local=local;}
        Document call(String action,String args)throws Exception{return request(url,service,action,args);}
        Document find(Rule r)throws Exception{return call("GetSpecificPortMappingEntry",r.key());}
        boolean ours(Document d,Rule rule,String label){
            return d!=null&&label.equals(value(d,"NewPortMappingDescription"))
                &&local.equals(value(d,"NewInternalClient"))&&(""+rule.port).equals(value(d,"NewInternalPort"));
        }
    }
    static boolean nearby(InetAddress src,InetAddress local,NetworkInterface nic){
        if(!(src instanceof Inet4Address)||!src.isSiteLocalAddress()||local.equals(src))return false;
        for(InterfaceAddress iface:nic.getInterfaceAddresses()){
            if(!local.equals(iface.getAddress()))continue;
            int bits=iface.getNetworkPrefixLength();
            if(bits<=0||bits>32)return false;
            for(int i=0;i<bits;i++)if(((src.getAddress()[i/8]^local.getAddress()[i/8])&(128>>(i%8)))!=0)return false;
            return true;
        }
        return false;
    }
    Gateway discover(String local)throws Exception{
        InetAddress ip=InetAddress.getByName(local);
        NetworkInterface nic=NetworkInterface.getByInetAddress(ip);
        if(nic==null||!nic.supportsMulticast())return null;
        try(MulticastSocket socket=new MulticastSocket(new InetSocketAddress(ip,0))){
            socket.setNetworkInterface(nic);socket.setTimeToLive(1);socket.setSoTimeout(350);
            for(String target:List.of("device:InternetGatewayDevice:1","service:WANIPConnection:1","service:WANPPPConnection:1")){
                byte[] query=("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\n"+
                    "MX: 1\r\nST: urn:schemas-upnp-org:"+target+"\r\n\r\n").getBytes(StandardCharsets.US_ASCII);
                socket.send(new DatagramPacket(query,query.length,InetAddress.getByName("239.255.255.250"),1900));
            }
            Set<URI> tried=new HashSet<>();
            long until=System.nanoTime()+2_400_000_000L;
            while(!stopping&&System.nanoTime()<until&&tried.size()<4){
                DatagramPacket p=new DatagramPacket(new byte[4096],4096);
                try{socket.receive(p);}catch(SocketTimeoutException timeout){continue;}
                if(!nearby(p.getAddress(),ip,nic))continue;
                String peer=p.getAddress().getHostAddress();
                for(String line:new String(p.getData(),0,p.getLength(),StandardCharsets.US_ASCII).split("\r?\n")){
                    if(!line.regionMatches(true,0,"location:",0,9))continue;
                    try{
                        URI url=endpoint(URI.create(line.substring(9).trim()),peer);
                        if(!tried.add(url))continue;
                        Document doc=request(url,null,null,null);
                        String base=value(doc,"URLBase");
                        if(!base.isBlank())url=endpoint(URI.create(base),peer);
                        NodeList list=doc.getElementsByTagNameNS("*","service");
                        for(int i=0;i<list.getLength();i++){
                            Node service=list.item(i);
                            String type=value(service,"serviceType"),control=value(service,"controlURL");
                            if(!control.isBlank()&&type.matches("urn:schemas-upnp-org:service:WAN(IP|PPP)Connection:[12]"))
                                return new Gateway(endpoint(url.resolve(control),peer),type,local);
                        }
                    }catch(Exception ignored){/* Skip unsupported advertisements. */}
                }
            }
        }
        return null;
    }
}
