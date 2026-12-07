# libadb-android and its SPAKE2 bindings: reached from native code and by reflection.
-keep class io.github.muntashirakon.** { *; }
# Conscrypt's native library calls back into these classes by name.
-keep class org.conscrypt.** { *; }
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn javax.naming.**
-dontwarn com.android.org.conscrypt.**
