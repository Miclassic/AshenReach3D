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
        assertTrue(ImageSceneActionPolicy.isModelingPrompt("чтоб создала 3Д модель"))
        assertTrue(ImageSceneActionPolicy.isModelingPrompt("чтобы она создала 3D-модель по фото"))
        assertTrue(ImageSceneActionPolicy.isModelingPrompt("сделала бы модель по фотографии"))
    }

    @Test
    fun imageModelingThatExplicitlyReferencesPhotoRequiresAnAttachment() {
        assertTrue(ImageSceneActionPolicy.requiresAttachedImage("Создай редактируемую 3D-модель по этому изображению"))
        assertTrue(ImageSceneActionPolicy.requiresAttachedImage("Сделай 3D-модель по фотографии"))
        assertTrue(ImageSceneActionPolicy.requiresAttachedImage("Create a 3D model from this image"))
        assertFalse(ImageSceneActionPolicy.requiresAttachedImage("Создай 3D-модель человеческого глаза"))
        assertFalse(ImageSceneActionPolicy.requiresAttachedImage("Проанализируй это изображение"))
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
    @Test
    fun automaticViewportReviewRemainsReadOnlyEvenWithCreationWordsInDescription() {
        val reviewPrompt = "Проведи визуальную проверку сцены. Исходное описание: Создай полноценную 3D-модель персонажа по фотографии."
        assertFalse(ImageSceneActionPolicy.isModelingRequest(reviewPrompt, isVisualReview = true))
    }

    @Test
    fun explicitPhotoModelingStillEnablesGeometryGeneration() {
        assertTrue(ImageSceneActionPolicy.isModelingRequest("Создай 3D модель из фото"))
    }

    @Test
    fun creationIntentWinsWhenPromptAlsoMentionsVisualReview() {
        val mixedPrompt = "Создай полноценную 3D-модель персонажа по фото. Проведи визуальную проверку сцены по реальному кадру viewport."
        assertFalse(ImageSceneActionPolicy.isVisualReviewRequest(mixedPrompt))
        assertTrue(ImageSceneActionPolicy.isModelingRequest(
            mixedPrompt,
            ImageSceneActionPolicy.isVisualReviewRequest(mixedPrompt)
        ))
    }

    @Test
    fun explicitReviewWithoutCreationIntentIsReadOnly() {
        val reviewPrompt = "Проведи визуальную проверку сцены по реальному кадру viewport."
        assertTrue(ImageSceneActionPolicy.isVisualReviewRequest(reviewPrompt))
        assertFalse(ImageSceneActionPolicy.isModelingRequest(
            reviewPrompt,
            ImageSceneActionPolicy.isVisualReviewRequest(reviewPrompt)
        ))
    }

    @Test
    fun internalReviewOverridesQuotedCreationDescription() {
        val reviewPrompt = "Проведи визуальную проверку сцены. Исходное описание: Создай полноценную 3D-модель персонажа."
        assertTrue(ImageSceneActionPolicy.isVisualReviewRequest(reviewPrompt, true))
        assertFalse(ImageSceneActionPolicy.isModelingRequest(reviewPrompt, true))
    }

}
