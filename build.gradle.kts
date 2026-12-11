buildscript {
    repositories {
        google()
        mavenCentral()
    }
    dependencies {
        // GeckoView 162 dung kotlin-stdlib 2.4 -> can trinh bien dich Kotlin 2.4
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.21")
    }
}
plugins {
    id("com.android.application") version "9.1.1" apply false
}
