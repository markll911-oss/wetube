plugins {
    kotlin("jvm") version "2.4.21"
    application
}

repositories { maven("https://maven-central.storage-download.googleapis.com/maven2") }

dependencies {
    // NewPipe Extractor jars and library versions are the ones the Android app uses (app/libs, app/build.gradle.kts).
    implementation(files("libs/newpipe-extractor.jar", "libs/newpipe-timeago-parser.jar", "libs/nanojson.jar"))
    implementation("org.jsoup:jsoup:1.24.1")
    implementation("com.google.code.findbugs:jsr305:3.0.2")
    implementation("com.google.protobuf:protobuf-javalite:4.36.2")
    implementation("org.mozilla:rhino:1.8.1")
    implementation("org.mozilla:rhino-engine:1.8.1")
    implementation("com.squareup.okhttp3:okhttp:5.3.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    implementation("org.json:json:20250517")
    implementation("com.github.mwiede:jsch:2.28.10")
    implementation("net.java.dev.jna:jna:5.18.1")
    // Only for a signed-in account, see Solver.kt; the Raspberry Pi package leaves these out.
    implementation("org.graalvm.polyglot:polyglot:24.2.1")
    implementation("org.graalvm.js:js-language:24.2.1")
    testImplementation(kotlin("test"))
    testImplementation("org.apache.sshd:sshd-core:2.16.0")
    testImplementation("com.squareup.okhttp3:mockwebserver3:5.3.2")
    testImplementation("com.squareup.okhttp3:okhttp-tls:5.3.2")
}

kotlin { jvmToolchain(21) }
application { mainClass.set("com.wetube.tv.MainKt") }
// Java reads Arabic file names only in a UTF-8 locale.
tasks.test { useJUnitPlatform(); environment("LC_ALL", "C.UTF-8"); testLogging.showStandardStreams = System.getenv("CI") != null }
