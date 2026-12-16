# The models' serializers are looked up from their types at runtime by Retrofit's converter. Applied to
# the app that uses this module, so the rule travels with the generated code.
-keepclassmembers @kotlinx.serialization.Serializable class com.wisdomose.journalbuddy.api.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
