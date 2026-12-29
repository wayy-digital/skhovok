# Native code calls back into these classes by name.
-keep class fr.acinq.secp256k1.** { *; }
# Crypto providers are looked up lazily; only the lightweight API is used here.
-dontwarn org.bouncycastle.**
-dontwarn org.slf4j.**
-dontwarn java.awt.**
# Enum names are part of the saved data.
-keepclassmembers enum ua.skhovok.wallet.** { *; }
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
# Widget buttons are created by name. The library keeps the classes but not their constructors.
-keep class * extends androidx.glance.appwidget.action.ActionCallback { <init>(); }
# Readable names in error reports, and the same names in every version, so that a screen saved by an older one still opens.
-dontobfuscate
