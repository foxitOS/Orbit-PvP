package orbit;

import arc.Core;
import arc.graphics.*;
import arc.graphics.g2d.Draw;
import arc.input.KeyCode;
import arc.math.Mathf;
import arc.math.geom.Vec3;
import arc.scene.Element;
import arc.scene.event.*;
import arc.util.Align;
import mindustry.content.Planets;
import mindustry.graphics.Pal;
import mindustry.graphics.g3d.*;
import mindustry.type.*;
import mindustry.ui.Fonts;
import static mindustry.Vars.*;

/** Camera and mesh are supplied by Mindustry. No campaign sector data is changed. */
final class Globe extends Element implements PlanetRenderer.PlanetInterfaceRenderer {
    final OrbitUI model;
    final PlanetRenderer view=renderer.planets;
    final PlanetParams params=new PlanetParams();
    final Sector[] assigned;
    final int[] index;
    final Color inactive=new Color(.49f,.56f,.71f,.27f);
    final Color colorTmp=new Color(),dim=new Color(0.01f,0.025f,0.05f,.43f);
    final Vec3 target=new Vec3(),axis=new Vec3();
    Sector hover;
    float lastX,lastY,travel,zoom=.54f;
    boolean follow,started;
    Globe(OrbitUI m){
        model=m;params.planet=m.surface.equals("erekir")?Planets.erekir:Planets.serpulo;
        params.renderer=this;params.drawUi=true;params.zoom=zoom;
        assigned=new Sector[m.regions.length];
        index=new int[params.planet.sectors.size];
        for(int i=1;i<assigned.length;i++){
            int id=m.regions[i].cell;
            assigned[i]=params.planet.sectors.get(id);index[id]=i;
        }
        touchable=Touchable.enabled;
        addListener(new InputListener(){
            public boolean touchDown(InputEvent e,float a,float b,int ptr,KeyCode button){
                travel=0;lastX=a;lastY=b;return true;
            }
            public void touchDragged(InputEvent e,float a,float b,int ptr){
                float dx=a-lastX,dy=b-lastY;
                lastX=a;lastY=b;travel+=Math.abs(dx)+Math.abs(dy);
                if(travel<4)return;
                follow=false;
                Vec3 pos=params.camPos;
                float up=pos.angle(Vec3.Y);
                pos.rotate(params.camUp,dx*.115f*Math.max(.2f,1-Math.abs(90-up)/90));
                axis.set(params.camUp).rotate(params.camDir,90);
                pos.rotate(axis,Mathf.clamp(up+dy*.11f,2,178)-up);
            }
            public void touchUp(InputEvent e,float a,float b,int ptr,KeyCode button){
                if(travel>=6)return;
                hover=params.planet.getSector(view.cam.getPickRay(e.stageX,e.stageY),PlanetRenderer.outlineRad*params.planet.radius);
                if(hover!=null){
                    if(model.picker!=null)model.picker.accept(hover.id);
                    else if(index[hover.id]>0)model.select(index[hover.id]);
                }
            }
            public boolean scrolled(InputEvent e,float a,float b,float sx,float sy){
                zoom=Mathf.clamp(zoom+sy*.09f,.5f,1.65f);return true;
            }
        });
    }
    void focus(int i){
        follow=true;
        if(!started){params.planet.lookAt(assigned[i],params.camPos);started=true;}
    }
    void background(){
        if(!model.live()||assigned.length!=model.regions.length)return;
        if(follow){
            params.planet.lookAt(assigned[model.selected],target).setLength(params.camPos.len());
            params.camPos.slerp(target,Mathf.lerpDelta(0f,1f,.14f));
        }
        params.zoom=Mathf.lerpDelta(params.zoom,zoom,.2f);
        boolean over=Core.scene.getHoverElement()==this&&Core.scene.getDialog()==model.map;
        if(over)requestScroll();
        hover=over?params.planet.getSector(view.cam.getMouseRay(),PlanetRenderer.outlineRad*params.planet.radius):null;
        view.render(params);
    }
    String hint(){
        if(hover==null)return "[lightgray]Потяните для вращения  •  Колесо для масштаба";
        int id=index[hover.id];
        return "[accent]Ячейка "+hover.id+"[]    "+(id==0?(model.picker!=null?"[green]Свободна":"[gray]Неактивна"):model.regions[id].name+"    "+model.regions[id].phase());
    }
    public void renderSectors(mindustry.type.Planet p){
        for(Sector sec:p.sectors){
            int i=index[sec.id];
            if(i==0&&model.picker!=null&&hover==sec){view.drawSelection(sec,Pal.accent,.014f,0);continue;}
            if(i==0){view.fill(sec,dim,-.002f);view.drawSelection(sec,inactive,.002f,-.001f);continue;}
            OrbitUI.Region r=model.regions[i];
            Color tint=r.tone();
            view.fill(sec,colorTmp.set(tint).a(sec==hover?.52f:r.own?.31f:.16f),-.002f);
            view.drawSelection(sec,tint,.013f,0f);
            if(sec==hover||i==model.selected){
                view.drawSelection(sec,Pal.accent,.021f,.003f);
                view.drawBorders(sec,PlanetRenderer.borderColor,1f);
            }
        }
        view.batch.flush(Gl.triangles);
    }
    public void renderOverProjections(mindustry.type.Planet p){
        int to=hover!=null&&index[hover.id]>0?index[hover.id]:model.selected;
        if(to!=model.me&&model.regions[to].can())
            view.drawArcLine(p,assigned[model.me].tile.v,assigned[to].tile.v,Pal.accent,Color.white,.14f,80f,20,.003f);
        if(model.pad>0&&model.pad!=model.me)
            view.drawArcLine(p,assigned[model.me].tile.v,assigned[model.pad].tile.v,Color.sky,Color.clear,.21f,90f,25,.004f);
    }
    public void renderProjections(mindustry.type.Planet p){
        for(int i=1;i<assigned.length;i++){
            int id=i;
            view.drawPlane(assigned[i],()->{
                Draw.reset();
                Fonts.outline.draw(Integer.toString(id),0,4,id==model.me?Pal.accent:Color.white,.58f,true,Align.center);
            });
        }
        Draw.reset();
    }
}
