package com.ella.ai

import android.graphics.BitmapFactory
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

internal data class ImportedGltfObject(
    val name:String,val mesh:MeshData,val x:Float,val y:Float,val z:Float,
    val rotationX:Float,val rotationY:Float,val rotationZ:Float,val materialName:String,
    val textureWidth:Int=0,val textureHeight:Int=0,val textureRgba:ByteArray=ByteArray(0)
)

/** Imports the indexed-mesh/TRS subset of binary glTF 2.0 written by Ella's exporter. */
internal object GlbImporter {
    private const val JSON_CHUNK=0x4E4F534A
    private const val BIN_CHUNK=0x004E4942

    fun parse(bytes:ByteArray):List<ImportedGltfObject> {
        require(bytes.size in 20..(64*1024*1024)){"GLB file size is outside supported limits"}
        val header=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        require(header.int==0x46546C67){"Not a GLB file"}
        require(header.int==2){"Only glTF 2.0 is supported"}
        require(header.int==bytes.size){"GLB length header does not match file size"}
        var jsonText:String?=null;var binary=ByteArray(0)
        while(header.remaining()>=8){
            val length=header.int;val type=header.int
            require(length>=0&&length<=header.remaining()){"Invalid GLB chunk length"}
            val chunk=ByteArray(length);header.get(chunk)
            when(type){JSON_CHUNK->jsonText=String(chunk,Charsets.UTF_8).trim();BIN_CHUNK->binary=chunk}
        }
        val root=JSONObject(jsonText?:throw IllegalArgumentException("GLB has no JSON chunk"))
        val views=root.getJSONArray("bufferViews");val accessors=root.getJSONArray("accessors")
        val meshes=root.getJSONArray("meshes");val materials=root.optJSONArray("materials")?:JSONArray()
        val textures=root.optJSONArray("textures")?:JSONArray();val images=root.optJSONArray("images")?:JSONArray()
        val nodes=root.optJSONArray("nodes")?:JSONArray()
        val data=ByteBuffer.wrap(binary).order(ByteOrder.LITTLE_ENDIAN)

        fun accessorInfo(index:Int):Pair<JSONObject,JSONObject>{
            val a=accessors.getJSONObject(index);val view=views.getJSONObject(a.getInt("bufferView"))
            require(view.optInt("buffer",0)==0){"Only the first GLB buffer is supported"}
            return a to view
        }
        fun readFloats(index:Int,expectedType:String):List<Float>{
            val (a,v)=accessorInfo(index);require(a.getInt("componentType")==5126){"Float accessor required"}
            require(a.getString("type")==expectedType){"Unexpected accessor type"}
            val components=when(expectedType){"VEC2"->2;"VEC3"->3;else->throw IllegalArgumentException("Unsupported float accessor")}
            val count=a.getInt("count");val element=components*4;val stride=v.optInt("byteStride",element)
            val start=v.optInt("byteOffset",0)+a.optInt("byteOffset",0)
            require(count>=0&&stride>=element&&start>=0&&start.toLong()+(count-1).coerceAtLeast(0)*stride+element<=binary.size){"Float accessor exceeds binary chunk"}
            return buildList(count*components){for(i in 0 until count)for(c in 0 until components)add(data.getFloat(start+i*stride+c*4))}
        }
        fun readIndices(index:Int):List<Int>{
            val (a,v)=accessorInfo(index);val type=a.getInt("componentType")
            val size=when(type){5121->1;5123->2;5125->4;else->throw IllegalArgumentException("Unsupported index component type")}
            require(a.getString("type")=="SCALAR")
            val count=a.getInt("count");val stride=v.optInt("byteStride",size);val start=v.optInt("byteOffset",0)+a.optInt("byteOffset",0)
            require(count>=0&&stride>=size&&start>=0&&start.toLong()+(count-1).coerceAtLeast(0)*stride+size<=binary.size){"Index accessor exceeds binary chunk"}
            return buildList(count){for(i in 0 until count){val at=start+i*stride;add(when(type){5121->data.get(at).toInt() and 255;5123->data.getShort(at).toInt() and 65535;else->data.getInt(at)})}}
        }
        fun array(node:JSONObject,key:String,defaults:List<Float>):List<Float>{
            val a=node.optJSONArray(key)?:return defaults
            return (0 until a.length()).map{a.getDouble(it).toFloat()}
        }
        fun rotate(x:Float,y:Float,z:Float,q:List<Float>):Triple<Float,Float,Float>{
            val qx=q[0];val qy=q[1];val qz=q[2];val qw=q[3]
            val tx=2f*(qy*z-qz*y);val ty=2f*(qz*x-qx*z);val tz=2f*(qx*y-qy*x)
            return Triple(x+qw*tx+(qy*tz-qz*ty),y+qw*ty+(qz*tx-qx*tz),z+qw*tz+(qx*ty-qy*tx))
        }
        val nodeList=if(nodes.length()>0) (0 until nodes.length()).map{nodes.getJSONObject(it)} else
            (0 until meshes.length()).map{JSONObject().put("mesh",it)}
        val result=mutableListOf<ImportedGltfObject>()
        nodeList.forEachIndexed{nodeIndex,node->
            val meshIndex=node.optInt("mesh",-1);if(meshIndex !in 0 until meshes.length())return@forEachIndexed
            require(!node.has("matrix")){"Matrix-based node transforms are not supported; use TRS transforms"}
            val translation=array(node,"translation",listOf(0f,0f,0f));val rotation=array(node,"rotation",listOf(0f,0f,0f,1f));val scale=array(node,"scale",listOf(1f,1f,1f))
            require(translation.size==3&&rotation.size==4&&scale.size==3){"Invalid node transform"}
            val eulerX=atan2(2f*(rotation[3]*rotation[0]+rotation[1]*rotation[2]),1f-2f*(rotation[0]*rotation[0]+rotation[1]*rotation[1]))
            val eulerY=asin((2f*(rotation[3]*rotation[1]-rotation[2]*rotation[0])).coerceIn(-1f,1f))
            val eulerZ=atan2(2f*(rotation[3]*rotation[2]+rotation[0]*rotation[1]),1f-2f*(rotation[1]*rotation[1]+rotation[2]*rotation[2]))
            val gltfMesh=meshes.getJSONObject(meshIndex);val primitives=gltfMesh.getJSONArray("primitives")
            val positions=mutableListOf<Float>();val normals=mutableListOf<Float>();val uvs=mutableListOf<Float>()
            val indices=mutableListOf<Int>();val slots=mutableListOf<Int>();val submeshes=mutableListOf<MeshSubmesh>()
            var allNormals=true;var firstMaterial="gray";var firstMaterialIndex=-1
            for(pIndex in 0 until primitives.length()){
                val primitive=primitives.getJSONObject(pIndex);val attrs=primitive.getJSONObject("attributes")
                val localPositions=readFloats(attrs.getInt("POSITION"),"VEC3")
                require(localPositions.isNotEmpty()&&localPositions.size%3==0){"Primitive has no valid positions"}
                val base=positions.size/3
                for(i in localPositions.indices step 3){
                    val x=localPositions[i]*scale[0];val y=localPositions[i+1]*scale[1];val z=localPositions[i+2]*scale[2]
                    val p=rotate(x,y,z,rotation);positions.add(p.first);positions.add(p.second);positions.add(p.third)
                }
                if(attrs.has("NORMAL")){
                    val localNormals=readFloats(attrs.getInt("NORMAL"),"VEC3")
                    require(localNormals.size==localPositions.size)
                    for(i in localNormals.indices step 3){
                        val nx=localNormals[i]/scale[0].coerceAtLeast(1e-8f);val ny=localNormals[i+1]/scale[1].coerceAtLeast(1e-8f);val nz=localNormals[i+2]/scale[2].coerceAtLeast(1e-8f)
                        val n=rotate(nx,ny,nz,rotation);val len=sqrt(n.first*n.first+n.second*n.second+n.third*n.third).coerceAtLeast(1e-8f)
                        normals.add(n.first/len);normals.add(n.second/len);normals.add(n.third/len)
                    }
                }else allNormals=false
                if(attrs.has("TEXCOORD_0")){
                    val localUvs=readFloats(attrs.getInt("TEXCOORD_0"),"VEC2");require(localUvs.size==localPositions.size/3*2);uvs.addAll(localUvs)
                }else repeat(localPositions.size/3){uvs.add(0f);uvs.add(0f)}
                val localIndices=if(primitive.has("indices"))readIndices(primitive.getInt("indices")) else (0 until localPositions.size/3).toList()
                require(localIndices.isNotEmpty()&&localIndices.size%3==0&&localIndices.all{it in 0 until localPositions.size/3}){"Primitive indices are invalid"}
                val first=indices.size;indices.addAll(localIndices.map{it+base})
                val slot=primitive.optInt("material",0).coerceAtLeast(0)
                slots.addAll(List(localIndices.size/3){slot});submeshes.add(MeshSubmesh(first,localIndices.size,slot))
                if(pIndex==0){firstMaterialIndex=primitive.optInt("material",-1);if(firstMaterialIndex in 0 until materials.length())firstMaterial=materials.getJSONObject(firstMaterialIndex).optString("name","gray")}
            }
            if(!allNormals)normals.clear()
            var mesh=MeshData(name=gltfMesh.optString("name",node.optString("name","Imported mesh")),positions=positions,indices=indices,normals=normals,uvs=uvs,triangleMaterialSlots=slots,submeshes=submeshes)
            if(mesh.normals.isEmpty())mesh=ProceduralMeshFactory.withComputedNormals(mesh,true)
            val materialCount=maxOf(1,(slots.maxOrNull()?:0)+1)
            val errors=mesh.validate(materialCount);require(errors.isEmpty()){"Imported mesh is invalid: "+errors.joinToString("; ")}
            var textureWidth=0;var textureHeight=0;var textureRgba=ByteArray(0)
            if(firstMaterialIndex in 0 until materials.length()){
                val pbr=materials.getJSONObject(firstMaterialIndex).optJSONObject("pbrMetallicRoughness")
                val textureRef=pbr?.optJSONObject("baseColorTexture")?.optInt("index",-1)?:-1
                if(textureRef in 0 until textures.length()){
                    val imageIndex=textures.getJSONObject(textureRef).optInt("source",-1)
                    if(imageIndex in 0 until images.length()){
                        val image=images.getJSONObject(imageIndex);val viewIndex=image.optInt("bufferView",-1)
                        if(viewIndex in 0 until views.length()){
                            val view=views.getJSONObject(viewIndex);val offset=view.optInt("byteOffset",0);val length=view.optInt("byteLength",0)
                            if(offset>=0&&length>0&&offset.toLong()+length<=binary.size){
                                val png=binary.copyOfRange(offset,offset+length)
                                val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
                                BitmapFactory.decodeByteArray(png,0,png.size,bounds)
                                var sample=1;while(maxOf(bounds.outWidth,bounds.outHeight)/sample>4096)sample*=2
                                val bitmap=BitmapFactory.decodeByteArray(png,0,png.size,BitmapFactory.Options().apply{inSampleSize=sample})
                                if(bitmap!=null){
                                    try{
                                        textureWidth=bitmap.width;textureHeight=bitmap.height
                                        val pixels=IntArray(textureWidth*textureHeight);bitmap.getPixels(pixels,0,textureWidth,0,0,textureWidth,textureHeight)
                                        textureRgba=ByteArray(pixels.size*4)
                                        for(i in pixels.indices){val color=pixels[i];val o=i*4;textureRgba[o]=(color shr 16).toByte();textureRgba[o+1]=(color shr 8).toByte();textureRgba[o+2]=color.toByte();textureRgba[o+3]=(color ushr 24).toByte()}
                                    }finally{bitmap.recycle()}
                                }
                            }
                        }
                    }
                }
            }
            result.add(ImportedGltfObject(node.optString("name",mesh.name),mesh,translation[0],translation[1],translation[2],eulerX,eulerY,eulerZ,firstMaterial,textureWidth,textureHeight,textureRgba))
        }
        require(result.isNotEmpty()){"GLB contains no importable mesh nodes"}
        return result
    }
}
