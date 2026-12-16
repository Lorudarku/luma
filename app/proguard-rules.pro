# SQLCipher JNI accesses these classes by name; retain native bridge members in release.
-keep class net.zetetic.database.** { *; }
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# LiteRT-LM (asistente local): el código nativo llama a clases Kotlin por JNI y Gson usa reflexión.
-keep class com.google.ai.edge.litertlm.** { *; }
