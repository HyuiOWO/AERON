# AERON Browser ProGuard rules.
# Release builds currently keep minify disabled; these rules are a baseline
# for when R8 shrinking is enabled.
-keep class uniffi.aeron_core.** { *; }
