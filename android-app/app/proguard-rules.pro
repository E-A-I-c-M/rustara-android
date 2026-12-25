# UniFFI / JNA bindings are accessed through reflection by JNA.
-keep class com.sun.jna.** { *; }
-keep class uniffi.tara_core.** { *; }
-dontwarn java.awt.**
