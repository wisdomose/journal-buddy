# kotlinx.serialization and Retrofit ship their own consumer rules. Keep the @Serializable models'
# generated serializers (also covered by the library rules; listed for clarity).
-keepclassmembers @kotlinx.serialization.Serializable class com.wisdomose.journalbuddy.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
