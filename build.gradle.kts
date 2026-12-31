import java.time.Instant

plugins {
    java
    application
    id("maven-publish")
    id("com.gradleup.shadow") version "9.0.0"
    id("io.ebean") version "19.2.0"
}

group = "com.osuserverlist"
version = "1.1.6-SNAPSHOT"

repositories {
    mavenCentral()
    maven("https://jitpack.io")
    ivy("https://github.com/OpenBancho/rosu-pp-java/releases/download") {
        patternLayout { artifact("v[revision]/[module]-[revision].[ext]") }
        metadataSources { artifact() }
        content { includeModule("com.osuserverlist", "rosu-pp-java") }
    }
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }

    withJavadocJar()
    withSourcesJar()
}

application {
    mainClass.set("com.osuserverlist.bjar.App")
}

val lombokVersion = "1.18.46"
val javalinVersion = "7.2.2"
val okhttpVersion = "5.4.0"
val dotenvVersion = "5.2.2"
val toml4jVersion = "0.7.3"
val mysqlVersion = "9.7.0"
val hikariVersion = "7.1.0"
val ebeanVersion = "19.2.0"
val jedisVersion = "7.5.3"
val ousuApiVersion = "2.1"
val osuNativeJarVersion = "0.0.9"
// The newest rosu-pp. The older one in rosu-pp-jar is a pp system of its own.
val rosuPpJavaVersion = "2026.7.3"
val rosuPpJarVersion = "0.2.0"
val koohiiVersion = "2.1.0"
val osz2Version = "0.0.3"
val bcprovVersion = "1.84"
val kotlinVersion = "2.3.21"
val classgraphVersion = "4.8.184"
val logbackVersion = "1.5.38"
val jacksonVersion = "2.21.2"
val mvelVersion = "2.5.2.Final"
val caffeineVersion = "3.2.4"
val maxmindVersion = "5.1.0"
val ffmpegVersion = "7.1.1-1.5.12"
val javacppVersion = "1.5.12"
val xzVersion = "1.10"
val junitVersion = "5.14.2"
val pf4jVersion = "3.13.0"

