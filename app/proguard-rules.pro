# ML Kit discovers these components from manifest metadata using reflection.
# firebase-components 16.1.0 keeps the classes but omits their constructors.
-keep class com.google.mlkit.** implements com.google.firebase.components.ComponentRegistrar {
    public <init>();
}
