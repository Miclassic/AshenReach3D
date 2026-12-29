package com.ella.ai

/**
 * Deterministic panel layout for user-provided turnaround sheets.
 * Two views are split into columns (or rows for a portrait sheet); four views
 * use four columns for wide strips and a 2x2 grid otherwise.
 */
data class MultiViewPanel(val left: Int, val top: Int, val width: Int, val height: Int)

object MultiViewSheetLayout {
    private val explicitFourView = Regex(
        "(?iu)(?:\\b4\\s*(?:х|x|-)\\s*(?:ракурс|вид)|\\bчетыр[её]х\\s*(?:ракурс|вид)|four\\s*[- ]?view|turnaround|multi[- ]view|front\\s*[/,].*back|нескольк[а-яё]*\\s+(?:ракурс[а-яё]*|вид[а-яё]*))"
    )
    private val explicitTwoView = Regex(
        "(?iu)(?:\\b2\\s*(?:(?:х|x|-)\\s*)?(?:ракурс|вид)|дву[хм]\\s+(?:ракурс[а-яё]*|вид[а-яё]*)|две\\s+(?:ракурс[а-яё]*|вид[а-яё]*)|two\\s*[- ]?view|front\\s*(?:and|и|/)\\s*back)"
    )

    fun panelCount(prompt: String, imageWidth: Int, imageHeight: Int): Int {
        if (imageWidth < 4 || imageHeight < 2) return 1
        if (explicitFourView.containsMatchIn(prompt)) return 4
        if (explicitTwoView.containsMatchIn(prompt)) return 2
        return if (ImageSceneActionPolicy.isModelingPrompt(prompt) &&
            imageWidth.toFloat() / imageHeight.toFloat() >= 1.8f) 4 else 1
    }

    fun isFourViewRequest(prompt: String, imageWidth: Int, imageHeight: Int): Boolean =
        panelCount(prompt, imageWidth, imageHeight) == 4

    fun panels(imageWidth: Int, imageHeight: Int, panelCount: Int = 4): List<MultiViewPanel> {
        require(imageWidth >= 4 && imageHeight >= 2) { "Image is too small for multi-view splitting" }
        require(panelCount == 2 || panelCount == 4) { "Only two-view and four-view sheets are supported" }
        val wide = imageWidth.toFloat() / imageHeight.toFloat() >= 1.25f
        return if (panelCount == 2) {
            if (wide) {
                (0 until 2).map { index ->
                    val left = imageWidth * index / 2
                    val right = imageWidth * (index + 1) / 2
                    MultiViewPanel(left, 0, right - left, imageHeight)
                }
            } else {
                (0 until 2).map { index ->
                    val top = imageHeight * index / 2
                    val bottom = imageHeight * (index + 1) / 2
                    MultiViewPanel(0, top, imageWidth, bottom - top)
                }
            }
        } else if (imageWidth.toFloat() / imageHeight.toFloat() >= 1.65f) {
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
