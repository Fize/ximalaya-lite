
-keep class com.ximalaya.ting.android.loginservice.LoginEncryptUtil { *; }

-keep class com.ximalaya.ting.android.encryptservice.EncryptUtil { *; }

# libhisound.so registers Pipeline's native methods and mNativePipeline by exact name in
# JNI_OnLoad; without this the release build fails to load the engine (JNI_ERR).
-keep class com.ximalaya.audalgs.hisound.** { *; }
