buildscript {
    dependencies {
        // AGP 9 compiles Kotlin itself; this pins the Kotlin compiler version it uses.
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.5.0")
    }
}

plugins {
    id("com.android.application") version "9.5.3" apply false
}
