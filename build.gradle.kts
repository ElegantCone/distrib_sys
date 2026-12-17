plugins {
    id("java")
}

group = "org.itmo"
version = "1.0-SNAPSHOT"

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}

tasks.jar {
    manifest {
        attributes["Main-Class"] = "org.itmo.Main"
    }
    // В контейнер монтируется один /bench.jar вместе с зависимостями.
    configurations.runtimeClasspath.get().forEach { dependency ->
        from(zipTree(dependency)) {
            exclude("META-INF/MANIFEST.MF", "META-INF/versions/*/module-info.class", "module-info.class")
            // У библиотек Apache одинаковые имена файлов лицензий и уведомлений.
            filesMatching(listOf("META-INF/LICENSE.txt", "META-INF/NOTICE.txt")) {
                path = "META-INF/${dependency.name}/$name"
            }
        }
    }
}

repositories {
    mavenCentral()
}

dependencies {
    val lombok = "org.projectlombok:lombok:1.18.46"
    compileOnly(lombok)
    annotationProcessor(lombok)

    implementation("info.picocli:picocli:4.7.7")
    implementation("org.apache.commons:commons-csv:1.14.1")
    implementation("commons-io:commons-io:2.20.0")
    testImplementation(platform("org.junit:junit-bom:5.10.0"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
}
