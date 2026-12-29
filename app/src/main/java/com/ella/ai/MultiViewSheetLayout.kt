package com.ella.ai

/**
 * Deterministic panel layout for a user-provided four-view turnaround sheet.
 * Wide sheets are treated as four columns; square/portrait sheets as a 2x2 grid.
 */
data class MultiViewPanel(val left: Int, val top: Int, val width: Int, val height: Int)

object MultiViewSheetLayout {
    private val explicitFourView = Regex(
        "(?iu)(?:\\b4\\s*(?:х|x|-)\\s*(?:ракурс|вид)|\\bчетыр[её]х\\s*(?:ракурс|вид)|four\\s*[- ]?view|turnaround|multi[- ]view|front\\s*[/,].*back|нескольк[а-яё]*\\s+(?:ракурс[а-яё]*|вид[а-яё]*)|(?:ракурс[а-яё]*|вид[а-яё]*)\\s+(?:с\\s+нескольк[а-яё]*|нескольк[а-яё]*))"
    )

    fun isFourViewRequest(prompt: String, imageWidth: Int, imageHeight: Int): Boolean {
        if (imageWidth < 4 || imageHeight < 2) return false
        val creation = ImageSceneActionPolicy.isModelingPrompt(prompt)
        return explicitFourView.containsMatchIn(prompt) ||
            (creation && imageWidth.toFloat() / imageHeight.toFloat() >= 1.8f)
    }

    fun panels(imageWidth: Int, imageHeight: Int): List<MultiViewPanel> {
        require(imageWidth >= 4 && imageHeight >= 2) { "Image is too small for four-view splitting" }
        return if (imageWidth.toFloat() / imageHeight.toFloat() >= 1.65f) {
            (0 until 4).map { index ->
                val left = imageWidth * index / 4
                val right = imageWidth * (index + 1) / 4
                MultiViewPanel(left, 0, right - left, imageHeight)
            }
        } else {
            (0 until 4).map { index ->
                val column = index % 2
                val row = index / 2
                val left = imageWidth * column / 2
                val right = imageWidth * (column + 1) / 2
                val top = imageHeight * row / 2
                val bottom = imageHeight * (row + 1) / 2
                MultiViewPanel(left, top, right - left, bottom - top)
            }
        }
    }
}
