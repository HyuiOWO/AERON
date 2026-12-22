# AERON Browser ProGuard/R8 rules (release build, v0.6.2).
#
# The UniFFI/JNA boundary is reflective: the generated Kotlin bindings
# (uniffi.aeron_core.**) call into the Rust core through JNA
# (com.sun.jna.**) and construct data classes / enums reflectively, so
# both packages are kept verbatim. Never shrink these away; if a future
# R8 break appears, extend rules here rather than disabling minify.
-keep class com.sun.jna.** { *; }
-keep class uniffi.aeron_core.** { *; }
-keepclassmembers,allowobfuscation enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keepattributes Signature
-keepattributes *Annotation*
-keepattributes InnerClasses
-keepattributes EnclosingMethod
-dontwarn com.sun.jna.**
-dontwarn uniffi.**
