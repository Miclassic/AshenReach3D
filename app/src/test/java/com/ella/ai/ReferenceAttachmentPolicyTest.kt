package com.ella.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReferenceAttachmentPolicyTest {
    @Test fun ordinaryObjectCreationDoesNotAttachUnrequestedWebImages() {
        assertFalse(ReferenceAttachmentPolicy.shouldSearch("создай комнату с лампой и столом", false, false))
        assertFalse(ReferenceAttachmentPolicy.shouldSearch("сделай зелёную настольную лампу", false, false))
        assertFalse(ReferenceAttachmentPolicy.shouldSearch("Create a gaming chair", false, false))
        assertFalse(ReferenceAttachmentPolicy.shouldSearch("создай 3d модель стула", false, false))
    }

    @Test fun explicitReferenceSearchStillWorksForTextRequests() {
        assertTrue(ReferenceAttachmentPolicy.shouldSearch("найди фото игрового кресла", false, false))
        assertTrue(ReferenceAttachmentPolicy.shouldSearch("подбери изображения старинной лампы", false, false))
        assertTrue(ReferenceAttachmentPolicy.shouldSearch("find reference images of a chair", false, false))
    }

    @Test fun attachedUserPhotoModelingAndViewportReviewNeverSearchForExtraImages() {
        assertFalse(ReferenceAttachmentPolicy.shouldSearch("найди фото и создай модель", false, true))
        assertFalse(ReferenceAttachmentPolicy.shouldSearch("найди референс", true, false))
    }
}
