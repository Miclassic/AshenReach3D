package com.ella.ai

import java.util.Locale

/** Offline deterministic modeling knowledge. This is executable reference data, not neural training. */
object ModelingKnowledgeCore {
    private data class Rule(val id: String, val domain: String, val keywords: Set<String>, val priority: Int, val fact: String)

    private val rules = listOf(
        Rule("geometry-degenerate", "geometry", setOf("mesh", "сетка", "геометрия", "геометрию", "треугольник", "triangle", "vertex", "вершина", "normal", "нормаль"), 10,
            "Геометрия: проверяй конечность координат, диапазоны индексов и площадь каждого треугольника. Вырожденные грани исправляй до расчёта нормалей."),
        Rule("geometry-winding", "geometry", setOf("winding", "индексы", "ориентация", "нормаль", "normal", "backface", "поверхность"), 9,
            "Ориентация: согласованный порядок обхода вершин задаёт направление нормалей. Не исправляй видимость двусторонним рендерингом вместо исправления неверной ориентации."),
        Rule("topology-manifold", "topology", setOf("topology", "топология", "manifold", "многообразие", "edge", "ребро", "замкнут", "closed"), 10,
            "Топология: у замкнутой двухмногообразной поверхности каждое ребро принадлежит ровно двум граням. Открытые границы допустимы только как осознанная конструктивная особенность."),
        Rule("topology-seams", "topology", setOf("seam", "шов", "uv", "развертка", "unwrap", "текстура"), 7,
            "UV-швы могут требовать дублирования вершин на границе островов; это не должно создавать визуальные разрывы геометрии или неверные нормали."),
        Rule("curves-sweep", "geometry", setOf("curve", "кривая", "sweep", "труба", "изогнут", "дуга", "rail", "перила", "cable", "кабель"), 8,
            "Криволинейные детали строй sweep-поверхностью вдоль сглаженного пути с устойчивым локальным базисом; не заменяй изгибы цепочкой прямоугольных блоков."),
        Rule("lathe-profile", "geometry", setOf("lathe", "вращ", "профиль", "ножка", "ваза", "бутылка", "цилиндр", "turned"), 8,
            "Осесимметричные детали строй вращением профиля (lathe), задавая радиус по высоте; профиль должен описывать сужение, расширение и переходы."),
        Rule("lathe-axis", "geometry", setOf("lathe", "ось", "axis", "глаз", "радуж", "зрач", "ориентац", "front"), 10,
            "Ось lathe в генераторе по умолчанию локальная +Y. Для детали, которая должна смотреть вдоль +Z (например, фронтальная плоскость радужки или зрачка), задавай axis=\"z\"; не оставляй диск боком. После ориентации проверяй габариты по трём осям и согласованность нормалей с направлением поверхности."),
        Rule("extrusion-profile", "geometry", setOf("extrude", "экструз", "контур", "пластина", "панель", "силуэт", "profile"), 7,
            "Деталь с характерным плоским контуром создавай экструзией корректного непересекающегося профиля; проверяй выпуклость там, где алгоритм её требует."),
        Rule("bevel-hard-surface", "geometry", setOf("bevel", "фаска", "фасками", "hard", "surface", "край", "кромка", "металл", "дерево", "деревянный"), 8,
            "Фаска должна соответствовать масштабу детали и иметь достаточно сегментов для силуэта. Не используй фаску как замену конструктивным деталям и правильным пропорциям."),
        Rule("composition-parts", "assembly", setOf("part", "деталь", "деталями", "сборка", "assembly", "объект", "object", "редактируем", "иерархия", "component"), 10,
            "Составную модель разделяй на именованные детали со стабильными идентификаторами, локальными трансформациями и родительской сборкой; не объединяй независимо редактируемые части."),
        Rule("organic-anatomy", "organic", setOf("органич", "анатом", "глаз", "веки", "радуж", "роговиц", "склер", "iris", "eyelid", "cornea", "sclera", "organic", "anatomy", "facial", "face"), 10,
            "Органические и анатомические формы: строй объём как систему согласованных поверхностей и переходов, а не набор несвязанных шаров. Для глаза учитывай склеру, купол роговицы, радужку, зрачок, верхнее и нижнее веки, лимб, конъюнктиву и слёзный уголок; веки должны охватывать глазное яблоко плавными дугами, а не отсутствовать. Разделяй независимые слои, сохраняй непрерывность силуэта, толщину оболочек и анатомически правдоподобные пропорции. Сначала крупная форма, затем складки, кромки и мелкие детали. Для основных органических поверхностей используй не менее 48 сегментов и 24 колец, если лимиты меша позволяют; каждая самостоятельная часть остаётся редактируемой. Не называй непрозрачный материал прозрачным."),
        Rule("proportions", "design", setOf("пропорц", "размер", "масштаб", "силуэт", "reference", "референс", "shape", "форма"), 9,
            "Сначала согласуй общий силуэт и пропорции по крупным объёмам, затем добавляй вторичные детали. Детализация не исправляет неверный силуэт."),
        Rule("pbr-metallic", "materials", setOf("pbr", "материал", "material", "metallic", "металл", "roughness", "шероховат", "дерево", "деревянный", "wood"), 8,
            "PBR metallic и roughness — независимые параметры: metallic описывает металлический характер поверхности, roughness управляет распределением отражений. Не имитируй их одним цветом."),
        Rule("uv-layout", "uv", setOf("uv", "развертка", "unwrap", "texture", "текстура", "texel", "остров"), 8,
            "UV-острова размещай с учётом растяжения, швов и достаточного padding; texel density должен быть согласован между деталями одного набора текстур."),
        Rule("rig-hierarchy", "rigging", setOf("rig", "риг", "скелет", "skeleton", "bone", "кость", "skin", "skinning", "вес", "веса"), 9,
            "Риг строится как иерархия костей с осмысленными pivot и локальными осями. Skin weights должны быть нормализованы и распределены так, чтобы деформация не ломала объём."),
        Rule("animation-pose", "animation", setOf("animation", "анимация", "поза", "pose", "keyframe", "ключ", "движение", "motion"), 8,
            "Анимацию проверяй в крайних и промежуточных позах: диапазон суставов, пересечения частей, сохранение контакта с опорой и отсутствие резких скачков."),
        Rule("ik-fk", "animation", setOf("ik", "fk", "inverse", "кинемат", "сустав", "joint", "рука", "нога"), 7,
            "IK решает позиционную задачу конечной цепи, FK задаёт последовательные вращения. Выбирай метод по типу движения и проверяй ограничения суставов."),
        Rule("physics-collision", "physics", setOf("physics", "физика", "collision", "коллиз", "rigid", "масса", "центр", "устойчив"), 9,
            "Коллайдеры должны приближать объём и назначение объекта, а не повторять каждую декоративную грань. Проверяй центр масс, опорный многоугольник и устойчивость."),
        Rule("physics-cloth", "physics", setOf("cloth", "ткань", "мягк", "soft", "тряп", "одежда", "rope", "верёвка"), 6,
            "Для ткани и гибких тел нужны отдельные модели деформации, ограничения и параметры материала; обычная трансформация меша не является симуляцией ткани."),
        Rule("reference-uncertainty", "reference", setOf("фото", "image", "reference", "референс", "ракурс", "вид", "photo", "камера"), 10,
            "Один ракурс не доказывает форму скрытых сторон. Разделяй наблюдаемые признаки и допущения; не выдавай невидимые детали за факт."),
        Rule("qa-validation", "validation", setOf("провер", "validate", "validation", "качество", "quality", "ошибка", "defect", "repair"), 10,
            "После построения проверяй наличие всех деталей, bounds, индексы, вырожденные треугольники, manifold, нормали, UV, материалы и фактическую применимость операций."),
        Rule("qa-silhouette", "validation", setOf("silhouette", "силуэт", "сходство", "similarity", "сравнение", "reference", "референс"), 9,
            "Визуальная проверка сравнивает силуэт и пропорции при сопоставимом ракурсе и освещении; текстовый ответ модели не является доказательством качества меша."),
        Rule("performance-lod", "performance", setOf("lod", "оптимизац", "производитель", "fps", "память", "mobile", "мобиль", "android", "полигон"), 7,
            "Сохраняй исходную детализацию отдельно от runtime-представления. Для мобильного рендера используй подходящие LOD, mipmaps и бюджет draw calls/памяти."),
        Rule("workflow", "workflow", setOf("создай", "построй", "модель", "model", "предмет", "персонаж", "chair", "стул", "table", "стол", "vehicle", "машин", "дом"), 6,
            "Надёжный цикл: разобрать требования → определить компоненты и пропорции → построить геометрию → проверить сетки → назначить материалы/UV → собрать сцену → визуально проверить → исправить дефекты.")
    )

