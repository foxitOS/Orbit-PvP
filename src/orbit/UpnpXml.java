package orbit;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Bounded reader for UTF-8 UPnP device descriptions and SOAP replies.
 * The desktop game runtime lacks java.xml. No DTDs or external references. */
final class UpnpXml {
    private final String name;
    private final StringBuilder text=new StringBuilder();
    private final List<UpnpXml> children=new ArrayList<>();

    private UpnpXml(String name){this.name=name;}
    private boolean matches(String key){return name.substring(name.lastIndexOf(':')+1).equals(key);}
    private void collect(String key,List<UpnpXml> out){
        if(matches(key))out.add(this);
        for(UpnpXml child:children)child.collect(key,out);
    }
    List<UpnpXml> find(String key){
        List<UpnpXml> out=new ArrayList<>();
        collect(key,out);
        return out;
    }
    String value(String key){
        List<UpnpXml> found=find(key);
        return found.isEmpty()?"":found.get(0).text.toString().trim();
    }

    static UpnpXml read(InputStream input)throws IOException{
        byte[] raw=input.readNBytes(262145);
        if(raw.length>262144)throw new IOException("UPnP response too large");
        String s=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(raw)).toString();
        ArrayDeque<UpnpXml> stack=new ArrayDeque<>();
        UpnpXml root=new UpnpXml("");
        stack.push(root);
        int count=0;
        for(int p=s.startsWith("\ufeff")?1:0;p<s.length();){
            if(s.charAt(p)!='<'){
                int end=s.indexOf('<',p);
                if(end<0)end=s.length();
                String part=s.substring(p,end);
                if(stack.size()==1&&!part.isBlank())throw invalid();
                stack.peek().text.append(decode(part));
                p=end;
            }else if(s.startsWith("<!--",p)){
                p=after(s,p+4,"-->");
            }else if(s.startsWith("<?",p)){
                p=after(s,p+2,"?>");
            }else if(s.startsWith("<![CDATA[",p)&&stack.size()>1){
                int end=after(s,p+9,"]]>");
                stack.peek().text.append(s,p+9,end-3);
                p=end;
            }else{
                boolean close=s.startsWith("</",p);
                p+=close?2:1;
                int start=p;
                while(p<s.length()&&isName(s.charAt(p)))p++;
                if(start==p||p-start>192||p==s.length())throw invalid();
                String name=s.substring(start,p);
                if(close){
                    while(p<s.length()&&Character.isWhitespace(s.charAt(p)))p++;
                    if(p==s.length()||s.charAt(p++)!='>'||stack.size()==1||!stack.pop().name.equals(name))throw invalid();
                    continue;
                }
                if(++count>8192||stack.size()>48)throw invalid();
                char quote=0;
                for(;p<s.length();p++){
                    char c=s.charAt(p);
                    if(c=='<')throw invalid();
                    if(quote!=0){if(c==quote)quote=0;}
                    else if(c==39||c=='"')quote=c;
                    else if(c=='>')break;
                }
                if(p==s.length())throw invalid();
                UpnpXml child=new UpnpXml(name);
                stack.peek().children.add(child);
                if(s.charAt(p-1)!='/')stack.push(child);
                p++;
            }
        }
        if(stack.size()!=1||root.children.size()!=1)throw invalid();
        return root.children.get(0);
    }
    private static boolean isName(char c){
        return Character.isLetterOrDigit(c)||c==':'||c=='_'||c=='-'||c=='.';
    }
    private static int after(String s,int from,String marker)throws IOException{
        int end=s.indexOf(marker,from);
        if(end<0)throw invalid();
        return end+marker.length();
    }
    private static String decode(String s)throws IOException{
        if(!s.contains("&"))return s;
        StringBuilder out=new StringBuilder();
        for(int i=0;i<s.length();i++){
            if(s.charAt(i)!='&'){out.append(s.charAt(i));continue;}
            int end=s.indexOf(';',i+1);
            if(end<0||end-i>12)throw invalid();
            String ref=s.substring(i+1,end);
            switch(ref){
                case "amp" -> out.append('&');
                case "lt" -> out.append('<');
                case "gt" -> out.append('>');
                case "quot" -> out.append('"');
                case "apos" -> out.append((char)39);
                default -> {
                    if(!ref.startsWith("#"))throw invalid();
                    try{
                        int cp=ref.startsWith("#x")?Integer.parseInt(ref.substring(2),16):Integer.parseInt(ref.substring(1));
                        if(cp<=0||cp>=0xd800&&cp<=0xdfff)throw invalid();
                        out.appendCodePoint(cp);
                    }catch(IllegalArgumentException ex){throw invalid();}
                }
            }
            i=end;
        }
        return out.toString();
    }
    private static IOException invalid(){return new IOException("Invalid UPnP XML");}
}
