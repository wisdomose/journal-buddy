# What R8 must not rename or remove, and who keeps it:
#
# - Enums used as navigation route arguments: type-safe Navigation finds them by fully-qualified
#   class name at runtime. Kept with androidx.annotation.@Keep on the enum itself (EmailLinkKind), so
#   the rule moves with the type; AGP's default rules honour @Keep. Not listed here.
# - kotlinx.serialization, Retrofit (suspend interfaces, Response<T> generics), Navigation and
#   Credential Manager (CredentialProviderPlayServicesImpl) ship their own consumer rules in their
#   artifacts. So do WorkManager (workers are created by class name; its rules keep every
#   ListenableWorker's (Context, WorkerParameters) constructor), Room (the generated
#   JournalDatabase_Impl is found by name) and Coil. DataStore Preferences and the Android Keystore use no reflection on app classes.
#
# The @Serializable models' generated serializers are also covered by kotlinx.serialization's
# rules; listed for clarity, because Retrofit's converter looks them up from the type at runtime.
-keepclassmembers @kotlinx.serialization.Serializable class com.wisdomose.journalbuddy.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
