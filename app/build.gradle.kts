import java.text.SimpleDateFormat
import java.util.Date

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val baseVersionName = "26.12.06"
val baseVersionCode = 260000

fun Project.gitHash(): String = try {
    providers.exec { commandLine("git", "rev-parse", "--short=7", "HEAD") }
        .standardOutput.asText.get().trim()
} catch (_: Exception) {
    SimpleDateFormat("MMddHHmm").format(Date())
}

fun exec(command: String): String =
    providers.exec { commandLine(command.split(" ")) }
        .standardOutput.asText.get().trim()

val gitCommitCount = exec("git rev-list --count HEAD").toInt()
val appVersionName = "${baseVersionName}-${gitHash()}"
val appVersionCode = baseVersionCode+gitCommitCount

android {
    namespace = "dev.huidou.util"
    ndkVersion = "30.0.14904198"
    buildToolsVersion = "37.0.0"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "dev.huidou.util"
        minSdk = 29
        //noinspection OldTargetApi
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName

        ndk {
            abiFilters += listOf( "arm64-v8a" , "x86_64" )
        }
    }

    val useSecKey = rootProject.hasProperty("SecKeyFile") &&
        rootProject.hasProperty("SecKeyPasswd") &&
        rootProject.hasProperty("SecAlias") &&
        rootProject.hasProperty("SecPassword")

    signingConfigs {
        if (useSecKey) {
            create("sec_sign_key") {
                storeFile = file(rootProject.property("SecKeyFile") as String)
                storePassword = rootProject.property("SecKeyPasswd") as String
                keyAlias = rootProject.property("SecAlias") as String
                keyPassword = rootProject.property("SecPassword") as String
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
                enableV4Signing = false
            }
        }
    }

    buildTypes {
        debug {
            isDebuggable = true
            signingConfig = if (useSecKey) {
                signingConfigs.getByName("sec_sign_key")
            } else {
                signingConfigs.getByName("debug")
            }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            optimization {
                enable = false
            }
            signingConfig = if (useSecKey) {
                signingConfigs.getByName("sec_sign_key")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    buildFeatures {
        compose = true
        aidl = true
    }

    @Suppress("UnstableApiUsage")
    bundle {
        language {
            // 关闭语言拆包：所有语言打包进基础 APK，保证切换语言实时生效不回退
            enableSplit = false
        }
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.appcompat)

    // Room 数据库模块（User 实体/DAO/Repository，供 ContentProvider 使用，合并自 aqq）
    implementation(project(":database"))
    implementation(libs.androidx.room.runtime)

    // 打包版 SQLite（固定 SQLite 引擎版本，供数据库管理工具使用；与 Room 的 framework SQLite 共存）
    implementation(libs.androidx.sqlite.bundled)

    debugImplementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    //noinspection UseTomlInstead
    debugImplementation("com.github.L-JINBIN:MTDataFilesProvider:v1.0.0")
}

tasks.configureEach {
    when {
        name.startsWith("assemble") || name.startsWith("install") -> {
            if (name.contains("Release", ignoreCase = true)) {
                dependsOn(":database:assembleRelease")
            } else {
                dependsOn(":database:assembleDebug")
            }
        }
    }
}