    private val stopWords = setOf("это", "для", "как", "что", "мне", "надо", "нужно", "создай", "сделай", "please", "make", "create", "with", "the", "and")

    private fun tokens(value: String): Set<String> = value.lowercase(Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .split(" ").filter { it.length >= 2 && it !in stopWords }.toSet()

    private fun matchesKeyword(keyword: String, queryTokens: Set<String>): Boolean {
        return tokens(keyword).any { key ->
            queryTokens.any { token ->
                token == key || (minOf(token.length, key.length) >= 4 &&
                    (token.startsWith(key) || key.startsWith(token)))
            }
        }
    }

    fun ruleCount(): Int = rules.size

    /** Returns relevant bounded facts without network access or a model call. */
    fun contextFor(query: String, limit: Int = 8): String {
        val queryTokens = tokens(query)
        if (queryTokens.isEmpty()) return ""
        val ranked = rules.mapNotNull { rule ->
            val matched = rule.keywords.count { keyword -> matchesKeyword(keyword, queryTokens) }
            if (matched == 0) null else (matched * 10 + rule.priority) to rule
        }.sortedWith(compareByDescending<Pair<Int, Rule>> { it.first }.thenBy { it.second.id })
            .take(limit.coerceIn(1, 12))
        if (ranked.isEmpty()) return ""
        return buildString {
            appendLine("АВТОНОМНОЕ ЯДРО ЗНАНИЙ ELLA (локальные инженерные правила, доступны без интернета и LLM):")
            ranked.forEachIndexed { index, item ->
                appendLine("${index + 1}. [${item.second.domain}] ${item.second.fact}")
            }
            append("Применяй эти правила как ограничения качества. Они не заменяют фактические проверки меша и не разрешают объявлять непроверенный результат готовым.")
        }
    }

    fun factIdsForTests(query: String): List<String> {
        val queryTokens = tokens(query)
        return rules.filter { rule -> rule.keywords.any { keyword -> matchesKeyword(keyword, queryTokens) } }
            .map { it.id }
    }
}
