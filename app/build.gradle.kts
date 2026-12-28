plugins { id("com.android.application") }

android {
    namespace = "net.ryuya_dev.galaxyreload"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    buildToolsVersion = "37.0.0"
    defaultConfig {
        applicationId = "net.ryuya_dev.galaxyreload"
        minSdk = 36
        targetSdk = 37
        versionCode = 31
        versionName = "0.2.29"
        ndk {
            // Galaxy 実機は 64bit arm64-v8a 専用のため不要 ABI（libdexkit 等）を除外して APK を軽量化
            abiFilters += "arm64-v8a"
        }
    }
    androidResources {
        // 自アプリの翻訳ロケールのみを保持し、Material / AndroidX の未使用ロケールを除外
        localeFilters +=
            listOf("en", "ja", "ko", "zh-rCN", "zh-rTW", "ru", "pt-rBR", "in", "tr", "es")
    }
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
    buildFeatures { buildConfig = true }
    buildTypes {
        release {
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            vcsInfo { include = false }
        }
    }
    packaging {
        jniLibs {
            // Vector / ホストプロセスからの直接ロードおよび 16KiB アライメント維持のため非圧縮配置を強制
            useLegacyPackaging = false
        }
        resources {
            // libxposed メタデータ (META-INF/xposed/**) と assets/** を残し、不要なメタデータのみ除外
            excludes +=
                listOf(
                    "DebugProbesKt.bin",
                    "kotlin/**",
                    "kotlin-tooling-metadata.json",
                    "META-INF/*.version",
                    "META-INF/androidx/**",
                    "META-INF/services/kotlinx.*",
                    "META-INF/LICENSE*",
                    "META-INF/NOTICE*",
                    "META-INF/DEPENDENCIES",
                    "META-INF/AL2.0",
                    "META-INF/LGPL2.1",
                    "META-INF/*.kotlin_module",
                    "META-INF/com/android/build/gradle/app-metadata.properties",
                )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint { abortOnError = true }
}

dependencies {
    implementation("com.google.android.material:material:1.14.0")
    implementation("dev.ryuya.xposedkit:xposed-runtime-kit:0.2.2")
    implementation("org.luckypray:dexkit:2.3.1")
    compileOnly("io.github.libxposed:api:102.0.0")
    testImplementation("io.github.libxposed:api:102.0.0")
    testImplementation("junit:junit:4.13.2")
}

tasks.register("writeRuntimeDependencyList") {
    doLast {
        val components =
            configurations
                .getByName("releaseRuntimeClasspath")
                .resolvedConfiguration
                .resolvedArtifacts
                .map { it.moduleVersion.id.toString() }
                .toSortedSet()
        val output = layout.buildDirectory.file("runtime-dependencies.txt").get().asFile
        output.parentFile.mkdirs()
        output.writeText(components.joinToString("\n") + "\n")
    }
}
