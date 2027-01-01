# Keep native methods (JNI for requery sqlite-android, skalda_core Rust bridge, etc.)
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# Skalda native Rust core JNI bridge
-keep class com.skalda.core.rust.SkaldaRustBridge { *; }
-keep class com.skalda.core.rust.** { *; }

# Requery SQLite Android (16 KB aligned native SQLite + FTS5)
-keep class io.requery.android.database.** { *; }

# Entry points, Services, Glance Widgets
-keep class com.skalda.android.MainActivity { *; }
-keep class com.skalda.android.widget.** { *; }
-keep class com.skalda.feature.p2p.P2PForegroundService { *; }

# Kotlinx Serialization models & generated serializers (InkDocument, InkStroke, P2PMessage, CRDT, AppSettings)
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod
-keep class com.skalda.core.model.** { *; }
-keep class com.skalda.core.model.InkDocument { *; }
-keep class com.skalda.core.model.InkStroke { *; }
-keep class com.skalda.core.model.InkPoint { *; }
-keep class com.skalda.core.model.StylusSettings { *; }
-keep class com.skalda.core.p2p.** { *; }
-keep class com.skalda.core.storage.BackupManifest { *; }
-keep class com.skalda.core.storage.AssetChunkManifest { *; }
-keep class com.skalda.core.storage.AssetChunkEntry { *; }
-keep class com.skalda.feature.workspace.** { *; }
-keepclassmembers class * {
    @kotlinx.serialization.SerialName <fields>;
}
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class * {
    public static ** serializer(...);
}
-keepclassmembers class *$$serializer {
    *;
}
-keepclassmembers class **$Companion {
    *** serializer(...);
}

# Ed25519 / BouncyCastle ASN.1 & cert builders
-keep class org.bouncycastle.** { *; }

# ZXing QR & CameraX
-keep class com.google.zxing.** { *; }
-keep class androidx.camera.** { *; }

# ML Kit Digital Ink Recognition, Common SDK & AndroidX Motion Prediction
-keep class com.google.mlkit.vision.digitalink.** { *; }
-keep class com.google.mlkit.vision.digitalink.recognition.** { *; }
-keep class com.google.mlkit.common.** { *; }
-keep class com.google.mlkit.vision.common.** { *; }
-keep class com.google.android.gms.tasks.** { *; }
-keep class com.google.firebase.components.** { *; }
-keep class androidx.input.motionprediction.** { *; }
-keep class com.skalda.feature.editor.ink.** { *; }
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**

# SMBJ (SMB2/SMB3)
-keep class com.hierynomus.** { *; }

-dontwarn org.bouncycastle.**
-dontwarn com.hierynomus.**
-dontwarn javax.naming.**
-dontwarn org.ietf.jgss.**
-dontwarn javax.el.**
-dontwarn net.engio.mbassy.**
-dontwarn org.slf4j.**
-dontwarn java.lang.invoke.**
