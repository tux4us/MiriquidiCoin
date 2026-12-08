# SQLCipher (JNI)
-keep class net.zetetic.database.** { *; }
-keep class net.zetetic.database.sqlcipher.** { *; }

# Bouncy Castle (Argon2 im :core-Modul)
-dontwarn org.bouncycastle.**
-keep class org.bouncycastle.crypto.generators.Argon2BytesGenerator { *; }

# Room-Entities werden zusätzlich per kotlinx.serialization (Backup) serialisiert; Regeln liefert die Bibliothek mit.
