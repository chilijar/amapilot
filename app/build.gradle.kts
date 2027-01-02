import java.util.Properties

val localProperties = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

/**
 * 统一签名（方案 B）：debug/release 共用 keystores/release.keystore，
 * 保证 AMap key（绑定包名+SHA1）只需一个。
 * 优先环境变量（CI secrets / local.properties），否则用仓库默认。
 */
fun unifiedSigningConfig(android: com.android.build.gradle.BaseExtension) {
    val env = System.getenv()
    val storePath = env["RELEASE_KEYSTORE_PATH"]
    val storePass = env["RELEASE_KEYSTORE_PASSWORD"]
    val alias = env["RELEASE_KEY_ALIAS"]
    val keyPass = env["RELEASE_KEY_PASSWORD"]
    android.signingConfigs.create("release").apply {
        if (storePath != null && file(storePath).exists() && !storePass.isNullOrBlank()) {
            storeFile = file(storePath)
            storePassword = storePass
            this.keyAlias = alias
            // 空/缺省时回退到 store 密码（PKCS12 keystore 的 key 密码恒等于 store 密码）
            this.keyPassword = keyPass?.takeIf { it.isNotBlank() } ?: storePass
        } else {
            // 仓库默认 keystore（与 AMap key 绑定的 SHA1 一致）
            val fallback = rootProject.file("keystores/release.keystore")
            if (fallback.exists()) {
                storeFile = fallback
                // 凭据只从 local.properties / 环境变量读取，仓库不内置默认值
                storePassword = localProperties.getProperty("KEYSTORE_PASSWORD")
                keyAlias = localProperties.getProperty("KEYSTORE_ALIAS")
                keyPassword = localProperties.getProperty("KEYSTORE_PASSWORD")
            }
        }
    }
}

android {
    namespace = "com.amapilot"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.amapilot"
        minSdk = 26
        targetSdk = 36
        versionCode = 68
        versionName = "0.31.10"
        // CI 环境变量优先，本地 local.properties 兜底
        manifestPlaceholders["AMAP_API_KEY"] =
            System.getenv("AMAP_API_KEY") ?: localProperties.getProperty("AMAP_API_KEY") ?: ""
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // GitHub/侧载渠道 APK：so 压缩 + 提取式（包体 ~80MB）。
            // Play 上传勿用本变体的 AAB（manifest=true 会让 Play 设备 APK 恢复
            // 压缩 so，差分更新失效）——Play 走 `play` 变体（bundlePlay）
            manifestPlaceholders["extractNativeLibs"] = "true"
        }
        create("play") {
            // Play 商店专用变体：bundlePlay 出 AAB（initWith 继承 release
            // 全部构建配置）。so 形态 = 解压式（2026-12 回退）：AAB 路径由全局
            // packaging.jniLibs.useLegacyPackaging=true 驱动（manifest placeholder
            // 不控制 AAB，见 packaging 块注释）；真车回归 0.23.2~0.23.4 的 mmap
            // 形态 → 引擎定位流死火（libapssdk.so 自校验嫌疑），高德确认兼容
            // 未解压 so 前勿改回，切回前必须真车回归导航/巡航定位。
            initWith(getByName("release"))
            manifestPlaceholders["extractNativeLibs"] = "true"
        }
        debug {
            // 模拟器 workaround 勿动（AGENTS.md「ABI 说明」三件套之一）：
            // so 压缩 + 提取式（PM 解压 arm64 库到磁盘，x86_64 转译链依赖）
            manifestPlaceholders["extractNativeLibs"] = "true"
        }
    }
    // play 变体 initWith(release) 只继承构建配置、不继承源集：main 引用的
    // debug 门槛类（DebugGarageNavigation/DebugIndoorFixProvider）由
    // src/release/java 提供 no-op stub，play 须一并编入，否则
    // compilePlayKotlin 报 Unresolved reference（CI bundlePlay 失败实录）。
    sourceSets.getByName("play") {
        java.srcDirs("src/release/java")
    }
    // 统一签名：debug/release 共用同一 keystore（方案 B）
    unifiedSigningConfig(this)
    buildTypes.all {
        signingConfig = signingConfigs.getByName("release")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
    packaging {
        // jniLibs.useLegacyPackaging = true（2026-12 恢复）：AAB 的 so 形态由
        // BundleConfig.uncompress_native_libs 驱动，它只跟这条 DSL 走——manifest
        // placeholder 的 extractNativeLibs 在 bundlePlay 出 AAB 路径上不生效
        // （实证：v0.23.4 AAB manifest 已是 true，Play 设备 APK 仍 mmap/安装后
        // lib 目录为空）。三变体现在全部要解压式（debug=模拟器转译链、release=
        // 侧载、play=定位回归修复），全局 true 无带偏风险；变体 manifest
        // placeholders 保留（APK 路径仍由 manifest 驱动，两者一致）。
        // 0.23.2~0.23.4 曾删此 DSL 换 placeholder 分流 → Play 渠道 mmap 引发
        // 真车定位回归，勿再单独依赖 placeholder 控制 AAB 形态。
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.car.app)
    // 投影（Android Auto）宿主的 CarHardwareManager 实现（车机 GPS/车速）；
    // 缺它 getCarService(CarHardwareManager) 抛 IllegalStateException
    implementation(libs.car.app.projected)
    // 高德一体包（官网 2026-09：Navi/3DMap 11.3.100 + Search 9.8.1 + Location
    // 11.3.101，16KB 对齐）。SDK 二进制不入库（高德协议 4.12.8 再分发限制，
    // 见 docs/OPEN_SOURCE_COMPLIANCE.md），由 scripts/fetch-amap-sdk.sh 拉取；
    // 构建产物与 jar 名由脚本内的 md5 pin 锁定版本
    val amapJars = fileTree("libs") { include("AMap3DMap*.jar") }.files.sortedBy { it.name }
    when (amapJars.size) {
        0 -> throw GradleException(
            "高德 SDK 未就绪：先运行 ./scripts/fetch-amap-sdk.sh（见 README「自行构建」）"
        )
        1 -> implementation(files(amapJars.single()))
        else -> throw GradleException(
            "app/libs 下存在多个高德 SDK jar（${amapJars.joinToString { it.name }}），" +
                "请仅保留一个（由 scripts/fetch-amap-sdk.sh 管理）"
        )
    }

    testImplementation(libs.junit)
    // 单测提供 org.json 真实现（android.jar 内是抛 "Stub!" 的桩），
    // ConfigBackup 的 JSON 校验/预览逻辑得以纯 JVM 验证
    testImplementation("org.json:json:20231013")

    debugImplementation(libs.androidx.ui.tooling)
}
