# Kotlin serialization keeps generated serializers reachable via companion objects.
-keepattributes Signature,InnerClasses,EnclosingMethod
-keep,includedescriptorclasses class com.congduan.repodeck.**$$serializer { *; }
-keepclassmembers class com.congduan.repodeck.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
