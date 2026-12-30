package orbit;

import java.io.*;
import java.net.*;
import java.nio.*;
import java.nio.channels.*;
import java.util.ArrayDeque;
import java.util.function.IntUnaryOperator;

/**
 * One invited Steam peer, one Orbit sector at a time. Only the host can
 * resolve sector numbers to its own running workers. Both ends are loopback.
 * ArcNet registration, discovery and game packets travel unchanged.
 */
final class SectorLink implements AutoCloseable {
    interface Sender {void send(ByteBuffer data,boolean reliable)throws Exception;}
    static final int OPEN=1, READY=2, START=3, TCP=4, UDP=5, END=6;
    static final int MAX=32768, HEADER=8;
    static final short MAGIC=(short)0x4f33;
    static final InetAddress LOOP=address(1);
    static InetAddress address(int last){
        try{return InetAddress.getByAddress(new byte[]{127,0,0,(byte)last});}
        catch(UnknownHostException e){throw new AssertionError(e);}
    }
    final Sender sender;
    final IntUnaryOperator sectorPort; // null on guest
    final ByteBuffer frame=ByteBuffer.allocateDirect(MAX+HEADER);
    final ArrayDeque<ByteBuffer> pending=new ArrayDeque<>();
    ServerSocketChannel listener;
    SocketChannel tcp;
    DatagramChannel udp;
    SocketAddress recipient;
    int epoch,sector,port,queued;
    long expiry=System.nanoTime()+30_000_000_000L;
    boolean ready,started,ended;
    SectorLink(Sender s,IntUnaryOperator resolve){sender=s;sectorPort=resolve;}
    boolean guest(){return sectorPort==null;}
    void check(boolean allowed)throws IOException{
        if(!allowed)throw new IOException("Некорректный переход Orbit");
    }
    void header(int type){
        frame.clear().putShort(MAGIC).put((byte)type).put((byte)sector).putInt(epoch);
    }
    void control(int type)throws Exception{header(type);sender.send(frame.flip(),true);}
    void request(int next)throws Exception{
        check(guest()&&next>=1&&next<=32&&(epoch!=0||next==1));
        reset();
        epoch++;sector=next;
        listener=ServerSocketChannel.open(StandardProtocolFamily.INET);
        listener.configureBlocking(false);
        listener.bind(new InetSocketAddress(LOOP,0),1);
        port=((InetSocketAddress)listener.getLocalAddress()).getPort();
        udp=DatagramChannel.open(StandardProtocolFamily.INET);
        udp.configureBlocking(false);udp.bind(new InetSocketAddress(LOOP,port));
        control(OPEN);
    }
    void receive(ByteBuffer msg)throws Exception{
        check(msg.remaining()>=HEADER&&msg.remaining()<=MAX+HEADER&&msg.getShort()==MAGIC);
        int type=msg.get()&255, dest=msg.get()&255, seq=msg.getInt();
        if(seq<epoch)return; // late datagrams after a hop
        if(type==OPEN){
            check(!guest()&&!msg.hasRemaining()&&seq==epoch+1&&dest>=1&&dest<=32&&(epoch>0||dest==1));
            int target=sectorPort.applyAsInt(dest);
            check(target>=1024&&target<=65535);
            reset();epoch=seq;sector=dest;port=target;
            udp=DatagramChannel.open(StandardProtocolFamily.INET);
            udp.configureBlocking(false);udp.bind(new InetSocketAddress(LOOP,0));
            udp.connect(new InetSocketAddress(LOOP,port));
            ready=true;control(READY);
            return;
        }
        check(epoch>0&&seq==epoch&&dest==sector);
        if(type==READY){check(guest()&&!ready&&!msg.hasRemaining());ready=true;return;}
        if(type==END){ended=true;return;}
        check(ready);
        if(type==START){
            check(!guest()&&!started&&!msg.hasRemaining()&&sectorPort.applyAsInt(dest)==port);
            tcp=SocketChannel.open(StandardProtocolFamily.INET);
            tcp.configureBlocking(false);tcp.socket().setTcpNoDelay(true);
            tcp.bind(new InetSocketAddress(LOOP,0));tcp.connect(new InetSocketAddress(LOOP,port));
            started=true;return;
        }
        if(type==UDP){
            if(guest()){if(recipient!=null)udp.send(msg,recipient);}
            else udp.write(msg);
            return;
        }
        check(type==TCP&&tcp!=null&&msg.hasRemaining());
        if(tcp.isConnected()&&pending.isEmpty())tcp.write(msg);
        if(msg.hasRemaining()){
            check(queued+msg.remaining()<=1024*1024&&pending.size()<256);
            queued+=msg.remaining();
            pending.add(ByteBuffer.allocate(msg.remaining()).put(msg).flip());
        }
    }
    void pump()throws Exception{
        if(ended)return;
        if(expiry!=0 && System.nanoTime()>expiry)throw new IOException("Истекло время входа в сектор");
        if(!ready)return;
        if(listener!=null){
            tcp=listener.accept();
            if(tcp!=null){
                tcp.configureBlocking(false);tcp.socket().setTcpNoDelay(true);
                listener.close();listener=null;recipient=null;
                started=true;control(START);
            }
        }
        if(tcp!=null&&(tcp.isConnected()||tcp.finishConnect())){
            expiry=0;
            while(!pending.isEmpty()){
                ByteBuffer b=pending.peek();queued-=tcp.write(b);
                if(b.hasRemaining())break;
                pending.remove();
            }
            for(int i=0;i<8;i++){
                header(TCP);int len=tcp.read(frame);
                if(len<0){control(END);ended=true;return;}
                if(len==0)break;
                sender.send(frame.flip(),true);
            }
        }
        for(int i=0;i<48;i++){
            header(UDP);
            SocketAddress src=udp.receive(frame);
            if(src==null)break;
            if(guest()){
                if(!((InetSocketAddress)src).getAddress().isLoopbackAddress())continue;
                if(started&&recipient!=null&&!recipient.equals(src))continue;
                recipient=src;
            }
            // Discovery and large packets should not depend on unreliable fragmentation.
            sender.send(frame.flip(),!started||frame.remaining()>1150);
        }
    }
    void reset(){
        close();pending.clear();queued=0;recipient=null;ready=started=ended=false;
        expiry=System.nanoTime()+30_000_000_000L;
    }
    public void close(){
        for(Channel ch:new Channel[]{listener,tcp,udp})if(ch!=null)try{ch.close();}catch(IOException ignored){}
        tcp=null;listener=null;udp=null;
    }
}
