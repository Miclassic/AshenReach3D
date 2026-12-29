package com.ella.ai
import kotlin.math.*
internal enum class MeshComponentMode { VERTEX, EDGE, FACE }
internal data class MeshComponentHit(val mode:MeshComponentMode,val elementIndex:Int,val vertexIndices:List<Int>,val depth:Float,val distancePixels:Float)
/** CPU viewport component picking, matching the native renderer's object rotation order. */
internal object MeshComponentPicker {
 data class ScreenPoint(val x:Float,val y:Float,val depth:Float)
 private data class V(val x:Float,val y:Float,val z:Float)
 fun projectVertex(mesh:MeshData,index:Int,t:GizmoTransform,c:GizmoCamera,w:Int,h:Int):ScreenPoint? {
  if(index !in 0 until mesh.vertexCount||w<=0||h<=0)return null
  val i=index*3;return project(world(V(mesh.positions[i],mesh.positions[i+1],mesh.positions[i+2]),t),c,w,h)
 }
 fun pick(mesh:MeshData,t:GizmoTransform,c:GizmoCamera,w:Int,h:Int,sx:Float,sy:Float,mode:MeshComponentMode,tol:Float):MeshComponentHit? {
  if(mesh.positions.isEmpty()||mesh.positions.size%3!=0||mesh.indices.isEmpty()||mesh.indices.size%3!=0||mesh.positions.any{!it.isFinite()}||mesh.indices.any{it !in 0 until mesh.vertexCount}||w<=0||h<=0||!sx.isFinite()||!sy.isFinite()||tol<=0f)return null
  val p=(0 until mesh.vertexCount).map{projectVertex(mesh,it,t,c,w,h)}
  if(mode==MeshComponentMode.VERTEX){
   var best:MeshComponentHit?=null
   p.forEachIndexed{i,q->if(q!=null){val d=hypot(q.x-sx,q.y-sy);if(d<=tol&&(best==null||q.depth<best!!.depth))best=MeshComponentHit(mode,i,listOf(i),q.depth,d)}}
   return best
  }
  if(mode==MeshComponentMode.EDGE){
   val edges=linkedMapOf<Long,Pair<Int,Int>>()
   for(i in mesh.indices.indices step 3)for(j in 0..2){val a=mesh.indices[i+j];val b=mesh.indices[i+(j+1)%3];val lo=minOf(a,b);val hi=maxOf(a,b);edges[(lo.toLong() shl 32) or (hi.toLong() and 0xffffffffL)]=lo to hi}
   var best:MeshComponentHit?=null
   edges.values.forEach{(a,b)->val x=p[a];val y=p[b];if(x!=null&&y!=null){val vx=y.x-x.x;val vy=y.y-x.y;val l=vx*vx+vy*vy;val u=if(l<1e-8f)0f else (((sx-x.x)*vx+(sy-x.y)*vy)/l).coerceIn(0f,1f);val d=hypot(sx-x.x-vx*u,sy-x.y-vy*u);val z=x.depth+(y.depth-x.depth)*u;if(d<=tol&&(best==null||z<best!!.depth))best=MeshComponentHit(mode,-1,listOf(a,b),z,d)}}
   return best
  }
  var best:MeshComponentHit?=null
  for(i in mesh.indices.indices step 3){val ids=listOf(mesh.indices[i],mesh.indices[i+1],mesh.indices[i+2]);val a=p[ids[0]]?:continue;val b=p[ids[1]]?:continue;val d=p[ids[2]]?:continue
   val den=(b.y-d.y)*(a.x-d.x)+(d.x-b.x)*(a.y-d.y);if(abs(den)<1e-6f)continue
   val u=((b.y-d.y)*(sx-d.x)+(d.x-b.x)*(sy-d.y))/den;val v=((d.y-a.y)*(sx-d.x)+(a.x-d.x)*(sy-d.y))/den;val z=1f-u-v
   if(u>=-0.015f&&v>=-0.015f&&z>=-0.015f){val depth=u*a.depth+v*b.depth+z*d.depth;if(best==null||depth<best!!.depth)best=MeshComponentHit(mode,i/3,ids,depth,0f)}
  };return best
 }
 fun screenDeltaToLocal(dx:Float,dy:Float,depth:Float,c:GizmoCamera,t:GizmoTransform,w:Int,h:Int):List<Float>{
  if(w<=0||h<=0||!depth.isFinite()||depth<=0f||abs(t.scale)<1e-6f)return listOf(0f,0f,0f)
  val f=2f*depth/(1.55f*h);val r=V(cos(c.yaw),0f,-sin(c.yaw));val d=V(sin(c.yaw)*sin(c.pitch),-cos(c.pitch),cos(c.yaw)*sin(c.pitch))
  val x=(r.x*dx+d.x*dy)*f;val y=(r.y*dx+d.y*dy)*f;val z=(r.z*dx+d.z*dy)*f
  val rz=t.rotationZ;val x1=x*cos(rz)+y*sin(rz);val y1=-x*sin(rz)+y*cos(rz)
  val ry=t.rotationY;val x2=x1*cos(ry)-z*sin(ry);val z2=x1*sin(ry)+z*cos(ry)
  val rx=t.rotationX;val y2=y1*cos(rx)+z2*sin(rx);val z3=-y1*sin(rx)+z2*cos(rx)
  return listOf(x2/t.scale,y2/t.scale,z3/t.scale)
 }
 private fun world(p:V,t:GizmoTransform):V{val x=p.x*t.scale;val y=p.y*t.scale;val z=p.z*t.scale;val cx=cos(t.rotationX);val sx=sin(t.rotationX);val y1=y*cx-z*sx;val z1=y*sx+z*cx;val cy=cos(t.rotationY);val sy=sin(t.rotationY);val x2=x*cy+z1*sy;val z2=-x*sy+z1*cy;val cz=cos(t.rotationZ);val sz=sin(t.rotationZ);return V(x2*cz-y1*sz+t.x,x2*sz+y1*cz+t.y,z2+t.z)}
 private fun project(p:V,c:GizmoCamera,w:Int,h:Int):ScreenPoint?{val x=p.x-c.x;val y=p.y-c.y;val z=p.z-c.z;val cy=cos(c.yaw);val sy=sin(c.yaw);val cp=cos(c.pitch);val sp=sin(c.pitch);val rx=x*cy-z*sy;val rz=x*sy+z*cy;val ry=y*cp-rz*sp;val depth=4.2f/c.zoom-(y*sp+rz*cp);if(!depth.isFinite()||depth<=0.12f)return null;val aspect=w.toFloat()/h;return ScreenPoint((rx*1.55f/(depth*aspect)+1f)*w*0.5f,(-ry*1.55f/depth+1f)*h*0.5f,depth)}
}


