import org.jetbrains.kotlin.gradle.dsl.JvmTarget

/*
 * The Compose UI both applications draw from — the player first.
 *
 * Library versions are pinned to the Compose Multiplatform release whose
 * Android artifacts are the androidx ones the phone app already runs (CMP
 * 1.10.x -> androidx 1.10.x, material3 1.7.3 -> androidx material3 1.3.1), so
 * depending on this module never moves the phone's Compose underneath it. The
 * desktop resolves its own newer versions over these at the top of its graph.
 *
 * The pin is the *Android* anchor only. On the JVM it is a floor, not a
 * ceiling — and there it matters which version compiles this module, because
 * the desktop resolves ui-desktop 1.12.0 / skiko 0.150.x at runtime. Skia's
 * Matrix33 became an inline float[9] between skiko 0.9 and 0.15
 * (`makeTranslate` went from returning a Matrix33 to a name-mangled float[]
 * overload), so bytecode compiled against 0.9 linked its object call and
 * crashed with NoSuchMethodError on the desktop the first time a lyric line
 * grew. Compiling the module against the version the desktop actually
 * resolves keeps the compile-time link and the runtime link the same.
 */
val cmp = "1.10.3"

/** What the desktop graph resolves; see the comment above. */
val CMP_DESKTOP =
    // Haze 1.7.x, which the Windows build uses (see desktopApp/build.gradle.kts), was compiled
    // against a ShaderBrush.createShader that returns skia's Shader; 1.12 changed that return
    // type, so on 1.12 every blur dies with NoSuchMethodError. Windows stays on the plugin's
    // own 1.10.3 / skiko 0.9; only Linux moves to 1.12.
    if (System.getProperty("os.name").contains("Windows", ignoreCase = true)) "1.10.3" else "1.12.0"

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.library")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val enableJvmTarget = gradle.startParameter.taskNames.isEmpty() ||
    gradle.startParameter.taskNames.any {
        it.contains("jvm", ignoreCase = true) ||
            it.contains("test", ignoreCase = true) ||
            it.contains("check", ignoreCase = true) ||
            it.contains("desktop", ignoreCase = true)
    }

kotlin {
    androidTarget {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
            freeCompilerArgs.add("-Xbackend-threads=0")
        }
    }

    if (enableJvmTarget) {
        jvm {
            compilerOptions {
                jvmTarget.set(JvmTarget.JVM_17)
                freeCompilerArgs.add("-Xbackend-threads=0")
            }
        }
    }

    applyDefaultHierarchyTemplate()

    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }

    sourceSets {
        // Both targets are JVMs, so the UI is written once against the JDK here
        // rather than in commonMain.
        val jvmSharedMain by creating {
            dependsOn(commonMain.get())
        }
        androidMain.get().dependsOn(jvmSharedMain)
        if (enableJvmTarget) {
            jvmMain.get().dependsOn(jvmSharedMain)
        }

        commonMain.dependencies {
            api(project(":shared"))
            api("org.jetbrains.compose.runtime:runtime:$cmp")
            api("org.jetbrains.compose.foundation:foundation:$cmp")
            api("org.jetbrains.compose.animation:animation:$cmp")
            api("org.jetbrains.compose.ui:ui:$cmp")
            api("org.jetbrains.compose.material3:material3:1.7.3")
            api("org.jetbrains.compose.material:material-icons-core:1.7.3")
            api("org.jetbrains.compose.components:components-resources:$cmp")
            api("org.jetbrains.androidx.lifecycle:lifecycle-runtime-compose:2.8.4")
            api("io.coil-kt.coil3:coil-compose:3.0.4")
            api("dev.chrisbanes.haze:haze:1.3.1")
            api("dev.chrisbanes.haze:haze-materials:1.3.1")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
        }
        if (enableJvmTarget) {
            // Compiled against what the desktop actually resolves, not the phone's
            // pin — see the CMP_DESKTOP comment at the top of this file. Skia's
            // Matrix33 changed shape between skiko 0.9 and 0.15, and bytecode built
            // against 0.9 NoSuchMethodError'd the desktop's 0.15 at draw time.
            jvmMain.dependencies {
                api("org.jetbrains.compose.ui:ui-desktop:$CMP_DESKTOP")
            }
            jvmTest.dependencies {
                implementation(kotlin("test"))
                implementation("junit:junit:4.13.2")
            }
        }
        androidMain.dependencies {
            // The phone's own versions, so nothing here moves them.
            implementation("androidx.activity:activity-compose:1.9.3")
            implementation("androidx.core:core-ktx:1.15.0")
            implementation("androidx.appcompat:appcompat:1.7.0")
            implementation("androidx.palette:palette-ktx:1.0.0")
        }
    }
}

