package com.ella.ai

import android.graphics.Bitmap
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

internal data class GltfSceneObject(
    val name:String,val mesh:MeshData,val x:Float,val y:Float,val z:Float,
    val rotationX:Float,val rotationY:Float,val rotationZ:Float,val scale:Float,
    val materialName:String="gray",
    val textureWidth:Int=0,val textureHeight:Int=0,val textureRgba:ByteArray=ByteArray(0)
)

/** Minimal glTF 2.0 binary exporter: indexed geometry, normals, UVs, materials and scene transforms. */
internal object GlbExporter {
    private data class View(val offset:Int,val length:Int,val target:Int?)
    fun primitiveMesh(type:Int,name:String):MeshData = when(type) {
        0 -> ProceduralMeshFactory.roundedBox(name,2f,2f,2f,0f,1)
        1 -> ProceduralMeshFactory.ellipsoid(name,1f,1f,1f,24,16)
        2 -> ProceduralMeshFactory.lathe(name,listOf(1f to -1f,1f to 1f),32)
        3 -> ProceduralMeshFactory.roundedBox(name,2f,0.02f,2f,0f,1)
        else -> throw IllegalArgumentException("Unsupported primitive type: $type")
    }

    fun export(objects:List<GltfSceneObject>):ByteArray {
        require(objects.isNotEmpty()){"Scene is empty"}
        require(objects.size<=256){"Scene exceeds export limit"}
        val bin=ByteArrayOutputStream();val views=JSONArray();val accessors=JSONArray()
        val materials=JSONArray();val meshes=JSONArray();val nodes=JSONArray();val sceneNodes=JSONArray()
        val images=JSONArray();val textures=JSONArray();val samplers=JSONArray()
        fun addView(bytes:ByteArray,target:Int?):Int {
            while(bin.size()%4!=0)bin.write(0)
            val offset=bin.size();bin.write(bytes)
            val view=JSONObject().put("buffer",0).put("byteOffset",offset).put("byteLength",bytes.size)
            target?.let{view.put("target",it)}
            views.put(view)
            return views.length()-1
        }
        fun addFloats(values:List<Float>,type:String,count:Int,min:JSONArray?=null,max:JSONArray?=null):Int {
            val b=ByteBuffer.allocate(values.size*4).order(ByteOrder.LITTLE_ENDIAN);values.forEach{b.putFloat(it)}
            val view=addView(b.array(),34962)
            val a=JSONObject().put("bufferView",view).put("componentType",5126).put("count",count).put("type",type)
            if(min!=null)a.put("min",min);if(max!=null)a.put("max",max)
            accessors.put(a);return accessors.length()-1
        }
        fun addIndices(values:List<Int>):Int {
            val b=ByteBuffer.allocate(values.size*4).order(ByteOrder.LITTLE_ENDIAN);values.forEach{b.putInt(it)}
            val view=addView(b.array(),34963)
            accessors.put(JSONObject().put("bufferView",view).put("componentType",5125).put("count",values.size).put("type","SCALAR"))
            return accessors.length()-1
        }
        objects.forEachIndexed{index,obj->
            val maxSlot=maxOf(obj.mesh.triangleMaterialSlots.maxOrNull()?:0,obj.mesh.submeshes.maxOfOrNull{it.materialSlot}?:0)
            val errors=obj.mesh.validate(maxOf(1,maxSlot+1))
            require(errors.isEmpty()){"Invalid mesh "+obj.name+": "+errors.joinToString("; ")}
            val mesh=obj.mesh;val vc=mesh.vertexCount
            val normals=if(mesh.normals.size==mesh.positions.size)mesh.normals else ProceduralMeshFactory.withComputedNormals(mesh,true).normals
            val uvs=if(mesh.uvs.size==vc*2)mesh.uvs else List(vc*2){0f}
            val min=JSONArray();val max=JSONArray()
            for(axis in 0..2){val values=mesh.positions.filterIndexed{i,_->i%3==axis};min.put(values.minOrNull()?:0f);max.put(values.maxOrNull()?:0f)}
            val pos=addFloats(mesh.positions,"VEC3",vc,min,max)
            val nor=addFloats(normals,"VEC3",vc)
            val uv=addFloats(uvs,"VEC2",vc)
            var textureIndex:Int?=null
            if(obj.textureWidth>0&&obj.textureHeight>0&&obj.textureRgba.size==obj.textureWidth*obj.textureHeight*4){
                val bitmap=Bitmap.createBitmap(obj.textureWidth,obj.textureHeight,Bitmap.Config.ARGB_8888)
                try{
                    val pixels=IntArray(obj.textureWidth*obj.textureHeight)
                    for(i in pixels.indices){val o=i*4;val r=obj.textureRgba[o].toInt()and 255;val gr=obj.textureRgba[o+1].toInt()and 255;val b=obj.textureRgba[o+2].toInt()and 255;val a=obj.textureRgba[o+3].toInt()and 255;pixels[i]=(a shl 24)or(r shl 16)or(gr shl 8)or b}
                    bitmap.setPixels(pixels,0,obj.textureWidth,0,0,obj.textureWidth,obj.textureHeight)
                    val png=ByteArrayOutputStream().use{stream->check(bitmap.compress(Bitmap.CompressFormat.PNG,100,stream));stream.toByteArray()}
                    val imageView=addView(png,null);val imageIndex=images.length()
                    images.put(JSONObject().put("name",obj.name+"_texture").put("bufferView",imageView).put("mimeType","image/png"))
                    if(samplers.length()==0)samplers.put(JSONObject().put("magFilter",9729).put("minFilter",9987).put("wrapS",10497).put("wrapT",10497))
                    textureIndex=textures.length();textures.put(JSONObject().put("sampler",0).put("source",imageIndex))
                }finally{bitmap.recycle()}
            }
            fun addMaterial(name:String,texture:Int?):Int{
                val pbr=JSONObject().put("baseColorFactor",JSONArray(colorFor(name).toList())).put("metallicFactor",0.05).put("roughnessFactor",0.72)
                if(texture!=null)pbr.put("baseColorTexture",JSONObject().put("index",texture))
                val index=materials.length();materials.put(JSONObject().put("name",name).put("pbrMetallicRoughness",pbr));return index
            }
            val groups:List<Pair<Int,List<Int>>> = when{
                mesh.submeshes.isNotEmpty()->mesh.submeshes.map{sub->sub.materialSlot to mesh.indices.subList(sub.firstIndex,sub.firstIndex+sub.indexCount)}
                mesh.triangleMaterialSlots.size==mesh.triangleCount->mesh.triangleMaterialSlots.withIndex().groupBy{it.value}.toSortedMap().map{(slot,tris)->slot to tris.flatMap{t->mesh.indices.subList(t.index*3,t.index*3+3)}}
                else->listOf(0 to mesh.indices)
            }
            val primitives=JSONArray()
            groups.forEach{(slot,partIndices)->
                val ind=addIndices(partIndices)
                val mat=addMaterial(if(slot==0)obj.materialName else "gray",if(slot==0)textureIndex else null)
                primitives.put(JSONObject().put("attributes",JSONObject().put("POSITION",pos).put("NORMAL",nor).put("TEXCOORD_0",uv))
                    .put("indices",ind).put("material",mat).put("mode",4))
            }
            meshes.put(JSONObject().put("name",obj.name).put("primitives",primitives))
            nodes.put(JSONObject().put("name",obj.name).put("mesh",index)
                .put("translation",JSONArray(listOf(obj.x,obj.y,obj.z)))
                .put("rotation",JSONArray(quaternion(obj.rotationX,obj.rotationY,obj.rotationZ).toList()))
                .put("scale",JSONArray(listOf(obj.scale,obj.scale,obj.scale))))
            sceneNodes.put(index)
        }
        val binary=bin.toByteArray()
        val root=JSONObject().put("asset",JSONObject().put("version","2.0").put("generator","Ella Engine"))
            .put("scene",0).put("scenes",JSONArray().put(JSONObject().put("nodes",sceneNodes)))
            .put("nodes",nodes).put("meshes",meshes).put("materials",materials).put("accessors",accessors).put("bufferViews",views)
            .put("buffers",JSONArray().put(JSONObject().put("byteLength",binary.size)))
        if(images.length()>0)root.put("images",images).put("textures",textures).put("samplers",samplers)
        val json=root.toString().toByteArray(Charsets.UTF_8);val jsonSize=(json.size+3)and -4;val binSize=(binary.size+3)and -4
        val total=12+8+jsonSize+8+binSize
        val out=ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        out.putInt(0x46546C67).putInt(2).putInt(total).putInt(jsonSize).putInt(0x4E4F534A).put(json)
        repeat(jsonSize-json.size){out.put(0x20.toByte())}
        out.putInt(binSize).putInt(0x004E4942).put(binary);repeat(binSize-binary.size){out.put(0)}
        return out.array()
    }
    private fun colorFor(name:String):FloatArray=when(name.lowercase()){
        "wood","brown"->floatArrayOf(.42f,.24f,.12f,1f);"metal","silver"->floatArrayOf(.58f,.62f,.66f,1f)
        "brass","gold"->floatArrayOf(.72f,.52f,.19f,1f);"black"->floatArrayOf(.04f,.05f,.06f,1f)
        "red"->floatArrayOf(.72f,.08f,.07f,1f);"blue"->floatArrayOf(.08f,.24f,.68f,1f)
        "green"->floatArrayOf(.08f,.38f,.2f,1f);"white","ivory","cream"->floatArrayOf(.86f,.84f,.78f,1f)
        else->floatArrayOf(.62f,.64f,.66f,1f)
    }
    private fun quaternion(x:Float,y:Float,z:Float):FloatArray {
        val cx=cos(x*.5f);val sx=sin(x*.5f);val cy=cos(y*.5f);val sy=sin(y*.5f);val cz=cos(z*.5f);val sz=sin(z*.5f)
        return floatArrayOf(sx*cy*cz-cx*sy*sz,cx*sy*cz+sx*cy*sz,cx*cy*sz-sx*sy*cz,cx*cy*cz+sx*sy*sz)
    }
}
