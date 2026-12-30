import java.util.Properties

plugins {
    id("com.android.application")
}

// 배포용 서명 키: 저장소 밖(keystore.properties, keystore/)에 둔다. 없는 PC에서는 디버그 키로 서명
val releaseKeys = rootProject.file("keystore.properties").takeIf { it.exists() }?.let { f ->
    Properties().apply { f.inputStream().use { load(it) } }
}

android {
    namespace = "com.dsviewer.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.dsviewer.app"
        minSdk = 29
        targetSdk = 36
        versionCode = 36
        versionName = "1.3.2"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // 배포하는 곳에 따라 두 가지로 만든다. 앱 이름(패키지)·서명 키·기능은 같고, 앱 안 업데이트만 다르다 (src/github, src/play)
    flavorDimensions += "store"
    productFlavors {
        // GitHub 릴리스로 나눠 주는 APK: 앱이 새 버전을 확인해 내려받고 설치 화면까지 열어 준다
        //   gradlew assembleGithubRelease -PallAbis
        create("github") {
            dimension = "store"
            isDefault = true
            // 필기 글자 인식(ML Kit)의 네이티브 라이브러리가 CPU 구조마다 들어 APK가 커지므로 요즘 태블릿·폰의 arm64만 넣는다
            // (전자칠판처럼 32비트·x86 기기용 범용 APK는 -PallAbis 를 붙여 만든다)
            if (!project.hasProperty("allAbis")) ndk { abiFilters += "arm64-v8a" }
        }
        // 구글 플레이에 올리는 AAB: 스토어 밖에서 받아 설치하는 것은 정책 위반이라 업데이트 기능과 설치 권한이 아예 없다
        //   gradlew bundlePlayRelease   (기기마다 맞는 CPU 구조만 내려가므로 모두 넣어도 커지지 않는다)
        create("play") {
            dimension = "store"
        }
    }

    // 개인정보처리방침은 웹에 올리는 파일(docs/legal/privacy.html) 하나만 고치면 앱 안에도 같은 글이 보이게 함께 넣는다
    sourceSets.getByName("main").assets.srcDir(rootProject.file("docs/legal"))

    signingConfigs {
        if (releaseKeys != null) create("release") {
            storeFile = rootProject.file("keystore/dsnote-release.jks")
            storePassword = releaseKeys.getProperty("storePassword")
            keyAlias = releaseKeys.getProperty("keyAlias")
            keyPassword = releaseKeys.getProperty("keyPassword")
        }
    }

    buildTypes {
        debug {
            // 시험용 빌드는 배포본(com.dsviewer.app)과 다른 앱 'GCDS note 개발'로 깔린다: 지우고 다시 깔아도 진짜 앱의 자료·버전이 안 건드려진다
            // -PdevSuffix=.dev2 처럼 주면 다른 이름으로 깔린다 (기기의 개발 앱이 다른 PC의 디버그 키로 서명돼 있어 덮어 깔 수 없을 때, 그 앱의 자료를 지우지 않고 시험하려고)
            applicationIdSuffix = (project.findProperty("devSuffix") as String?) ?: ".dev"
            versionNameSuffix = "-dev"
        }
        release {
            // 코드 최적화·난독화(R8): 플레이가 DEX 최적화 비율을 본다. 예외는 proguard-rules.pro
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // 다른 기기에 옮겨 설치하는 APK: 배포용 키로 서명 (디버그 키로 서명한 APK는 플레이 프로텍트가 더 의심한다)
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.appcompat:appcompat:1.8.0")
    implementation("androidx.activity:activity-ktx:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.0")
    implementation("com.google.android.material:material:1.14.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    // PDF 주석 저장/읽기
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    // 필기 글자 인식 (기기 안 처리, 한국어 모델은 처음 한 번 내려받는다) → 필기 검색
    implementation("com.google.mlkit:digital-ink-recognition:19.0.0")

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
