# Add project specific ProGuard rules here.
# By default, the flags in this file are appended to flags specified
# in /Users/Jing/Library/Android/sdk/tools/proguard/proguard-android.txt
# You can edit the include path and order by changing the proguardFiles
# directive in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# Add any project specific keep options here:

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# 端侧推理:JNI 按方法名查找 native 实现,不能被混淆
-keepclasseswithmembernames class com.kongjing.techmomo.translate.LocalLLM {
    native <methods>;
}
