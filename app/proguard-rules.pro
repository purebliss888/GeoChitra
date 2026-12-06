# Project-specific R8 rules for the release build.
#
# Everything this app depends on (Compose, CameraX, Play Services, ZXing, Navigation,
# Lifecycle) ships its own consumer rules, so little is needed here.

# Keep file names and line numbers so release crash reports are readable once de-obfuscated
# (upload the build's mapping.txt to the Play Console).
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# CameraViewModel is created reflectively by the ViewModel factory through its
# (Application) constructor. Lifecycle already keeps this; stated here so a future change in
# its consumer rules can't silently break the release build.
-keepclassmembers class * extends androidx.lifecycle.AndroidViewModel {
    <init>(android.app.Application);
}
