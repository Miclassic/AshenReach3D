package com.ella.ai

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** First playable survival slice running on Ella's existing Vulkan renderer. */
class FirstGameDemoActivity : Activity(), SurfaceHolder.Callback {
    private lateinit var hud:TextView
    private lateinit var objective:TextView
    private lateinit var alert:TextView
    private lateinit var surface:SurfaceView
    private lateinit var simulation:FirstGameSimulation
    @Volatile private var running=false
    @Volatile private var surfaceReady=false
    @Volatile private var resumed=true
    @Volatile private var moveX=0f
    @Volatile private var moveY=0f
    @Volatile private var renderThread:Thread?=null
    private var lastHud=0L
    private var lastSave=System.currentTimeMillis()
    private var raftCreated=false
    private var gardenCreated=false
    private var enemyRemoved=false
    private var removedDriftwood=false
    private var removedBerries=false
    private var removedBarrel=false
    private var completedToast=false
    private val moduleIds=mutableSetOf<Int>()
    private val playerBody=1300
    private val playerHead=1301
    private val playerLegs=1302
    private val playerRightLeg=1303
    private val playerLeftArm=1304
    private val playerRightArm=1305
    private val enemyBody=1310
    private val enemyHead=1311
    private val enemyLeftLeg=1312
    private val enemyRightLeg=1313
    private val enemyLeftArm=1314
    private val enemyRightArm=1315
    private val raftDeck=1400
    private val gardenBed=1500
    private val plants=intArrayOf(1501,1502,1503,1504)

