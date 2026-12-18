dependencies {
    implementation(project(":protocol"))
    compileOnly("io.papermc.paper:paper-api:26.3.build.277-stable")
    testImplementation("io.papermc.paper:paper-api:26.3.build.277-stable")
    testImplementation(project(":dashboard"))
    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}
tasks.jar {
    archiveFileName.set("Binnacle.jar")
    // Paper already ships Gson, so only the shared records are bundled.
    from({ configurations.runtimeClasspath.get().filter { it.name.startsWith("protocol") }.map { zipTree(it) } })
}
