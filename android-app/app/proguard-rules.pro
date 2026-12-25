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
