# Room, WorkManager and Compose ship their own rules.

# Statements with a password or in JPEG 2000 are not supported, so their libraries are left out.
-dontwarn org.bouncycastle.**
-dontwarn com.gemalto.jp2.**

# It looks up some of its classes by name. A little more size is better than a statement that fails only once published.
-keep class com.tom_roush.** { *; }
