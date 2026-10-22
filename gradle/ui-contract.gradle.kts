// P4 UI contract generator (m4-m5-plan P4, 2.3): ui-contract/tokens.json and ui-contract/i18n/{en,ko}.json, the single
// source shared with web, become LarmuTokens.kt, LarmuStringArgs.kt and Compose MP resources values{,-ko}/strings.xml.
// Output is deterministic (sorted keys, fixed formatting, no timestamps). The task fails instead of generating when
// ko/en keys or placeholders differ, a key cannot become a resource name, {app} was left unreplaced, or a name collides
// with the engine strings that stay in androidApp res/values*.
import groovy.json.JsonSlurper
import java.math.BigDecimal
import java.math.RoundingMode

abstract class GenerateUiContract : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.RELATIVE) abstract val tokens: RegularFileProperty
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val i18n: DirectoryProperty
    /** androidApp res/values(-ko)/strings.xml: engine notification and ringing Activity strings keep living there. */
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val engineStrings: ConfigurableFileCollection
    @get:OutputDirectory abstract val kotlinDir: DirectoryProperty
    @get:OutputDirectory abstract val resourcesDir: DirectoryProperty

    @TaskAction fun generate() {
        val strings = Strings.load(i18n.get().asFile, engineStrings.files)
        val kotlin = kotlinDir.get().asFile.apply { deleteRecursively() }.resolve("app/larmu/ui/contract").apply { mkdirs() }
        kotlin.resolve("LarmuTokens.kt").writeText(Tokens.kotlin(JsonSlurper().parse(tokens.get().asFile) as Map<*, *>))
        kotlin.resolve("LarmuStringArgs.kt").writeText(strings.argsKotlin())
        val res = resourcesDir.get().asFile.apply { deleteRecursively() }
        // en is the default (values/), like androidApp res/values; ko is values-ko/.
        for ((dir, lang) in listOf("values" to "en", "values-ko" to "ko")) {
            res.resolve(dir).apply { mkdirs() }.resolve("strings.xml").writeText(strings.xml(lang))
        }
        logger.lifecycle("generateUiContract: ${strings.names.size} strings × ko/en, ${strings.args.size} formatted, tokens → LarmuTokens.kt")
    }

    class Strings(val names: Map<String, String>, val values: Map<String, Map<String, String>>, val args: Map<String, List<String>>) {
        fun xml(lang: String): String = buildString {
            append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
            append("<!-- Generated from ui-contract/i18n/$lang.json by generateUiContract. Do not edit. -->\n<resources>\n")
            for ((key, name) in names) {
                var text = values.getValue(lang).getValue(key)
                args[name]?.forEachIndexed { i, arg -> text = text.replace("{$arg}", "%${i + 1}\$s") }
                append("    <string name=\"").append(name).append("\">").append(escape(text)).append("</string>\n")
            }
            append("</resources>\n")
        }

        fun argsKotlin(): String = buildString {
            append("// Generated from ui-contract/i18n/*.json by generateUiContract (gradle/ui-contract.gradle.kts). Do not edit.\n")
            append("package app.larmu.ui.contract\n\n")
            append("/**\n * Placeholder order of every formatted string resource: `%1\$s` is the first name and so on, fixed by the order of\n")
            append(" * first appearance in the en text (ko may repeat or reorder them). Keys are resource names (`res.snack` → `res_snack`).\n */\n")
            append("object LarmuStringArgs {\n    val order: Map<String, List<String>> = mapOf(\n")
            for ((name, list) in args) append("        \"").append(name).append("\" to listOf(").append(list.joinToString(", ") { "\"$it\"" }).append("),\n")
            append("    )\n}\n")
        }

        companion object {
            private val placeholder = Regex("""\{(\w+)}""")
            private val composeFormat = Regex("""%\d+\$[ds]""")
            private val resourceName = Regex("[A-Za-z][A-Za-z0-9_]*")

            /** Compose MP keeps text verbatim apart from \uXXXX, \n, \t and \\ (XmlValuesConverterTask, 1.9.x). */
            fun escape(s: String): String = s.replace("\\", "\\\\").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\n", "\\n").replace("\t", "\\t")

            @Suppress("UNCHECKED_CAST")
            fun load(dir: File, engine: Set<File>): Strings {
                val values = listOf("en", "ko").associateWith { lang ->
                    (JsonSlurper().parse(dir.resolve("$lang.json")) as Map<String, Any?>).mapValues { (k, v) ->
                        v as? String ?: throw GradleException("ui-contract/i18n/$lang.json: $k is not a string")
                    }
                }
                val problems = mutableListOf<String>()
                val en = values.getValue("en"); val ko = values.getValue("ko")
                (en.keys - ko.keys).forEach { problems += "missing in ko.json: $it" }
                (ko.keys - en.keys).forEach { problems += "missing in en.json: $it" }
                val keys = en.keys.intersect(ko.keys).sorted()

                // a.b → a_b (and region.ko-KR → region_ko_KR): Compose MP accessors and Android resource names are identifiers.
                val names = keys.associateWith { it.replace('.', '_').replace('-', '_') }
                names.forEach { (k, n) -> if (!resourceName.matches(n)) problems += "$k: resource name $n is not an identifier" }
                names.entries.groupBy { it.value.lowercase() }.values.filter { it.size > 1 }
                    .forEach { group -> problems += "keys collide as resource names: ${group.map { it.key }}" }
                val engineNames = engine.flatMap { f -> Regex("""<(?:string|plurals|string-array)\s+name="([^"]+)"""").findAll(f.readText()).map { it.groupValues[1] }.toList() }
                    .map { it.lowercase() }.toSet()
                names.filterValues { it.lowercase() in engineNames }.forEach { (k, n) -> problems += "$k: $n collides with an androidApp res/values* string" }

                val args = sortedMapOf<String, List<String>>()
                for (k in keys) {
                    val perLang = values.mapValues { (_, m) -> m.getValue(k) }
                    perLang.forEach { (lang, v) ->
                        if ("{app}" in v) problems += "$lang $k: {app} left unreplaced (run ui-contract/scripts/extract-i18n.mjs)"
                        if (composeFormat.containsMatchIn(v)) problems += "$lang $k: literal %N\$s/%N\$d would be read as a format argument"
                        if ('{' in placeholder.replace(v, "") || '}' in placeholder.replace(v, "")) problems += "$lang $k: stray brace"
                    }
                    val order = placeholder.findAll(perLang.getValue("en")).map { it.groupValues[1] }.distinct().toList()
                    val koSet = placeholder.findAll(perLang.getValue("ko")).map { it.groupValues[1] }.toSet()
                    if (koSet != order.toSet()) problems += "$k: placeholders differ (en $order, ko $koSet)"
                    if (order.isNotEmpty()) args[names.getValue(k)] = order
                }
                if (problems.isNotEmpty()) throw GradleException("ui-contract/i18n: ${problems.size} problem(s)\n" + problems.joinToString("\n"))
                return Strings(names, values, args)
            }
        }
    }

    object Tokens {
        private fun camel(cssName: String) = cssName.split('-').mapIndexed { i, p -> if (i == 0) p else p.replaceFirstChar { it.uppercase() } }.joinToString("")
        private fun num(n: Any?) = BigDecimal(n.toString()).stripTrailingZeros().toPlainString()
        private fun float(n: Any?) = num(n) + "f"
        private fun dp(n: Any?) = num(n) + ".dp"

        /** #RRGGBB or rgba(r, g, b, a) → Color(0xAARRGGBB); alpha rounds half up like the browser's 8-bit channel. */
        fun color(css: Any?): String {
            val s = css.toString().trim()
            val argb = if (s.startsWith("#") && s.length == 7) "FF" + s.substring(1).uppercase() else {
                val m = Regex("""rgba\(\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)\s*,\s*([\d.]+)\s*\)""").matchEntire(s) ?: throw GradleException("tokens.json: unsupported color $s")
                val (r, g, b, a) = m.destructured
                val alpha = BigDecimal(a).multiply(BigDecimal(255)).setScale(0, RoundingMode.HALF_UP).toInt()
                listOf(alpha, r.toInt(), g.toInt(), b.toInt()).joinToString("") { "%02X".format(it) }
            }
            return "Color(0x$argb)"
        }

        @Suppress("UNCHECKED_CAST")
        fun kotlin(t: Map<*, *>): String = buildString {
            fun map(m: Any?, vararg path: String): Map<String, Any?> = path.fold(m) { acc, p -> (acc as Map<*, *>)[p] } as Map<String, Any?>
            append("// Generated from ui-contract/tokens.json by generateUiContract (gradle/ui-contract.gradle.kts). Do not edit.\n")
            append("package app.larmu.ui.contract\n\n")
            append("import androidx.compose.animation.core.CubicBezierEasing\nimport androidx.compose.ui.graphics.Color\nimport androidx.compose.ui.unit.Dp\n")
            append("import androidx.compose.ui.unit.dp\nimport androidx.compose.ui.unit.sp\nimport kotlin.math.PI\n\n")
            append("/** Design tokens (design/final/css/tokens.css). Names are the CSS custom property names in camelCase (`--ink-2` → `ink2`). */\n")
            append("object LarmuTokens {\n")

            // Sky: 4 stops + glow + stars per stage, each stage tied to its theme; order is the clockwise interpolation path.
            val sky = map(t, "sky"); val stages = map(sky, "stages"); val skyKeys = listOf("s1", "s2", "s3", "s4", "glow")
            append("    data class SkyStage(val name: String, val theme: String, ")
            append(skyKeys.joinToString(", ") { "val $it: Color" }).append(", val stars: Float)\n\n")
            append("    object Sky {\n")
            for ((name, v) in stages) {
                val s = v as Map<String, Any?>
                append("        val $name = SkyStage(\"$name\", \"${s["theme"]}\", ").append(skyKeys.joinToString(", ") { color(s[it]) })
                append(", ${float(s["stars"])})\n")
            }
            append("        /** Clockwise path used when the stage changes. */\n")
            append("        val order: List<SkyStage> = listOf(${(sky["order"] as List<*>).joinToString(", ")})\n")
            append("        /** ‘항상 어둡게’ uses this stage at every hour. */\n        val alwaysDark: SkyStage = ${sky["alwaysDark"]}\n    }\n\n")

            // Themes: ink/glass/accent colours + shadows; withoutBlur() swaps glass tokens for the solid fallbacks.
            val theme = map(t, "theme"); val themes = map(theme, "themes")
            val first = themes.values.first() as Map<String, Any?>
            val colorKeys = map(first, "colors").keys.toList(); val shadowKeys = map(first, "shadows").keys.toList()
            themes.forEach { (name, v) ->
                val th = v as Map<String, Any?>
                if (map(th, "colors").keys.toList() != colorKeys || map(th, "shadows").keys.toList() != shadowKeys) throw GradleException("tokens.json: theme $name keys differ from ${themes.keys.first()}")
            }
            append("    data class Shadow(val y: Dp, val blur: Dp, val color: Color)\n\n")
            append("    data class ThemeColors(\n        val name: String,\n")
            colorKeys.forEach { append("        val ${camel(it)}: Color,\n") }
            shadowKeys.forEach { append("        val ${camel(it)}: Shadow,\n") }
            append("    ) {\n        /** Blur unavailable (API 29–30, low-RAM, battery saver): glass becomes a translucent solid. */\n")
            append("        fun withoutBlur(): ThemeColors = copy(")
            append(map(theme, "noBlur").entries.joinToString(", ") { (k, v) -> "${camel(k)} = ${camel(v.toString())}" }).append(")\n    }\n\n")
            append("    object Theme {\n")
            themes.forEach { (name, v) ->
                val th = v as Map<String, Any?>
                append("        val $name = ThemeColors(\n            name = \"$name\",\n")
                map(th, "colors").forEach { (k, c) -> append("            ${camel(k)} = ${color(c)},\n") }
                map(th, "shadows").forEach { (k, s) ->
                    val sh = s as Map<String, Any?>
                    append("            ${camel(k)} = Shadow(${dp(sh["y"])}, ${dp(sh["blur"])}, ${color(sh["color"])}),\n")
                }
                append("        )\n")
            }
            append("    }\n\n")

            // Type: rem → sp (1rem = 16sp); big numerals also carry a dp cap (CSS min(rem, px)).
            val type = map(t, "typography")
            append("    object Type {\n")
            append("        val fontFamilies: List<String> = listOf(${(type["font"] as List<*>).joinToString(", ") { "\"$it\"" }})\n")
            map(type, "size").forEach { (k, v) ->
                val s = v as Map<String, Any?>
                append("        val ${camel(k)} = ${num(BigDecimal(s["rem"].toString()).multiply(BigDecimal(16)))}.sp\n")
                if (s["maxPx"] != null) append("        val ${camel(k)}Max = ${dp(s["maxPx"])}\n")
            }
            map(type, "weight").forEach { (k, v) -> append("        const val ${camel(k)}: Int = ${num(v)}\n") }
            append("    }\n\n")

            for ((obj, group) in listOf("Spacing" to "spacing", "Radius" to "radius", "Size" to "size", "Blur" to "blur")) {
                append("    object $obj {\n")
                map(t, group).forEach { (k, v) -> append("        val ${camel(k)} = ${dp(v)}\n") }
                append("    }\n\n")
            }

            // Motion: named springs are (response s, damping ratio); Compose spring(dampingRatio, stiffness = (2π / response)²).
            val motion = map(t, "motion")
            append("    data class Spring(val response: Float, val dampingRatio: Float) {\n")
            append("        val stiffness: Float get() = (2 * PI / response).let { (it * it).toFloat() }\n    }\n\n")
            append("    object Motion {\n")
            map(motion, "easing").forEach { (k, v) -> append("        val ${camel(k)} = CubicBezierEasing(${(v as List<*>).joinToString(", ") { float(it) }})\n") }
            map(motion, "springs").forEach { (k, v) ->
                val s = v as Map<String, Any?>
                append("        val ${camel(k)} = Spring(${float(s["response"])}, ${float(s["damping"])})\n")
            }
            append("    }\n}\n")
        }
    }
}

// Registered here and wired by the consumer: kotlinDir is a Kotlin source dir, resourcesDir the Compose MP resources dir.
tasks.register<GenerateUiContract>("generateUiContract") {
    group = "build"
    description = "Generates LarmuTokens.kt, LarmuStringArgs.kt and Compose MP strings from ui-contract/."
    val contract = rootProject.layout.projectDirectory.dir("ui-contract")
    tokens.set(contract.file("tokens.json"))
    i18n.set(contract.dir("i18n"))
    engineStrings.from(rootProject.fileTree("androidApp/src/main/res") { include("values*/strings.xml") })
    kotlinDir.set(layout.buildDirectory.dir("generated/ui-contract/kotlin"))
    resourcesDir.set(layout.buildDirectory.dir("generated/ui-contract/composeResources"))
}
