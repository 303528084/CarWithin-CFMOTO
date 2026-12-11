plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.example.carwithin"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.xmz28.carwithin"
        minSdk = 26
        targetSdk = 36
        // 红线：构建号全局递增、不重复、不归零（AGENTS.md 第 3 节）。已公开：
        //   1.1.0 -> 3、1.1.1 -> 4、1.1.2 -> 5、1.1.3 -> 6。
        // 应用内更新用 `update.build > BuildConfig.VERSION_CODE` 判断，构建号不涨就等于不发版。
        versionCode = 6
        versionName = "1.1.3"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // 扫码依赖（CameraX / ML Kit）自带 native 库：显式限定 ABI，避免通用包把
        // x86 系列也打进来。保留 32 位 armeabi-v7a——低端备用机仍能装。
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    buildTypes {
        release {
            optimization {
                enable = false
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

/**
 * 版本号一致性检查。
 *
 * 起因：1.1.2 发布时 `versionCode` 没跟着涨（与线上 1.1.1 同为 5），而应用内更新用
 * `update.build > BuildConfig.VERSION_CODE` 判断，结果新版本对老用户**不会提示更新**，
 * 发布链路全通但这个版本等于没发出去。这里把它做成构建期失败，而不是靠人记得。
 *
 * 规则（对应 AGENTS.md 第 3 节「构建号全局递增」）：
 *  - `versionCode` 必须是正整数；
 *  - `versionName` 必须是 X.Y 或 X.Y.Z；
 *  - 同一 `versionName` 发布过的 `versionCode` 不得重复使用——已发布的版本明细登记在
 *    `android/version-history.json`，新增发布时同步登记（忘记登记就会被这里拦下）。
 */
val versionHistoryFile = rootProject.file("version-history.json")
val currentVersionName = android.defaultConfig.versionName
val currentVersionCode = android.defaultConfig.versionCode

tasks.register("checkVersionBump") {
    val historyFile = versionHistoryFile
    val versionName = currentVersionName
    val versionCode = currentVersionCode
    doLast {
        require(versionCode != null && versionCode > 0) {
            "versionCode 必须是正整数，当前为 $versionCode"
        }
        require(versionName != null && Regex("^[0-9]+\\.[0-9]+(\\.[0-9]+)?$").matches(versionName)) {
            "versionName 必须是 X.Y 或 X.Y.Z，当前为 $versionName"
        }
        if (!historyFile.exists()) {
            logger.lifecycle("checkVersionBump: 无 version-history.json，跳过历史校验")
            return@doLast
        }
        // 极简解析：文件是 { "已发布版本号": build } 的扁平 JSON，避免引入额外依赖。
        val published = Regex("\"([0-9]+\\.[0-9]+(?:\\.[0-9]+)?)\"\\s*:\\s*([0-9]+)")
            .findAll(historyFile.readText())
            .associate { it.groupValues[1] to it.groupValues[2].toInt() }
        val sameName = published[versionName]
        require(sameName == null || sameName == versionCode) {
            "versionName $versionName 已用 versionCode $sameName 发布过，不能重复；请递增 versionName"
        }
        val maxPublished = published.values.maxOrNull() ?: 0
        // 只在当前版本「未登记」时要求它必须大于所有已发布构建号。
        if (published[versionName] == null) {
            require(versionCode > maxPublished) {
                "versionCode $versionCode 未大于已发布的最大构建号 $maxPublished，" +
                    "应用内更新不会提示这次发布（见 AGENTS.md 第 3 节）"
            }
        }
    }
}

tasks.named("preBuild") { dependsOn("checkVersionBump") }

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material:material-icons-core:1.7.8")
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    // 扫码：CameraX 预览 + ML Kit 条码识别（bundled 模型，离线可用）
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.mlkit.barcode)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
