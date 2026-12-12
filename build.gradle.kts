// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
}

// Unit tests run on the computer, where 127.0.0.1:5555 is a running Android emulator's adbd, not the
// head unit's. LocalAdb leaves that address alone while this is "off" (LocalAdb.HEAD_UNIT_ADB).
subprojects {
    tasks.withType<Test>().configureEach {
        systemProperty("diplay.headUnitAdb", "off")
    }
}
