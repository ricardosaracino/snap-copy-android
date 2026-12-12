buildscript {
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.5.0")

        // Patched versions of transitive dependencies used by the Android build tools.
        constraints {
            add("classpath", "org.bouncycastle:bcpkix-jdk18on:1.87")
            add("classpath", "org.bouncycastle:bcprov-jdk18on:1.87")
            add("classpath", "com.google.guava:guava:33.8.0-jre")
            add("classpath", "org.jdom:jdom2:2.0.6.1")
            add("classpath", "org.bitbucket.b_c:jose4j:0.9.7")
            add("classpath", "org.apache.commons:commons-lang3:3.22.0")
        }
    }
}

plugins {
    id("com.android.application") version "9.5.3" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0" apply false
}