android {
    namespace = "com.music.vibe.sharedui"
    compileSdk = 36
    defaultConfig {
        minSdk = 26
    }
    buildFeatures {
        resValues = false
        shaders = false
        buildConfig = false
        aidl = false
        renderScript = false
    }
}

composeCompiler {
    includeSourceInformation.set(false)
    includeTraceMarkers.set(false)
    stabilityConfigurationFiles.add(rootProject.layout.projectDirectory.file("compose_compiler_config.conf"))
    if (project.findProperty("composeCompilerReports") == "true") {
        val reportsDir = layout.buildDirectory.dir("compose_compiler")
        reportsDestination.set(reportsDir)
        metricsDestination.set(reportsDir)
    }
}

tasks.matching {
    it.name.contains("kmpPartiallyResolvedDependenciesChecker") ||
        it.name.contains("AarMetadata")
}.configureEach {
    enabled = false
}

compose.resources {
    publicResClass = true
    packageOfResClass = "com.music.vibe.sharedui.resources"
    generateResClass = always
}

val syncSharedUiStrings = tasks.register("syncSharedUiStrings") {
    description = "Synchronizes sharedUi composeResources string keys from app/src/main/res/values*/strings.xml"
    doLast {
        val appResDir = rootProject.file("app/src/main/res")
        val sharedResDir = project.file("src/commonMain/composeResources")
        val baseSharedStrings = File(sharedResDir, "values/strings.xml")
        if (!baseSharedStrings.exists() || !appResDir.exists()) return@doLast
        val factory = javax.xml.parsers.DocumentBuilderFactory.newInstance()
        fun extractKeys(file: File): Set<String> {
            if (!file.exists()) return emptySet()
            val doc = factory.newDocumentBuilder().parse(file)
            val result = linkedSetOf<String>()
            for (tag in listOf("string", "string-array", "plurals")) {
                val nodes = doc.getElementsByTagName(tag)
                for (i in 0 until nodes.length) {
                    val el = nodes.item(i) as org.w3c.dom.Element
                    val name = el.getAttribute("name")
                    if (name.isNotEmpty()) result.add(name)
                }
            }
            return result
        }
        val canonicalKeys = extractKeys(baseSharedStrings)
        if (canonicalKeys.isEmpty()) return@doLast

        sharedResDir.listFiles()?.filter { it.isDirectory && it.name.startsWith("values") }?.forEach { targetDir ->
            val targetFile = File(targetDir, "strings.xml")
            val sourceFile = File(File(appResDir, targetDir.name), "strings.xml")
            if (!sourceFile.exists() || !targetFile.exists()) return@forEach
            val existingKeys = extractKeys(targetFile)
            val missingKeys = canonicalKeys - existingKeys
            if (missingKeys.isEmpty()) return@forEach

            val sourceDoc = factory.newDocumentBuilder().parse(sourceFile)
            val targetDoc = factory.newDocumentBuilder().parse(targetFile)
            val targetRoot = targetDoc.documentElement
            var modified = false
            for (tag in listOf("string", "string-array", "plurals")) {
                val nodes = sourceDoc.getElementsByTagName(tag)
                for (i in 0 until nodes.length) {
                    val el = nodes.item(i) as org.w3c.dom.Element
                    val name = el.getAttribute("name")
                    if (name in missingKeys) {
                        val imported = targetDoc.importNode(el, true)
                        targetRoot.appendChild(targetDoc.createTextNode("    "))
                        targetRoot.appendChild(imported)
                        targetRoot.appendChild(targetDoc.createTextNode("\n"))
                        modified = true
                    }
                }
            }
            if (modified) {
                val transformer = javax.xml.transform.TransformerFactory.newInstance().newTransformer()
                transformer.transform(
                    javax.xml.transform.dom.DOMSource(targetDoc),
                    javax.xml.transform.stream.StreamResult(targetFile),
                )
            }
        }
    }
}

tasks.matching {
    it.name.startsWith("prepareComposeResourcesTaskFor") ||
        it.name.startsWith("convertXmlValueResourcesFor") ||
        it.name.startsWith("copyNonXmlValueResourcesFor")
}.configureEach {
    dependsOn(syncSharedUiStrings)
}