    private fun dp(v:Int)=(v*resources.displayMetrics.density).toInt()
    private fun panel(c:Int,r:Int,stroke:Int=0)=GradientDrawable().apply{
        setColor(c);cornerRadius=dp(r).toFloat();if(stroke!=0)setStroke(dp(1),stroke)
    }

    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_FULLSCREEN)
        window.statusBarColor=0xff0a1217.toInt();window.navigationBarColor=0xff0a1217.toInt()
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN
            or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
        simulation=loadGame()
        buildWorld()
        buildUi()
    }

    private fun loadGame():FirstGameSimulation{
        val raw=getSharedPreferences("ella_first_game_demo",MODE_PRIVATE).getString("save_v1",null)?:return FirstGameSimulation()
        return try{
            val j=JSONObject(raw);val s=FirstGameState()
            s.elapsedSeconds=j.optDouble("elapsed",0.0).toFloat()
            s.playerX=j.optDouble("px",s.playerX.toDouble()).toFloat();s.playerY=j.optDouble("py",s.playerY.toDouble()).toFloat();s.playerZ=j.optDouble("pz",s.playerZ.toDouble()).toFloat()
            s.playerHealth=j.optDouble("hp",100.0).toFloat();s.stamina=j.optDouble("stamina",100.0).toFloat()
            s.hunger=j.optDouble("hunger",100.0).toFloat();s.thirst=j.optDouble("thirst",100.0).toFloat()
            s.wood=j.optInt("wood",0);s.food=j.optInt("food",1);s.cleanWater=j.optInt("water",1)
            s.driftwoodAvailable=j.optBoolean("driftwood",true);s.berriesAvailable=j.optBoolean("berries",true);s.waterBarrelAvailable=j.optBoolean("barrel",true)
            s.enemyX=j.optDouble("enemyX",s.enemyX.toDouble()).toFloat();s.enemyZ=j.optDouble("enemyZ",s.enemyZ.toDouble()).toFloat();s.enemyHealth=j.optDouble("enemyHp",54.0).toFloat()
            s.raftBuilt=j.optBoolean("raft",false);s.raftX=j.optDouble("raftX",s.raftX.toDouble()).toFloat();s.raftY=j.optDouble("raftY",s.raftY.toDouble()).toFloat();s.raftZ=j.optDouble("raftZ",s.raftZ.toDouble()).toFloat()
            s.raftVelocityX=j.optDouble("rvx",0.0).toFloat();s.raftVelocityY=j.optDouble("rvy",0.0).toFloat();s.raftVelocityZ=j.optDouble("rvz",0.0).toFloat()
            s.raftPitch=j.optDouble("pitch",0.0).toFloat();s.raftRoll=j.optDouble("roll",0.0).toFloat();s.raftModules=j.optInt("modules",0).coerceIn(0,2);s.onRaft=j.optBoolean("onRaft",false)
            s.gardenBuilt=j.optBoolean("garden",false);s.gardenWatered=j.optBoolean("gardenWatered",false);s.gardenGrowth=j.optDouble("growth",0.0).toFloat().coerceIn(0f,1f)
            s.waveStarted=j.optBoolean("waveStarted",false);s.waveSurvived=j.optBoolean("waveSurvived",false);s.gameCompleted=j.optBoolean("completed",false);s.gameOver=j.optBoolean("gameOver",false);s.message=j.optString("message",s.message)
            val w=WaterState(j.optDouble("wl",-0.35).toFloat(),j.optDouble("sea",0.32).toFloat(),j.optDouble("tsunami",0.0).toFloat(),j.optDouble("center",-8.0).toFloat(),j.optDouble("centerV",0.0).toFloat(),j.optDouble("waterTime",0.0))
            FirstGameSimulation(s,w).also{it.applyOfflineProgress(((System.currentTimeMillis()-j.optLong("savedAt",System.currentTimeMillis())).coerceAtLeast(0L)/1000f))}
        }catch(_:Throwable){Toast.makeText(this,"Сохранение демо повреждено. Начато новое прохождение.",Toast.LENGTH_LONG).show();FirstGameSimulation()}
    }

    private fun saveGame(){
        if(!::simulation.isInitialized)return
        val s=simulation.state;val w=simulation.water.state
        val j=JSONObject().put("savedAt",System.currentTimeMillis()).put("elapsed",s.elapsedSeconds)
            .put("px",s.playerX).put("py",s.playerY).put("pz",s.playerZ).put("hp",s.playerHealth).put("stamina",s.stamina)
            .put("hunger",s.hunger).put("thirst",s.thirst).put("wood",s.wood).put("food",s.food).put("water",s.cleanWater)
            .put("driftwood",s.driftwoodAvailable).put("berries",s.berriesAvailable).put("barrel",s.waterBarrelAvailable)
            .put("enemyX",s.enemyX).put("enemyZ",s.enemyZ).put("enemyHp",s.enemyHealth)
            .put("raft",s.raftBuilt).put("raftX",s.raftX).put("raftY",s.raftY).put("raftZ",s.raftZ)
            .put("rvx",s.raftVelocityX).put("rvy",s.raftVelocityY).put("rvz",s.raftVelocityZ).put("pitch",s.raftPitch).put("roll",s.raftRoll)
            .put("modules",s.raftModules).put("onRaft",s.onRaft).put("garden",s.gardenBuilt).put("gardenWatered",s.gardenWatered).put("growth",s.gardenGrowth)
            .put("waveStarted",s.waveStarted).put("waveSurvived",s.waveSurvived).put("completed",s.gameCompleted).put("gameOver",s.gameOver).put("message",s.message)
            .put("wl",w.level).put("sea",w.seaState).put("tsunami",w.tsunamiAmplitude).put("center",w.tsunamiCenter).put("centerV",w.tsunamiCenterVelocity).put("waterTime",w.simulationTimeSeconds)
        getSharedPreferences("ella_first_game_demo",MODE_PRIVATE).edit().putString("save_v1",j.toString()).apply()
        lastSave=System.currentTimeMillis()
    }

    private fun buildWorld(){
        NativeEngineBridge.nativeClearScene();NativeEngineBridge.nativeSetRaftInfluence(0f,0f,1f,0f)
        NativeEngineBridge.nativeSetCameraMode(true);NativeEngineBridge.nativeSetCamera(0.42f,0.58f,1.22f)
        NativeEngineBridge.nativeSetWater(true,-0.35f,0.14f,0f,-8f,0f)
        NativeEngineBridge.nativeSetPointLight(-2.2f,3.8f,-2.2f,1f,0.72f,0.46f,0.72f,true)
        buildIsland()
        // Shore stones break the silhouette and make the waterline readable.
        primitive(1030,1,-3.95f,0.02f,-1.15f,0.20f,0.30f,0.32f,0.30f,0.08f)
        primitive(1031,1,-0.72f,0.00f,-2.05f,0.18f,0.29f,0.31f,0.28f,0.08f)
        primitive(1032,1,-2.55f,-0.01f,-3.38f,0.16f,0.34f,0.35f,0.30f,0.08f)
        primitive(1033,1,-1.05f,0.00f,-0.82f,0.17f,0.27f,0.30f,0.29f,0.08f)
        box(1002,-3.72f,0.06f,-2.7f,0.32f,0.13f,0.22f,0.36f,0.38f,0.34f,0.35f)
        box(1003,-0.78f,0.04f,-0.68f,0.26f,0.12f,0.32f,0.30f,0.40f,0.34f,0.35f)
        box(1010,-3.12f,0.48f,-1.58f,0.58f,0.48f,0.52f,0.48f,0.34f,0.22f,0.38f)
        box(1011,-3.12f,1.02f,-1.58f,0.68f,0.12f,0.61f,0.20f,0.27f,0.32f,0.52f)
        box(1012,-2.62f,0.42f,-1.05f,0.12f,0.38f,0.12f,0.20f,0.20f,0.18f,0.2f)
        primitive(1020,2,-1.08f,0.70f,-2.72f,0.38f,0.32f,0.20f,0.12f,0.42f)
        primitive(1021,1,-1.08f,1.34f,-2.72f,0.53f,0.14f,0.34f,0.16f,0.52f)
        primitive(1022,1,-1.43f,1.18f,-2.52f,0.31f,0.18f,0.36f,0.18f,0.48f)
        box(1100,-3.45f,0.18f,-2.55f,0.48f,0.12f,0.16f,0.40f,0.24f,0.13f,0.42f)
        primitive(1101,1,-1.05f,0.34f,-2.75f,0.30f,0.55f,0.14f,0.17f,0.46f)
        primitive(1102,2,-3.25f,0.30f,-0.62f,0.27f,0.17f,0.30f,0.48f,0.62f)
        box(enemyBody,simulation.state.enemyX,0.70f,simulation.state.enemyZ,0.16f,0.24f,0.11f,0.16f,0.055f,0.035f,0.035f)
        primitive(enemyHead,1,simulation.state.enemyX,1.08f,simulation.state.enemyZ,0.13f,0.42f,0.25f,0.16f,0.035f)
        box(enemyLeftLeg,simulation.state.enemyX-0.085f,0.39f,simulation.state.enemyZ,0.07f,0.17f,0.075f,0.08f,0.055f,0.04f,0.025f)
        box(enemyRightLeg,simulation.state.enemyX+0.085f,0.39f,simulation.state.enemyZ,0.07f,0.17f,0.075f,0.08f,0.055f,0.04f,0.025f)
        box(enemyLeftArm,simulation.state.enemyX-0.22f,0.70f,simulation.state.enemyZ,0.065f,0.19f,0.075f,0.12f,0.065f,0.045f,0.025f)
        box(enemyRightArm,simulation.state.enemyX+0.22f,0.70f,simulation.state.enemyZ,0.065f,0.19f,0.075f,0.12f,0.065f,0.045f,0.025f)
        box(1200,3.72f,-0.22f,-3.62f,0.68f,0.25f,0.68f,0.34f,0.38f,0.34f,0.32f)
        primitive(1201,2,3.72f,0.48f,-3.62f,0.12f,0.34f,0.16f,0.15f,0.58f)
        primitive(1202,1,3.72f,0.93f,-3.62f,0.21f,0.88f,0.52f,0.18f,0.9f)
        val s=simulation.state
        box(playerBody,s.playerX,s.playerY,s.playerZ,0.15f,0.23f,0.11f,0.10f,0.16f,0.19f,0.025f)
        primitive(playerHead,1,s.playerX,s.playerY+0.34f,s.playerZ,0.12f,0.46f,0.30f,0.20f,0.025f)
        box(playerLegs,s.playerX-0.08f,s.playerY-0.27f,s.playerZ,0.07f,0.17f,0.075f,0.06f,0.05f,0.04f,0.02f)
        box(playerRightLeg,s.playerX+0.08f,s.playerY-0.27f,s.playerZ,0.07f,0.17f,0.075f,0.06f,0.05f,0.04f,0.02f)
        box(playerLeftArm,s.playerX-0.21f,s.playerY+0.015f,s.playerZ,0.06f,0.18f,0.07f,0.07f,0.12f,0.15f,0.02f)
        box(playerRightArm,s.playerX+0.21f,s.playerY+0.015f,s.playerZ,0.06f,0.18f,0.07f,0.07f,0.12f,0.15f,0.02f)
        if(s.raftBuilt)createRaft();if(s.gardenBuilt)createGarden()
        NativeEngineBridge.nativeSetActiveObject(-1)
    }

    private fun primitive(id:Int,type:Int,x:Float,y:Float,z:Float,scale:Float,r:Float,g:Float,b:Float,intensity:Float){
        NativeEngineBridge.nativeAddObject(id,x,y,z,scale,type)
        // Primitive materials were being over-exposed by additive emission and read as white blobs.
        NativeEngineBridge.nativeSetObjectEmission(id,r*0.42f,g*0.42f,b*0.42f,intensity.coerceIn(0f,0.16f))
    }

    /** Irregular raised island: a radial terrain mesh with sloped shore and submerged rock skirt. */
    private fun buildIsland(){
        val segments=40;val rings=9
        val positions=ArrayList<Float>();val normals=ArrayList<Float>();val uvs=ArrayList<Float>()
        val indices=ArrayList<Int>()
        fun vertex(px:Float,py:Float,pz:Float,nx:Float,ny:Float,nz:Float){
            positions.add(px);positions.add(py);positions.add(pz)
            val length=kotlin.math.sqrt(nx*nx+ny*ny+nz*nz).coerceAtLeast(0.0001f)
            normals.add(nx/length);normals.add(ny/length);normals.add(nz/length)
            uvs.add(px/4.8f+0.5f);uvs.add(pz/4.0f+0.5f)
        }
        // Raised centre and an uneven, non-circular coast.
        vertex(0f,0.38f,0f,0f,1f,0f)
        for(r in 1..rings){
            val t=r.toFloat()/rings
            for(i in 0 until segments){
                val angle=(i.toFloat()/segments)*Math.PI.toFloat()*2f
                val irregular=1f+0.055f*sin(angle*3f+0.35f)+0.028f*sin(angle*7f-0.8f)
                val radius=t*irregular
                val px=2.12f*radius*cos(angle)
                val pz=1.72f*radius*sin(angle)
                val py=0.38f-0.20f*t+0.018f*sin(angle*5f+r*0.7f)*t
                vertex(px,py,pz,-0.10f*cos(angle),1f,-0.10f*sin(angle))
            }
        }
        for(i in 0 until segments){indices.add(0);indices.add(1+i);indices.add(1+(i+1)%segments)}
        for(r in 0 until rings-1)for(i in 0 until segments){
            val a=1+r*segments+i;val b=1+r*segments+(i+1)%segments
            val c=a+segments;val d=b+segments
            indices.add(a);indices.add(c);indices.add(b)
            indices.add(b);indices.add(c);indices.add(d)
        }
        val bottomStart=positions.size/3
        for(i in 0 until segments){
            val angle=(i.toFloat()/segments)*Math.PI.toFloat()*2f
            val irregular=1f+0.055f*sin(angle*3f+0.35f)+0.028f*sin(angle*7f-0.8f)
            val px=2.12f*irregular*cos(angle);val pz=1.72f*irregular*sin(angle)
            vertex(px,-0.48f,pz,cos(angle),0f,sin(angle))
        }
        val topEdge=1+(rings-1)*segments
        for(i in 0 until segments){
            val a=topEdge+i;val b=topEdge+(i+1)%segments
            val c=bottomStart+i;val d=bottomStart+(i+1)%segments
            indices.add(a);indices.add(c);indices.add(b)
            indices.add(b);indices.add(c);indices.add(d)
        }
        NativeEngineBridge.nativeAddObject(1001,-2.2f,-0.18f,-1.7f,1f,0)
        NativeEngineBridge.nativeSetObjectMesh(1001,positions.toFloatArray(),indices.toIntArray(),normals.toFloatArray(),uvs.toFloatArray())
        NativeEngineBridge.nativeSetObjectTexture(1001,32,32,paintedTexture(1001))
        NativeEngineBridge.nativeSetObjectEmission(1001,0.025f,0.045f,0.018f,0.04f)
        // Small trees establish scale and give the island a readable silhouette.
        primitive(1600,2,-3.25f,0.48f,-1.15f,0.11f,0.20f,0.12f,0.07f,0.05f)
        primitive(1601,1,-3.25f,0.91f,-1.15f,0.39f,0.10f,0.24f,0.12f,0.04f)
        primitive(1602,2,-1.30f,0.38f,-2.70f,0.09f,0.22f,0.13f,0.08f,0.05f)
        primitive(1603,1,-1.30f,0.76f,-2.70f,0.31f,0.12f,0.27f,0.14f,0.04f)
    }

    private fun paintedTexture(id: Int): ByteArray {
        val base = when {
            id == 1001 || id == 1002 || id == 1003 -> intArrayOf(91, 112, 82)
            id == 1010 -> intArrayOf(128, 83, 53)
            id == 1011 -> intArrayOf(57, 75, 82)
            id == 1012 -> intArrayOf(62, 44, 32)
            id == playerBody -> intArrayOf(56, 83, 91)
            id in playerLegs..playerRightArm -> intArrayOf(57, 48, 39)
            id == enemyBody -> intArrayOf(112, 58, 42)
            id in enemyLeftLeg..enemyRightArm -> intArrayOf(63, 49, 39)
            id == 1100 -> intArrayOf(145, 102, 58)
            id == 1200 -> intArrayOf(80, 101, 91)
            id == raftDeck || id in 1421..1422 -> intArrayOf(146, 99, 58)
            id == gardenBed -> intArrayOf(70, 50, 32)
            else -> intArrayOf(116, 101, 78)
        }
        val pixels = ByteArray(32 * 32 * 4)
        for (y in 0 until 32) for (x in 0 until 32) {
            val hash = (x * 73 + y * 151 + id * 29) xor (x * y * 11)
            val grain = ((hash and 255) - 127) * 0.10f
            val brush = if ((y + id) % 8 == 0) -13f else if ((x + id * 3) % 19 == 0) 8f else 0f
            val stroke = sin(x * 0.34f + sin(y * 0.21f + id) * 1.7f) * 10f
            val shade = grain + brush + stroke
            val k = (y * 32 + x) * 4
            pixels[k] = (base[0] + shade).toInt().coerceIn(0, 255).toByte()
            pixels[k + 1] = (base[1] + shade * 0.82f).toInt().coerceIn(0, 255).toByte()
            pixels[k + 2] = (base[2] + shade * 0.62f).toInt().coerceIn(0, 255).toByte()
            pixels[k + 3] = 0xff.toByte()
        }
        return pixels
    }

    private fun box(id:Int,x:Float,y:Float,z:Float,hx:Float,hy:Float,hz:Float,r:Float,g:Float,b:Float,intensity:Float){
        NativeEngineBridge.nativeAddObject(id,x,y,z,1f,0)
        val p=ArrayList<Float>(72);val n=ArrayList<Float>(72);val uv=ArrayList<Float>(48);val ix=ArrayList<Int>(36)
        val faces=arrayOf(
            floatArrayOf(-hx,-hy,hz,hx,-hy,hz,hx,hy,hz,-hx,hy,hz,0f,0f,1f),
            floatArrayOf(hx,-hy,-hz,-hx,-hy,-hz,-hx,hy,-hz,hx,hy,-hz,0f,0f,-1f),
            floatArrayOf(hx,-hy,hz,hx,-hy,-hz,hx,hy,-hz,hx,hy,hz,1f,0f,0f),
            floatArrayOf(-hx,-hy,-hz,-hx,-hy,hz,-hx,hy,hz,-hx,hy,-hz,-1f,0f,0f),
            floatArrayOf(-hx,hy,hz,hx,hy,hz,hx,hy,-hz,-hx,hy,-hz,0f,1f,0f),
            floatArrayOf(-hx,-hy,-hz,hx,-hy,-hz,hx,-hy,hz,-hx,-hy,hz,0f,-1f,0f)
        )
        val faceUv=floatArrayOf(0f,0f,1f,0f,1f,1f,0f,1f)
        for(f in faces){
            for(v in 0..3){
                val k=v*3;p.add(f[k]);p.add(f[k+1]);p.add(f[k+2])
                n.add(f[12]);n.add(f[13]);n.add(f[14])
                uv.add(faceUv[v*2]);uv.add(faceUv[v*2+1])
            }
            val baseIndex=p.size/3-4
            ix.add(baseIndex);ix.add(baseIndex+1);ix.add(baseIndex+2)
            ix.add(baseIndex);ix.add(baseIndex+2);ix.add(baseIndex+3)
        }
        NativeEngineBridge.nativeSetObjectMesh(id,p.toFloatArray(),ix.toIntArray(),n.toFloatArray(),uv.toFloatArray())
        NativeEngineBridge.nativeSetObjectTexture(id,32,32,paintedTexture(id))
        NativeEngineBridge.nativeSetObjectEmission(id,r,g,b,intensity)
    }

    private fun createRaft(){
        if(raftCreated||!simulation.state.raftBuilt)return
        raftCreated=true;val s=simulation.state
        box(raftDeck,s.raftX,s.raftY,s.raftZ,0.86f,0.11f,0.86f,0.48f,0.28f,0.13f,0.58f)
        for(i in 0..3){val x=if(i%2==0)-0.70f else 0.70f;val z=if(i<2)-0.70f else 0.70f
            primitive(1410+i,2,s.raftX+x,s.raftY-0.16f,s.raftZ+z,0.10f,0.38f,0.22f,0.10f,0.52f)}
        for(i in 1..s.raftModules)createModule(i)
    }

    private fun createModule(i:Int){
        val id=1420+i;if(moduleIds.contains(id))return;moduleIds.add(id)
        val s=simulation.state
        box(id,s.raftX,s.raftY,s.raftZ+1.48f*i,0.76f,0.095f,0.73f,0.52f,0.32f,0.16f,0.58f)
    }

    private fun createGarden(){
        if(gardenCreated||!simulation.state.gardenBuilt)return
        gardenCreated=true;box(gardenBed,-2.15f,0.20f,-0.62f,0.62f,0.08f,0.40f,0.25f,0.16f,0.09f,0.62f)
        for(i in plants.indices){val x=-2.48f+(i%2)*0.62f;val z=-0.78f+(i/2)*0.32f
            primitive(plants[i],1,x,0.40f,z,0.12f,0.20f,0.48f,0.19f,0.52f)}
    }

    private fun buildUi(){
        val root=FrameLayout(this).apply{setBackgroundColor(0xff081116.toInt())}
        surface=SurfaceView(this);surface.holder.addCallback(this);root.addView(surface,FrameLayout.LayoutParams(-1,-1))
        val top=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(11),dp(7),dp(11),dp(7));background=panel(0xe51a252b.toInt(),12,0xff52656a.toInt())}
        top.addView(TextView(this).apply{text="МЕЛКОВОДЬЕ";textSize=10f;letterSpacing=0.10f;setTextColor(0xffc7d7d2.toInt());typeface=android.graphics.Typeface.DEFAULT_BOLD})
        hud=TextView(this).apply{textSize=10f;setTextColor(Color.WHITE);setPadding(0,dp(3),0,0)}
        objective=TextView(this).apply{textSize=11f;setTextColor(0xffffd18a.toInt());setPadding(0,dp(3),0,0);typeface=android.graphics.Typeface.DEFAULT_BOLD}
        alert=TextView(this).apply{textSize=10f;setTextColor(0xffb7d5d4.toInt());setPadding(0,dp(2),0,0);maxLines=2}
        top.addView(hud)
        
        top.addView(objective);top.addView(alert)
        root.addView(top,FrameLayout.LayoutParams(dp(420),-2,Gravity.TOP or Gravity.START).apply{leftMargin=dp(10);topMargin=dp(10)})
        root.addView(MoveStick(),FrameLayout.LayoutParams(dp(108),dp(108),Gravity.BOTTOM or Gravity.START).apply{leftMargin=dp(12);bottomMargin=dp(12)})
        val actions=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;gravity=Gravity.END;setPadding(dp(5),dp(5),dp(5),dp(5));background=panel(0x99202a30.toInt(),14)}
        fun button(label:String,action:()->Unit)=TextView(this).apply{
            text=label;textSize=11f;gravity=Gravity.CENTER;setTextColor(Color.WHITE);typeface=android.graphics.Typeface.DEFAULT_BOLD
            background=panel(0xff34454b.toInt(),12,0xff71858a.toInt());isClickable=true;isFocusable=true
            setOnClickListener{action();updateHud()}
        }
        fun row(vararg entries:Pair<String,()->Unit>){
            val line=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
            entries.forEach{line.addView(button(it.first,it.second),LinearLayout.LayoutParams(dp(70),dp(52)).apply{setMargins(dp(3),dp(3),dp(3),dp(3))})}
            actions.addView(line)
        }
        row("ДЕЙСТВИЕ" to {simulation.interact()},"УДАР" to {simulation.attack()})
        row("СТРОИТЬ" to {simulation.build()},"ЕДА" to {simulation.eat()},"ВОДА" to {simulation.drink()})
        root.addView(actions,FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM or Gravity.END).apply{rightMargin=dp(8);bottomMargin=dp(10)})
        root.addView(button("↻"){restart()},FrameLayout.LayoutParams(dp(42),dp(42),Gravity.TOP or Gravity.END).apply{rightMargin=dp(16);topMargin=dp(16)})
        setContentView(root);updateHud()
    }

    private inner class MoveStick:View(this@FirstGameDemoActivity){
        private val base=Paint(3).apply{color=0x88313f45.toInt()}
        private val ring=Paint(3).apply{color=0xffc5d3d0.toInt();style=Paint.Style.STROKE;strokeWidth=dp(2).toFloat()}
        private val knob=Paint(3).apply{color=0xffd5e0dc.toInt()}
        private var ax=0f;private var ay=0f
        override fun onDraw(c:Canvas){
            val x=width/2f;val y=height/2f;val r=min(width,height)*0.43f
            c.drawCircle(x,y,r,base);c.drawCircle(x,y,r,ring);c.drawLine(x-r*0.62f,y,x+r*0.62f,y,ring)
            c.drawLine(x,y-r*0.62f,x,y+r*0.62f,ring);c.drawCircle(x+ax*r*0.58f,y+ay*r*0.58f,r*0.30f,knob)
        }
        override fun onTouchEvent(e:MotionEvent):Boolean{
            val x=width/2f;val y=height/2f;val r=min(width,height)*0.43f
            when(e.actionMasked){
                MotionEvent.ACTION_DOWN,MotionEvent.ACTION_MOVE->{var dx=(e.x-x)/r;var dy=(e.y-y)/r;val len=kotlin.math.sqrt(dx*dx+dy*dy)
                    if(len>1f){dx/=len;dy/=len};ax=dx;ay=dy;moveX=dx;moveY=-dy;parent?.requestDisallowInterceptTouchEvent(true);invalidate();return true}
                MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL->{ax=0f;ay=0f;moveX=0f;moveY=0f;invalidate();return true}
            };return true
        }
    }

    private fun updateHud(){
        if(!::hud.isInitialized)return
        val s=simulation.state
        hud.text="ЗДОРОВЬЕ "+s.playerHealth.toInt()+" · ВЫНОСЛИВОСТЬ "+s.stamina.toInt()+
            "\nГОЛОД "+s.hunger.toInt()+" · ЖАЖДА "+s.thirst.toInt()+
            "\nДЕРЕВО "+s.wood+" · ЕДА "+s.food+" · ВОДА "+s.cleanWater+" · МОДУЛИ "+s.raftModules
        objective.text=simulation.objectiveText();alert.text=simulation.waveStatus()+"  |  "+s.message
        alert.setTextColor(if(s.elapsedSeconds in 55f..99f)0xffffa37b.toInt() else 0xffb7d5d4.toInt())
    }

    private fun updateScene(){
        val s=simulation.state
        NativeEngineBridge.nativeSetObjectTransform(playerBody,s.playerX,s.playerY,s.playerZ,0f,0f,0f,1f)
        NativeEngineBridge.nativeSetObjectTransform(playerHead,s.playerX,s.playerY+0.34f,s.playerZ,0f,0f,0f,0.12f)
        NativeEngineBridge.nativeSetObjectTransform(playerLegs,s.playerX-0.08f,s.playerY-0.27f,s.playerZ,0f,0f,0f,1f)
        NativeEngineBridge.nativeSetObjectTransform(playerRightLeg,s.playerX+0.08f,s.playerY-0.27f,s.playerZ,0f,0f,0f,1f)
        NativeEngineBridge.nativeSetObjectTransform(playerLeftArm,s.playerX-0.21f,s.playerY+0.015f,s.playerZ,0f,0f,0f,1f)
        NativeEngineBridge.nativeSetObjectTransform(playerRightArm,s.playerX+0.21f,s.playerY+0.015f,s.playerZ,0f,0f,0f,1f)
        if(s.enemyHealth<=0f&&!enemyRemoved){enemyRemoved=true;listOf(enemyBody,enemyHead,enemyLeftLeg,enemyRightLeg,enemyLeftArm,enemyRightArm).forEach{NativeEngineBridge.nativeRemoveObject(it)}}
        else if(!enemyRemoved){
            NativeEngineBridge.nativeSetObjectTransform(enemyBody,s.enemyX,0.70f,s.enemyZ,0f,0f,0f,1f)
            NativeEngineBridge.nativeSetObjectTransform(enemyHead,s.enemyX,1.08f,s.enemyZ,0f,0f,0f,0.13f)
            NativeEngineBridge.nativeSetObjectTransform(enemyLeftLeg,s.enemyX-0.085f,0.39f,s.enemyZ,0f,0f,0f,1f)
            NativeEngineBridge.nativeSetObjectTransform(enemyRightLeg,s.enemyX+0.085f,0.39f,s.enemyZ,0f,0f,0f,1f)
            NativeEngineBridge.nativeSetObjectTransform(enemyLeftArm,s.enemyX-0.22f,0.70f,s.enemyZ,0f,0f,0f,1f)
            NativeEngineBridge.nativeSetObjectTransform(enemyRightArm,s.enemyX+0.22f,0.70f,s.enemyZ,0f,0f,0f,1f)
        }
        if(!s.driftwoodAvailable&&!removedDriftwood){removedDriftwood=true;NativeEngineBridge.nativeRemoveObject(1100)}
        if(!s.berriesAvailable&&!removedBerries){removedBerries=true;NativeEngineBridge.nativeRemoveObject(1101)}
        if(!s.waterBarrelAvailable&&!removedBarrel){removedBarrel=true;NativeEngineBridge.nativeRemoveObject(1102)}
        if(s.raftBuilt){
            createRaft();NativeEngineBridge.nativeSetObjectTransform(raftDeck,s.raftX,s.raftY,s.raftZ,s.raftPitch,0f,s.raftRoll,1f)
            for(i in 0..3){val x=if(i%2==0)-0.70f else 0.70f;val z=if(i<2)-0.70f else 0.70f
                NativeEngineBridge.nativeSetObjectTransform(1410+i,s.raftX+x,s.raftY-0.16f,s.raftZ+z,s.raftPitch,0f,s.raftRoll,0.10f)}
            for(i in 1..s.raftModules){createModule(i);NativeEngineBridge.nativeSetObjectTransform(1420+i,s.raftX,s.raftY,s.raftZ+1.48f*i,s.raftPitch,0f,s.raftRoll,1f)}
            NativeEngineBridge.nativeSetRaftInfluence(s.raftX,s.raftZ,1.25f,0.18f)
        }
        if(s.gardenBuilt){
            createGarden();val h=0.12f+s.gardenGrowth*0.38f
            for(i in plants.indices){val x=-2.48f+(i%2)*0.62f;val z=-0.78f+(i/2)*0.32f
                NativeEngineBridge.nativeSetObjectTransform(plants[i],x,0.28f+h*0.5f,z,0f,0f,0f,0.12f+s.gardenGrowth*0.08f)}
        }
        val tx=if(s.onRaft)s.raftX else s.playerX+0.22f;val ty=if(s.onRaft)s.raftY else s.playerY;val tz=if(s.onRaft)s.raftZ else s.playerZ
        val yaw=0.42f;val pitch=0.58f;val d=5.6f;val cp=cos(pitch)
        NativeEngineBridge.nativeSetCameraPosition(tx+sin(yaw)*cp*d,ty+sin(pitch)*d,tz+cos(yaw)*cp*d)
        NativeEngineBridge.nativeSetCamera(yaw,pitch,1.22f)
        val w=simulation.water.state
        NativeEngineBridge.nativeSetWater(true,w.level,w.seaState,w.tsunamiAmplitude,w.tsunamiCenter,w.simulationTimeSeconds.toFloat())
    }

    private fun restart(){
        getSharedPreferences("ella_first_game_demo",MODE_PRIVATE).edit().remove("save_v1").apply()
        simulation=FirstGameSimulation();raftCreated=false;gardenCreated=false;enemyRemoved=false
        removedDriftwood=false;removedBerries=false;removedBarrel=false;moduleIds.clear();completedToast=false
        buildWorld();updateHud();Toast.makeText(this,"Новое прохождение начато.",Toast.LENGTH_SHORT).show()
    }

    override fun surfaceCreated(holder:SurfaceHolder){surfaceReady=true;startRenderer(holder)}
    override fun surfaceChanged(holder:SurfaceHolder,format:Int,width:Int,height:Int)=Unit
    override fun surfaceDestroyed(holder:SurfaceHolder){surfaceReady=false;stopRenderer()}

    private fun startRenderer(holder:SurfaceHolder){
        stopRenderer();running=true;val target=holder.surface
        renderThread=Thread({
            var created=false
            try{
                created=NativeEngineBridge.nativeCreateSurface(target)
                if(!created){runOnUiThread{alert.text="Vulkan: "+NativeEngineBridge.nativeGetStatus()};return@Thread}
                var previous=System.nanoTime()
                while(running&&surfaceReady&&target.isValid){
                    val start=System.nanoTime()
                    if(!resumed){Thread.sleep(80);previous=System.nanoTime();continue}
                    val dt=((start-previous)/1_000_000_000f).coerceIn(0f,0.05f);previous=start
                    simulation.advance(dt,FirstGameInput(moveX,moveY));updateScene();NativeEngineBridge.nativeRenderFrame()
                    if(start-lastHud>220_000_000L){lastHud=start;runOnUiThread{updateHud()}}
                    if(System.currentTimeMillis()-lastSave>15000L)saveGame()
                    if(simulation.state.gameCompleted&&!completedToast){completedToast=true;runOnUiThread{Toast.makeText(this,"Демо пройдено! Маяк достигнут.",Toast.LENGTH_LONG).show()}}
                    val wait=16_666_667L-(System.nanoTime()-start)
                    if(wait>0)Thread.sleep(wait/1_000_000L,(wait%1_000_000L).toInt())
                }
            }catch(t:Throwable){runOnUiThread{if(::alert.isInitialized)alert.text="Ошибка игрового цикла: "+t.javaClass.simpleName+" "+(t.message?:"")}}
            finally{if(created)try{NativeEngineBridge.nativeDestroySurface()}catch(_:Throwable){}}
        },"EllaFirstGameLoop").also{it.start()}
    }

    private fun stopRenderer(){
        running=false;val t=renderThread
        if(t!=null&&t!==Thread.currentThread())try{t.join(900)}catch(_:InterruptedException){Thread.currentThread().interrupt()}
        renderThread=null
    }
    override fun onResume(){super.onResume();resumed=true}
    override fun onPause(){resumed=false;saveGame();super.onPause()}
    override fun onDestroy(){saveGame();surfaceReady=false;stopRenderer();super.onDestroy()}
    @Deprecated("Deprecated in Android 13")
    override fun onBackPressed(){saveGame();super.onBackPressed()}
}
