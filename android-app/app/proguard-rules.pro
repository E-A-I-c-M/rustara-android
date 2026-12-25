# UniFFI 0.33 Kotlin bindings load the Rust cdylib through JNA and call it
# through a JNA Library interface (reflection + native registration).
-keep class com.sun.jna.** { *; }
-keep interface com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class uniffi.tara_core.** { *; }
-keep class uniffi.** { *; }
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*
-dontwarn java.awt.**
-dontwarn org.slf4j.**

# GeckoView: reflection/JNI entry points inside the engine.
-keep class org.mozilla.geckoview.** { *; }
-keep class org.mozilla.gecko.** { *; }
-dontwarn org.mozilla.**
-dontwarn kotlinx.**
