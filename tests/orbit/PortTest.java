package orbit;

import java.io.*;
import java.net.URI;
import java.util.*;

import static java.nio.charset.StandardCharsets.UTF_8;

final class PortTest {
    static final class Router extends PortAccess.Gateway {
        final Map<String,String> table=new HashMap<>();
        boolean conflict;
        int added,deleted;
        Router(){super(null,"mock","192.168.1.5");}
        @Override UpnpXml call(String action,String args)throws Exception{
            String key=args.split("</NewProtocol>")[0];
            String response="";
            switch(action){
                case "GetExternalIPAddress" -> response="<NewExternalIPAddress>8.8.8.8</NewExternalIPAddress>";
                case "AddPortMapping" -> {
                    if(table.put(key,args)!=null)throw new AssertionError("Replaced a rule");
                    added++;
                }
                case "GetSpecificPortMappingEntry" -> {
                    if(conflict&&added==3&&!table.containsKey(key))response="<NewInternalClient>192.168.1.2</NewInternalClient>";
                    else if(!table.containsKey(key))return null;
                    else response=table.get(key);
                }
                case "DeletePortMapping" -> {
                    if(table.remove(key)==null)throw new AssertionError("Deleted an unrelated entry");
                    deleted++;
                }
                default -> throw new AssertionError(action);
            }
            return PortAccess.parse(new ByteArrayInputStream(("<Envelope>"+response+"</Envelope>").getBytes(UTF_8)));
        }
    }
    static void test()throws Exception{
        for(String ip:List.of("100.64.0.1","100.127.255.255","192.168.0.1","10.3.2.1","172.31.0.1","127.0.0.1","0.0.0.0","203.0.113.1"))
            if(PortAccess.publicIP(ip))throw new AssertionError(ip);
        try{
            PortAccess.endpoint(URI.create("http://192.168.1.2/x"),"192.168.1.1");
            throw new AssertionError("Control URL changed hosts");
        }catch(IOException expected){}
        String xml="<?xml version='1.0'?><s:Envelope xmlns:s='urn:soap'><s:Body>"+
            "<!-- reply --><u:service xmlns:u='urn:router'><empty/><controlURL>/upnp?a=1&amp;b=2</controlURL>"+
            "<serviceType><![CDATA[WANIPConnection]]></serviceType></u:service></s:Body></s:Envelope>";
        UpnpXml service=UpnpXml.read(new ByteArrayInputStream(xml.getBytes(UTF_8))).find("service").get(0);
        if(!"/upnp?a=1&b=2".equals(service.value("controlURL"))||
            !"WANIPConnection".equals(service.value("serviceType")))throw new AssertionError("SOAP");
        for(String invalid:List.of("<!DOCTYPE x><x/>","<x><y></x>","<x>&unknown;</x>","<a/>".repeat(2),
                "<a>".repeat(50)+"</a>".repeat(50)," ".repeat(262145))){
            try{UpnpXml.read(new ByteArrayInputStream(invalid.getBytes(UTF_8)));throw new AssertionError("Invalid XML");}
            catch(IOException expected){}
        }
        PortAccess access=new PortAccess();
        Router ok=new Router();
        access.running=true;
        Thread stop=new Thread(()->{
            for(int i=0;i<200&&access.address==null;i++)try{Thread.sleep(10);}catch(Exception e){throw new AssertionError(e);}
            access.stop();
        });
        stop.start();access.serve(ok,6567,3);stop.join();
        if(ok.added!=6||ok.deleted!=6||!ok.table.isEmpty())throw new AssertionError("Cleanup");
        Router busy=new Router();
        busy.conflict=true;
        try{new PortAccess().serve(busy,6567,3);throw new AssertionError("Conflict not detected");}
        catch(PortAccess.Problem expected){}
        if(busy.added!=3||busy.deleted!=3||!busy.table.isEmpty())throw new AssertionError("Rollback");
        System.out.println("Mock UPnP: six temporary rules, cleanup and partial rollback passed.");
    }
}
