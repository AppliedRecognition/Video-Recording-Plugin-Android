import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.dokka)
    alias(libs.plugins.vanniktech.publish)
    signing
}

version = "1.0.0"

android {
    namespace = "com.appliedrec.videorecordingplugin"
    compileSdk {
        version = release(36)
    }

    defaultConfig {
        minSdk = 26

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlin {
        compilerOptions {
            jvmTarget = JvmTarget.JVM_11
        }
    }
    externalNativeBuild {
        cmake {
            path("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    packaging {
        jniLibs {
            pickFirsts.add("lib/arm64-v8a/libonnxruntime.so")
            pickFirsts.add("lib/x86_64/libonnxruntime.so")
            pickFirsts.add("lib/armeabi-v7a/libonnxruntime.so")
            pickFirsts.add("lib/x86/libonnxruntime.so")
        }
    }
    ndkVersion = "28.2.13676358"
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.face.capture)
    implementation(libs.verid.serialization)
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.face.detection.retinaface)
}

mavenPublishing {
    coordinates("com.appliedrec", "video-recording-plugin")
    pom {
        name.set("Video Recording Plugin")
        description.set("Ver-ID face capture session plugin that records session video")
        url.set("https://github.com/AppliedRecognition/Video-Recording-Plugin-Android")
        licenses {
            license {
                name.set("The Apache License, Version 2.0")
                url.set("http://www.apache.org/licenses/LICENSE-2.0.txt")
            }
        }
        scm {
            connection.set("scm:git:git://github.com/AppliedRecognition/Video-Recording-Plugin-Android.git")
            developerConnection.set("scm:git:ssh://github.com/AppliedRecognition/Video-Recording-Plugin-Android.git")
            url.set("https://github.com/AppliedRecognition/Video-Recording-Plugin-Android")
        }
        developers {
            developer {
                id.set("appliedrecognition")
                name.set("Applied Recognition Corp.")
                email.set("support@appliedrecognition.com")
            }
        }
    }
    publishToMavenCentral(automaticRelease = true)
}

signing {
    useGpgCmd()
    sign(publishing.publications)
}
