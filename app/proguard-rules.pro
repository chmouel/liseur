# Keep app class and method names plus line numbers so opt-in JVM crash
# reports can be retraced in both builds.
-keepattributes SourceFile,LineNumberTable
-keep,allowshrinking,allowoptimization class com.chmouel.liseur.** { *; }
