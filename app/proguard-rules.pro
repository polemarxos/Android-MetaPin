# metadata-extractor reads its tag tables with plain code; keep its classes intact (it uses no reflection,
# but descriptor class names show up in the tag viewer groups).
-keep class com.drew.** { *; }
-dontwarn com.drew.**
-dontwarn org.osmdroid.**
