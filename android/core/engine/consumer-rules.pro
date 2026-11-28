# The engine calls back into these by name over JNI.
-keep class dev.hatchzip.engine.NativeBridge { native <methods>; }
-keep interface dev.hatchzip.engine.NativeListener { *; }
-keep class * implements dev.hatchzip.engine.NativeListener {
    public void onUpdate(java.lang.String);
    public java.lang.String askPassword(boolean);
    public java.lang.String confirmReplace(java.lang.String);
    public void onFinished();
}
