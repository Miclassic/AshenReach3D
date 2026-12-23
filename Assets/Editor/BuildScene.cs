using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;
using UnityEngine.SceneManagement;
using UnityEngine.EventSystems;
using System.IO;

public static class BuildScene {
    [MenuItem("Ashen Reach/Create Demo Scene")]
    public static void Create() {
        var scene=EditorSceneManager.NewScene(NewSceneSetup.EmptyScene,NewSceneMode.Single);
        var go=new GameObject("Ashen Reach Runtime"); go.AddComponent<AshenReachGame>();
        var events=new GameObject("EventSystem");
        events.AddComponent<EventSystem>();
        events.AddComponent<StandaloneInputModule>();
        Directory.CreateDirectory("Assets/Scenes");
        EditorSceneManager.SaveScene(scene,"Assets/Scenes/AshenReach.unity");
        EditorBuildSettings.scenes=new[]{new EditorBuildSettingsScene("Assets/Scenes/AshenReach.unity",true)};
        AssetDatabase.SaveAssets();
    }
    public static void EnsureScene() {
        if(!File.Exists("Assets/Scenes/AshenReach.unity")) Create();
        EditorBuildSettings.scenes=new[]{new EditorBuildSettingsScene("Assets/Scenes/AshenReach.unity",true)};
        PlayerSettings.productName="Ashen Reach 3D";
        PlayerSettings.companyName="Ashen Reach Studio";
        PlayerSettings.SetApplicationIdentifier(BuildTargetGroup.Android,"com.ashenreach.mobile");
        PlayerSettings.defaultInterfaceOrientation=UIOrientation.LandscapeLeft;
        PlayerSettings.Android.minSdkVersion=AndroidSdkVersions.AndroidApiLevel23;
        PlayerSettings.Android.targetArchitectures=AndroidArchitecture.ARM64;
    }
}
public class AndroidBuildPrep {
    public static void BeforeBuild() { BuildScene.EnsureScene(); }
}