/** Non-interactive overlay that outlines the currently selected mesh component. */
internal class MeshComponentOverlayView(
 context: android.content.Context,
 private val state:()->Triple<MeshData,GizmoTransform,GizmoCamera>?,
 private val selection:()->MeshComponentHit?
): android.view.View(context) {
 private val stroke=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply{color=0xffffc857.toInt();style=android.graphics.Paint.Style.STROKE;strokeWidth=resources.displayMetrics.density*2.2f;strokeCap=android.graphics.Paint.Cap.ROUND}
 private val fill=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply{color=0x55ffc857;style=android.graphics.Paint.Style.FILL}
 private val point=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply{color=0xffffd66b.toInt();style=android.graphics.Paint.Style.FILL}
 init{isClickable=false;isFocusable=false}
 override fun onDraw(canvas:android.graphics.Canvas){
  super.onDraw(canvas);val hit=selection()?:return;val data=state()?:return
  val points=hit.vertexIndices.map{MeshComponentPicker.projectVertex(data.first,it,data.second,data.third,width,height)?:return}
  if(hit.mode==MeshComponentMode.FACE&&points.size==3){
   val path=android.graphics.Path().apply{moveTo(points[0].x,points[0].y);lineTo(points[1].x,points[1].y);lineTo(points[2].x,points[2].y);close()}
   canvas.drawPath(path,fill);canvas.drawPath(path,stroke)
  }else if(hit.mode==MeshComponentMode.EDGE&&points.size==2){
   canvas.drawLine(points[0].x,points[0].y,points[1].x,points[1].y,stroke);points.forEach{canvas.drawCircle(it.x,it.y,resources.displayMetrics.density*3.5f,point)}
  }else points.forEach{canvas.drawCircle(it.x,it.y,resources.displayMetrics.density*6f,fill);canvas.drawCircle(it.x,it.y,resources.displayMetrics.density*4f,point)}
 }
}