dependencies {
    implementation(platform("com.squareup.okhttp3:okhttp-bom:$okhttpVersion"))

    compileOnly("org.projectlombok:lombok:$lombokVersion")
    annotationProcessor("org.projectlombok:lombok:$lombokVersion")

    implementation("io.github.cdimascio:java-dotenv:$dotenvVersion")
    implementation("io.hotmoka:toml4j:$toml4jVersion")

    implementation("org.jetbrains.kotlin:kotlin-stdlib:$kotlinVersion")

    implementation("io.github.classgraph:classgraph:$classgraphVersion")

    implementation("com.mysql:mysql-connector-j:$mysqlVersion")
    implementation("com.zaxxer:HikariCP:$hikariVersion")
    // Made by shared/build.sh in bjar-docker: the code that is the same in all three servers
    implementation(fileTree("libs") { include("openbancho-shared-*.jar") })
    implementation("io.ebean:ebean:$ebeanVersion")
    annotationProcessor("io.ebean:querybean-generator:$ebeanVersion")

    implementation("com.squareup.okhttp3:okhttp-jvm")

    implementation("ch.qos.logback:logback-classic:$logbackVersion")

    implementation("io.javalin:javalin:$javalinVersion")
    implementation("io.javalin.community.openapi:javalin-openapi-plugin:$javalinVersion")
    implementation("io.javalin.community.openapi:javalin-swagger-plugin:$javalinVersion")
    implementation("io.javalin.community.openapi:javalin-redoc-plugin:$javalinVersion")

    compileOnly("io.javalin.community.openapi:openapi-annotation-processor:$javalinVersion")
    annotationProcessor("io.javalin.community.openapi:openapi-annotation-processor:$javalinVersion")

    implementation("com.github.marcandreher:Ousu-Api:$ousuApiVersion")

    implementation("org.bouncycastle:bcprov-jdk18on:$bcprovVersion")

    // The pp systems, see modules/calculations/PpSystem. lazer.jar needs the same versions.
    implementation("io.github.7mochi:osu-native-jar:$osuNativeJarVersion")
    implementation("com.osuserverlist:rosu-pp-java:$rosuPpJavaVersion")
    implementation("io.github.7mochi:rosu-pp-jar:$rosuPpJarVersion")
    implementation("com.github.francesco149:koohii:$koohiiVersion")

    // OSZ2 reader/writer, used by the Beatmap Submission System
    implementation("io.github.7mochi:osz2:$osz2Version")

    implementation("redis.clients:jedis:$jedisVersion")

    implementation("com.fasterxml.jackson.core:jackson-databind:$jacksonVersion")

    implementation("org.mvel:mvel2:$mvelVersion")

    implementation("com.github.ben-manes.caffeine:caffeine:$caffeineVersion")

    implementation("com.maxmind.geoip2:geoip2:$maxmindVersion")

    // Replay video rendering: the ffmpeg binaries (with libx264) ship inside the jar, so the server needs no
    // system ffmpeg. Only the 64-bit builds for Windows and for Linux on Intel, AMD and ARM are pulled in, to keep it small.
    implementation("org.bytedeco:javacpp:$javacppVersion")
    implementation("org.bytedeco:ffmpeg:$ffmpegVersion")
    runtimeOnly("org.bytedeco:ffmpeg:$ffmpegVersion:windows-x86_64-gpl")
    runtimeOnly("org.bytedeco:ffmpeg:$ffmpegVersion:linux-x86_64-gpl")
    runtimeOnly("org.bytedeco:ffmpeg:$ffmpegVersion:linux-arm64-gpl")

    // LZMA, for the compressed frame stream inside .osr replay files
    implementation("org.tukaani:xz:$xzVersion")

    // Loads the jars of the plugins folder (see plugin/PluginHost)
    implementation("org.pf4j:pf4j:$pf4jVersion")

    testImplementation("org.junit.jupiter:junit-jupiter:$junitVersion")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

publishing {
    publications {
        create<MavenPublication>("mavenJava") {
            from(components["java"])

            artifact(tasks.shadowJar) {
                classifier = "all"
            }
        }
    }
}

val generateBuildProperties by tasks.registering(WriteProperties::class) {
    destinationFile = layout.buildDirectory.file("generated/resources/main/bancho-build.properties")

    property("name", project.name)
    property("group", project.group)
    property("version", project.version)
    property("buildTime", Instant.now().toString())
    property("javaVersion", JavaVersion.current())
    property("gradleVersion", gradle.gradleVersion)
}

sourceSets.main {
    resources.srcDir(layout.buildDirectory.dir("generated/resources/main"))
}

tasks.processResources {
    dependsOn(generateBuildProperties)
}

tasks.jar {
    archiveFileName.set("server.jar")

    manifest {
        attributes["Main-Class"] = "com.osuserverlist.bjar.App"
        attributes["Enable-Native-Access"] = "ALL-UNNAMED"
        attributes["Class-Path"] = configurations.runtimeClasspath.get()
            .files.joinToString(" ") { "lib/${it.name}" }
    }
}

tasks.shadowJar {
    archiveFileName.set("server-shaded.jar")

    // Merge META-INF/services files from all dependencies so ServiceLoader
    // providers (e.g. Ebean database platforms like MySQL) are not lost.
    // Note: do NOT set duplicatesStrategy = EXCLUDE here - it drops duplicate
    // service files before mergeServiceFiles() can merge them.
    mergeServiceFiles()

    manifest {
        attributes["Main-Class"] = "com.osuserverlist.bjar.App"
        attributes["Enable-Native-Access"] = "ALL-UNNAMED"
    }
}

tasks.register<Copy>("copyDeps") {
    from(configurations.runtimeClasspath)
    into("build/libs/lib")
}

tasks.build {
    dependsOn(tasks.jar, "copyDeps")
}

tasks.javadoc {
    (options as StandardJavadocDocletOptions).apply {
        addBooleanOption("Xdoclint:none", true)
        addStringOption("encoding", "UTF-8")
        links("https://docs.oracle.com/en/java/javase/25/docs/api/")
    }

    isFailOnError = false
}

// What plugin authors compile against (see the OpenBancho/plugins repository)
tasks.register<Jar>("pluginApiJar") {
    archiveFileName.set("bancho-plugin-api.jar")
    from(sourceSets.main.get().output) {
        include("com/osuserverlist/bjar/plugin/api/**")
    }
}
