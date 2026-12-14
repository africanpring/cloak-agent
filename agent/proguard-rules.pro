# Phase 1 ships with minification off. These rules are here for later phases.

# Keep Room generated implementations.
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-dontwarn androidx.room.paging.**

# kotlinx.serialization keeps generated serializers through this plugin rule set.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
