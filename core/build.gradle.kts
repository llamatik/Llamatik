import com.android.build.api.dsl.LibraryExtension
import org.gradle.jvm.tasks.Jar

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    id("com.android.library")
    id("org.jetbrains.dokka") version "2.1.0"
    id("maven-publish")
    id("signing")
}

group = "com.llamatik"
version = (System.getenv("RELEASE_VERSION") ?: "0.0.0-SNAPSHOT")

// Choose ONE min iOS version and use it everywhere
val minIos = "16.6"

fun Project.propString(name: String): String? =
    findProperty(name)?.toString()?.takeIf { it.isNotBlank() }

fun canExec(path: String?): Boolean {
    if (path.isNullOrBlank()) return false
    val f = File(path)
    return f.exists() && f.canExecute()
}

fun existingDir(path: String?): String? {
    if (path.isNullOrBlank()) return null
    val f = File(path)
    return if (f.exists() && f.isDirectory) f.absolutePath else null
}

// Extra flags appended to the native CMake configure steps (Apple, desktop JNI,
// Android), so backends like Vulkan or CUDA can be enabled without editing this
// script, e.g.:
//   ./gradlew :core:build -Pllamatik.cmake.args="-DGGML_VULKAN=ON"
// Falls back to the LLAMATIK_CMAKE_ARGS environment variable (same precedent as
// LLAMATIK_SKIP_NATIVE_BUILD). Values are split on whitespace, so flags that
// contain spaces are not supported.
val extraCmakeArgs: List<String> =
    (propString("llamatik.cmake.args") ?: System.getenv("LLAMATIK_CMAKE_ARGS"))
        ?.split(Regex("\\s+"))
        ?.filter { it.isNotBlank() }
        .orEmpty()

// Optional native components. whisper.cpp (speech-to-text) and stable-diffusion.cpp (image/video
// generation) are large; both are built by default. Exclude either one to get a smaller library:
//   ./gradlew :core:assembleRelease -Pllamatik.whisper=false -Pllamatik.stableDiffusion=false
// Env var fallbacks: LLAMATIK_WHISPER / LLAMATIK_STABLE_DIFFUSION (same precedent as
// LLAMATIK_CMAKE_ARGS). The matching Kotlin APIs stay available but report failure at runtime
// (initModel returns false, or the JNI call throws UnsatisfiedLinkError on Android/desktop).
fun Project.featureFlag(property: String, env: String): Boolean =
    (propString(property) ?: System.getenv(env))?.toBooleanStrictOrNull() ?: true

val withWhisper: Boolean = featureFlag("llamatik.whisper", "LLAMATIK_WHISPER")
val withStableDiffusion: Boolean = featureFlag("llamatik.stableDiffusion", "LLAMATIK_STABLE_DIFFUSION")

// CMake switches consumed by every native build (Apple, desktop JNI, Android, WASM).
val featureCmakeArgs: List<String> = listOf(
    "-DLLAMATIK_WHISPER=${if (withWhisper) "ON" else "OFF"}",
    "-DLLAMATIK_STABLE_DIFFUSION=${if (withStableDiffusion) "ON" else "OFF"}",
)

// Android arm64-v8a ships every ggml CPU variant (ARMv8.0 baseline through ARMv9.2 with dot
// product, fp16, i8mm, SVE, SME) and selects the best one the device supports at runtime, so
// modern phones use their faster int8/fp16 instructions while baseline devices keep working.
// Opt out (single ARMv8.0 build) with:
//   ./gradlew :core:assembleRelease -Pllamatik.android.cpuVariants=false
val androidCpuVariants: Boolean =
    propString("llamatik.android.cpuVariants")?.toBooleanStrictOrNull() ?: true

// Resolve EMSDK root in a way that works in Android Studio (no shell env needed).
fun Project.resolveEmsdkRoot(): String? {
    // 1) Gradle properties (IDE-safe)
    propString("EMSDK")?.let { existingDir(it)?.let { d -> return d } }
    propString("EMSDK_PATH")?.let { existingDir(it)?.let { d -> return d } }

    // 2) Environment variables (terminal / CI)
    existingDir(System.getenv("EMSDK"))?.let { return it }

    // 3) Common local layout: <repoParent>/emsdk (your setup: AndroidStudioProjects/emsdk)
    val parent = rootDir.parentFile
    existingDir(parent.resolve("emsdk").absolutePath)?.let { return it }

    // 4) Another common layout: <repoRoot>/emsdk
    existingDir(rootDir.resolve("emsdk").absolutePath)?.let { return it }

    return null
}

