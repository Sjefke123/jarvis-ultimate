-dontobfuscate
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,SourceFile,LineNumberTable
# Classes named in the manifest
-keep class nl.jarvis.app.App { <init>(); }
-keep class nl.jarvis.app.ui.MainActivity { <init>(); }
-keep class nl.jarvis.app.service.* { <init>(); }
-keep class nl.jarvis.app.make.InstallResult { <init>(); }
-keep class nl.jarvis.app.make.Shared { <init>(); }
-keep class nl.jarvis.app.auto.AutoJob { <init>(); }
-keep class nl.jarvis.app.auto.AutoReceiver { <init>(); }
# Read and written by native code
-keep class com.whl.quickjs.** { *; }
-keep class nl.jarvis.app.skills.SandboxService { <init>(); }
-keep class com.k2fsa.sherpa.onnx.** { *; }
# Enum names are stored in settings and conversations
-keepclassmembers enum * { public static **[] values(); public static ** valueOf(java.lang.String); }
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn org.codehaus.mojo.animal_sniffer.*
-dontwarn javax.annotation.**
-dontwarn java.lang.invoke.StringConcatFactory
-dontwarn org.jetbrains.annotations.**
# SSH: the library looks up its ciphers and keys by class name
-keep class com.jcraft.jsch.** { *; }
-dontwarn com.jcraft.jsch.**
-dontwarn com.sun.jna.**
-dontwarn org.newsclub.net.unix.**
-dontwarn org.slf4j.**
-dontwarn org.apache.logging.log4j.**
-dontwarn org.ietf.jgss.**
