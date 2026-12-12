// Pure Kotlin/JVM image-processing core. Uses only the OpenCV Java API, so it runs
// unchanged on Android (org.opencv:opencv AAR) and in desktop unit tests (openpnp build).
plugins {
    id("org.jetbrains.kotlin.jvm")
    `java-library`
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    compileOnly(libs.opencv.desktop)
    testImplementation(libs.opencv.desktop)
    testImplementation(libs.junit)
}

tasks.test {
    systemProperty("neatscan.out", System.getProperty("neatscan.out") ?: layout.buildDirectory.dir("test-out").get().asFile.path)
    maxHeapSize = "2g"
}