fun Project.resolveEmsdkToolOrNull(name: String, emsdkRoot: String?): String? {
    // Allow overrides in gradle.properties / env:
    // EMCMAKE_PATH=/full/path/to/emcmake
    // EMMAKE_PATH=/full/path/to/emmake
    val key = "${name.uppercase()}_PATH"
    propString(key)?.let { if (canExec(it)) return it }
    System.getenv(key)?.let { if (canExec(it)) return it }

    if (!emsdkRoot.isNullOrBlank()) {
        // If EMSDK root known, tools live here:
        // $EMSDK/upstream/emscripten/<tool>  (Unix)
        // $EMSDK/upstream/emscripten/<tool>.bat (Windows)
        val isWindows = System.getProperty("os.name").lowercase().contains("win")
        val toolNames = if (isWindows) listOf("$name.bat", "$name.cmd", "$name.exe", name) else listOf(name)

        for (toolName in toolNames) {
            val p = File(emsdkRoot, "upstream/emscripten/$toolName").absolutePath
            val f = File(p)
            if (f.exists()) {
                if (!f.canExecute() && !isWindows) {
                    logger.warn("Found $name at $p but it's not executable. CI cache can strip +x. " +
                            "Fix by chmod +x in workflow, or set ${key} to a valid executable.")
                }
                // return it anyway; ensureToolAtExecutionTime will fail with a good message if needed
                return p
            }
        }
    }

    // As a last resort, let it be resolved from PATH at execution time.
    // (We DO NOT throw here, otherwise Android Studio sync fails.)
    return null
}

fun Project.ensureToolAtExecutionTime(toolLabel: String, resolvedPathOrName: String): String {
    // If it's an absolute path, verify it exists.
    if (resolvedPathOrName.contains(File.separatorChar)) {
        val f = file(resolvedPathOrName)
        if (!f.exists()) {
            throw GradleException("Cannot find '$toolLabel' at: ${f.absolutePath}")
        }
        if (!f.canExecute()) {
            throw GradleException(
                "Cannot execute '$toolLabel' at: ${f.absolutePath}\n" +
                        "On CI, this is often fixed by: chmod +x ${f.absolutePath}\n" +
                        "Or set ${toolLabel.uppercase()}_PATH in gradle.properties."
            )
        }
        return f.absolutePath
    }

    // Otherwise it's a bare command (e.g. "emcmake") → rely on PATH at runtime.
    return resolvedPathOrName
}

