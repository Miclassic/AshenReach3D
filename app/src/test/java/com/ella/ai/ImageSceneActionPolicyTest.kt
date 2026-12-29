package com.ella.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageSceneActionPolicyTest {
    @Test
    fun recognizesRussianAndEnglishPhotoToThreeDRequests() {
        assertTrue(ImageSceneActionPolicy.isModelingPrompt("Создай 3D модель из фото"))
        assertTrue(ImageSceneActionPolicy.isModelingPrompt("Создай 3Д модель из фото"))
        assertTrue(ImageSceneActionPolicy.isModelingPrompt("Сделай 3Д-модель по фотографии"))
        assertTrue(ImageSceneActionPolicy.isModelingPrompt("Составь 3D-модель по фотографии"))
        assertTrue(ImageSceneActionPolicy.isModelingPrompt("Воссоздай 3D объект по изображению"))
        assertTrue(ImageSceneActionPolicy.isModelingPrompt("Create a 3D model from this image"))
    }

    @Test
    fun ordinaryImageAnalysisDoesNotBecomeModeling() {
        assertFalse(ImageSceneActionPolicy.isModelingPrompt("Проанализируй изображение"))
        assertFalse(ImageSceneActionPolicy.isModelingPrompt("Опиши видимые детали и ракурсы"))
    }

    @Test
    fun sceneActionsAreAllowedOnlyForExplicitImageModeling() {
        assertTrue(ImageSceneActionPolicy.shouldApplySceneActions(false, false))
        assertFalse(ImageSceneActionPolicy.shouldApplySceneActions(true, false))
        assertTrue(ImageSceneActionPolicy.shouldApplySceneActions(true, true))
    }
}
