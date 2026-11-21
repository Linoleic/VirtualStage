-keepattributes LineNumberTable,SourceFile,Exceptions,Signature,Deprecated,*Annotation*,InnerClasses,EnclosingMethod

-keep class io.github.libxposed.api.** { *; }
-dontwarn io.github.libxposed.api.**

-keep class com.phantomstage.hook.PhantomStageModule {
    public <init>(...);
    <methods>;
}

-keep class com.phantomstage.daemon.StageDaemon {
    public static void main(java.lang.String[]);
    <methods>;
}

-keep class com.phantomstage.model.** { *; }
-keep class com.phantomstage.util.SuHelper { *; }

-dontwarn androidx.compose.**
