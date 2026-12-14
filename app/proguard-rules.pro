# Shrink only: remove unused library code, nothing renamed or rewritten.
-dontobfuscate
-dontoptimize

# Keep every class of Nighthawk Link (dev.caraalink) and Nighthawk Drive (dev.csilvestre) as written.
-keep class dev.caraalink.** { *; }
-keep class dev.csilvestre.** { *; }

-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod, SourceFile, LineNumberTable
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# Map library: kept whole (small, and it loads tile providers by name).
-keep class org.osmdroid.** { *; }
-dontwarn org.osmdroid.**
