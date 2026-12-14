# JNA's native code finds its own classes, fields and methods by name.
-keep class com.sun.jna.** { *; }
# The UniFFI bindings: JNA maps their interfaces, callbacks and structures to the Rust core by name.
-keep class com.c2yz.notae.core.** { *; }
# JNA's desktop window helpers, which Android does not have.
-dontwarn java.awt.**
# Readable line numbers in crash reports, once the mapping file is applied.
-keepattributes SourceFile,LineNumberTable
