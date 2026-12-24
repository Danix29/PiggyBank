# Room, WorkManager and Compose ship their own rules.

# Statements with a password or in JPEG 2000 are not supported, so their libraries are left out.
-dontwarn org.bouncycastle.**
-dontwarn com.gemalto.jp2.**

# The only classes it creates by reflection are kept by the rules inside its own package (proguard.txt of the AAR).

# Debug and verbose logs are worth nothing in the release: they cost calls and keep strings in the APK.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}
