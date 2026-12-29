package com.ella.ai

internal data class DoorSpec(
    val name:String="Door",val width:Float=0.9f,val height:Float=2.1f,val thickness:Float=0.045f,
    val frameWidth:Float=0.075f,val frameDepth:Float=0.11f,val casingWidth:Float=0.055f,
    val panelCount:Int=2,val style:String="raised",val handleSide:String="right",
    val hingeCount:Int=3,val hasGlass:Boolean=false,val woodMaterial:String="wood",val hardwareMaterial:String="metal"
)
internal data class DoorPart(val name:String,val mesh:MeshData,val x:Float,val y:Float,val z:Float,val material:String)
internal object DoorAssemblyFactory {
    fun create(spec:DoorSpec):List<DoorPart>{
        require(listOf(spec.width,spec.height,spec.thickness,spec.frameWidth,spec.frameDepth,spec.casingWidth).all{it.isFinite()})
        require(spec.width in 0.5f..1.5f&&spec.height in 1.7f..3.0f&&spec.thickness in 0.025f..0.12f)
        require(spec.frameWidth in 0.04f..0.18f&&spec.frameDepth in 0.05f..0.2f&&spec.casingWidth in 0.025f..0.12f)
        require(spec.panelCount in 1..4&&spec.hingeCount in 2..5)
        require(spec.style.lowercase() in setOf("raised","flat","glass"))
        require(spec.handleSide.lowercase() in setOf("left","right"))
        val w=spec.width;val h=spec.height;val t=spec.thickness;val fw=spec.frameWidth;val fd=spec.frameDepth;val cw=spec.casingWidth
        val wood=spec.woodMaterial.ifBlank{"wood"};val metal=spec.hardwareMaterial.ifBlank{"metal"}
        val parts=mutableListOf<DoorPart>()
        fun box(name:String,width:Float,height:Float,depth:Float,x:Float,y:Float,z:Float,material:String,bevel:Float=0.004f){
            val mesh=ProceduralMeshFactory.roundedBox(name,width.coerceAtLeast(0.008f),height.coerceAtLeast(0.008f),depth.coerceAtLeast(0.008f),bevel.coerceAtMost(minOf(width,height,depth)*0.2f),2)
            parts.add(DoorPart(name,mesh,x,y,z,material))
        }
        fun ellipsoid(name:String,rx:Float,ry:Float,rz:Float,x:Float,y:Float,z:Float,material:String){
            parts.add(DoorPart(name,ProceduralMeshFactory.ellipsoid(name,rx,ry,rz,16,10),x,y,z,material))
        }
        box("Door leaf",w,h,t,0f,h/2f,0f,wood,0.012f)
        box("Frame left jamb",fw,h+fw,fd,-w/2f-fw/2f,h/2f,0f,wood,0.006f)
        box("Frame right jamb",fw,h+fw,fd,w/2f+fw/2f,h/2f,0f,wood,0.006f)
        box("Frame header",w+2f*fw,fw,fd,0f,h+fw/2f,0f,wood,0.006f)
        val casingZ=fd/2f+0.012f
        for(side in listOf(-1f,1f)) {
            val face=if(side<0f)"front" else "back";val z=side*casingZ
            box("Casing "+face+" left",cw,h+2f*fw+cw,cw*0.32f,-w/2f-fw-cw/2f,h/2f,z,wood,0.005f)
            box("Casing "+face+" right",cw,h+2f*fw+cw,cw*0.32f,w/2f+fw+cw/2f,h/2f,z,wood,0.005f)
            box("Casing "+face+" top",w+2f*fw+2f*cw,cw,cw*0.32f,0f,h+fw+cw/2f,z,wood,0.005f)
        }
        val margin=w*0.105f;val panelWidth=w-2f*margin;val gap=h*0.035f
        val panelHeight=(h-2f*margin-gap*(spec.panelCount-1))/spec.panelCount
        val rail=minOf(w*0.055f,panelHeight*0.12f).coerceAtLeast(0.025f)
        for(row in 0 until spec.panelCount){
            val cy=margin+panelHeight/2f+row*(panelHeight+gap);val rowLabel=(row+1).toString()
            for(side in listOf(-1f,1f)){
                val face=if(side<0f)"front" else "back";val z=side*(t/2f+0.009f)
                if(spec.style=="flat"&&!spec.hasGlass) {
                    box("Panel "+rowLabel+" "+face,panelWidth,panelHeight,0.014f,0f,cy,z,wood,0.006f)
                } else {
                    val faceMaterial=if(spec.hasGlass||spec.style=="glass")"glass" else wood
                    box("Panel "+rowLabel+" "+face+" top rail",panelWidth,rail,0.022f,0f,cy+panelHeight/2f-rail/2f,z,wood,0.003f)
                    box("Panel "+rowLabel+" "+face+" bottom rail",panelWidth,rail,0.022f,0f,cy-panelHeight/2f+rail/2f,z,wood,0.003f)
                    box("Panel "+rowLabel+" "+face+" left stile",rail,panelHeight-2f*rail,0.022f,-panelWidth/2f+rail/2f,cy,z,wood,0.003f)
                    box("Panel "+rowLabel+" "+face+" right stile",rail,panelHeight-2f*rail,0.022f,panelWidth/2f-rail/2f,cy,z,wood,0.003f)
                    box("Panel "+rowLabel+" "+face+" inset",panelWidth-2f*rail,panelHeight-2f*rail,0.012f,0f,cy,z+side*0.004f,faceMaterial,0.004f)
                }
            }
        }
        val handleSign=if(spec.handleSide=="right")1f else -1f
        val handleX=handleSign*(w/2f-w*0.13f);val handleY=(h*0.47f).coerceIn(0.85f,1.15f)
        for(side in listOf(-1f,1f)){
            val face=if(side<0f)"front" else "back";val z=side*(t/2f+0.025f)
            box("Handle "+face+" escutcheon",0.07f,0.22f,0.014f,handleX,handleY,z,metal,0.012f)
            val leverX=handleX-handleSign*0.085f
            box("Handle "+face+" lever",0.19f,0.026f,0.026f,leverX,handleY+0.045f,z+side*0.018f,metal,0.012f)
            ellipsoid("Handle "+face+" tip",0.022f,0.022f,0.022f,leverX-handleSign*0.085f,handleY+0.045f,z+side*0.018f,metal)
            box("Lock "+face+" plate",0.045f,0.09f,0.012f,handleX,handleY-0.15f,z,metal,0.008f)
            ellipsoid("Lock cylinder "+face,0.012f,0.012f,0.012f,handleX,handleY-0.15f,z+side*0.009f,metal)
        }
        for(hinge in 0 until spec.hingeCount){
            val y=0.16f*h+(h*0.68f)*(hinge.toFloat()/(spec.hingeCount-1).coerceAtLeast(1))
            val label=(hinge+1).toString()
            box("Hinge "+label+" barrel",0.028f,0.13f,0.028f,-w/2f-0.006f,y,0f,metal,0.008f)
            for(side in listOf(-1f,1f)){
                val face=if(side<0f)"front" else "back";val z=side*(t/2f+0.012f)
                box("Hinge "+label+" "+face+" leaf",0.075f,0.13f,0.012f,-w/2f+0.025f,y,z,metal,0.003f)
            }
        }
        require(parts.size<=128){"Door assembly exceeds the component limit"}
        parts.forEach{part->require(part.mesh.validate().isEmpty()){"Generated invalid door component: "+part.name}}
        return parts
    }
}
