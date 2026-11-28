plugins {
    java
}

dependencies {
    testImplementation(project(":"))
    testImplementation("io.papermc.paper:paper-api:${rootProject.extra["paperVersion"]}")
}

val verifySurvival by tasks.registering(JavaExec::class) {
    group = "verification"
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("com.donutsforlife11.zombiesurvival.SurvivalBalanceChecks")
}

tasks.check {
    dependsOn(verifySurvival)
}
tasks.test {
    failOnNoDiscoveredTests.set(false)
}