kotlin {
    androidTarget {
        publishLibraryVariants("release")
    }

    jvm()

    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs {
        browser()
    }

    iosX64()
    iosArm64()
    iosSimulatorArm64()

    targets.withType<org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget> {
        binaries.framework {
            baseName = "llamatik"
            isStatic = true
            linkerOpts("-Wl,-no_implicit_dylibs")
            freeCompilerArgs += listOf("-Xbinary=bundleId=com.llamatik.core")
            freeCompilerArgs += "-Xoverride-konan-properties=osVersionMin.ios=16.6"
        }
    }

    fun findTool(name: String, extraCandidates: List<String> = emptyList()): String {
        propString("${name.uppercase()}_PATH")?.let { if (file(it).canExecute()) return it }
        System.getenv("${name.uppercase()}_PATH")?.let { if (file(it).canExecute()) return it }

        val isWindows = System.getProperty("os.name").lowercase().contains("win")
        val exeSuffix = if (isWindows) ".exe" else ""
        val candidates = mutableListOf(
            "/opt/homebrew/bin/$name",                              // macOS Homebrew arm64
            "/usr/local/bin/$name",                                 // macOS Homebrew x86_64 / Linux
            "/usr/bin/$name",                                       // Linux system
            "C:/Program Files/CMake/bin/$name$exeSuffix",          // Windows default CMake install
            "C:/Program Files (x86)/CMake/bin/$name$exeSuffix"     // Windows x86 install
        )
        candidates.addAll(extraCandidates)

        for (p in candidates) if (file(p).canExecute()) return p

        // Fall back to bare name so PATH resolution happens at task execution time.
        // This avoids a Gradle sync failure on Windows / Linux where the tool is on
        // PATH but not in the candidate directories above.
        logger.warn(
            "Cannot find '$name' in known locations. " +
                    "Falling back to bare command — ensure it is on PATH or set " +
                    "${name.uppercase()}_PATH in gradle.properties."
        )
        return name
    }

    val cmakePath = findTool("cmake")

    val hostOsName = System.getProperty("os.name").lowercase()
    val isMacHost = hostOsName.contains("mac")

    // ---- WASM (Emscripten) tools ----
    val emsdkRoot: String? = resolveEmsdkRoot()
    val emscriptenBinDir: String? = emsdkRoot?.let { File(it, "upstream/emscripten").absolutePath }

    val emcmakePath: String = resolveEmsdkToolOrNull("emcmake", emsdkRoot) ?: "emcmake"
    val emmakePath: String = resolveEmsdkToolOrNull("emmake", emsdkRoot) ?: "emmake"

    // ------------------------------------------------------------
    // iOS native build / merge tasks (MAC-ONLY)
    // ------------------------------------------------------------
    if (isMacHost) {
        val libtoolPath = findTool("libtool")

        listOf(
            Triple(iosX64(), "x86_64", "iPhoneSimulator"),
            Triple(iosArm64(), "arm64", "iPhoneOS"),
            Triple(iosSimulatorArm64(), "arm64", "iPhoneSimulator")
        ).forEach { (arch, archName, sdkName) ->
            val cmakeBuildDir = layout.buildDirectory
                .dir("llama-cmake/$sdkName/${arch.name}")
                .get()
                .asFile
            val buildTaskName = "buildLlamaCMake${arch.name.replaceFirstChar { it.uppercase() }}"

            tasks.register(buildTaskName, Exec::class) {
                doFirst {
                    val sourceDir = projectDir.resolve("cmake/llama-wrapper")
                    val buildDir = cmakeBuildDir
                    val sdk = when (sdkName) {
                        "iPhoneSimulator" -> "iphonesimulator"
                        "iPhoneOS" -> "iphoneos"
                        else -> "macosx"
                    }
                    val sdkPathProvider = providers.exec {
                        commandLine("xcrun", "--sdk", sdk, "--show-sdk-path")
                    }.standardOutput.asText.map { it.trim() }
                    val systemName = if (sdk == "macosx") "Darwin" else "iOS"
                    cmakeBuildDir.mkdirs()
                    environment("PATH", "/opt/homebrew/bin:" + System.getenv("PATH"))

                    if (extraCmakeArgs.isNotEmpty() && sdk != "macosx") {
                        logger.warn(
                            "llamatik: extraCmakeArgs {} will be passed to the iOS CMake configure step for sdk={}, " +
                            "but the mergeLlamaStatic* task merges a hardcoded list of ggml archives. " +
                            "If your GPU backend produces additional archives they will NOT be linked into the fat static library.",
                            extraCmakeArgs, sdk
                        )
                    }

                    commandLine = listOf(
                        cmakePath,
                        "-S", sourceDir.absolutePath,
                        "-B", buildDir.absolutePath,
                        "-DCMAKE_SYSTEM_NAME=$systemName",
                        "-DCMAKE_OSX_ARCHITECTURES=$archName",
                        "-DCMAKE_OSX_SYSROOT=${sdkPathProvider.get()}",
                        "-DCMAKE_OSX_DEPLOYMENT_TARGET=$minIos",
                        "-DCMAKE_INSTALL_PREFIX=${buildDir.resolve("install")}",
                        "-DCMAKE_IOS_INSTALL_COMBINED=NO",
                        "-DCMAKE_BUILD_TYPE=Release",
                        "-DCMAKE_POSITION_INDEPENDENT_CODE=ON",
                        "-DGGML_OPENMP=OFF",
                        "-DLLAMA_CURL=OFF",
                        if (sdk == "iphonesimulator") "-DLLAMA_BUILD_BERT=ON" else "-DLLAMA_BUILD_BERT=OFF",
                        if (sdk == "iphonesimulator") "-DLLAMA_BUILD_EMBEDDERS=ON" else "-DLLAMA_BUILD_EMBEDDERS=OFF",
                    ) + featureCmakeArgs + extraCmakeArgs
                }
            }

            val compileTask = tasks.register(
                "compileLlamaCMake${arch.name.replaceFirstChar { it.uppercase() }}",
                Exec::class
            ) {
                dependsOn(buildTaskName)
                environment("PATH", "/opt/homebrew/bin:" + System.getenv("PATH"))
                commandLine = listOf(
                    cmakePath,
                    "--build", cmakeBuildDir.absolutePath,
                    "--target", "llama_static_wrapper",
                    "--verbose"
                )
            }

            val libPath = cmakeBuildDir.absolutePath

            val mergeTask = tasks.register(
                "mergeLlamaStatic${arch.name.replaceFirstChar { it.uppercase() }}",
                Exec::class
            ) {
                dependsOn(compileTask)

                doFirst {
                    val whisperCandidates = listOf(
                        "$libPath/whisper/src/libwhisper.a",
                        "$libPath/whisper/libwhisper.a",
                        "$libPath/whisper-build/src/libwhisper.a",
                        "$libPath/whisper-build/libwhisper.a"
                    )
                    val whisperLib = whisperCandidates.firstOrNull { file(it).exists() }

                    val args = mutableListOf(
                        libtoolPath, "-static",
                        "-o", "$libPath/libllama_merged.a",
                        "$libPath/libllama_static.a",
                        "$libPath/llama-local-build/src/libllama.a",
                        "$libPath/llama-local-build/ggml/src/libggml.a",
                        "$libPath/llama-local-build/ggml/src/libggml-base.a",
                        "$libPath/llama-local-build/ggml/src/libggml-cpu.a",
                        "$libPath/llama-local-build/ggml/src/ggml-blas/libggml-blas.a",
                        "$libPath/llama-local-build/ggml/src/ggml-metal/libggml-metal.a"
                    )

                    if (whisperLib != null) {
                        args += whisperLib
                    } else {
                        logger.warn("Whisper static library not found in $libPath. iOS voice/STT symbols will NOT be linked.")
                    }

                    val sdCandidates = listOf(
                        "$libPath/libstable-diffusion.a",
                        "$libPath/stable-diffusion/libstable-diffusion.a",
                        "$libPath/stable-diffusion/src/libstable-diffusion.a",
                        "$libPath/stable-diffusion-build/libstable-diffusion.a",
                        "$libPath/stable-diffusion-build/src/libstable-diffusion.a",
                    )
                    val sdLib = sdCandidates.firstOrNull { file(it).exists() }
                    if (sdLib != null) {
                        args += sdLib
                    } else {
                        logger.warn("stable-diffusion static library not found in $libPath. iOS image generation symbols will NOT be linked.")
                    }

                    val zipLib = file("$libPath/libzip.a").takeIf { it.exists() }?.absolutePath
                    if (zipLib != null) {
                        args += zipLib
                    }

                    commandLine(args)
                }
            }

            tasks.withType<org.jetbrains.kotlin.gradle.tasks.CInteropProcess>().configureEach {
                dependsOn(mergeTask)
            }

            // The .def files embed libllama_merged.a into the cinterop klib (staticLibraries=), but
            // it is only found through -libraryPath, so Gradle does not see it as an input. Without
            // this, a rebuilt native lib leaves the klib (and the app framework) on the stale copy.
            fun trackMergedLib(task: Task) {
                task.inputs.file("$libPath/libllama_merged.a")
                    .withPropertyName("llamaMergedLib")
                    .withPathSensitivity(PathSensitivity.NONE)
            }

            arch.compilations.getByName("main").cinterops {
                create("llama") {
                    val defFileName = "llama_ios.def"
                    defFile("src/iosMain/c_interop/$defFileName")
                    packageName("com.llamatik.core.platform.llama")
                    compilerOpts(
                        "-I${projectDir}/src/commonMain/c_interop/include",
                        "-I${projectDir}/src/iosMain/c_interop/include"
                    )
                    extraOpts("-libraryPath", libPath)
                    tasks.named(interopProcessingTaskName).configure { dependsOn(mergeTask); trackMergedLib(this) }
                }

                create("whisper") {
                    val defFileName = "whisper_ios.def"
                    defFile("src/iosMain/c_interop/$defFileName")
                    packageName("com.llamatik.core.platform.whisper")
                    compilerOpts("-I${projectDir}/src/iosMain/c_interop/include")
                    extraOpts("-libraryPath", libPath)
                    tasks.named(interopProcessingTaskName).configure { dependsOn(mergeTask); trackMergedLib(this) }
                }

                create("stableDiffusion") {
                    val defFileName = "stable_diffusion_ios.def"
                    defFile("src/iosMain/c_interop/$defFileName")
                    packageName("com.llamatik.core.platform.sd")
                    compilerOpts(
                        "-I${projectDir}/src/iosMain/c_interop/include",
                        "-I${rootDir}/stable-diffusion.cpp/include"
                    )
                    extraOpts("-libraryPath", libPath)
                    tasks.named(interopProcessingTaskName).configure { dependsOn(mergeTask); trackMergedLib(this) }
                }

                create("multimodal") {
                    val defFileName = "multimodal_ios.def"
                    defFile("src/iosMain/c_interop/$defFileName")
                    packageName("com.llamatik.core.platform.vlm")
                    compilerOpts("-I${projectDir}/src/iosMain/c_interop/include")
                    extraOpts("-libraryPath", libPath)
                    tasks.named(interopProcessingTaskName).configure { dependsOn(mergeTask); trackMergedLib(this) }
                }
            }

            val merged = "$libPath/libllama_merged.a"

            arch.binaries.getFramework("DEBUG").apply {
                baseName = "llamatik"
                isStatic = true
                linkerOpts(
                    "-L$libPath",
                    "-Wl,-force_load", merged,
                    "-framework", "Accelerate",
                    "-framework", "Metal",
                    "-Wl,-no_implicit_dylibs",
                    if (sdkName.contains("Simulator"))
                        "-mios-simulator-version-min=$minIos"
                    else
                        "-mios-version-min=$minIos"
                )
            }
            arch.binaries.getFramework("RELEASE").apply {
                baseName = "llamatik"
                isStatic = true
                linkerOpts(
                    "-L$libPath",
                    "-Wl,-force_load", merged,
                    "-framework", "Accelerate",
                    "-framework", "Metal",
                    "-Wl,-no_implicit_dylibs",
                    if (sdkName.contains("Simulator"))
                        "-mios-simulator-version-min=$minIos"
                    else
                        "-mios-version-min=$minIos"
                )
            }
        }
    } else {
        logger.lifecycle("Skipping iOS native build tasks (xcrun/libtool) because host OS is not macOS: $hostOsName")
    }

    // ---------- Desktop (JVM) JNI build for llama_jni ----------
    val desktopPlatform = when {
        hostOsName.contains("mac") -> "macos"
        hostOsName.contains("linux") -> "linux"
        hostOsName.contains("win") -> "windows"
        else -> error("Unsupported desktop OS: $hostOsName")
    }

    val desktopJniBuildDir = layout.buildDirectory
        .dir("llama-jni/$desktopPlatform")
        .get()
        .asFile

    val desktopJniSourceDir = projectDir.resolve("cmake/llama-jni-desktop")

    val libFileName = System.mapLibraryName("llama_jni")

    val generatedNativeResourcesDir = layout.buildDirectory.dir("generated/native-resources").get().asFile

    // When CI pre-populates all three platform folders (publish-mavencentral.yml
    // downloads artifacts before running jvmJar), we skip the local CMake build so
    // the downloaded binaries are used as-is. Set LLAMATIK_SKIP_NATIVE_BUILD=1
    // or pre-place the native file in the output directory to activate this path.
    val nativesPrebuilt: Boolean = run {
        val prebuiltDir = generatedNativeResourcesDir.resolve("native/$desktopPlatform")
        val alreadyPresent = prebuiltDir.exists() &&
            prebuiltDir.listFiles()?.any { it.isFile && it.name != "native-libs.txt" } == true
        val envSkip = System.getenv("LLAMATIK_SKIP_NATIVE_BUILD") == "1"
        alreadyPresent || envSkip
    }

    val buildLlamaJniDesktop by tasks.registering(Exec::class) {
        group = "llama-native"
        description = "Configure CMake for desktop ($desktopPlatform) llama_jni"
        enabled = !nativesPrebuilt

        doFirst {
            if (!desktopJniSourceDir.resolve("CMakeLists.txt").exists()) {
                throw GradleException(
                    "Desktop JNI CMakeLists.txt not found at: ${desktopJniSourceDir.resolve("CMakeLists.txt").absolutePath}\n" +
                            "Expected a CMake project under library/src/commonMain/cpp"
                )
            }

            if (desktopJniBuildDir.exists()) {
                desktopJniBuildDir.deleteRecursively()
            }
            desktopJniBuildDir.mkdirs()

            val args = mutableListOf(
                cmakePath,
                "-S", desktopJniSourceDir.absolutePath,
                "-B", desktopJniBuildDir.absolutePath,
                "-DCMAKE_BUILD_TYPE=Release",
                "-DCMAKE_POSITION_INDEPENDENT_CODE=ON"
            )

            if (desktopPlatform == "macos") {
                args += listOf("-DCMAKE_SYSTEM_NAME=Darwin")
            }

            args += featureCmakeArgs
            args += extraCmakeArgs

            commandLine(args)
        }
    }

    val compileLlamaJniDesktop by tasks.registering(Exec::class) {
        group = "llama-native"
        description = "Build desktop ($desktopPlatform) llama_jni native library"
        dependsOn(buildLlamaJniDesktop)
        enabled = !nativesPrebuilt

        commandLine(
            cmakePath,
            "--build", desktopJniBuildDir.absolutePath,
            "--config", "Release",
            "--verbose"
        )
    }

    // ---------- Linux x86_64 extra variants ----------
    // The default Linux library is built for an AVX2 + FMA + F16C baseline (GGML_NATIVE=OFF) and dies with
    // SIGILL on older CPUs (Intel before Haswell, e.g. Sandy Bridge). Ship a second CPU-only build without
    // those instructions; DesktopNativeLoader picks it from /proc/cpuinfo. Optionally also ship Vulkan builds
    // (-Pllamatik.linux.vulkan=true, needs libvulkan-dev + glslc) so the "use GPU" option works on Linux; the
    // loader falls back to the CPU library when libvulkan.so.1 is missing.
    val hostArch = System.getProperty("os.arch").lowercase()
    val linuxX64 = desktopPlatform == "linux" && (hostArch == "amd64" || hostArch == "x86_64")
    val linuxVulkan = propString("llamatik.linux.vulkan")?.toBooleanStrictOrNull() ?: false
    val oldCpuFlags = listOf("-DGGML_AVX2=OFF", "-DGGML_FMA=OFF", "-DGGML_F16C=OFF", "-DGGML_BMI2=OFF")

    // (library name, extra CMake args)
    val jniVariants: List<Pair<String, List<String>>> = if (!linuxX64) emptyList() else buildList {
        add("llama_jni_compat" to oldCpuFlags)
        if (linuxVulkan) {
            add("llama_jni_vulkan" to listOf("-DGGML_VULKAN=ON"))
            add("llama_jni_vulkan_compat" to (listOf("-DGGML_VULKAN=ON") + oldCpuFlags))
        }
    }

    val variantCompileTasks = jniVariants.map { (variantName, variantArgs) ->
        val buildDir = layout.buildDirectory.dir("llama-jni/$desktopPlatform-${variantName}").get().asFile
        val configure = tasks.register("configure_${variantName}", Exec::class.java) {
            group = "llama-native"
            description = "Configure CMake for ${variantName}"
            enabled = !nativesPrebuilt
            doFirst {
                if (buildDir.exists()) buildDir.deleteRecursively()
                buildDir.mkdirs()
                commandLine(
                    listOf(
                        cmakePath, "-S", desktopJniSourceDir.absolutePath, "-B", buildDir.absolutePath,
                        "-DCMAKE_BUILD_TYPE=Release", "-DCMAKE_POSITION_INDEPENDENT_CODE=ON",
                        "-DLLAMATIK_JNI_NAME=${variantName}",
                    ) + featureCmakeArgs + extraCmakeArgs + variantArgs,
                )
            }
        }
        val compile = tasks.register("compile_${variantName}", Exec::class.java) {
            group = "llama-native"
            description = "Build ${variantName}"
            dependsOn(configure)
            // Same build tree layout/ggml sources as the default library; run after it to avoid two
            // concurrent llama.cpp builds fighting over CPU/RAM.
            mustRunAfter(compileLlamaJniDesktop)
            enabled = !nativesPrebuilt
            commandLine(cmakePath, "--build", buildDir.absolutePath, "--config", "Release")
        }
        Triple(variantName, buildDir, compile)
    }

    val copyDesktopJniToResources by tasks.registering(Copy::class) {
        group = "llama-native"
        dependsOn(compileLlamaJniDesktop)

        val outDir = generatedNativeResourcesDir.resolve("native/$desktopPlatform")

        // When natives are pre-built (CI publish path), skip the copy — files are
        // already in outDir from the artifact download step.
        onlyIf { !nativesPrebuilt }

        val nativeMatches = when (desktopPlatform) {
            "macos" -> listOf("**/*.dylib")
            "linux" -> listOf("**/*.so", "**/*.so.*")
            "windows" -> listOf("**/*.dll")
            else -> emptyList()
        }

        from(fileTree(desktopJniBuildDir) {
            include(nativeMatches)
        })
        variantCompileTasks.forEach { (variantName, dir, compile) ->
            dependsOn(compile)
            from(fileTree(dir) { include("**/${System.mapLibraryName(variantName)}") })
        }
        eachFile {
            path = name
        }
        includeEmptyDirs = false
        into(outDir)

        outputs.dir(outDir)

        doFirst {
            outDir.deleteRecursively()
            outDir.mkdirs()

            val f = fileTree(desktopJniBuildDir) {
                include("**/$libFileName")
            }.files.singleOrNull()
            if (f == null) throw GradleException("Desktop JNI output not found under: ${desktopJniBuildDir.absolutePath}")
        }

        doLast {
            val copiedLibs = outDir
                .listFiles()
                ?.filter { it.isFile && it.name != "native-libs.txt" }
                ?.map { it.name }
                ?.sorted()
                .orEmpty()

            outDir.resolve("native-libs.txt").writeText(copiedLibs.joinToString(separator = "\n"))
        }
    }

    // Ensure native-libs.txt exists for each pre-built platform folder so
    // LlamaBridge.loadNativeFromResources() can read it without a build step.
    val ensureNativeLibsTxt by tasks.registering {
        group = "llama-native"
        description = "Write native-libs.txt for any pre-built platform native folders"
        onlyIf { nativesPrebuilt }
        doLast {
            listOf("macos", "linux", "windows").forEach { platform ->
                val dir = generatedNativeResourcesDir.resolve("native/$platform")
                if (dir.exists()) {
                    val libs = dir.listFiles()
                        ?.filter { it.isFile && it.name != "native-libs.txt" }
                        ?.map { it.name }
                        ?.sorted()
                        .orEmpty()
                    dir.resolve("native-libs.txt").writeText(libs.joinToString(separator = "\n"))
                }
            }
        }
    }

    tasks.matching { it.name == "jvmProcessResources" }.configureEach {
        dependsOn(if (nativesPrebuilt) ensureNativeLibsTxt else copyDesktopJniToResources)
    }

    tasks.matching { it.name == "compileKotlinJvm" }.configureEach {
        if (!nativesPrebuilt) {
            dependsOn(compileLlamaJniDesktop)
            dependsOn(copyDesktopJniToResources)
        }
    }

    sourceSets {
        val commonMain by getting {
            dependencies {
                resources.srcDir("src/commonMain/resources")
                resources.exclude("**/*.gguf")
            }
        }
        val commonTest by getting {
            dependencies { implementation(libs.kotlin.test) }
        }
        val androidMain by getting
        val jvmMain by getting {
            resources.srcDir(generatedNativeResourcesDir)
        }
        val wasmJsMain by getting {
            dependencies {
                implementation(libs.kotlinx.coroutines.core)
            }
        }
    }

    // ---------- Web (WASM) native build ----------
    val wasmNativeSourceDir = projectDir.resolve("cmake/llamatik-wasm")
    val wasmNativeBuildDir = layout.buildDirectory.dir("llamatik-wasm").get().asFile

    val wasmResourcesOutDir = projectDir.resolve("src/wasmJsMain/resources/kotlin/llamatik_wasm")

    val wasmCFlags = "-O3 -sMEMORY64=1 -sWASM_BIGINT=1"
    val wasmCxxFlags = "-O3 -sMEMORY64=1 -sWASM_BIGINT=1"
    val wasmLinkFlags = "-sMEMORY64=1 -sWASM_BIGINT=1"

    val configureLlamatikWasm by tasks.registering(Exec::class) {
        group = "llama-native"
        description = "Configure Emscripten CMake for WebAssembly (llamatik wasm engine)"

        doFirst {
            if (!wasmNativeSourceDir.resolve("CMakeLists.txt").exists()) {
                throw GradleException(
                    "WASM CMakeLists.txt not found at: ${wasmNativeSourceDir.resolve("CMakeLists.txt").absolutePath}\n" +
                            "Expected a CMake project under: library/cmake/llamatik-wasm\n" +
                            "This project must produce llamatik_wasm.mjs + llamatik_wasm.wasm."
                )
            }
            wasmNativeBuildDir.mkdirs()

            val resolved = ensureToolAtExecutionTime("emcmake", emcmakePath)

            if (!emsdkRoot.isNullOrBlank() && !emscriptenBinDir.isNullOrBlank()) {
                environment("EMSDK", emsdkRoot)
                environment("PATH", emscriptenBinDir + File.pathSeparator + System.getenv("PATH"))
            }

            val args = mutableListOf(
                resolved,
                cmakePath,
                "-S", wasmNativeSourceDir.absolutePath,
                "-B", wasmNativeBuildDir.absolutePath,
                "-DCMAKE_BUILD_TYPE=Release",
                "-DCMAKE_C_FLAGS=$wasmCFlags",
                "-DCMAKE_CXX_FLAGS=$wasmCxxFlags",
            )

            if (wasmLinkFlags.isNotBlank()) {
                args += "-DCMAKE_EXE_LINKER_FLAGS=$wasmLinkFlags"
            }

            // extraCmakeArgs is intentionally not applied here: it exists mainly
            // for GPU backend flags, which do not apply to the Emscripten build.
            // The optional-component switches do apply.
            args += featureCmakeArgs

            commandLine(args)
        }
    }

    val buildLlamatikWasm by tasks.registering(Exec::class) {
        group = "llama-native"
        description = "Build WebAssembly (llamatik wasm engine)"
        dependsOn(configureLlamatikWasm)

        doFirst {
            val resolved = ensureToolAtExecutionTime("emmake", emmakePath)

            if (!emsdkRoot.isNullOrBlank() && !emscriptenBinDir.isNullOrBlank()) {
                environment("EMSDK", emsdkRoot)
                environment("PATH", emscriptenBinDir + File.pathSeparator + System.getenv("PATH"))
            }

            commandLine(
                resolved,
                cmakePath,
                "--build", wasmNativeBuildDir.absolutePath,
                "--config", "Release"
            )
        }
    }

    val copyLlamatikWasmToResources by tasks.registering(Copy::class) {
        group = "llama-native"
        description = "Copy llamatik_wasm.{mjs,wasm} into wasmJs resources"
        dependsOn(buildLlamatikWasm)

        val mjs = wasmNativeBuildDir.resolve("llamatik_wasm.mjs")
        val wasm = wasmNativeBuildDir.resolve("llamatik_wasm.wasm")

        from(mjs, wasm)
        into(wasmResourcesOutDir)

        doFirst {
            if (!mjs.exists()) throw GradleException("Missing WASM JS module: ${mjs.absolutePath}")
            if (!wasm.exists()) throw GradleException("Missing WASM binary: ${wasm.absolutePath}")
        }
    }

    tasks.matching { it.name == "wasmJsProcessResources" }.configureEach {
        dependsOn(copyLlamatikWasmToResources)
    }
}

