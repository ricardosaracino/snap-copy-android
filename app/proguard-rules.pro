# ML Kit discovers these components from manifest metadata using reflection.
# firebase-components 16.1.0 keeps the classes but omits their constructors.
-keep class com.google.mlkit.** implements com.google.firebase.components.ComponentRegistrar {
  public <init>();
}

# JNA resolves native functions and secretstream structure fields by name.
-keep class com.sun.jna.* { *; }
# JNA creates this argument by reflection when registering sodium_pad and sodium_unpad.
-keep class com.sun.jna.ptr.IntByReference {
  public <init>();
}
-keep class com.goterl.lazysodium.Sodium { native <methods>; }
-keep class com.goterl.lazysodium.interfaces.SecretStream$State { *; }

# Only JNA's desktop window helpers reference these types. Android uses direct native calls.
-dontwarn java.awt.Component
-dontwarn java.awt.GraphicsEnvironment
-dontwarn java.awt.HeadlessException
-dontwarn java.awt.Window
