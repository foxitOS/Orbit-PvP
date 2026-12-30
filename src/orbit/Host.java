package orbit;

import arc.Core;
import mindustry.Vars;
import mindustry.core.Version;
import java.io.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import static java.nio.file.StandardCopyOption.*;
import static orbit.Planet.*;

/** The desktop client owns one session. Only the sector simulations run in child JVMs. */
final class Host {
    final Path engine,mod,folder,stopFile,java;
    final Planet cfg;
    final List<Path> maps;
    final List<Process> children=new ArrayList<>();
    final Consumer<Host> connected;
    final Consumer<String> finished;
    volatile String progress="Подготовка миров…";
    volatile boolean stopping,ready;
    final Thread thread;
    final PortAccess access=new PortAccess();
    Host(Path folder,Planet cfg,List<Path> maps,Consumer<Host> connected,Consumer<String> finished)throws Exception{
        engine=Path.of(Vars.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toAbsolutePath();
        mod=Vars.mods.getMod(Orbit.class).file.file().toPath().toAbsolutePath();
        check(Files.isRegularFile(engine)&&Files.isRegularFile(mod),"Для хостинга нужен настольный клиент и установленный Orbit.jar.");
        Path bin=Path.of(System.getProperty("java.home"),"bin");
        java=Files.exists(bin.resolve("javaw.exe"))?bin.resolve("javaw.exe"):bin.resolve("java");
        check(Files.isRegularFile(java),"Не найдена Java в папке игры.");
        this.folder=folder;this.cfg=cfg;this.maps=maps;
        this.connected=connected;this.finished=finished;stopFile=folder.resolve("stop");
        thread=new Thread(this::manage,"Orbit • "+cfg.id);thread.setDaemon(true);
    }
    void stop(){
        access.close();stopping=true;ready=false;progress="Сохранение и остановка…";
        thread.interrupt();
    }
    void shutdown(){
        stop();
        try{thread.join(12000);}catch(InterruptedException ignored){}
    }
    void manage(){
        String failure=null;
        try{
            Files.createDirectories(folder);
            try(FileChannel c=FileChannel.open(folder.resolve("host.lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE);
                FileLock lock=c.tryLock()){
                check(lock!=null,"Партия уже запущена.");
                try{runSession();}finally{finishSession();}
            }
        }catch(Exception e){
            if(!(e instanceof InterruptedException&&stopping)){
                e.printStackTrace();failure=e.getMessage()==null?e.toString():e.getMessage();
            }
        }
        String error=failure;
        Core.app.post(()->finished.accept(error));
    }
    void runSession()throws Exception{
        Path conf=folder.resolve("planet.properties");
        if(Files.exists(conf))check(read(conf).equals(cfg.props),"Изменились параметры сохранённой партии. Создайте новую.");
        Files.deleteIfExists(stopFile);
        write(folder.resolve("current.properties"),cfg.props);
        for(int i=1;i<=cfg.count;i++){
            Path dir=Files.createDirectories(folder.resolve("s"+i));
            Path source=maps.get(i-1),out=dir.resolve("map.msav");
            if(source!=null&&!Files.exists(out))Files.copy(source,out);
            Files.deleteIfExists(status(i));
            Files.deleteIfExists(dir.resolve("ready"));
        }
        for(int i=1;i<=cfg.count&&!stopping;i++){
            Path dir=folder.resolve("s"+i);
            ProcessBuilder b=new ProcessBuilder(java.toString(),"-Xmx640m","-XX:ActiveProcessorCount=2",
                "-Dfile.encoding=UTF-8","-Dstdout.encoding=UTF-8","-Dstderr.encoding=UTF-8",
                "-Dorbit.clientBuild="+Version.build,"-Dorbit.clientType="+String.valueOf(Version.type),
                "-Dorbit.index="+i,"-Dorbit.parent="+ProcessHandle.current().pid(),"-Dorbit.mod="+mod,
                "--enable-native-access=ALL-UNNAMED","-cp",engine+File.pathSeparator+mod,"orbit.Worker");
            b.directory(dir.toFile()).redirectErrorStream(true).redirectOutput(dir.resolve("orbit.log").toFile());
            children.add(b.start());
            if(i%4==0)Thread.sleep(350);
        }
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(100);
        while(!stopping){
            int running=0;
            for(int i=1;i<=children.size();i++){
                if(!children.get(i-1).isAlive())throw failure(i);
                if(Files.isRegularFile(status(i))&&Files.isRegularFile(folder.resolve("s"+i+"/ready")))running++;
                else if(System.nanoTime()>deadline)throw failure(i);
            }
            if(running==cfg.count&&!ready){
                write(conf,cfg.props);
                ready=true;progress="Работают все секторы • "+running;
                Core.app.post(()->{if(!stopping)connected.accept(this);});
            }else if(!ready)progress="Загружено секторов   "+running+" / "+cfg.count;
            Thread.sleep(250);
        }
    }
    Path status(int i){return folder.resolve(i+".status");}
    IOException failure(int i)throws IOException{
        Path file=folder.resolve("s"+i+"/orbit.log");
        String msg="Сектор "+i+" • "+cfg.get(i+".name");
        if(Files.exists(file)){
            for(String s:Files.readAllLines(file)){
                if(s.contains("BindException"))return new IOException(msg+"\nПорт "+(cfg.port+i-1)+" занят. Остановите прежний сервер или смените первый порт.");
                if(s.contains("Exception:")||s.contains("Error:")){msg+="\n"+s.substring(0,Math.min(180,s.length()));break;}
            }
        }
        return new IOException(msg+"\nЖурнал: "+file);
    }
    void finishSession()throws Exception{
        access.close();ready=false;Thread.interrupted();
        if(children.isEmpty())return;
        Files.writeString(stopFile,"stop");
        long timeout=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
        for(Process child:children)while(child.isAlive()&&System.nanoTime()<timeout){
            try{child.waitFor(250,TimeUnit.MILLISECONDS);}catch(InterruptedException ignored){}
        }
        for(Process child:children)if(child.isAlive())throw new IOException("Сохранение длится дольше обычного. Проверьте журналы в "+folder);
    }
}

