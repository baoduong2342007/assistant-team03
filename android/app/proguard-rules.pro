-keep class vn.team03.bepnha.ReminderReceiver { *; }
-keep class vn.team03.bepnha.RestoreRemindersReceiver { *; }

# Serializer lookup rules are bundled with kotlinx.serialization.
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault
-keepclassmembers @kotlinx.serialization.Serializable class ** {
    static ** Companion;
}

-keep,allowoptimization class com.google.firebase.ai.** { *; }
-keep,allowoptimization class com.google.firebase.appcheck.** { *; }
-keep,allowoptimization class com.google.firebase.auth.** { *; }
-keep,allowoptimization class com.google.firebase.firestore.** { *; }
-keep,allowoptimization class androidx.biometric.** { *; }
-keep,allowoptimization class androidx.credentials.** { *; }
-keep,allowoptimization class com.google.android.libraries.identity.googleid.** { *; }

-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
