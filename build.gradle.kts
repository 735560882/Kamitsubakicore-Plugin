plugins {
    java
    id("com.gradleup.shadow") version "8.3.8"
    id("com.diffplug.spotless") version "7.2.1"
}

group = "com.kamitsubakicity"
version = "0.1.0-SNAPSHOT"

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(21))
}

repositories {
    maven("https://maven.enginehub.org/repo/") {
        content {
            includeGroup("com.sk89q.worldguard")
            includeGroup("com.sk89q.worldedit")
        }
    }
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/") {
        content {
            includeGroup("io.papermc.paper")
            includeGroup("net.md-5")
        }
    }
}

val sqliteJdbc = "org.xerial:sqlite-jdbc:3.42.0.0"

dependencies {
    compileOnly("io.papermc.paper:paper-api:1.20.1-R0.1-SNAPSHOT")
    // 仅编译区域查询所需的 API，运行时由服务器上的插件提供。
    compileOnly("com.sk89q.worldguard:worldguard-core:7.0.9") { isTransitive = false }
    compileOnly("com.sk89q.worldedit:worldedit-core:7.2.15") { isTransitive = false }
    compileOnly("com.sk89q.worldedit:worldedit-bukkit:7.2.15") { isTransitive = false }
    implementation("com.zaxxer:HikariCP:5.1.0")
    // 与 Paper 1.20.1 自带的 SQLite 驱动版本一致。
    compileOnly(sqliteJdbc)
    testImplementation(sqliteJdbc)

    testImplementation(platform("org.junit:junit-bom:5.13.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("com.github.seeseemelk:MockBukkit-v1.20:3.30.0")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testRuntimeOnly("org.slf4j:slf4j-simple:2.0.1")
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
}

tasks.test {
    useJUnitPlatform()
}

tasks.processResources {
    inputs.property("version", project.version)
    filesMatching("plugin.yml") {
        expand("version" to project.version)
    }
}

tasks.jar {
    archiveClassifier.set("plain")
}

tasks.shadowJar {
    archiveClassifier.set("")
    relocate("com.zaxxer.hikari", "com.kamitsubakicity.core.lib.hikari")
    dependencies {
        // Paper 提供 SLF4J。
        exclude(dependency("org.slf4j:slf4j-api:.*"))
    }
}

tasks.assemble {
    dependsOn(tasks.shadowJar)
}

spotless {
    java {
        googleJavaFormat()
    }
}
