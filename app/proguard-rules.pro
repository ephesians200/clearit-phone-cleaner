# Keep kotlinx.serialization generated serializers for navigation routes.
-keepattributes *Annotation*, InnerClasses
-keepclassmembers class com.prince.clearit.** { *** Companion; }
-keepclasseswithmembers class com.prince.clearit.** { kotlinx.serialization.KSerializer serializer(...); }
