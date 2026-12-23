using UnityEngine;
using UnityEngine.EventSystems;
using UnityEngine.UI;
using System.Collections.Generic;

public class AshenReachGame : MonoBehaviour
{
    class Mob { public Transform t; public float hp=60, attackTimer; }
    Transform hero, cameraRig;
    Camera cam;
    readonly List<Mob> mobs = new List<Mob>();
    Vector2 move;
    int level=1, xp=0, shards=0, kills=0;
    float hp=100, attackCd, novaCd;
    Text stats;
    Material heroMat, enemyMat, floorMat, stoneMat;
    Vector2 touchStart;
    int moveFinger=-1;
    bool attackQueued, novaQueued;

    void Start() {
        Application.targetFrameRate=60;
        QualitySettings.SetQualityLevel(2);
        BuildWorld(); BuildHero(); BuildUI();
        for(int i=0;i<8;i++) SpawnMob();
    }
    Material Mat(Color c, float metallic=0f) {
        var m=new Material(Shader.Find("Standard")); m.color=c;
        m.SetFloat("_Metallic",metallic); m.SetFloat("_Glossiness",.35f); return m;
    }
    GameObject Cube(string n, Vector3 p, Vector3 s, Material m) {
        var g=GameObject.CreatePrimitive(PrimitiveType.Cube); g.name=n; g.transform.position=p; g.transform.localScale=s; g.GetComponent<Renderer>().material=m; return g;
    }
    void BuildWorld() {
        floorMat=Mat(new Color(.12f,.15f,.16f)); stoneMat=Mat(new Color(.23f,.25f,.24f));
        enemyMat=Mat(new Color(.38f,.12f,.09f));
        Cube("Ancient stone floor",Vector3.zero,new Vector3(80,.5f,80),floorMat);
        for(int i=-8;i<=8;i++) {
            Cube("Floor seam",new Vector3(i*4,.26f,0),new Vector3(.045f,.02f,80),stoneMat);
            Cube("Floor seam",new Vector3(0,.26f,i*4),new Vector3(80,.02f,.045f),stoneMat);
        }
        for(int i=0;i<18;i++) {
            float a=i*2.399f, r=8+(i%5)*3;
            var pillar=Cube("Broken ruin pillar",new Vector3(Mathf.Cos(a)*r,1.4f,Mathf.Sin(a)*r),new Vector3(1.1f,2.8f,1.1f),stoneMat);
            pillar.transform.rotation=Quaternion.Euler(0,i*23,8*(i%3));
        }
        RenderSettings.ambientLight=new Color(.34f,.37f,.4f);
        var sun=new GameObject("Moonlight").AddComponent<Light>(); sun.type=LightType.Directional; sun.intensity=1.15f; sun.color=new Color(.68f,.75f,1f); sun.transform.rotation=Quaternion.Euler(48,-32,0);
        var fill=new GameObject("Torch glow").AddComponent<Light>(); fill.type=LightType.Point; fill.range=18; fill.intensity=3; fill.color=new Color(1f,.42f,.16f); fill.transform.position=new Vector3(2,4,2);
    }
    void BuildHero() {
        hero=new GameObject("Wanderer").transform; hero.position=new Vector3(0,.2f,0);
        heroMat=Mat(new Color(.16f,.29f,.38f),.45f);
        var body=GameObject.CreatePrimitive(PrimitiveType.Capsule); body.name="Armored wanderer"; body.transform.SetParent(hero); body.transform.localPosition=new Vector3(0,.9f,0); body.transform.localScale=new Vector3(.75f,1.05f,.65f); body.GetComponent<Renderer>().material=heroMat;
        var head=GameObject.CreatePrimitive(PrimitiveType.Sphere); head.transform.SetParent(hero); head.transform.localPosition=new Vector3(0,1.75f,0); head.transform.localScale=Vector3.one*.42f; head.GetComponent<Renderer>().material=Mat(new Color(.72f,.62f,.48f));
        var blade=Cube("Steel blade",new Vector3(.48f,1.15f,.18f),new Vector3(.12f,.9f,.16f),Mat(new Color(.68f,.72f,.76f),.8f)); blade.transform.SetParent(hero); blade.transform.localPosition=new Vector3(.48f,1.1f,.18f); blade.transform.localRotation=Quaternion.Euler(0,0,-22);
        var camObj=new GameObject("Isometric camera"); cam=camObj.AddComponent<Camera>(); cam.fieldOfView=38; cam.nearClipPlane=.1f; cam.farClipPlane=150; cam.transform.position=new Vector3(0,13,-13); cam.transform.rotation=Quaternion.Euler(42,0,0); camObj.AddComponent<AudioListener>();
        cameraRig=cam.transform;
    }
    void SpawnMob() {
        float a=Random.value*Mathf.PI*2, r=9+Random.value*15;
        var root=new GameObject("Ash fiend").transform; root.position=new Vector3(Mathf.Cos(a)*r,.15f,Mathf.Sin(a)*r);
        var torso=GameObject.CreatePrimitive(PrimitiveType.Capsule); torso.transform.SetParent(root); torso.transform.localPosition=new Vector3(0,.75f,0); torso.transform.localScale=new Vector3(.9f,.95f,.8f); torso.GetComponent<Renderer>().material=enemyMat;
        var skull=GameObject.CreatePrimitive(PrimitiveType.Sphere); skull.transform.SetParent(root); skull.transform.localPosition=new Vector3(0,1.48f,.05f); skull.transform.localScale=Vector3.one*.48f; skull.GetComponent<Renderer>().material=Mat(new Color(.55f,.34f,.25f));
        mobs.Add(new Mob{t=root});
    }
    void BuildUI() {
        var canvasObj=new GameObject("HUD"); var canvas=canvasObj.AddComponent<Canvas>(); canvas.renderMode=RenderMode.ScreenSpaceOverlay;
        canvasObj.AddComponent<CanvasScaler>().uiScaleMode=CanvasScaler.ScaleMode.ScaleWithScreenSize;
        canvasObj.AddComponent<GraphicRaycaster>();
        stats=MakeText(canvas.transform,"ASHEN REACH 3D   |   УРОВЕНЬ 1\nЖИЗНЬ 100/100   ОПЫТ 0/100",22,TextAnchor.UpperLeft,new Vector2(18,-18),new Vector2(600,90));
        MakeText(canvas.transform,"ЛЕВЫЙ НИЖНИЙ УГОЛ — ДВИЖЕНИЕ\nПРАВАЯ СТОРОНА — АТАКА / ВСПЛЕСК",15,TextAnchor.LowerLeft,new Vector2(18,18),new Vector2(700,60));
        MakeButton(canvas.transform,"⚔  УДАР",new Vector2(-175,100),()=>attackQueued=true);
        MakeButton(canvas.transform,"✦  ВСПЛЕСК",new Vector2(-85,100),()=>novaQueued=true);
    }
    Text MakeText(Transform parent,string s,int size,TextAnchor anchor,Vector2 pos,Vector2 dims) {
        var g=new GameObject("Text"); g.transform.SetParent(parent,false); var t=g.AddComponent<Text>(); t.text=s;t.font=Resources.GetBuiltinResource<Font>("Arial.ttf");t.fontSize=size;t.color=new Color(.94f,.87f,.72f);t.alignment=anchor;
        var r=t.rectTransform;r.anchorMin=anchor==TextAnchor.LowerLeft?new Vector2(0,0):new Vector2(0,1);r.anchorMax=r.anchorMin;r.pivot=anchor==TextAnchor.LowerLeft?new Vector2(0,0):new Vector2(0,1);r.anchoredPosition=pos;r.sizeDelta=dims;return t;
    }
    void MakeButton(Transform parent,string label,Vector2 offset,UnityEngine.Events.UnityAction action) {
        var g=new GameObject(label);g.transform.SetParent(parent,false);var img=g.AddComponent<Image>();img.color=new Color(.18f,.15f,.12f,.92f);
        var b=g.AddComponent<Button>();b.targetGraphic=img;b.onClick.AddListener(action);
        var rt=g.GetComponent<RectTransform>();rt.anchorMin=new Vector2(1,0);rt.anchorMax=new Vector2(1,0);rt.pivot=new Vector2(1,0);rt.anchoredPosition=offset;rt.sizeDelta=new Vector2(142,66);
        var txt=MakeText(g.transform,label,17,TextAnchor.MiddleCenter,Vector2.zero,new Vector2(140,64));txt.rectTransform.anchorMin=Vector2.zero;txt.rectTransform.anchorMax=Vector2.one;txt.rectTransform.offsetMin=Vector2.zero;txt.rectTransform.offsetMax=Vector2.zero;
    }
    void Update() {
        ReadTouch(); attackCd-=Time.deltaTime; novaCd-=Time.deltaTime;
        Vector3 dir=new Vector3(move.x,0,move.y); if(dir.sqrMagnitude>.04f){hero.position+=dir.normalized*5.2f*Time.deltaTime;hero.forward=dir.normalized;}
        if(attackQueued && attackCd<=0){Damage(34,3.2f);attackCd=.42f;} attackQueued=false;
        if(novaQueued && novaCd<=0){Damage(52,6.5f);novaCd=3.5f;} novaQueued=false;
        foreach(var m in mobs.ToArray()) if(m.t){Vector3 d=hero.position-m.t.position;d.y=0;if(d.magnitude>1.45f)m.t.position+=d.normalized*2.0f*Time.deltaTime;else if(Time.time>m.attackTimer){hp=Mathf.Max(0,hp-5);m.attackTimer=Time.time+.8f;}}
        if(hp<=0){hp=100;hero.position=Vector3.zero;}
        cameraRig.position=Vector3.Lerp(cameraRig.position,hero.position+new Vector3(0,13,-13),Time.deltaTime*5);cameraRig.LookAt(hero.position+Vector3.up*.6f);
        stats.text=$"ASHEN REACH 3D   |   УРОВЕНЬ {level}\nЖИЗНЬ {Mathf.CeilToInt(hp)}/100   ОПЫТ {xp}/100     УБИЙСТВ {kills}   ОСКОЛКИ {shards}";
    }
    void ReadTouch() {
        move=Vector2.zero;
        foreach(Touch t in Input.touches) {
            Vector2 p=t.position;
            if(p.x<Screen.width*.48f) {
                if(t.phase==TouchPhase.Began){touchStart=p;moveFinger=t.fingerId;}
                if(t.fingerId==moveFinger && (t.phase==TouchPhase.Moved||t.phase==TouchPhase.Stationary)){Vector2 d=(p-touchStart)/85f;move=Vector2.ClampMagnitude(d,1);}
                if(t.fingerId==moveFinger&&(t.phase==TouchPhase.Ended||t.phase==TouchPhase.Canceled))moveFinger=-1;
            } else if(t.phase==TouchPhase.Began) { if(p.y<Screen.height*.42f)novaQueued=true;else attackQueued=true; }
        }
        if(Input.touchCount==0 && Input.GetMouseButton(0)) {float x=Input.mousePosition.x; if(x<Screen.width*.48f)move=new Vector2(Input.GetAxis("Mouse X"),Input.GetAxis("Mouse Y"));}
    }
    void Damage(float damage,float range) {
        for(int i=mobs.Count-1;i>=0;i--) {
            var m=mobs[i];if(!m.t)continue;
            if(Vector3.Distance(hero.position,m.t.position)<=range){m.hp-=damage;
                if(m.hp<=0){Destroy(m.t.gameObject);mobs.RemoveAt(i);xp+=25;shards++;kills++;if(xp>=100){xp-=100;level++;hp=100;}}
            }
        }
        while(mobs.Count<8)SpawnMob();
    }
}
