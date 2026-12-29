import org.gradle.api.publish.maven.MavenPublication
import org.gradle.kotlin.dsl.implementation

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    id("maven-publish")
    id("signing")
}

val pandaGroup = providers.gradleProperty("panda.group").getOrElse("io.github.yundatafw")
val pandaVersion = providers.gradleProperty("panda.version").getOrElse("1.0.0-alpha02")
val pandaProjectUrl = providers.gradleProperty("panda.projectUrl").getOrElse("https://github.com/yundatafw/PandaUtilsApp")
val pandaScmConnection = providers.gradleProperty("panda.scm.connection").getOrElse("scm:git:https://github.com/yundatafw/PandaUtilsApp.git")
val pandaScmDeveloperConnection = providers.gradleProperty("panda.scm.developerConnection").getOrElse("scm:git:ssh://git@github.com/yundatafw/PandaUtilsApp.git")
val pandaDeveloperId = providers.gradleProperty("panda.developer.id").getOrElse("yundatafw")
val pandaDeveloperName = providers.gradleProperty("panda.developer.name").getOrElse("yundatafw")
val pandaDeveloperEmail = providers.gradleProperty("panda.developer.email").getOrElse("air114514homo@outlook.com")
val pandaLicenseName = providers.gradleProperty("panda.license.name").getOrElse("The Apache License, Version 2.0")
val pandaLicenseUrl = providers.gradleProperty("panda.license.url").getOrElse("https://www.apache.org/licenses/LICENSE-2.0.txt")

val signingKeyId = providers.gradleProperty("signing.keyId").orNull
val signingPassword = providers.gradleProperty("signing.password").orNull
val signingSecretKeyFile = providers.gradleProperty("signing.secretKeyFile").orNull
val signingSecretKey = signingSecretKeyFile?.let { file(it).takeIf { f -> f.isFile }?.readText() }
    ?: providers.gradleProperty("signing.secretKey").orNull

android {
    namespace = "cn.panda.utils.library"
    compileSdk = 35

    defaultConfig {
        minSdk = 24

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
    kotlinOptions {
        jvmTarget = "11"
    }
    publishing {
        singleVariant("release") {
            withSourcesJar()
            withJavadocJar()
        }
    }
}

dependencies {

    api(libs.okhttp)
    api(libs.nordic.ble)
    api(libs.androidx.activity)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.msgpack.core)
    compileOnly(libs.micrometer.core)
    testImplementation(libs.junit)
    testImplementation(libs.mockwebserver)
    testImplementation(libs.org.json)
    testImplementation(libs.micrometer.core)
    testImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}

afterEvaluate {
    publishing {
        publications {
            create<MavenPublication>("release") {
                from(components["release"])
                groupId = pandaGroup
                artifactId = "panda-library"
                version = pandaVersion
                pom {
                    name.set("PandaUtils Core Library")
                    description.set("Android utility library providing AppLogger, HttpUtils, BluetoothUtils, Registry, SQL, Zip and common Kotlin/Java utilities.")
                    url.set(pandaProjectUrl)
                    licenses {
                        license {
                            name.set(pandaLicenseName)
                            url.set(pandaLicenseUrl)
                        }
                    }
                    developers {
                        developer {
                            id.set(pandaDeveloperId)
                            name.set(pandaDeveloperName)
                            email.set(pandaDeveloperEmail)
                        }
                    }
                    scm {
                        url.set(pandaProjectUrl)
                        connection.set(pandaScmConnection)
                        developerConnection.set(pandaScmDeveloperConnection)
                    }
                }
            }
        }
        repositories {
            maven {
                name = "localStaging"
                url = uri(rootProject.layout.buildDirectory.dir("maven-central-staging"))
            }
        }
    }

    signing {
        if (!signingKeyId.isNullOrBlank() && !signingPassword.isNullOrBlank() && !signingSecretKey.isNullOrBlank()) {
            useInMemoryPgpKeys(signingKeyId, signingSecretKey, signingPassword)
            sign(publishing.publications["release"])
        }
    }
}
