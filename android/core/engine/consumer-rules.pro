# The engine calls back into these by name over JNI.
-keep class io.github.xnick417x.hatch.engine.NativeBridge { native <methods>; }
-keep interface io.github.xnick417x.hatch.engine.NativeListener { *; }
-keep class * implements io.github.xnick417x.hatch.engine.NativeListener {
    public void onUpdate(java.lang.String);
    public java.lang.String askPassword(boolean);
    public java.lang.String confirmReplace(java.lang.String);
    public void onFinished();
}
