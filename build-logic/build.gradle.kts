plugins {
    `kotlin-dsl`
}

dependencies {
    implementation(libs.spotless.gradle)
    implementation(libs.shadow.gradle)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
}