extensions.configure<LibraryExtension> {
    namespace = "com.llamatik"
    compileSdk = libs.versions.android.compileSdk.get().toInt()
    ndkVersion = "29.0.14206865"

    defaultConfig {
        minSdk = libs.versions.android.minSdk.get().toInt()
        ndk {
            abiFilters += setOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
        }
        externalNativeBuild {
            cmake {
                arguments += "-DLLAMATIK_ANDROID_CPU_VARIANTS=${if (androidCpuVariants) "ON" else "OFF"}"
                arguments += featureCmakeArgs
                arguments += extraCmakeArgs
            }
        }
        consumerProguardFiles("consumer-rules.pro")
    }

    buildTypes {
        release { isMinifyEnabled = false }
        debug { isMinifyEnabled = false }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    packaging {
        jniLibs { useLegacyPackaging = false }
    }

    sourceSets.getByName("main").jniLibs.srcDirs("src/commonMain/jniLibs")

    externalNativeBuild {
        cmake {
            path = file("src/commonMain/cpp/CMakeLists.txt")
        }
    }

    publishing {
        singleVariant("release") {
            withSourcesJar()
            withJavadocJar()
        }
    }
}

val dokkaPubHtmlTask: Task? = tasks.findByName("dokkaGeneratePublicationHtml")
val dokkaAllHtmlTask: Task? = tasks.findByName("dokkaGenerateHtml")

val dokkaHtmlDir = if (dokkaPubHtmlTask != null) {
    layout.buildDirectory.dir("dokka/htmlPublication")
} else {
    layout.buildDirectory.dir("dokka/html")
}

val javadocJar by tasks.registering(Jar::class) {
    group = JavaBasePlugin.DOCUMENTATION_GROUP
    archiveClassifier.set("javadoc")
    dokkaPubHtmlTask?.let { dependsOn(it) } ?: dokkaAllHtmlTask?.let { dependsOn(it) }
    from(dokkaHtmlDir)
}

publishing {
    publications.withType<MavenPublication>().configureEach {
        pom {
            name.set("Llamatik")
            description.set("Kotlin Multiplatform library for LLaMA/LLM inference.")
            url.set("https://github.com/ferranpons/llamatik")
            licenses {
                license {
                    name.set("MIT")
                    url.set("https://opensource.org/licenses/MIT")
                }
            }
            developers {
                developer {
                    id.set("ferranpons")
                    name.set("Ferran Pons")
                    url.set("https://github.com/ferranpons/llamatik")
                }
            }
            scm {
                url.set("https://github.com/ferranpons/llamatik")
                connection.set("scm:git:git://github.com/ferranpons/llamatik.git")
                developerConnection.set("scm:git:ssh://github.com/ferranpons/llamatik.git")
            }
        }

        if (name.contains("jvm", ignoreCase = true)) {
            artifact(javadocJar)
        }
    }
}

signing {
    val signingKey = (findProperty("signingInMemoryKey") as String?) ?: System.getenv("SIGNING_KEY")
    val signingPassword = (findProperty("signingInMemoryKeyPassword") as String?) ?: System.getenv("SIGNING_PASSWORD")
    if (!signingKey.isNullOrBlank()) {
        useInMemoryPgpKeys(signingKey, signingPassword)
        sign(publishing.publications)
    }
}

// All KMP publications share the same javadoc jar, so each Sign task writes an output (the .asc)
// that other publications' publish tasks consume. Gradle 9 rejects that as an implicit dependency;
// make every publish task wait for all signing tasks.
tasks.withType<AbstractPublishToMaven>().configureEach {
    dependsOn(tasks.withType<Sign>())
}

afterEvaluate {
    tasks.named("publish") {
        dependsOn(
            "linkDebugFrameworkIosArm64",
            "linkDebugFrameworkIosX64",
            "linkDebugFrameworkIosSimulatorArm64"
        )
        dependsOn("assembleRelease")
    }
}
