package orbit;

import mindustry.content.Planets;
import mindustry.type.*;
import java.util.*;

final class Cells {
    static Planetary layout(Planet cfg){
        boolean hot=cfg.props.getProperty("surface","serpulo").equals("erekir");
        var p=hot?Planets.erekir:Planets.serpulo;
        int[] ids=new int[cfg.count+1];
        Arrays.fill(ids,-1);
        Set<Integer> taken=new HashSet<>();
        for(int i=1;i<ids.length;i++){
            String value=cfg.props.getProperty(i+".cell","").trim();
            if(value.isEmpty()||value.equals("auto"))continue;
            int id=Integer.parseInt(value);
            Planet.check(id>=0&&id<p.sectors.size&&taken.add(id),"Недоступная или повторная ячейка "+id);
            ids[i]=id;
        }
        // Grow a compact patch, preferring sites that touch as many launch sources as possible.
        for(int i=1;i<ids.length;i++)if(ids[i]<0){
            int best=-1;float score=-Float.MAX_VALUE;
            Sector anchor=p.sectors.get(i==1?p.startSector:ids[1]);
            for(Sector s:p.sectors){
                if(taken.contains(s.id))continue;
                float rank=-s.tile.v.dst2(anchor.tile.v);
                if(i>1)for(String src:cfg.from(i).split(",")){
                    int k=ids[Integer.parseInt(src)];
                    if(k>=0&&s.isNear(p.sectors.get(k)))rank+=10;
                }
                if(rank>score){best=s.id;score=rank;}
            }
            ids[i]=best;taken.add(best);
        }
        return new Planetary(hot?"erekir":"serpulo",ids);
    }
    record Planetary(String skin,int[] ids){}
}
