# Keep com.arm.aichat classes with native methods so JNI symbols in ai_chat.cpp
# (Java_com_arm_aichat_internal_InferenceEngineImpl_*) remain resolvable under R8.
-keepclasseswithmembers class com.arm.aichat.** {
    native <methods>;
}
