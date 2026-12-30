package orbit;

import static orbit.Planet.check;

/** Piecewise linear cut in tile coordinates. u is the monotone axis. */
final class Front {
    final boolean alongX;
    final float[] u,v;
    final int sign;
    Front(String spec,int w,int h,float ax,float ay,float bx,float by){
        if(spec.equals("auto")){
            float dx=bx-ax,dy=by-ay,mx=(ax+bx)/2,my=(ay+by)/2;
            alongX=Math.abs(dx)<Math.abs(dy);
            float slope=alongX?-dx/dy:-dy/dx;
            float b=alongX?my-slope*mx:mx-slope*my;
            u=new float[]{-1,alongX?w:h};v=new float[]{b-slope,b+slope*u[1]};
        }else{
            alongX=spec.startsWith("x:");
            check(alongX||spec.startsWith("y:"),"border: x: или y:");
            String[] chunks=spec.substring(2).trim().split("\\s+");
            check(chunks.length>=2&&chunks.length<=96,"Число точек");
            u=new float[chunks.length];v=new float[u.length];
            for(int i=0;i<u.length;i++){
                String[] a=chunks[i].split(",");
                check(a.length==2,"Точка "+chunks[i]);
                u[i]=Integer.parseInt(a[alongX?0:1]);v[i]=Integer.parseInt(a[alongX?1:0]);
                check(i==0||u[i]>u[i-1],"Точки должны идти по возрастанию");
                check(v[i]>=0&&v[i]<=(alongX?h:w),"Выход за край карты");
            }
            check(u[0]==0&&u[u.length-1]==(alongX?w:h),"Начало и конец линии должны лежать на краях");
        }
        sign=raw(ax,ay)<0?-1:1;
        check(distance(0,ax,ay)>0&&distance(1,bx,by)>0,"Граница должна разделять ядра");
    }
    float at(float p){
        int i=1;
        while(i<u.length-1&&u[i]<p)i++;
        return v[i-1]+(v[i]-v[i-1])*(p-u[i-1])/(u[i]-u[i-1]);
    }
    float raw(float x,float y){return alongX?y-at(x):x-at(y);}
    float distance(int side,float x,float y){return raw(x,y)*(side==0?sign:-sign);}
    boolean fits(int side,int x,int y,int size){
        int offset=-(size-1)/2;
        for(int i=0;i<size;i++)for(int j=0;j<size;j++)
            if(distance(side,x+offset+i,y+offset+j)<=0)return false;
        return true;
    }
}
