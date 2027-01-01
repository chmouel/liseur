# Keep app class and method names plus line numbers so opt-in JVM crash
# reports can be retraced in both builds.
-keepattributes SourceFile,LineNumberTable
-keep,allowshrinking,allowoptimization class com.chmouel.liseur.** { *; }

# Keep platform android.app.Fragment subclasses (notably androidx.lifecycle.ReportFragment
# on API < 29) so saved activity state restores cleanly across R8-obfuscated app updates.
-keep class * extends android.app.Fragment {
    <init>();
}
