package orbit;

import java.io.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.util.*;
import static java.nio.file.StandardCopyOption.*;

final class Planet {
    final int count, port;
    final String name, id;
    final Properties props;
    Planet(Properties p) {
        props=p;
        count=num("count",2,32);
        port=num("port",1024,65536-count);
        name=get("name"); id=get("id");
        check(Set.of("serpulo","erekir").contains(p.getProperty("surface","serpulo")),"surface");
        check(id.matches("[a-zA-Z0-9_-]{1,40}"),"id");
        for(int i=1;i<=count;i++){
            check(get(i+".name").length()<=26,"Имя сектора не длиннее 26 символов"); get(i+".map"); num(i+".seconds",0,86400);
            if(i>1){
                for(String f:from(i).split(",",-1)){
                    int n=Integer.parseInt(f);
                    check(n>=1&&n<=count&&n!=i,"Маршрут "+i);
                }
                check(cost(i).length()<200&&from(i).length()<=96,"Слишком длинное условие");cargo(cost(i));
            }
        }
        Set<Integer> reachable=new HashSet<>(Set.of(1));
        for(int n=0;n<count;n++) for(int i=2;i<=count;i++)
            for(String s:from(i).split(",")) if(reachable.contains(Integer.parseInt(s))) reachable.add(i);
        check(reachable.size()==count,"Есть недостижимые сектора");
    }
    static void check(boolean ok,String msg){if(!ok) throw new IllegalArgumentException(msg);}
    String get(String k){String s=props.getProperty(k,"").trim();check(!s.isEmpty()&&s.length()<180&&!s.matches("(?s).*[|\\r\\n].*"),k);return s;}
    int num(String key,int min,int max){int n=Integer.parseInt(get(key));check(n>=min&&n<=max,key);return n;}
    String from(int i){return i==1?"":props.getProperty(i+".from","1").replace(" ","");}
    String cost(int i){return props.getProperty(i+".cost","").replace(" ","");}
    static Map<String,Integer> cargo(String input){
        Map<String,Integer> m=new LinkedHashMap<>();
        check(input.length()<800,"Груз слишком велик");
        if(!input.isEmpty())for(String part:input.split(",",-1)){
            String[] pair=part.split(":",-1);
            check(pair.length==2&&pair[0].matches("[a-z0-9-]{1,48}"),"Неверный груз");
            int n=Integer.parseInt(pair[1]);
            check(n>0&&n<=1000000&&m.put(pair[0],n)==null,"Неверное количество");
        }
        return m;
    }
    static Properties read(Path path)throws IOException{
        Properties p=new Properties();
        if(Files.exists(path))try(Reader r=Files.newBufferedReader(path)){
            BufferedReader b=new BufferedReader(r);
            b.mark(1); if(b.read()!=0xfeff)b.reset();p.load(b);
        }
        return p;
    }
    static void write(Path path,Properties p)throws IOException{
        Path tmp=path.resolveSibling(path.getFileName()+".tmp");
        try(Writer w=Files.newBufferedWriter(tmp)){p.store(w,null);}
        for(int retry=0;;retry++){
            try{Files.move(tmp,path,ATOMIC_MOVE,REPLACE_EXISTING);break;}
            catch(AccessDeniedException e){if(retry>=18)throw e;
                java.util.concurrent.locks.LockSupport.parkNanos(2_000_000L*(retry+1));}
        }
    }
    interface Task {void run() throws IOException;}
    static void locked(Path dir,Task task)throws IOException {
        try(FileChannel c=FileChannel.open(dir.resolve("orbit.lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE);
            FileLock lock=c.lock()){task.run();}
    }
}
