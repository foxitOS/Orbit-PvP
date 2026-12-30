package orbit;
import java.io.*;
import java.net.*;
import java.nio.*;
import java.util.*;

/** Drive the production sector transport over two local message queues. */
final class LinkCheck {
    static final Queue<byte[]> client=new ArrayDeque<>(),host=new ArrayDeque<>();
    static byte[] bytes(ByteBuffer b){byte[] a=new byte[b.remaining()];b.get(a);return a;}
    static void deliver(Queue<byte[]> queue,SectorLink link)throws Exception{
        while(!queue.isEmpty())link.receive(ByteBuffer.wrap(queue.remove()));
        link.pump();
    }
    static void tick(SectorLink a,SectorLink b)throws Exception{
        deliver(client,a);deliver(host,b);Thread.sleep(3);
    }
    static void test()throws Exception{
        try(ServerSocket s1=new ServerSocket(0,1,SectorLink.LOOP);ServerSocket s2=new ServerSocket(0,1,SectorLink.LOOP);
            SectorLink a=new SectorLink((data,r)->host.add(bytes(data)),null);
            SectorLink b=new SectorLink((data,r)->client.add(bytes(data)),n->n==1?s1.getLocalPort():n==2?s2.getLocalPort():-1)){
            for(int index:new int[]{1,2,1}){
                ServerSocket s=index==1?s1:s2;
                s.setSoTimeout(2000);
                try(DatagramSocket ds=new DatagramSocket(s.getLocalPort(),SectorLink.LOOP);
                    DatagramSocket guest=new DatagramSocket(0,SectorLink.LOOP)){
                    a.request(index);
                    for(int i=0;i<5;i++)tick(a,b);
                    if(!a.ready||!b.ready)throw new AssertionError();
                    ds.setSoTimeout(2000);guest.setSoTimeout(2000);
                    try(Socket user=new Socket(SectorLink.LOOP,a.port)){
                        for(int i=0;i<5;i++)tick(a,b);
                        try(Socket game=s.accept()){
                            game.setSoTimeout(2000);user.setSoTimeout(2000);
                            byte[] bulk=new byte[96000];new Random(63).nextBytes(bulk);
                            for(int off=0;off<bulk.length;off+=12000){
                                user.getOutputStream().write(bulk,off,12000);
                                game.getOutputStream().write(bulk,off,12000);
                                for(int i=0;i<5;i++)tick(a,b);
                                byte[] wanted=Arrays.copyOfRange(bulk,off,off+12000);
                                if(!Arrays.equals(wanted,game.getInputStream().readNBytes(12000))||!Arrays.equals(wanted,user.getInputStream().readNBytes(12000)))throw new AssertionError();
                            }
                            byte[] body={1,0,9,47};
                            guest.send(new DatagramPacket(body,4,SectorLink.LOOP,a.port));
                            for(int i=0;i<4;i++)tick(a,b);
                            DatagramPacket got=new DatagramPacket(new byte[4],4);
                            ds.receive(got);if(!Arrays.equals(got.getData(),body))throw new AssertionError();
                            ds.send(got);for(int i=0;i<4;i++)tick(a,b);guest.receive(got);
                            if(!Arrays.equals(got.getData(),body))throw new AssertionError();
                            if(a.epoch>1){
                                a.receive(ByteBuffer.allocate(9).putShort(SectorLink.MAGIC).put((byte)4).put((byte)1).putInt(a.epoch-1).put((byte)99).flip());
                                if(user.getInputStream().available()!=0)throw new AssertionError();
                            }
                            System.out.println("OK hop "+a.epoch+" sector "+index+" TCP 96k each way, UDP echo");
                        }
                    }
                }
            }
            a.request(3);
            try{deliver(host,b);throw new AssertionError();}catch(IOException denied){System.out.println("Unhosted sector refused");}
        }
    }
}
