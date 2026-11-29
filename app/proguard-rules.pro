-keep class com.skalda.core.model.** { *; }
-keep class com.skalda.core.p2p.** { *; }
-keep class com.skalda.core.storage.BackupManifest { *; }
-keep class com.skalda.core.storage.AssetChunkManifest { *; }
-keepclassmembers class * {
    @kotlinx.serialization.SerialName <fields>;
}
-dontwarn org.bouncycastle.**
-dontwarn com.hierynomus.**
-dontwarn javax.naming.**
-dontwarn org.ietf.jgss.**
-dontwarn javax.el.**
-dontwarn net.engio.mbassy.**
